// A package may update the mod or controller without changing the application version.
// Compare the build-pinned runtime manifest and preserve a verified offline copy first.
use crate::{Result, backup, files};
use std::{io::Write, path::Path};
use tempfile::NamedTempFile;

const STAMP: &str = ".olympus-runtime-version";
const FAILED: &str =
    "Cannot record the verified runtime version. Check application data permissions";

pub fn pending(root: &Path, digest: &str) -> bool {
    let run = root.join("server/run");
    files::regular(&run.join("world/level.dat"))
        && files::read(&run.join(STAMP), 128).as_deref() != Some(digest)
}

/// Called only after package verification, while holding the exclusive desktop lock.
pub fn prepare(root: &Path, lock: &files::DesktopLock, digest: &str) -> Result<bool> {
    let run = root.join("server/run");
    let path = run.join(STAMP);
    if files::present(&path)? {
        if !files::regular(&path) {
            return Err(FAILED);
        }
        if files::read(&path, 128).as_deref() == Some(digest) {
            return Ok(false);
        }
    }
    let save = pending(root, digest);
    if save {
        backup::offline_locked(root, None, lock, backup::Kind::Upgrade)?;
    } else if files::present(&run.join("world"))?
        && std::fs::read_dir(run.join("world"))
            .map_err(|_| FAILED)?
            .next()
            .is_some()
    {
        return Err("Incomplete world data. Review the previous installation before upgrading");
    }
    let mut next = NamedTempFile::new_in(run).map_err(|_| FAILED)?;
    next.write_all(digest.as_bytes()).map_err(|_| FAILED)?;
    next.as_file().sync_all().map_err(|_| FAILED)?;
    next.persist(path).map_err(|_| FAILED)?;
    Ok(save)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn changed_runtime_preserves_exactly_one_copy_before_launch() {
        let tmp = tempfile::TempDir::new().unwrap();
        let root = tmp.path();
        let run = root.join("server/run");
        fs::create_dir_all(&run).unwrap();
        let lock = files::lock_desktop(&run).unwrap();
        assert!(!prepare(root, &lock, "first").unwrap());
        fs::create_dir(run.join("world")).unwrap();
        fs::write(run.join("world/level.dat"), b"previous").unwrap();
        assert!(!prepare(root, &lock, "first").unwrap());
        assert!(pending(root, "new"));
        assert!(prepare(root, &lock, "new").unwrap());
        assert!(!prepare(root, &lock, "new").unwrap());
        let copies = backup::list(root);
        assert_eq!(copies.len(), 1);
        assert_eq!(serde_json::to_value(&copies[0]).unwrap()["kind"], "upgrade");
        assert_eq!(fs::read(run.join("world/level.dat")).unwrap(), b"previous");
    }

    #[test]
    fn existing_world_without_stamp_requires_backup_and_fails_closed_on_busy_memory() {
        let tmp = tempfile::TempDir::new().unwrap();
        let root = tmp.path();
        let run = root.join("server/run");
        fs::create_dir_all(run.join("world")).unwrap();
        fs::write(run.join("world/level.dat"), b"legacy").unwrap();
        fs::create_dir_all(root.join("controller/run")).unwrap();
        fs::write(root.join("controller/run/memory.sqlite-wal"), b"open").unwrap();
        let lock = files::lock_desktop(&run).unwrap();
        assert!(pending(root, "next"));
        assert!(prepare(root, &lock, "next").is_err());
        assert!(!run.join(STAMP).exists());
        assert!(backup::list(root).is_empty());
    }
}
