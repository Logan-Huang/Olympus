//! The picker passes a short identifier and bytes. The webview never selects a filesystem path.
use crate::{Result, actions, files};
use base64::{Engine, engine::general_purpose::STANDARD};
use flate2::bufread::GzDecoder;
use serde_json::Value;
use std::io::{ErrorKind, Read, Write};
use std::path::Path;

// Matches the server's general schematic limits: 8 MiB on disk, 48 MiB of NBT once unpacked.
const BINARY_BYTES: usize = 8 * 1024 * 1024;
const JSON_BYTES: usize = 48 * 1024;
const INFLATED: usize = 48 * 1024 * 1024;
const INVALID: &str = "Choose an Olympus JSON plan, a Java structure, or a compressed schematic";
const FULL: &str = "Blueprint library is full. Move unused blueprints out of the folder first.";

pub(crate) struct Import {
    stem: String,
    extension: String,
    bytes: Vec<u8>,
}

impl Import {
    // Check size, container format and decompression limits here. The game's parser owns block rules.
    pub fn decode(name: &str, data: &str) -> Result<Self> {
        if !actions::blueprint(name) {
            return Err("Invalid blueprint name");
        }
        let (stem, extension) = name.split_once('.').ok_or(INVALID)?;
        let limit = if extension == "json" {
            JSON_BYTES
        } else {
            BINARY_BYTES
        };
        if data.is_empty() || data.len() > limit.div_ceil(3) * 4 {
            return Err("Blueprint is empty or exceeds the import size limit");
        }
        let bytes = STANDARD.decode(data).map_err(|_| INVALID)?;
        if bytes.is_empty() || bytes.len() > limit {
            return Err("Blueprint is empty or exceeds the import size limit");
        }
        if extension == "json" {
            let root: Value = serde_json::from_slice(&bytes).map_err(|_| INVALID)?;
            if root["version"].as_u64() != Some(1)
                || !matches!(root["width"].as_u64(), Some(3..=16))
                || !matches!(root["depth"].as_u64(), Some(3..=16))
                || !root["blocks"]
                    .as_array()
                    .is_some_and(|blocks| (1..=376).contains(&blocks.len()))
            {
                return Err("Choose an Olympus version 1 blueprint JSON file");
            }
        } else if extension == "nbt" && bytes[0] == 10 {
            check_root(&bytes, false)?;
        } else {
            if !matches!(bytes.as_slice(), [31, 139, 8, 0 | 8, ..]) {
                return Err("Expected a gzip-compressed Java schematic");
            }
            let mut decoder = GzDecoder::new(bytes.as_slice());
            let mut payload = Vec::new();
            decoder
                .by_ref()
                .take((INFLATED + 1) as u64)
                .read_to_end(&mut payload)
                .map_err(|_| "The schematic is damaged or incomplete")?;
            if payload.len() > INFLATED || !decoder.get_ref().is_empty() {
                return Err("Expected a single gzip member up to 48 MiB unpacked");
            }
            check_root(&payload, extension == "schem")?;
        }
        Ok(Self {
            stem: stem.to_owned(),
            extension: extension.to_owned(),
            bytes,
        })
    }

    pub fn save(&self, run: &Path) -> Result<String> {
        let config = run.join("config");
        let library = config.join("olympus-blueprints");
        files::ensure(&config)?;
        files::ensure(&library)?;
        if !files::directory(&config) || !files::directory(&library) {
            return Err("Use a local, unlinked blueprint library");
        }
        let count = std::fs::read_dir(&library)
            .map_err(|_| "Cannot inspect the blueprint library")?
            .take(actions::LIBRARY_ENTRIES)
            .count();
        if count >= actions::LIBRARY_ENTRIES
            || actions::blueprints(run).len() >= actions::LIBRARY_FILES
        {
            return Err(FULL);
        }
        let mut temp = tempfile::NamedTempFile::new_in(&library)
            .map_err(|_| "Cannot open the local blueprint library")?;
        temp.write_all(&self.bytes)
            .and_then(|_| temp.as_file().sync_all())
            .map_err(|_| "Cannot finish writing the blueprint")?;
        for number in 1..=actions::LIBRARY_ENTRIES {
            let suffix = if number == 1 {
                String::new()
            } else {
                format!("-{number}")
            };
            let stem = &self.stem[..self.stem.len().min(48 - suffix.len())];
            let name = format!("{stem}{suffix}.{}", self.extension);
            if !actions::blueprint(&name) {
                return Err("Invalid library name");
            }
            match temp.persist_noclobber(library.join(&name)) {
                Ok(_) => return Ok(name),
                Err(e) if e.error.kind() == ErrorKind::AlreadyExists => temp = e.file,
                Err(_) => return Err("Cannot add this blueprint to the local library"),
            }
        }
        Err(FULL)
    }
}

/// Local 3D inspection only. Resolve a current library entry, never a webview path.
pub(crate) fn read_schematic(run: &Path, name: &str) -> Result<Vec<u8>> {
    const MISSING: &str = "Choose a saved .schem file from the local blueprint library.";
    if !name.ends_with(".schem")
        || !actions::blueprint(name)
        || !actions::blueprints(run).iter().any(|entry| entry == name)
    {
        return Err(MISSING);
    }
    let path = run.join("config/olympus-blueprints").join(name);
    if !files::regular(&path) {
        return Err(MISSING);
    }
    let mut bytes = Vec::new();
    std::fs::File::open(path)
        .map_err(|_| MISSING)?
        .take((BINARY_BYTES + 1) as u64)
        .read_to_end(&mut bytes)
        .map_err(|_| MISSING)?;
    if bytes.len() > BINARY_BYTES || !bytes.starts_with(&[31, 139, 8]) {
        return Err("Expected a compressed schematic up to 8 MiB.");
    }
    Ok(bytes)
}

fn check_root(data: &[u8], sponge: bool) -> Result<()> {
    if data.len() >= 4
        && data.last() == Some(&0)
        && (data.starts_with(&[10, 0, 0]) || (sponge && data.starts_with(b"\n\0\tSchematic")))
    {
        Ok(())
    } else {
        Err(INVALID)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::Host;
    use flate2::{Compression, write::GzEncoder};
    use std::fs;

    const JSON: &[u8] = br#"{"version":1,"width":3,"depth":4,"blocks":[{"x":0,"y":0,"z":0,"item":"oak_planks","role":"wall"}]}"#;
    const NBT: &[u8] = &[10, 0, 0, 3, 0, 1, b'x', 0, 0, 0, 1, 0];

    fn gzip(bytes: &[u8]) -> Vec<u8> {
        let mut writer = GzEncoder::new(Vec::new(), Compression::default());
        writer.write_all(bytes).unwrap();
        writer.finish().unwrap()
    }

    fn decode(name: &str, bytes: &[u8]) -> Result<Import> {
        Import::decode(name, &STANDARD.encode(bytes))
    }

    #[test]
    fn inspection_reads_only_an_existing_bounded_schematic_without_writing() {
        let root = tempfile::tempdir().unwrap();
        let host = Host::new(root.path().to_path_buf());
        let dir = root.path().join("server/run/config/olympus-blueprints");
        assert!(host.read_schematic("test.schem").is_err());
        assert!(!dir.exists());
        fs::create_dir_all(&dir).unwrap();
        let bytes = gzip(NBT);
        fs::write(dir.join("test.schem"), &bytes).unwrap();
        fs::write(dir.join("test.nbt"), &bytes).unwrap();
        fs::write(dir.join("invalid.schem"), NBT).unwrap();
        let large = dir.join("large.schem");
        fs::write(&large, &bytes).unwrap();
        fs::File::options()
            .write(true)
            .open(large)
            .unwrap()
            .set_len(BINARY_BYTES as u64 + 1)
            .unwrap();
        for bad in [
            "test.nbt",
            "../test.schem",
            "invalid.schem",
            "large.schem",
            "absent.schem",
        ] {
            assert!(host.read_schematic(bad).is_err());
        }
        assert_eq!(host.read_schematic("test.schem").unwrap(), bytes);
        assert_eq!(fs::read(dir.join("test.schem")).unwrap(), bytes);
        assert_eq!(fs::read_dir(dir).unwrap().count(), 4);
    }

    #[test]
    fn accepts_bounded_containers_and_preserves_exact_bytes() {
        let root = tempfile::tempdir().unwrap();
        let run = root.path().join("server/run");
        fs::create_dir_all(&run).unwrap();
        let host = Host::new(root.path().to_path_buf());
        let compressed = gzip(NBT);
        for (name, bytes) in [
            ("post.json", JSON),
            ("tiny.nbt", NBT),
            ("bay.schem", &compressed),
            ("bay.litematic", &compressed),
            ("bay.nbt", &compressed),
        ] {
            assert_eq!(
                host.import_blueprint(decode(name, bytes).unwrap()).unwrap(),
                name
            );
            assert_eq!(
                fs::read(run.join("config/olympus-blueprints").join(name)).unwrap(),
                bytes
            );
            assert!(actions::blueprints(&run).contains(&name.to_owned()));
        }
        assert!(
            host.import_blueprint(decode("post.json", JSON).unwrap())
                .is_ok()
        );
        let lock = files::lock_desktop(&run).unwrap();
        assert!(
            host.import_blueprint(decode("unavailable.json", JSON).unwrap())
                .is_err()
        );
        drop(lock);
    }

    #[test]
    fn never_replaces_a_name_or_accepts_a_path() {
        let run = tempfile::tempdir().unwrap();
        let directory = run.path().join("config/olympus-blueprints");
        fs::create_dir_all(&directory).unwrap();
        let long = "p".repeat(48);
        let name = format!("{long}.json");
        fs::write(directory.join(&name), b"original").unwrap();
        let result = decode(&name, JSON).unwrap().save(run.path()).unwrap();
        assert_eq!(result, format!("{}-2.json", "p".repeat(46)));
        assert_eq!(fs::read(directory.join(&name)).unwrap(), b"original");
        assert_eq!(fs::read(directory.join(&result)).unwrap(), JSON);
        for bad in [
            "../world.json",
            "blue\\x.json",
            "D:demo.json",
            "plan.json\n",
            "x.exe",
            "NUL.json",
            "A..json",
        ] {
            assert!(decode(bad, JSON).is_err());
        }
    }

    #[test]
    fn rejects_invalid_containers_bombs_and_trailing_gzip() {
        assert!(decode("a.json", b"{}").is_err());
        assert!(decode("a.json", &vec![b' '; JSON_BYTES + 1]).is_err());
        assert!(decode("a.schem", NBT).is_err());
        assert!(decode("a.litematic", b"").is_err());
        assert!(decode("a.nbt", &vec![10; BINARY_BYTES + 1]).is_err());
        assert!(decode("a.schem", &gzip(&vec![0; INFLATED + 1])).is_err());
        let mut data = gzip(NBT);
        data.extend(gzip(NBT));
        assert!(decode("a.schem", &data).is_err());
        assert!(decode("a.schem", &gzip(b"not nbt")).is_err());
        assert!(Import::decode("a.json", "***").is_err());
    }

    #[test]
    fn refuses_an_unavailable_or_full_library() {
        let run = tempfile::tempdir().unwrap();
        let file = decode("test.json", JSON).unwrap();
        let config = run.path().join("config");
        fs::write(&config, b"x").unwrap();
        assert!(file.save(run.path()).is_err());
        fs::remove_file(&config).unwrap();
        let dir = config.join("olympus-blueprints");
        fs::create_dir_all(&dir).unwrap();
        for n in 0..actions::LIBRARY_FILES {
            fs::write(dir.join(format!("x{n}.json")), JSON).unwrap();
        }
        assert_eq!(file.save(run.path()).unwrap_err(), FULL);
        assert!(!dir.join("test.json").exists());
    }

    #[cfg(unix)]
    #[test]
    fn refuses_a_linked_library() {
        let run = tempfile::tempdir().unwrap();
        let elsewhere = tempfile::tempdir().unwrap();
        fs::create_dir(run.path().join("config")).unwrap();
        std::os::unix::fs::symlink(
            elsewhere.path(),
            run.path().join("config/olympus-blueprints"),
        )
        .unwrap();
        assert!(decode("test.json", JSON).unwrap().save(run.path()).is_err());
        assert!(!elsewhere.path().join("test.json").exists());
    }
}
