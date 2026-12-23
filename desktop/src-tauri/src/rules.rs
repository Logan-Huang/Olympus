// Stopped-server controls for the small, safe subset of server.properties.
// Preserve every unrelated line and reject ambiguous Java property syntax.
use crate::{Result, files};
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{collections::HashMap, io::Write, path::Path};
use tempfile::NamedTempFile;

const INVALID: &str = "Check distance, player limit and the initial seed before saving";
const CHANGED: &str = "Server settings changed or cannot be edited safely. Refresh and review them";
const WRITE: &str = "Cannot save server.properties. Check permissions and disk space";
const DEFAULTS: &str = "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=true\ngamemode=survival\nenable-rcon=false\nenable-query=false\nmanagement-server-enabled=false\nlevel-name=world\nmotd=Olympus\npause-when-empty-seconds=-1\n";

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Rules {
    pub revision: String,
    pub view_distance: u8,
    pub simulation_distance: u8,
    pub max_players: u16,
    pub seed: Option<String>,
}

fn source(run: &Path) -> Result<String> {
    let path = run.join("server.properties");
    if files::present(&path)? {
        files::read(&path, 128 * 1024).ok_or(CHANGED)
    } else {
        Ok(DEFAULTS.into())
    }
}

fn parse(data: &str, fresh: bool) -> Option<Rules> {
    let mut fields = HashMap::new();
    for line in data.lines().map(str::trim_start) {
        if line.is_empty() || line.starts_with(['#', '!']) {
            continue;
        }
        let (name, value) = line.split_once('=')?;
        if name.is_empty()
            || !name
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.'))
            || value.ends_with('\\')
            || fields.insert(name, value).is_some()
        {
            return None;
        }
    }
    let prop = |name, fallback| fields.get(name).copied().unwrap_or(fallback);
    let seed = prop("level-seed", "");
    if fresh && !seed.is_empty() && seed.parse::<i64>().is_err() {
        return None;
    }
    Some(Rules {
        revision: URL_SAFE_NO_PAD.encode(Sha256::digest(data.as_bytes())),
        view_distance: prop("view-distance", "10").parse().ok()?,
        simulation_distance: prop("simulation-distance", "5").parse().ok()?,
        max_players: prop("max-players", "30").parse().ok()?,
        seed: fresh.then(|| seed.to_owned()),
    })
}

pub fn load(run: &Path) -> Option<Rules> {
    parse(
        &source(run).ok()?,
        !files::present(&run.join("world")).ok()?,
    )
}

impl Rules {
    pub fn save(&self, run: &Path) -> Result<()> {
        let prior = source(run)?;
        let fresh = !files::present(&run.join("world"))?;
        let current = parse(&prior, fresh).ok_or(CHANGED)?;
        if self.revision != current.revision || self.seed.is_some() != fresh {
            return Err(CHANGED);
        }
        if !(2..=32).contains(&self.view_distance)
            || !(2..=32).contains(&self.simulation_distance)
            || !(1..=100).contains(&self.max_players)
        {
            return Err(INVALID);
        }
        let mut values = vec![
            ("view-distance", self.view_distance.to_string()),
            ("simulation-distance", self.simulation_distance.to_string()),
            ("max-players", self.max_players.to_string()),
        ];
        if let Some(seed) = &self.seed {
            if !seed.is_empty() && (seed.len() > 20 || seed.parse::<i64>().is_err()) {
                return Err(INVALID);
            }
            values.push(("level-seed", seed.clone()));
        }
        let mut output = String::new();
        for line in prior.split_inclusive('\n') {
            if let Some((name, _)) = line.trim_start().split_once('=')
                && values.iter().any(|(key, _)| *key == name)
            {
                continue;
            }
            output.push_str(line);
        }
        if !output.ends_with('\n') {
            output.push('\n');
        }
        for (name, value) in values {
            output.push_str(&format!("{name}={value}\n"));
        }
        let mut tmp = NamedTempFile::new_in(run).map_err(|_| WRITE)?;
        tmp.write_all(output.as_bytes()).map_err(|_| WRITE)?;
        tmp.as_file().sync_all().map_err(|_| WRITE)?;
        if source(run)? != prior || files::present(&run.join("world"))? == fresh {
            return Err(CHANGED);
        }
        tmp.persist(run.join("server.properties"))
            .map_err(|_| WRITE)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    #[test]
    fn fresh_seed_locks_after_world_creation_and_security_settings_are_preserved() {
        let dir = tempfile::TempDir::new().unwrap();
        let run = dir.path();
        let path = run.join("server.properties");
        let mut rules = load(run).unwrap();
        assert_eq!(rules.view_distance, 10);
        rules.seed = Some("1\nserver-ip=0.0.0.0".into());
        assert_eq!(rules.save(run), Err(INVALID));
        assert!(!path.exists());
        rules.seed = Some("-123".into());
        rules.save(run).unwrap();
        let content = fs::read_to_string(&path).unwrap();
        assert!(content.starts_with(DEFAULTS) && content.contains("level-seed=-123\n"));
        assert_eq!(rules.save(run), Err(CHANGED));
        fs::create_dir(run.join("world")).unwrap();
        let mut next = load(run).unwrap();
        assert!(next.seed.is_none());
        next.seed = Some("11".into());
        assert_eq!(next.save(run), Err(CHANGED));
        next.seed = None;
        next.view_distance = 9;
        next.save(run).unwrap();
        assert_eq!(load(run).unwrap().view_distance, 9);
        let final_data = fs::read_to_string(path).unwrap();
        assert!(final_data.starts_with(DEFAULTS) && final_data.contains("level-seed=-123\n"));
    }

    #[test]
    fn ambiguous_properties_are_read_only() {
        for data in [
            "view-distance:8",
            "view-distance=4\nview-distance=7",
            "x=value\\\nname=bad",
            "max-players=none",
        ] {
            assert!(parse(data, true).is_none());
        }
    }
}
