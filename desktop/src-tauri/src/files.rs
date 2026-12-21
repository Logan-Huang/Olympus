use crate::Result;
use std::fs::{self, File, OpenOptions};
use std::io::Read;
use std::path::{Path, PathBuf};

/// Bytes available to this user on the volume that actually contains the directory.
#[cfg(unix)]
pub fn disk_free(dir: &Path) -> Option<u64> {
    let stat = rustix::fs::statvfs(dir).ok()?;
    stat.f_bavail.checked_mul(stat.f_frsize)
}

#[cfg(windows)]
pub fn disk_free(dir: &Path) -> Option<u64> {
    use std::os::windows::ffi::OsStrExt;
    use std::ptr::null_mut;
    use windows_sys::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
    let name: Vec<u16> = dir.as_os_str().encode_wide().chain([0]).collect();
    let mut available = 0;
    // SAFETY: name is a live NUL-terminated wide directory path, the first output is valid
    // for one u64 and the API permits omitting the remaining two outputs.
    let ok = unsafe { GetDiskFreeSpaceExW(name.as_ptr(), &mut available, null_mut(), null_mut()) };
    (ok != 0).then_some(available)
}

pub fn directory(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.is_dir() && !link(&m))
}

pub fn link(m: &fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        if m.file_attributes() & 0x400 != 0 {
            return true;
        } // Includes junctions.
    }
    m.is_symlink()
}

pub fn regular(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.is_file() && !link(&m))
}

pub fn ensure(path: &Path) -> Result<()> {
    if directory(path) {
        return Ok(());
    }
    fs::create_dir(path).map_err(|_| "A required directory is unavailable or linked")
}

pub fn read(path: &Path, limit: u64) -> Option<String> {
    if !regular(path) {
        return None;
    }
    let mut data = String::new();
    File::open(path)
        .ok()?
        .take(limit + 1)
        .read_to_string(&mut data)
        .ok()?;
    (data.len() as u64 <= limit).then_some(data)
}

pub fn repo() -> Result<PathBuf> {
    let exe = std::env::current_exe().map_err(|_| "Missing executable location")?;
    exe.ancestors()
        .find(|path| {
            regular(&path.join("server/run.gradle"))
                && regular(&path.join("controller/package.json"))
                && directory(&path.join("controller"))
                && directory(&path.join("server"))
        })
        .map(Path::to_owned)
        .ok_or("Run this development build inside the Olympus checkout")
}

pub fn eula(path: &Path) -> bool {
    let Some(contents) = read(path, 16_384) else {
        return false;
    };
    let mut accepted = false;
    for line in contents.lines().map(str::trim_start) {
        if line.is_empty() || line.starts_with(['#', '!']) {
            continue;
        }
        if line != "eula=true" || accepted {
            return false;
        }
        accepted = true;
    }
    accepted
}

pub const DESKTOP_BUSY: &str = "Another Olympus desktop session is active";
pub const WORLD_BUSY: &str = "World or memory is in use by another process";
pub const INTERRUPTED: &str = "Interrupted desktop launch. Check running server processes and recovery instructions for server/run/.olympus-managed";
const SESSION: &str = ".olympus-managed";
const NOTICE: &str =
    "Olympus controls this installation. Review running processes before recovery.\n";

/// Survives abrupt application termination even before the JVM has obtained its world lock.
pub fn mark_session(run: &Path) -> Result<PathBuf> {
    use std::io::Write;
    let path = run.join(SESSION);
    let mut file = File::create_new(&path).map_err(|_| INTERRUPTED)?;
    file.write_all(NOTICE.as_bytes())
        .and_then(|_| file.sync_all())
        .map_err(|_| INTERRUPTED)?;
    Ok(path)
}

pub fn clear_session(path: &Path) -> Result<()> {
    if read(path, 256).as_deref() != Some(NOTICE) {
        return Err(INTERRUPTED);
    }
    fs::remove_file(path).map_err(|_| INTERRUPTED)
}

/// Check the directory entry itself so a dangling symlink never counts as an absent file.
pub fn present(path: &Path) -> Result<bool> {
    match fs::symlink_metadata(path) {
        Ok(meta) if link(&meta) => Err("Unexpected filesystem link"),
        Ok(_) => Ok(true),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(false),
        Err(_) => Err("Cannot inspect a required file"),
    }
}

pub fn layout(root: &Path) -> Result<()> {
    for part in ["", "server", "server/run", "controller", "controller/run"] {
        let path = if part.is_empty() {
            root.to_owned()
        } else {
            root.join(part)
        };
        if present(&path)? && !directory(&path) {
            return Err("A data directory must be local and unlinked");
        }
    }
    Ok(())
}

/// Release explicitly before closing. A concurrent process launch can temporarily
/// inherit an open file description until exec, deferring a close-only flock release.
pub struct DesktopLock(File);

impl Drop for DesktopLock {
    fn drop(&mut self) {
        let _ = self.0.unlock();
    }
}

pub fn lock_desktop(run: &Path) -> Result<DesktopLock> {
    if !directory(run) {
        return Err("Missing server directory");
    }
    let path = run.join(".olympus-desktop.lock");
    if present(&path)? && !regular(&path) {
        return Err("Unsafe desktop lock");
    }
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(path)
        .map_err(|_| "Cannot acquire desktop lock")?;
    file.try_lock().map_err(|_| DESKTOP_BUSY)?;
    Ok(DesktopLock(file))
}

/// Minecraft uses Java NIO and SQLite uses POSIX byte-range locks, not flock on Unix.
pub fn exclusive(path: &Path) -> Result<File> {
    if !regular(path) {
        return Err("Expected an existing unlinked file");
    }
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .open(path)
        .map_err(|_| "Cannot open locked file")?;
    #[cfg(unix)]
    {
        use std::os::fd::AsRawFd;
        // SAFETY: a zero-initialized flock selects the entire file. The pointer remains valid
        // for this nonblocking call. Keep the descriptor open until the operation finishes.
        let locked = unsafe {
            let mut lock: libc::flock = std::mem::zeroed();
            lock.l_type = libc::F_WRLCK as _;
            lock.l_whence = libc::SEEK_SET as _;
            libc::fcntl(file.as_raw_fd(), libc::F_SETLK, &lock)
        };
        if locked != 0 {
            return Err(WORLD_BUSY);
        }
    }
    #[cfg(not(unix))]
    file.try_lock().map_err(|_| WORLD_BUSY)?;
    Ok(file)
}

pub fn lock_world(run: &Path) -> Result<Option<File>> {
    if present(&run.join(SESSION))? {
        return Err(INTERRUPTED);
    }
    if present(&run.join(".olympus-replacement"))? {
        return Err("An interrupted restore needs review before using this world");
    }
    let properties = run.join("server.properties");
    if present(&properties)? {
        let text = read(&properties, 128 * 1024).ok_or("Cannot read server.properties")?;
        for line in text.lines().map(str::trim_start) {
            if line.starts_with("level-name") && line != "level-name=world" {
                return Err("Desktop management requires the default level-name=world");
            }
        }
    }
    let world = run.join("world");
    if present(&world)? && !directory(&world) {
        return Err("World directory must be local and unlinked");
    }
    let lock = world.join("session.lock");
    if present(&lock)? {
        return exclusive(&lock).map(Some);
    }
    Ok(None)
}

/// A restored world may not have a session.lock yet. Reserve a fresh lock before
/// publishing it so another launch cannot enter during the database replacement.
pub fn reserve_world(run: &Path) -> Result<File> {
    reserve(run, false)
}

/// Only a verified restore may reserve an empty or incomplete destination.
pub fn reserve_restore_target(run: &Path) -> Result<File> {
    reserve(run, true)
}

fn reserve(run: &Path, restoring: bool) -> Result<File> {
    if let Some(file) = lock_world(run)? {
        return Ok(file);
    }
    if restoring {
        ensure(&run.join("world"))?;
    } else if !regular(&run.join("world/level.dat")) {
        return Err("No complete local world was found");
    }
    let path = run.join("world/session.lock");
    File::create_new(&path).map_err(|_| "Cannot reserve the stopped world")?;
    exclusive(&path)
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;

    #[test]
    fn releasing_desktop_management_is_immediate_even_with_a_duplicated_descriptor() {
        let run = tempfile::TempDir::new().unwrap();
        let guard = lock_desktop(run.path()).unwrap();
        // A descriptor duplicated between fork and exec shares an open file description.
        let inherited = guard.0.try_clone().unwrap();
        assert!(lock_desktop(run.path()).is_err());
        drop(guard);
        let next = lock_desktop(run.path()).unwrap();
        drop(inherited);
        assert!(lock_desktop(run.path()).is_err());
        drop(next);
        assert!(lock_desktop(run.path()).is_ok());
    }
}
