use crate::{Result, files};
use serde::Deserialize;
use sha2::{Digest, Sha256};
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;
use tempfile::TempDir;

const IO: &str =
    "Cannot prepare the private runtime. Check application data permissions and disk space";
const DAMAGED: &str =
    "The application runtime is incomplete or modified. Rebuild or reinstall this private copy";
pub const JDK_MISSING: &str =
    "Install a JDK 25, set JAVA_HOME to its installation directory, then restart Olympus";
const NODE: &str = if cfg!(windows) {
    "bin/node.exe"
} else {
    "bin/node"
};

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Manifest {
    version: u8,
    files: Vec<Entry>,
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Entry {
    path: String,
    digest: String,
    bytes: u64,
}

fn encode(hash: Sha256) -> String {
    use std::fmt::Write;
    let mut output = String::with_capacity(64);
    for byte in hash.finalize() {
        write!(output, "{byte:02x}").unwrap();
    }
    output
}

fn allowed(path: &str) -> bool {
    !path.is_empty()
        && path.len() <= 240
        && path.split('/').all(|part| {
            !matches!(part, "" | "." | "..")
                && part
                    .bytes()
                    .all(|ch| ch.is_ascii_alphanumeric() || b"_-.".contains(&ch))
        })
        && (!path.ends_with(".jar") || path == "gradle/wrapper/gradle-wrapper.jar")
}

fn copy_entry(from: &Path, to: &Path, entry: &Entry) -> Result<()> {
    let path = from.join(&entry.path);
    if !files::regular(&path) {
        return Err(DAMAGED);
    }
    let dest = to.join(&entry.path);
    fs::create_dir_all(dest.parent().ok_or(DAMAGED)?).map_err(|_| IO)?;
    let mut out = File::create_new(&dest).map_err(|_| IO)?;
    let mut input = File::open(path).map_err(|_| DAMAGED)?.take(entry.bytes + 1);
    let mut hash = Sha256::new();
    let mut buffer = [0_u8; 65536];
    let mut total = 0;
    loop {
        let n = input.read(&mut buffer).map_err(|_| DAMAGED)?;
        if n == 0 {
            break;
        }
        total += n as u64;
        hash.update(&buffer[..n]);
        out.write_all(&buffer[..n]).map_err(|_| IO)?;
    }
    if total != entry.bytes || encode(hash) != entry.digest {
        return Err(DAMAGED);
    }
    #[cfg(unix)]
    if entry.path == NODE || entry.path == "gradlew" {
        use std::os::unix::fs::PermissionsExt;
        out.set_permissions(fs::Permissions::from_mode(0o700))
            .map_err(|_| IO)?;
    }
    Ok(())
}

fn unpack(resources: &Path, workspace: &Path, expected: &str) -> Result<()> {
    let raw = files::read(&resources.join("manifest.json"), 512 * 1024).ok_or(DAMAGED)?;
    if encode(Sha256::new().chain_update(raw.as_bytes())) != expected {
        return Err(DAMAGED);
    }
    let manifest: Manifest = serde_json::from_str(&raw).map_err(|_| DAMAGED)?;
    if manifest.version != 1 || manifest.files.len() > 2000 {
        return Err(DAMAGED);
    }
    let mut remaining = 256 * 1024 * 1024_u64;
    let mut seen = HashSet::new();
    for entry in &manifest.files {
        remaining = remaining.checked_sub(entry.bytes).ok_or(DAMAGED)?;
        if !allowed(&entry.path) || !seen.insert(&entry.path) {
            return Err(DAMAGED);
        }
        copy_entry(resources, workspace, entry)?;
    }
    for file in [
        NODE,
        "controller/build/src/cli.js",
        "server/run.gradle",
        "gradlew",
        "gradlew.bat",
    ] {
        if !files::regular(&workspace.join(file)) {
            return Err(DAMAGED);
        }
    }
    Ok(())
}

fn compatible_jdk(path: &Path) -> bool {
    if !path.is_absolute() {
        return false;
    }
    let release = files::read(&path.join("release"), 128 * 1024).unwrap_or_default();
    let java = if cfg!(windows) {
        "bin/java.exe"
    } else {
        "bin/java"
    };
    let javac = if cfg!(windows) {
        "bin/javac.exe"
    } else {
        "bin/javac"
    };
    path.join(java).is_file()
        && path.join(javac).is_file()
        && release.lines().any(|line| {
            line.strip_prefix("JAVA_VERSION=\"")
                .is_some_and(|v| v.starts_with("25.") || v == "25\"")
        })
}

fn java_home() -> Option<PathBuf> {
    let mut homes = Vec::new();
    if let Some(home) = std::env::var_os("JAVA_HOME") {
        homes.push(PathBuf::from(home));
    }
    #[cfg(windows)]
    if let Some(directory) = std::env::var_os("ProgramFiles").map(PathBuf::from)
        && directory.is_absolute()
    {
        for vendor in ["Eclipse Adoptium", "Java", "Microsoft", "Amazon Corretto"] {
            let path = directory.join(vendor);
            if !files::directory(&path) {
                continue;
            }
            if let Ok(entries) = fs::read_dir(path) {
                for entry in entries.take(128).flatten() {
                    if entry.file_name().to_string_lossy().starts_with("jdk-25")
                        && files::directory(&entry.path())
                    {
                        homes.push(entry.path());
                    }
                }
            }
        }
    }
    #[cfg(target_os = "macos")]
    if let Ok(found) = Command::new("/usr/libexec/java_home")
        .args(["-F", "-v", "25"])
        .output()
        && found.status.success()
    {
        homes.push(PathBuf::from(String::from_utf8_lossy(&found.stdout).trim()));
    }
    if let Some(paths) = std::env::var_os("PATH") {
        for bin in std::env::split_paths(&paths) {
            let binary = bin.join(if cfg!(windows) { "javac.exe" } else { "javac" });
            if let Ok(file) = binary.canonicalize()
                && let Some(home) = file.parent().and_then(Path::parent)
            {
                homes.push(home.to_path_buf());
            }
        }
    }
    homes.into_iter().find(|p| compatible_jdk(p))
}

/// An app session gets fresh, verified build inputs. Only the explicit instance directory persists.
pub struct Package {
    workspace: TempDir,
    java: Option<PathBuf>,
}

impl Package {
    pub fn prepare(root: &Path, resources: &Path) -> Result<Self> {
        if !root.is_absolute() {
            return Err(IO);
        }
        if !files::present(root)? {
            fs::create_dir_all(root).map_err(|_| IO)?;
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                fs::set_permissions(root, fs::Permissions::from_mode(0o700)).map_err(|_| IO)?;
            }
        }
        files::ensure(root)?;
        for dir in [
            "server",
            "server/run",
            "controller",
            "controller/run",
            "gradle-home",
            "runtime",
        ] {
            files::ensure(&root.join(dir))?;
        }
        let workspace = TempDir::new_in(root.join("runtime")).map_err(|_| IO)?;
        unpack(resources, workspace.path(), env!("OLYMPUS_MANIFEST_SHA256"))?;
        Ok(Self {
            workspace,
            java: java_home(),
        })
    }

    pub fn error(&self) -> Option<&'static str> {
        self.java.is_none().then_some(JDK_MISSING)
    }
    pub fn code(&self) -> &Path {
        self.workspace.path()
    }
    pub fn node(&self) -> PathBuf {
        self.code().join(NODE)
    }

    pub fn configure(&self, command: &mut Command, root: &Path) -> Result<()> {
        let java = self.java.as_ref().ok_or(JDK_MISSING)?;
        for key in [
            "JDK_JAVA_OPTIONS",
            "_JAVA_OPTIONS",
            "JAVA_TOOL_OPTIONS",
            "GRADLE_OPTS",
            "JAVA_OPTS",
            "NODE_PATH",
        ] {
            command.env_remove(key);
        }
        command
            .env("JAVA_HOME", java)
            .env("GRADLE_USER_HOME", root.join("gradle-home"))
            .env("OLYMPUS_INSTANCE_DIR", root)
            .arg("--no-daemon");
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn manifest_is_pinned_and_cannot_escape_runtime() {
        for path in [
            "../outside",
            "/absolute",
            "c:/file",
            "lib/game.jar",
            "a\\b",
            "x//y",
        ] {
            assert!(!allowed(path));
        }
        let root = TempDir::new().unwrap();
        let output = TempDir::new().unwrap();
        let file = root.path().join("manifest.json");
        fs::write(&file, "{}").unwrap();
        assert!(unpack(root.path(), output.path(), "other").is_err());
        fs::write(root.path().join("gradlew"), "abc").unwrap();
        let bad = Entry {
            path: "gradlew".into(),
            digest: "invalid".into(),
            bytes: 3,
        };
        assert!(copy_entry(root.path(), output.path(), &bad).is_err());
    }
}
