//! Read selected block and item pixels from the locally installed client. Nothing is unpacked or written.
use crate::files;
use base64::{Engine, engine::general_purpose::STANDARD};
use std::collections::BTreeMap;
use std::io::{BufReader, Cursor, Read};
use std::path::{Path, PathBuf};
use tauri::Manager;

const CLIENT: &str = "26.4";
const PREFIX: &str = "assets/minecraft/textures/block/";
const ITEM_PREFIX: &str = "assets/minecraft/textures/item/";
const PIXELS: usize = 16 * 16 * 4;

fn client(root: &Path) -> PathBuf {
    root.join("versions")
        .join(CLIENT)
        .join(format!("{CLIENT}.jar"))
}

fn tile_name(path: &str) -> Option<(&str, &str)> {
    let prefix = if path.starts_with(ITEM_PREFIX) {
        ITEM_PREFIX
    } else {
        PREFIX
    };
    let id = path.strip_prefix(prefix)?.strip_suffix(".png")?;
    (id.len() <= 64
        && !id.is_empty()
        && id
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'_'))
    .then_some((prefix, id))
}

fn pixels(bytes: &[u8]) -> Option<[u8; PIXELS]> {
    // Decode only a single vanilla 16x16 tile. Animated strips use the renderer's fallback.
    if bytes.get(16..24)? != [0, 0, 0, 16, 0, 0, 0, 16] {
        return None;
    }
    let mut decoder = png::Decoder::new(Cursor::new(bytes));
    decoder.set_limits(png::Limits { bytes: 256 * 1024 });
    decoder.set_transformations(png::Transformations::normalize_to_color8());
    let mut reader = decoder.read_info().ok()?;
    if reader.info().animation_control.is_some() {
        return None;
    }
    let mut src = [0; PIXELS];
    let frame = reader.next_frame(&mut src).ok()?;
    if (frame.width, frame.height, frame.bit_depth) != (16, 16, png::BitDepth::Eight) {
        return None;
    }
    let mut result = [0; PIXELS];
    let channels = frame.color_type.samples();
    for (i, p) in src[..frame.buffer_size()]
        .chunks_exact(channels)
        .enumerate()
    {
        let offset = ((15 - i / 16) * 16 + i % 16) * 4;
        let rgba = match p {
            [g] => [*g, *g, *g, 255],
            [g, a] => [*g, *g, *g, *a],
            [r, g, b] => [*r, *g, *b, 255],
            [r, g, b, a] => [*r, *g, *b, *a],
            _ => return None,
        };
        result[offset..offset + 4].copy_from_slice(&rgba);
    }
    Some(result)
}

fn read_client(path: &Path) -> Option<BTreeMap<String, String>> {
    if !files::regular(path) {
        return None;
    }
    let file = std::fs::File::open(path).ok()?;
    if file.metadata().ok()?.len() > 128 * 1024 * 1024 {
        return None;
    }
    let mut zip = zip::ZipArchive::new(BufReader::new(file)).ok()?;
    if zip.len() > 100_000 {
        return None;
    }
    let names: Vec<_> = zip
        .file_names()
        .filter_map(|path| {
            let path = path.ok()?;
            let (prefix, id) = tile_name(path.as_ref())?;
            Some((prefix == ITEM_PREFIX, id.to_owned()))
        })
        .take(3072)
        .collect();
    let mut tiles = BTreeMap::new();
    for (item, id) in names {
        let prefix = if item { ITEM_PREFIX } else { PREFIX };
        let Ok(file) = zip.by_name(&format!("{prefix}{id}.png")) else {
            continue;
        };
        if file.size() > 8192 || file.compressed_size() > 8192 {
            continue;
        }
        let mut bytes = Vec::new();
        if file.take(8193).read_to_end(&mut bytes).is_err() || bytes.len() > 8192 {
            continue;
        }
        if let Some(tile) = pixels(&bytes) {
            let key = if item { format!("item/{id}") } else { id };
            tiles.insert(key, STANDARD.encode(tile));
        }
    }
    Some(tiles)
}

#[tauri::command(async)]
pub fn installed_textures(app: tauri::AppHandle) -> BTreeMap<String, String> {
    #[cfg(target_os = "windows")]
    let root = app.path().data_dir().map(|p| p.join(".minecraft"));
    #[cfg(target_os = "macos")]
    let root = app.path().data_dir().map(|p| p.join("minecraft"));
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    let root = app.path().home_dir().map(|p| p.join(".minecraft"));
    root.ok()
        .and_then(|p| read_client(&client(&p)))
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn accepts_only_flat_block_and_item_entries() {
        assert_eq!(
            tile_name("assets/minecraft/textures/block/birch_log_top.png"),
            Some((PREFIX, "birch_log_top"))
        );
        for name in [
            "../a.png",
            "../block/oak.png",
            "a/b.png",
            "stone.png.mcmeta",
            "a.jpg",
            ".png",
        ] {
            assert!(tile_name(&format!("{PREFIX}{name}")).is_none());
            assert!(tile_name(&format!("{ITEM_PREFIX}{name}")).is_none());
        }
        assert_eq!(
            tile_name("assets/minecraft/textures/item/apple.png"),
            Some((ITEM_PREFIX, "apple"))
        );
        assert!(tile_name("assets/minecraft/textures/entity/apple.png").is_none());
        assert!(pixels(&[0; 48]).is_none());
    }
    #[test]
    fn verifies_a_synthetic_tile_and_row_direction() {
        let mut bytes = Vec::new();
        let mut enc = png::Encoder::new(&mut bytes, 16, 16);
        enc.set_color(png::ColorType::Rgb);
        let mut image = [0u8; 16 * 16 * 3];
        image[..3].copy_from_slice(&[45, 30, 255]);
        enc.write_header()
            .unwrap()
            .write_image_data(&image)
            .unwrap();
        let result = pixels(&bytes).unwrap();
        assert_eq!(&result[960..964], &[45, 30, 255, 255]);
        assert_eq!(&result[..4], &[0, 0, 0, 255]);
        assert!(pixels(&bytes[..28]).is_none());
    }
    #[test]
    #[ignore = "Requires a local Java Edition 26.4 installation"]
    fn local_client_pixels() {
        let path = std::env::var_os("OLYMPUS_CLIENT_TEST").unwrap();
        let data = read_client(&client(Path::new(&path))).unwrap();
        for key in [
            "item/iron_pickaxe",
            "item/diamond_boots",
            "stone_bricks",
            "birch_planks",
            "birch_log_top",
            "oak_log",
            "cobblestone",
        ] {
            assert_eq!(STANDARD.decode(&data[key]).unwrap().len(), PIXELS);
        }
        println!("{} installed local block and item tiles", data.len());
    }
}
