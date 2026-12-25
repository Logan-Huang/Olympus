//! Save only a user-requested Studio export to the operating system's Downloads directory.
use crate::{Result, files};
use base64::{Engine, engine::general_purpose::STANDARD};
use flate2::{Compression, write::GzEncoder};
use std::{
    collections::HashSet,
    io::{ErrorKind, Write},
    path::Path,
};
use tauri::Manager;
use tempfile::NamedTempFile;

const MAX_BYTES: usize = 20 * 1024 * 1024;
/// A merged base of 256 by 256 by 128 blocks.
const MAX_VOLUME: usize = 8_388_608;
const MAX_SECTIONS: usize = 16 * 1024;

#[tauri::command(async)]
pub fn save_schematic(app: tauri::AppHandle, name: String, data: String) -> Result<String> {
    let directory = app
        .path()
        .download_dir()
        .map_err(|_| "Downloads folder not found")?;
    save_into(&directory, &name, &data)
}

fn save_into(directory: &Path, name: &str, data: &str) -> Result<String> {
    if name.is_empty()
        || name.len() > 72
        || !name.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
    {
        return Err("Invalid schematic name");
    }
    if !directory.is_absolute() || !files::directory(directory) {
        return Err("Downloads folder must be a local directory");
    }
    if data.len() > MAX_BYTES.div_ceil(3) * 4 {
        return Err("Schematic exceeds export limit");
    }
    let bytes = STANDARD
        .decode(data)
        .map_err(|_| "Invalid schematic encoding")?;
    if bytes.len() > MAX_BYTES || !valid_studio_export(&bytes) {
        return Err("Invalid Studio schematic");
    }
    persist(directory, name, &bytes)
}

fn persist(directory: &Path, name: &str, bytes: &[u8]) -> Result<String> {
    let mut temporary =
        NamedTempFile::new_in(directory).map_err(|_| "Cannot create an export in Downloads")?;
    let mut gzip = GzEncoder::new(&mut temporary, Compression::default());
    gzip.write_all(bytes)
        .and_then(|_| gzip.finish())
        .and_then(|file| file.as_file().sync_all())
        .map_err(|_| "Cannot finish writing schematic")?;
    // Keep readable names for the common case. For a large collection use the
    // unique local temporary name, without traversing the Downloads directory.
    for number in 1..=33 {
        let suffix = if number == 1 {
            String::new()
        } else if number == 33 {
            let unique = temporary
                .path()
                .file_name()
                .and_then(|s| s.to_str())
                .ok_or("Cannot name schematic")?
                .trim_start_matches('.');
            format!("-{unique}")
        } else {
            format!("-{number}")
        };
        let path = directory.join(format!("Olympus-{name}{suffix}.schem"));
        match temporary.persist_noclobber(&path) {
            Ok(_) => return Ok(path.to_string_lossy().into_owned()),
            Err(e) if e.error.kind() == ErrorKind::AlreadyExists => temporary = e.file,
            Err(_) => return Err("Cannot save schematic in Downloads"),
        }
    }
    Err("Could not reserve a unique export name. Try again.")
}

// Accept precisely Studio's NBT layout. No general-purpose file writer, paths, entities,
// arbitrary tags or compressed input that could expand without a bound on the native side.
struct Input<'a>(&'a [u8]);

impl<'a> Input<'a> {
    fn take(&mut self, size: usize) -> Option<&'a [u8]> {
        let (value, rest) = self.0.split_at_checked(size)?;
        self.0 = rest;
        Some(value)
    }
    fn byte(&mut self) -> Option<u8> {
        self.take(1)?.first().copied()
    }
    fn short(&mut self) -> Option<usize> {
        Some(u16::from_be_bytes(self.take(2)?.try_into().ok()?) as usize)
    }
    fn int(&mut self) -> Option<usize> {
        Some(u32::from_be_bytes(self.take(4)?.try_into().ok()?) as usize)
    }
    fn text(&mut self) -> Option<&'a [u8]> {
        let size = self.short()?;
        self.take(size)
    }
    fn tag(&mut self, kind: u8, key: &[u8]) -> Option<()> {
        (self.byte()? == kind && self.text()? == key).then_some(())
    }
    fn empty_list(&mut self, name: &[u8]) -> Option<()> {
        self.tag(9, name)?;
        (self.byte()? == 10 && self.int()? == 0).then_some(())
    }
}

fn valid_studio_export(bytes: &[u8]) -> bool {
    validate(&mut Input(bytes)).is_some()
}

fn token(s: &str) -> bool {
    !s.is_empty()
        && s.bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'_')
}

fn state(id: &[u8]) -> Option<()> {
    (id.len() <= 256).then_some(())?;
    let id = std::str::from_utf8(id).ok()?;
    if let Some((block, properties)) = id.split_once('[') {
        token(block).then_some(())?;
        let mut seen = HashSet::new();
        for property in properties.strip_suffix(']')?.split(',') {
            let (key, value) = property.split_once('=')?;
            (token(key) && token(value) && seen.insert(key)).then_some(())?;
        }
        Some(())
    } else {
        token(id).then_some(())
    }
}

fn validate(input: &mut Input<'_>) -> Option<()> {
    input.tag(10, b"")?;
    input.tag(10, b"Schematic")?;
    input.tag(3, b"Version")?;
    (input.int()? == 3).then_some(())?;
    input.tag(3, b"DataVersion")?;
    (input.int()? == 5136).then_some(())?;
    let mut volume = 1;
    for axis in ["Width", "Height", "Length"] {
        input.tag(2, axis.as_bytes())?;
        let size = input.short()?;
        (1..=256).contains(&size).then_some(())?;
        volume *= size;
    }
    (volume <= MAX_VOLUME).then_some(())?;
    input.tag(11, b"Offset")?;
    (input.int()? == 3 && input.take(12)? == [0; 12]).then_some(())?;
    input.tag(10, b"Metadata")?;
    input.tag(8, b"Name")?;
    let name = input.text()?;
    ((1..=384).contains(&name.len()) && name.iter().all(|&b| b >= 32 && b != 127)).then_some(())?;
    // The parts of a large base as one line of JSON. The server checks each of them again.
    if input.0.first()? == &8 {
        input.tag(8, b"OlympusSections")?;
        let text = std::str::from_utf8(input.text()?).ok()?;
        (text.len() <= MAX_SECTIONS && !text.chars().any(char::is_control)).then_some(())?;
        let rows: Vec<serde_json::Map<String, serde_json::Value>> =
            serde_json::from_str(text).ok()?;
        (1..=64).contains(&rows.len()).then_some(())?;
        input.tag(3, b"OlympusGround")?;
        (input.int()? <= 64).then_some(())?;
    }
    (input.byte()? == 0).then_some(())?;
    input.tag(10, b"Blocks")?;
    input.tag(10, b"Palette")?;
    let mut palette = HashSet::new();
    while input.0.first()? == &3 {
        input.byte()?;
        let id = input.text()?.strip_prefix(b"minecraft:")?;
        state(id)?;
        if palette.len() >= 4096
            || input.int()? != palette.len()
            || palette.is_empty() && id != b"air"
            || !palette.insert(id)
        {
            return None;
        }
    }
    (palette.len() >= 2 && input.byte()? == 0).then_some(())?;
    input.tag(7, b"Data")?;
    let size = input.int()?;
    let mut entries = Input(input.take(size)?);
    let mut occupied = false;
    for _ in 0..volume {
        let first = entries.byte()?;
        let mut index = usize::from(first & 127);
        if first >= 128 {
            let next = entries.byte()?;
            (1..=31).contains(&next).then_some(())?;
            index |= usize::from(next) << 7;
        }
        (index < palette.len()).then_some(())?;
        occupied |= index != 0;
    }
    (occupied && entries.0.is_empty()).then_some(())?;
    input.empty_list(b"BlockEntities")?;
    (input.byte()? == 0).then_some(())?;
    input.empty_list(b"Entities")?;
    (input.0 == [0, 0]).then_some(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::read::GzDecoder;
    use std::{fs, io::Read};

    // The uncompressed bytes emitted by schematic.ts for one oak plank named Briar.
    const SAMPLE: &str = "CgAACgAJU2NoZW1hdGljAwAHVmVyc2lvbgAAAAMDAAtEYXRhVmVyc2lvbgAAFBACAAVXaWR0aAABAgAGSGVpZ2h0AAECAAZMZW5ndGgAAQsABk9mZnNldAAAAAMAAAAAAAAAAAAAAAAKAAhNZXRhZGF0YQgABE5hbWUABUJyaWFyAAoABkJsb2NrcwoAB1BhbGV0dGUDAA1taW5lY3JhZnQ6YWlyAAAAAAMAFG1pbmVjcmFmdDpvYWtfcGxhbmtzAAAAAQAHAAREYXRhAAAAAQEJAA1CbG9ja0VudGl0aWVzCgAAAAAACQAIRW50aXRpZXMKAAAAAAAA";

    #[test]
    fn repeated_exports_can_continue_past_numbered_names() {
        let temp = tempfile::tempdir().unwrap();
        let mut saved = HashSet::new();
        for _ in 0..36 {
            assert!(saved.insert(save_into(temp.path(), "Briar", SAMPLE).unwrap()));
        }
    }

    #[test]
    fn native_save_is_gzipped_and_never_replaces_an_existing_file() {
        let temp = tempfile::tempdir().unwrap();
        let first = temp.path().join("Olympus-Briar.schem");
        fs::write(&first, b"previous").unwrap();
        let saved = save_into(temp.path(), "Briar", SAMPLE).unwrap();
        assert_eq!(Path::new(&saved), temp.path().join("Olympus-Briar-2.schem"));
        assert_eq!(fs::read(&first).unwrap(), b"previous");
        let mut plain = Vec::new();
        GzDecoder::new(fs::File::open(saved).unwrap())
            .read_to_end(&mut plain)
            .unwrap();
        assert_eq!(STANDARD.encode(plain), SAMPLE);
    }

    #[test]
    fn reject_paths_unbounded_or_truncated_bytes_and_extra_tags() {
        let temp = tempfile::tempdir().unwrap();
        for bad in [
            "",
            "../Briar",
            "a/b",
            "a\\b",
            "a.exe",
            "a:thing",
            &"x".repeat(73),
        ] {
            assert!(save_into(temp.path(), bad, SAMPLE).is_err());
        }
        let mut raw = STANDARD.decode(SAMPLE).unwrap();
        for end in 0..raw.len() {
            assert!(!valid_studio_export(&raw[..end]));
        }
        raw.push(0);
        assert!(save_into(temp.path(), "Briar", &STANDARD.encode(raw)).is_err());
        assert!(save_into(temp.path(), "Briar", &"A".repeat(28 * 1024 * 1024)).is_err());
        assert_eq!(fs::read_dir(temp.path()).unwrap().count(), 0);
    }

    #[test]
    fn reject_invalid_states_and_unmapped_palette_entries() {
        assert!(state(b"spruce_stairs[facing=east,half=bottom]").is_some());
        for bad in [
            "",
            "other:stone",
            "stone[]",
            "oak_log[axis=z,axis=x]",
            "oak[broken",
            "stone{}",
        ] {
            assert!(state(bad.as_bytes()).is_none());
        }
        let mut raw = STANDARD.decode(SAMPLE).unwrap();
        let data = raw
            .windows(8)
            .position(|w| w == b"Data\x00\x00\x00\x01")
            .unwrap()
            + 8;
        for bad in [0, 2, 128, 255] {
            raw[data] = bad;
            assert!(!valid_studio_export(&raw));
        }
    }

    #[test]
    fn a_large_base_names_its_parts_and_ground_layer() {
        let raw = STANDARD.decode(SAMPLE).unwrap();
        let at = raw.windows(5).position(|w| w == b"Briar").unwrap() + 5;
        let tagged = |sections: &str, ground: u32| {
            let mut bytes = raw[..at].to_vec();
            for text in ["OlympusSections", sections] {
                if text == "OlympusSections" {
                    bytes.push(8);
                }
                bytes.extend((text.len() as u16).to_be_bytes());
                bytes.extend(text.as_bytes());
            }
            bytes.push(3);
            bytes.extend(13_u16.to_be_bytes());
            bytes.extend(b"OlympusGround");
            bytes.extend(ground.to_be_bytes());
            bytes.extend(&raw[at..]);
            valid_studio_export(&bytes)
        };
        assert!(tagged(r#"[{"name":"Keep","kind":"keep"}]"#, 6));
        assert!(!tagged(r#"[{"name":"Keep","kind":"keep"}]"#, 65));
        for bad in ["", "[]", "{}", "[1]", "[{\"name\":\n1}]", "[{}"] {
            assert!(!tagged(bad, 0));
        }
        assert!(!tagged(&format!("[{{\"name\":\"{}\"}}]", "a".repeat(16_400)), 0));
    }

    #[cfg(unix)]
    #[test]
    fn linked_downloads_and_existing_symlinks_are_never_followed() {
        use std::os::unix::fs::symlink;
        let temp = tempfile::tempdir().unwrap();
        let output = temp.path().join("Downloads");
        let link = temp.path().join("alias");
        fs::create_dir(&output).unwrap();
        symlink(&output, &link).unwrap();
        assert!(save_into(&link, "Briar", SAMPLE).is_err());
        let outside = temp.path().join("outside");
        symlink(&outside, output.join("Olympus-Briar.schem")).unwrap();
        let saved = save_into(&output, "Briar", SAMPLE).unwrap();
        assert_eq!(Path::new(&saved), output.join("Olympus-Briar-2.schem"));
        assert!(!outside.exists());
    }
}
