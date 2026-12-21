// Offline snapshots. The only caller-selected input is a validated snapshot ID.
use std::fs::{self, File};
use std::io::{Read, Seek, Write};
use std::path::{Path, PathBuf};

use crate::{Result, files, millis};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tempfile::TempDir;

const DATABASE: &str = "memory.sqlite";
const IO: &str = "Snapshot I/O failed. Check permissions and free space";
const INVALID: &str = "Snapshot integrity check failed";
const RECOVERY: &str = "Restore interrupted. Preserve server/run/.olympus-replacement and its listed recovery directory";
const RESERVE: u64 = 256 * 1024 * 1024;

fn require_space(free: Option<u64>, bytes: u64) -> Result<()> {
    if free
        .and_then(|n| n.checked_sub(bytes))
        .is_some_and(|n| n >= RESERVE)
    {
        Ok(())
    } else {
        Err("Insufficient or unknown free space. Leave 256 MiB free beyond the snapshot")
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Backup {
    id: String,
    created_at: u64,
    bytes: u64,
    files: u64,
    includes_memory: bool,
    #[serde(default)]
    kind: Kind,
}

#[derive(Debug, Serialize)]
pub struct Restore {
    pub rollback: Option<Backup>,
    pub retained: Option<String>,
}

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub enum Kind {
    #[default]
    Manual,
    Automatic,
    Upgrade,
    Rollback,
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Manifest {
    version: u8,
    summary: Backup,
    digest: String,
}

fn valid_id(id: &str) -> bool {
    id.len() == 30
        && id.as_bytes()[13] == b'-'
        && id.bytes().take(13).all(|b| b.is_ascii_digit())
        && id.bytes().skip(14).all(|b| b.is_ascii_hexdigit())
}

fn manifest(dir: &Path, id: &str) -> Result<Manifest> {
    if !valid_id(id) || !files::directory(dir) || !files::directory(&dir.join(id)) {
        return Err(INVALID);
    }
    let raw = files::read(&dir.join(id).join("manifest.json"), 2048).ok_or(INVALID)?;
    let data: Manifest = serde_json::from_str(&raw).map_err(|_| INVALID)?;
    if data.version != 1
        || data.summary.id != id
        || data.digest.len() != 64
        || !data.digest.bytes().all(|b| b.is_ascii_hexdigit())
        || format!("{}-{}", data.summary.created_at, &data.digest[..16]) != id
    {
        return Err(INVALID);
    }
    Ok(data)
}

pub fn list(root: &Path) -> Vec<Backup> {
    let dir = root.join("backups/desktop");
    if !files::directory(&root.join("backups")) || !files::directory(&dir) {
        return vec![];
    }
    let Ok(entries) = fs::read_dir(&dir) else {
        return vec![];
    };
    let mut result: Vec<_> = entries
        .flatten()
        .filter_map(|item| {
            manifest(&dir, item.file_name().to_str()?)
                .ok()
                .map(|data| data.summary)
        })
        .collect();
    result.sort_unstable_by_key(|b| std::cmp::Reverse(b.created_at));
    result.truncate(100);
    result
}

#[derive(Default)]
struct CopyStats {
    hash: Sha256,
    bytes: u64,
    files: u64,
}

impl CopyStats {
    fn file(&mut self, source: &mut File, name: &str, destination: Option<&Path>) -> Result<()> {
        source.rewind().map_err(|_| IO)?;
        let metadata = source.metadata().map_err(|_| IO)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::MetadataExt;
            if metadata.nlink() != 1 {
                return Err("Linked files are excluded from backups");
            }
        }
        let len = metadata.len();
        if let Some(output) = destination {
            require_space(files::disk_free(output.parent().ok_or(IO)?), len)?;
        }
        self.hash.update((name.len() as u64).to_be_bytes());
        self.hash.update(name.as_bytes());
        self.hash.update(len.to_be_bytes());
        let mut output = destination
            .map(File::create_new)
            .transpose()
            .map_err(|_| IO)?;
        let mut buffer = [0_u8; 65536];
        let mut total = 0;
        loop {
            let n = source.read(&mut buffer).map_err(|_| IO)?;
            if n == 0 {
                break;
            }
            self.hash.update(&buffer[..n]);
            total += n as u64;
            if total > len {
                return Err("A file grew while snapshotting");
            }
            if let Some(file) = &mut output {
                file.write_all(&buffer[..n]).map_err(|_| IO)?;
            }
        }
        if total != len {
            return Err("A file changed while snapshotting");
        }
        if let Some(file) = output {
            file.sync_all().map_err(|_| IO)?;
        }
        self.files += 1;
        self.bytes += total;
        Ok(())
    }

    fn world(&mut self, from: &Path, to: Option<&Path>, prefix: &str, depth: usize) -> Result<()> {
        if depth > 64 || !files::directory(from) {
            return Err("Invalid or linked world directory");
        }
        if let Some(dir) = to {
            fs::create_dir(dir).map_err(|_| IO)?;
        }
        let mut entries = fs::read_dir(from)
            .map_err(|_| IO)?
            .collect::<std::io::Result<Vec<_>>>()
            .map_err(|_| IO)?;
        entries.sort_by_key(|e| e.file_name());
        for item in entries {
            let name = item.file_name().into_string().map_err(|_| INVALID)?;
            if name.contains(['/', '\\', ':']) {
                return Err("Nonportable world filename");
            }
            if depth == 0 && name == "session.lock" {
                continue;
            }
            let relative = format!("{prefix}/{name}");
            let target = to.map(|dir| dir.join(&name));
            if files::directory(&item.path()) {
                self.world(&item.path(), target.as_deref(), &relative, depth + 1)?;
            } else if files::regular(&item.path()) {
                self.file(
                    &mut File::open(item.path()).map_err(|_| IO)?,
                    &relative,
                    target.as_deref(),
                )?;
            } else {
                return Err("World contains unsupported links or special files");
            }
        }
        Ok(())
    }
}

fn snapshot(
    source: &Path,
    memory: Option<&mut File>,
    destination: Option<&Path>,
    created_at: u64,
    kind: Kind,
) -> Result<Manifest> {
    let mut stats = CopyStats::default();
    // Preserve v1 manual digests and bind every other type to its own content.
    match kind {
        Kind::Manual => (),
        Kind::Automatic => stats.hash.update(b"olympus/automatic\0"),
        Kind::Upgrade => stats.hash.update(b"olympus/upgrade\0"),
        Kind::Rollback => stats.hash.update(b"olympus/rollback\0"),
    }
    if !files::regular(&source.join("world/level.dat")) {
        return Err("No complete local world was found");
    }
    stats.world(
        &source.join("world"),
        destination.map(|d| d.join("world")).as_deref(),
        "world",
        0,
    )?;
    let includes_memory = memory.is_some();
    if let Some(file) = memory {
        let mut header = [0_u8; 72];
        file.rewind().map_err(|_| IO)?;
        file.read_exact(&mut header).map_err(|_| INVALID)?;
        if &header[..16] != b"SQLite format 3\0" || &header[68..] != b"OLYP" {
            return Err("Unexpected controller database");
        }
        stats.file(
            file,
            DATABASE,
            destination.map(|d| d.join(DATABASE)).as_deref(),
        )?;
    }
    let mut digest = String::with_capacity(64);
    for byte in stats.hash.finalize() {
        use std::fmt::Write;
        write!(digest, "{byte:02x}").map_err(|_| IO)?;
    }
    let id = format!("{created_at}-{}", &digest[..16]);
    let summary = Backup {
        id,
        created_at,
        bytes: stats.bytes,
        files: stats.files,
        includes_memory,
        kind,
    };
    Ok(Manifest {
        version: 1,
        summary,
        digest,
    })
}

fn verify(source: &Path, expected: &Manifest, destination: Option<&Path>) -> Result<()> {
    let db = source.join(DATABASE);
    let mut memory = if files::present(&db)? {
        if !files::regular(&db) {
            return Err(INVALID);
        }
        Some(File::open(db).map_err(|_| IO)?)
    } else {
        None
    };
    let actual = snapshot(
        source,
        memory.as_mut(),
        destination,
        expected.summary.created_at,
        expected.summary.kind,
    )?;
    if actual.digest != expected.digest || actual.summary != expected.summary {
        return Err(INVALID);
    }
    Ok(())
}

fn save(run: &Path, memory: Option<&mut File>, dir: &Path, kind: Kind) -> Result<Backup> {
    let tmp = TempDir::new_in(dir).map_err(|_| IO)?;
    let data = snapshot(run, memory, Some(tmp.path()), millis(), kind)?;
    verify(tmp.path(), &data, None)?;
    let mut metadata = File::create_new(tmp.path().join("manifest.json")).map_err(|_| IO)?;
    serde_json::to_writer(&mut metadata, &data).map_err(|_| IO)?;
    metadata.sync_all().map_err(|_| IO)?;
    drop(metadata);
    let path = dir.join(&data.summary.id);
    if files::present(&path)? {
        return Err("Duplicate snapshot ID. Retry shortly");
    }
    fs::rename(tmp.path(), path).map_err(|_| IO)?;
    Ok(data.summary)
}

fn replace(run: &Path, db: &Path, staged: &Path, includes_memory: bool) -> Result<PathBuf> {
    let marker = run.join(".olympus-replacement");
    let previous = tempfile::Builder::new()
        .prefix(".olympus-previous-")
        .tempdir_in(run)
        .map_err(|_| IO)?;
    let holding = previous.path();
    let world = run.join("world");
    let old = holding.join("world");
    let new = staged.join("world");
    let mut moves = Vec::new();
    #[cfg(not(windows))]
    {
        moves.push((world.clone(), old));
        moves.push((new, world));
    }
    #[cfg(windows)]
    {
        // Windows denies renaming a directory containing an open session.lock.
        // Keep both locked directories in place. Plan the complete exchange
        // before moving anything, including files unique to either snapshot.
        for (from, to) in [(&world, &old), (&new, &world)] {
            if !files::directory(from) {
                return Err(INVALID);
            }
            for entry in fs::read_dir(from).map_err(|_| IO)? {
                let entry = entry.map_err(|_| IO)?;
                let name = entry.file_name();
                if name == "session.lock" {
                    continue;
                }
                if name.eq_ignore_ascii_case("session.lock")
                    || !(files::regular(&entry.path()) || files::directory(&entry.path()))
                {
                    return Err(INVALID);
                }
                moves.push((entry.path(), to.join(name)));
            }
        }
    }
    if includes_memory {
        moves.push((db.to_owned(), holding.join(DATABASE)));
        moves.push((staged.join(DATABASE), db.to_owned()));
    }
    #[cfg(windows)]
    fs::create_dir(&old).map_err(|_| IO)?;
    // The lockout marker names the originals. Never leave their lifetime tied
    // to a TempDir destructor once the exchange has started.
    let mut journal = tempfile::NamedTempFile::new_in(run).map_err(|_| IO)?;
    writeln!(
        journal,
        "{}",
        holding.file_name().and_then(|s| s.to_str()).ok_or(IO)?
    )
    .and_then(|_| journal.as_file().sync_all())
    .map_err(|_| IO)?;
    drop(journal.persist_noclobber(&marker).map_err(|_| RECOVERY)?);
    let holding = previous.keep();
    let mut completed = 0;
    for (from, to) in &moves {
        if files::present(to) != Ok(false) || fs::rename(from, to).is_err() {
            break;
        }
        completed += 1;
    }
    // Retiring the marker commits the exchange. Cleanup happens separately.
    if completed == moves.len() && fs::remove_file(&marker).is_ok() {
        return Ok(holding);
    }
    // Never overwrite an unexpected entry during rollback. Keep the
    // recovery marker and original files if the exchange cannot unwind.
    for (original, moved) in moves[..completed].iter().rev() {
        if files::present(original) != Ok(false) {
            return Err(RECOVERY);
        }
        fs::rename(moved, original).map_err(|_| RECOVERY)?;
    }
    #[cfg(windows)]
    let _ = fs::remove_dir(&old);
    let _ = fs::remove_dir(holding);
    fs::remove_file(marker).map_err(|_| RECOVERY)?;
    Err("Replacement failed. Original world and memory retained")
}

fn paused_memory(root: &Path) -> Result<(PathBuf, Option<File>)> {
    let data = root.join("controller/run");
    if files::present(&data)? && !files::directory(&data) {
        return Err("Invalid controller data directory");
    }
    let path = data.join(DATABASE);
    let file = if files::present(&path)? {
        Some(files::exclusive(&path)?)
    } else {
        None
    };
    for sidecar in ["-wal", "-shm", "-journal"] {
        if files::present(&data.join(format!("{DATABASE}{sidecar}")))? {
            return Err("SQLite sidecars present. Stop the controller cleanly and retry");
        }
    }
    Ok((path, file))
}

pub fn offline(root: &Path) -> Result<Backup> {
    files::layout(root)?;
    let guard = files::lock_desktop(&root.join("server/run"))?;
    offline_locked(root, &guard, Kind::Manual)
}

/// Prune only verified, explicitly automatic snapshots. Keep legacy, rollback and
/// upgrade copies, and refuse directories containing any additional user entries.
fn trim_automatic(root: &Path, latest: &Backup, keep: u16) -> Result<()> {
    if keep == 0 {
        return Ok(());
    }
    if !(3..=100).contains(&keep) {
        return Err(INVALID);
    }
    let dir = root.join("backups/desktop");
    let mut older = fs::read_dir(&dir)
        .map_err(|_| IO)?
        .flatten()
        .filter_map(|item| manifest(&dir, item.file_name().to_str()?).ok())
        .filter(|data| {
            data.summary.kind == Kind::Automatic && data.summary.created_at < latest.created_at
        })
        .collect::<Vec<_>>();
    older.sort_unstable_by_key(|data| std::cmp::Reverse(data.summary.created_at));
    for data in older.into_iter().skip(usize::from(keep) - 1) {
        let path = dir.join(&data.summary.id);
        for entry in fs::read_dir(&path).map_err(|_| IO)? {
            let entry = entry.map_err(|_| IO)?;
            if !matches!(
                entry.file_name().to_str(),
                Some("world" | "manifest.json" | DATABASE)
            ) {
                return Err(INVALID);
            }
        }
        if files::present(&path.join("world/session.lock"))? {
            return Err(INVALID);
        }
        verify(&path, &data, None)?;
        fs::remove_dir_all(path).map_err(|_| IO)?;
    }
    Ok(())
}

pub fn automatic(root: &Path, guard: files::DesktopLock, keep: u16) -> Result<Backup> {
    let saved = offline_locked(root, &guard, Kind::Automatic)?;
    trim_automatic(root, &saved, keep)
        .map_err(|_| "New backup saved. Older automatic backups need review")?;
    Ok(saved)
}

/// The host transfers its existing desktop lock directly to a post-shutdown backup.
pub fn offline_locked(root: &Path, _desktop: &files::DesktopLock, kind: Kind) -> Result<Backup> {
    files::layout(root)?;
    let run = root.join("server/run");
    let _session = files::reserve_world(&run)?;
    let (_, mut db) = paused_memory(root)?;
    let dir = root.join("backups/desktop");
    files::ensure(&root.join("backups"))?;
    files::ensure(&dir)?;
    save(&run, db.as_mut(), &dir, kind)
}

pub fn restore(root: &Path, id: &str) -> Result<Restore> {
    restore_with(root, id, |path| fs::remove_dir_all(path))
}

fn restore_with(
    root: &Path,
    id: &str,
    cleanup: impl FnOnce(&Path) -> std::io::Result<()>,
) -> Result<Restore> {
    files::layout(root)?;
    let run = root.join("server/run");
    let _guard = files::lock_desktop(&run)?;
    if !files::directory(&root.join("backups")) {
        return Err(INVALID);
    }
    let dir = root.join("backups/desktop");
    let requested = manifest(&dir, id)?;
    let (db_path, mut db) = paused_memory(root)?;
    if requested.summary.includes_memory != db.is_some() {
        return Err("Backup and installation disagree about controller memory. No files replaced");
    }
    let stage = TempDir::new_in(&run).map_err(|_| IO)?;
    verify(&dir.join(id), &requested, Some(stage.path()))?;
    verify(stage.path(), &requested, None)?;
    let _new_session = files::reserve_world(stage.path())?;
    let _new_memory = if db.is_some() {
        Some(files::exclusive(&stage.path().join(DATABASE))?)
    } else {
        None
    };
    // Check the incoming copy before creating even a session lock in a missing world.
    let session = files::reserve_restore_target(&run)?;
    let world = run.join("world");
    let complete = files::present(&world.join("level.dat"))?;
    let rollback = complete
        .then(|| save(&run, db.as_mut(), &dir, Kind::Rollback))
        .transpose()?;
    // A missing level.dat cannot be turned into a valid rollback. Keep every
    // remaining file and the paired database outside snapshot retention.
    let preserve = !complete
        && (db.is_some()
            || fs::read_dir(&world)
                .map_err(|_| IO)?
                .any(|item| item.is_err() || item.is_ok_and(|e| e.file_name() != "session.lock")));
    let holding = replace(&run, &db_path, stage.path(), db.is_some())?;
    drop(db);
    // On Windows the existing session lock still protects the installed world.
    #[cfg(not(windows))]
    drop(session);
    #[cfg(windows)]
    let _session = session;
    let retained = (preserve || cleanup(&holding).is_err())
        .then(|| holding.file_name().unwrap().to_string_lossy().into_owned());
    Ok(Restore { rollback, retained })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn retention_only_removes_explicit_automatic_copies() {
        let tmp = fixture();
        let root = tmp.path();
        let guard = || files::lock_desktop(&root.join("server/run")).unwrap();
        let manual = offline(root).unwrap();
        let saved = offline_locked(root, &guard(), Kind::Upgrade).unwrap();
        let rollback = restore(root, &manual.id).unwrap().rollback.unwrap();
        for _ in 0..4 {
            std::thread::sleep(std::time::Duration::from_millis(2));
            automatic(root, guard(), 0).unwrap();
        }
        assert_eq!(list(root).len(), 7);
        std::thread::sleep(std::time::Duration::from_millis(2));
        automatic(root, guard(), 3).unwrap();
        let remaining = list(root);
        assert_eq!(remaining.len(), 6);
        assert!(
            remaining.contains(&manual)
                && remaining.contains(&rollback)
                && remaining.contains(&saved)
        );
        assert_eq!(
            remaining
                .iter()
                .filter(|b| b.kind == Kind::Automatic)
                .count(),
            3
        );
    }

    #[test]
    fn retention_preserves_a_modified_backup_for_inspection() {
        let tmp = fixture();
        let root = tmp.path();
        let guard = || files::lock_desktop(&root.join("server/run")).unwrap();
        let first = automatic(root, guard(), 3).unwrap();
        let note = root
            .join("backups/desktop")
            .join(first.id)
            .join("notes.txt");
        fs::write(&note, b"keep").unwrap();
        for _ in 0..2 {
            std::thread::sleep(std::time::Duration::from_millis(2));
            automatic(root, guard(), 3).unwrap();
        }
        std::thread::sleep(std::time::Duration::from_millis(2));
        assert!(automatic(root, guard(), 3).is_err());
        assert_eq!(fs::read(note).unwrap(), b"keep");
        assert_eq!(list(root).len(), 4);
    }
    use std::process::Command;

    #[test]
    fn insufficient_or_unknown_space_is_rejected_before_copy() {
        assert!(require_space(None, 0).is_err());
        assert!(require_space(Some(RESERVE), 1).is_err());
        assert!(require_space(Some(RESERVE + 8), 8).is_ok());
        assert!(require_space(Some(RESERVE + 8), u64::MAX).is_err());
    }

    fn fixture() -> TempDir {
        let root = TempDir::new().unwrap();
        fs::create_dir_all(root.path().join("server/run/world/region")).unwrap();
        fs::create_dir_all(root.path().join("controller/run")).unwrap();
        fs::write(root.path().join("server/run/world/level.dat"), b"before").unwrap();
        fs::write(
            root.path().join("server/run/world/region/test.mca"),
            b"blocks",
        )
        .unwrap();
        fs::write(root.path().join("server/run/world/session.lock"), b"lock").unwrap();
        root
    }

    fn database(root: &Path) {
        let result=Command::new("node").current_dir(root.join("controller/run"))
            .args(["-e",r#"
                const db = new (require('node:sqlite').DatabaseSync)('memory.sqlite');
                db.exec("PRAGMA application_id=0x4f4c5950;CREATE TABLE memories(text);INSERT INTO memories VALUES ('before')");
                db.close();
            "#]).status().unwrap();
        assert!(result.success());
    }

    #[test]
    fn backup_restore_and_rollback_preserve_world_and_controller_together() {
        let temp = fixture();
        let root = temp.path();
        database(root);
        let db = root.join("controller/run/memory.sqlite");
        let world = root.join("server/run/world/level.dat");
        let original = fs::read(&db).unwrap();
        let first = offline(root).unwrap();
        assert!(first.includes_memory);
        assert_eq!(first.files, 3);
        assert_eq!(list(root), vec![first.clone()]);
        fs::write(&world, b"second").unwrap();
        assert!(
            Command::new("node")
                .current_dir(root.join("controller/run"))
                .args([
                    "-e",
                    r#"
            const db = new (require('node:sqlite').DatabaseSync)('memory.sqlite');
            db.exec("UPDATE memories SET text='second'");db.close();
        "#
                ])
                .status()
                .unwrap()
                .success()
        );
        let second = fs::read(&db).unwrap();
        assert_ne!(original, second);
        let rollback = restore(root, &first.id).unwrap().rollback.unwrap();
        assert_eq!(fs::read(&world).unwrap(), b"before");
        assert_eq!(fs::read(&db).unwrap(), original);
        std::thread::sleep(std::time::Duration::from_millis(2));
        restore(root, &rollback.id).unwrap();
        assert_eq!(fs::read(&world).unwrap(), b"second");
        assert_eq!(fs::read(&db).unwrap(), second);
        assert!(!root.join("server/run/.olympus-replacement").exists());
    }

    #[test]
    fn missing_world_is_created_only_after_verification() {
        let temp = fixture();
        let root = temp.path();
        let run = root.join("server/run");
        let world = run.join("world");
        let saved = offline(root).unwrap();
        fs::rename(&world, root.join("unavailable")).unwrap();
        assert!(offline(root).is_err());
        let level = root
            .join("backups/desktop")
            .join(&saved.id)
            .join("world/level.dat");
        fs::write(&level, b"damaged").unwrap();
        assert!(restore(root, &saved.id).is_err());
        assert!(!world.exists());
        fs::write(level, b"before").unwrap();
        let result = restore(root, &saved.id).unwrap();
        assert!(result.rollback.is_none() && result.retained.is_none());
        assert_eq!(fs::read(world.join("region/test.mca")).unwrap(), b"blocks");
        assert_eq!(list(root), vec![saved]);
        assert!(files::reserve_world(&run).is_ok());
    }

    #[test]
    fn missing_level_retains_the_partial_world_and_its_memory() {
        let temp = fixture();
        let root = temp.path();
        database(root);
        let run = root.join("server/run");
        let db = root.join("controller/run/memory.sqlite");
        let original = fs::read(&db).unwrap();
        let saved = offline(root).unwrap();
        fs::remove_file(run.join("world/level.dat")).unwrap();
        fs::remove_file(run.join("world/session.lock")).unwrap();
        fs::write(run.join("world/region/test.mca"), b"salvage").unwrap();
        fs::write(&db, b"other memory").unwrap();
        assert!(offline(root).is_err());
        let result = restore(root, &saved.id).unwrap();
        assert!(result.rollback.is_none());
        let prior = run.join(result.retained.unwrap());
        assert_eq!(
            fs::read(prior.join("world/region/test.mca")).unwrap(),
            b"salvage"
        );
        assert_eq!(fs::read(prior.join(DATABASE)).unwrap(), b"other memory");
        assert_eq!(fs::read(db).unwrap(), original);
        assert_eq!(fs::read(run.join("world/level.dat")).unwrap(), b"before");
        assert!(files::reserve_world(&run).is_ok());
    }

    #[test]
    fn cleanup_failure_does_not_block_the_restored_world_or_rollback() {
        let temp = fixture();
        let root = temp.path();
        let run = root.join("server/run");
        let level = run.join("world/level.dat");
        let saved = offline(root).unwrap();
        fs::write(&level, b"after").unwrap();
        let result = restore_with(root, &saved.id, |path| {
            assert!(!run.join(".olympus-replacement").exists());
            assert_eq!(fs::read(path.join("world/level.dat")).unwrap(), b"after");
            Err(std::io::ErrorKind::PermissionDenied.into())
        })
        .unwrap();
        let retained = run.join(result.retained.unwrap());
        assert_eq!(
            fs::read(retained.join("world/level.dat")).unwrap(),
            b"after"
        );
        assert_eq!(fs::read(&level).unwrap(), b"before");
        let rollback = result.rollback.unwrap();
        assert_eq!(rollback.kind, Kind::Rollback);
        restore(root, &rollback.id).unwrap();
        assert_eq!(fs::read(level).unwrap(), b"after");
    }

    #[test]
    fn interrupted_restore_and_active_desktop_still_block_recovery() {
        let temp = fixture();
        let root = temp.path();
        let run = root.join("server/run");
        let saved = offline(root).unwrap();
        fs::remove_file(run.join("world/level.dat")).unwrap();
        let guard = files::lock_desktop(&run).unwrap();
        assert_eq!(restore(root, &saved.id).unwrap_err(), files::DESKTOP_BUSY);
        drop(guard);
        let marker = run.join(".olympus-replacement");
        fs::write(&marker, b".olympus-previous-existing").unwrap();
        assert!(restore(root, &saved.id).is_err());
        assert_eq!(fs::read(&marker).unwrap(), b".olympus-previous-existing");
        fs::remove_file(marker).unwrap();
        fs::create_dir(run.join(".olympus-replacement")).unwrap();
        assert!(restore(root, &saved.id).is_err());
        assert!(!run.join("world/level.dat").exists());
    }

    #[test]
    fn invalid_snapshot_mixed_database_state_and_sidecars_block_changes() {
        let temp = fixture();
        let root = temp.path();
        let backup = offline(root).unwrap();
        let current = root.join("server/run/world/level.dat");
        fs::write(&current, b"newer").unwrap();
        assert!(restore(root, "../server/run/world").is_err());
        let tampered = root
            .join("backups/desktop")
            .join(&backup.id)
            .join("world/level.dat");
        fs::write(&tampered, b"tamper").unwrap();
        assert!(restore(root, &backup.id).is_err());
        fs::write(&tampered, b"before").unwrap();
        database(root);
        assert!(restore(root, &backup.id).is_err());
        fs::write(root.join("controller/run/memory.sqlite-wal"), b"pending").unwrap();
        assert!(offline(root).is_err());
        assert_eq!(fs::read(current).unwrap(), b"newer");
    }

    #[test]
    fn replacement_reversal_and_interrupted_restore_guard() {
        let temp = fixture();
        let root = temp.path();
        let run = root.join("server/run");
        let db = root.join("controller/run/memory.sqlite");
        fs::write(&db, b"preserved").unwrap();
        let stage = TempDir::new_in(&run).unwrap();
        fs::create_dir(stage.path().join("world")).unwrap();
        let staged = stage.path().join("world/level.dat");
        fs::write(&staged, b"replacement").unwrap();
        fs::write(stage.path().join("world/extra.dat"), b"extra").unwrap();
        {
            let _active = files::reserve_world(&run).unwrap();
            let _next = files::reserve_world(stage.path()).unwrap();
            let _memory = files::exclusive(&db).unwrap();
            // Missing staged database forces reversal after both worlds and
            // the original database have already moved.
            assert_eq!(
                replace(&run, &db, stage.path(), true),
                Err("Replacement failed. Original world and memory retained")
            );
        }
        assert_eq!(fs::read(db).unwrap(), b"preserved");
        assert_eq!(fs::read(run.join("world/level.dat")).unwrap(), b"before");
        assert_eq!(
            fs::read(run.join("world/region/test.mca")).unwrap(),
            b"blocks"
        );
        assert!(!run.join("world/extra.dat").exists());
        assert_eq!(fs::read(staged).unwrap(), b"replacement");
        assert_eq!(
            fs::read(stage.path().join("world/extra.dat")).unwrap(),
            b"extra"
        );
        fs::create_dir(run.join(".olympus-replacement")).unwrap();
        assert!(files::lock_world(&run).is_err());
        assert!(offline(root).is_err());
    }

    #[cfg(windows)]
    #[test]
    fn windows_replacement_keeps_the_original_session_lock_until_release() {
        let temp = fixture();
        let run = temp.path().join("server/run");
        let db = temp.path().join("controller/run/memory.sqlite");
        let stage = TempDir::new_in(&run).unwrap();
        fs::create_dir_all(stage.path().join("world/entities")).unwrap();
        fs::write(stage.path().join("world/level.dat"), b"next").unwrap();
        fs::write(stage.path().join("world/entities/new.mca"), b"entities").unwrap();
        let active = files::reserve_world(&run).unwrap();
        let next = files::reserve_world(stage.path()).unwrap();
        replace(&run, &db, stage.path(), false).unwrap();
        drop(next);
        assert!(files::exclusive(&run.join("world/session.lock")).is_err());
        assert!(!run.join("world/region").exists());
        assert_eq!(
            fs::read(run.join("world/entities/new.mca")).unwrap(),
            b"entities"
        );
        assert_eq!(fs::read(run.join("world/level.dat")).unwrap(), b"next");
        assert!(!run.join(".olympus-replacement").exists());
        drop(active);
        assert_eq!(fs::read(run.join("world/session.lock")).unwrap(), b"lock");
        assert!(files::reserve_world(&run).is_ok());
    }

    #[cfg(unix)]
    #[test]
    fn links_cannot_add_files_or_redirect_backups() {
        use std::os::unix::fs::symlink;
        let temp = fixture();
        let root = temp.path();
        let link = root.join("server/run/world/region/link");
        symlink(root.join("controller"), &link).unwrap();
        assert!(offline(root).is_err());
        fs::remove_file(&link).unwrap();
        fs::hard_link(root.join("server/run/world/level.dat"), &link).unwrap();
        assert!(offline(root).is_err());
        fs::remove_file(link).unwrap();
        let moved = root.join("other");
        fs::rename(root.join("controller"), &moved).unwrap();
        symlink(&moved, root.join("controller")).unwrap();
        assert!(offline(root).is_err());
    }

    #[test]
    fn another_process_cannot_take_the_java_compatible_lock() {
        const VAR: &str = "OLYMPUS_TEST_LOCK";
        if let Some(path) = std::env::var_os(VAR) {
            assert!(files::exclusive(Path::new(&path)).is_err());
            return;
        }
        let temp = fixture();
        let lock = temp.path().join("server/run/world/session.lock");
        let _active = files::exclusive(&lock).unwrap();
        let child = Command::new(std::env::current_exe().unwrap())
            .env(VAR, lock)
            .args([
                "--exact",
                "backup::tests::another_process_cannot_take_the_java_compatible_lock",
            ])
            .output()
            .unwrap();
        assert!(child.status.success());
        assert!(String::from_utf8_lossy(&child.stdout).contains("1 passed"));
    }
}
