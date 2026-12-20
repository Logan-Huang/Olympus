use crate::{Result, actions::SLOTS, files};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpStream};
use std::path::Path;
use std::process::Command;
use std::time::{Duration, Instant};
use tempfile::NamedTempFile;

const FILE: &str = "olympus-desktop.json";
const MAINTENANCE: &str = "olympus-maintenance.json";
const INVALID: &str = "Invalid maintenance preferences. Check server/run/olympus-maintenance.json";
const SETTINGS: &str = "Invalid launch preferences. Check server/run/olympus-desktop.json";
const IO: &str = "Could not persist desktop preferences";
const API: &str = "No compatible local Ollama service found at 127.0.0.1:11434";

#[derive(Debug, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Launch {
    model: Option<String>,
    #[serde(default)]
    models: BTreeMap<String, Option<String>>,
    #[serde(default = "default_mspt", rename = "targetMspt")]
    target_mspt: u8,
    profile: String,
    performance: String,
    /// Local Ollama categories for other players' unanswered public chat. On by default. See ADR 0023.
    #[serde(default = "enabled", rename = "chatTriage")]
    chat_triage: bool,
    #[serde(default, rename = "triageModel", skip_serializing_if = "Option::is_none")]
    triage_model: Option<String>,
}

fn enabled() -> bool {
    true
}

#[derive(Clone, Copy, Default, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Maintenance {
    pub backup_on_stop: bool,
    pub background: bool,
    #[serde(default)]
    pub keep_automatic: u16,
}

fn default_mspt() -> u8 {
    38
}

fn persist(run: &Path, name: &str, settings: &impl Serialize) -> Result<()> {
    let file = run.join(name);
    if files::present(&file)? && !files::regular(&file) {
        return Err(IO);
    }
    let mut tmp = NamedTempFile::new_in(run).map_err(|_| IO)?;
    serde_json::to_writer(&mut tmp, settings).map_err(|_| IO)?;
    tmp.as_file().sync_all().map_err(|_| IO)?;
    tmp.persist(file).map_err(|_| IO)?;
    Ok(())
}

impl Maintenance {
    pub fn load(run: &Path) -> Result<Self> {
        let path = run.join(MAINTENANCE);
        if !files::present(&path)? {
            return Ok(Self::default());
        }
        serde_json::from_str(&files::read(&path, 4096).ok_or(INVALID)?).map_err(|_| INVALID)
    }

    pub fn save(self, run: &Path) -> Result<()> {
        if self.keep_automatic != 0 && !(3..=100).contains(&self.keep_automatic) {
            return Err(INVALID);
        }
        persist(run, MAINTENANCE, &self)
    }
}

fn model_name(name: &str) -> bool {
    let normalized = name.to_ascii_lowercase();
    if name.is_empty()
        || name.len() > 128
        || matches!(
            normalized.rsplit(['-', ':']).next(),
            Some("cloud" | "local")
        )
    {
        return false;
    }
    let part = |s: &str, dots: bool| {
        !s.is_empty()
            && s.bytes()
                .all(|c| c.is_ascii_alphanumeric() || c == b'-' || c == b'_' || dots && c == b'.')
    };
    let model = if let Some((prefix, model)) = name.split_once('/') {
        if !part(prefix, false) {
            return false;
        }
        model
    } else {
        name
    };
    match model.split_once(':') {
        Some((model, tag)) => part(model, true) && part(tag, true),
        None => part(model, true),
    }
}

impl Launch {
    pub fn studio_model(&self, slot: &str) -> Result<String> {
        if !SLOTS.contains(&slot) {
            return Err("Unknown architect");
        }
        self.models
            .get(slot)
            .unwrap_or(&self.model)
            .clone()
            .ok_or("No local model is assigned to this player")
    }

    fn valid(&self) -> bool {
        self.model.as_deref().is_none_or(model_name)
            && self.triage_model.as_deref().is_none_or(model_name)
            && (10..=50).contains(&self.target_mspt)
            && self.models.iter().all(|(slot, model)| {
                SLOTS.contains(&slot.as_str()) && model.as_deref().is_none_or(model_name)
            })
            && matches!(self.profile.as_str(), "eco" | "balanced" | "maximum")
            && matches!(
                self.performance.as_str(),
                "eco" | "balanced" | "maximum" | "auto"
            )
    }

    pub fn load(run: &Path) -> Result<Self> {
        let path = run.join(FILE);
        let settings = if files::present(&path)? {
            serde_json::from_str(&files::read(&path, 4096).ok_or(SETTINGS)?)
                .map_err(|_| SETTINGS)?
        } else {
            let models = match std::env::var("OLYMPUS_MODELS") {
                Ok(raw) if raw.len() <= 4096 => serde_json::from_str(&raw).map_err(|_| SETTINGS)?,
                Err(std::env::VarError::NotPresent) => BTreeMap::new(),
                _ => return Err(SETTINGS),
            };
            Self {
                model: std::env::var("OLYMPUS_MODEL")
                    .ok()
                    .filter(|s| model_name(s)),
                models,
                target_mspt: std::env::var("OLYMPUS_TARGET_MSPT")
                    .ok()
                    .and_then(|v| v.parse().ok())
                    .filter(|v| (10..=50).contains(v))
                    .unwrap_or(default_mspt()),
                profile: std::env::var("OLYMPUS_PROFILE")
                    .ok()
                    .filter(|s| matches!(s.as_str(), "eco" | "balanced" | "maximum"))
                    .unwrap_or_else(|| "balanced".into()),
                performance: std::env::var("OLYMPUS_PERFORMANCE")
                    .ok()
                    .filter(|s| matches!(s.as_str(), "eco" | "balanced" | "maximum" | "auto"))
                    .unwrap_or_else(|| "auto".into()),
                chat_triage: std::env::var("OLYMPUS_CHAT_TRIAGE").as_deref() != Ok("0"),
                triage_model: std::env::var("OLYMPUS_TRIAGE_MODEL")
                    .ok()
                    .filter(|s| model_name(s)),
            }
        };
        if !settings.valid() {
            return Err(SETTINGS);
        }
        Ok(settings)
    }

    pub fn save(&self, run: &Path) -> Result<()> {
        if !self.valid() {
            return Err(SETTINGS);
        }
        persist(run, FILE, self)
    }

    pub fn apply(self, cmd: &mut Command) -> Result<()> {
        if !self.valid() {
            return Err(SETTINGS);
        }
        cmd.env_remove("OLYMPUS_MODEL")
            .env_remove("OLYMPUS_MODELS")
            .env_remove("OLYMPUS_TRIAGE_MODEL")
            .env("OLYMPUS_CHAT_TRIAGE", if self.chat_triage { "1" } else { "0" });
        if let Some(model) = self.triage_model {
            cmd.env("OLYMPUS_TRIAGE_MODEL", model);
        }
        if !self.models.is_empty() {
            cmd.env(
                "OLYMPUS_MODELS",
                serde_json::to_string(&self.models).map_err(|_| SETTINGS)?,
            );
        }
        if let Some(model) = self.model {
            cmd.env("OLYMPUS_MODEL", model);
        }
        cmd.env("OLYMPUS_PROFILE", self.profile)
            .env("OLYMPUS_TARGET_MSPT", self.target_mspt.to_string())
            .env("OLYMPUS_PERFORMANCE", self.performance);
        Ok(())
    }
}

#[derive(Deserialize)]
struct Tags {
    models: Vec<Tag>,
}

#[derive(Deserialize)]
struct Tag {
    name: String,
    size: u64,
    remote_host: Option<String>,
    remote_model: Option<String>,
}

pub fn local_body(bytes: &[u8]) -> Result<&[u8]> {
    let header = bytes
        .windows(4)
        .position(|chunk| chunk == b"\r\n\r\n")
        .ok_or(API)?;
    let head = std::str::from_utf8(&bytes[..header]).map_err(|_| API)?;
    if !head.starts_with("HTTP/1.1 200 ") && !head.starts_with("HTTP/1.0 200 ") {
        return Err(API);
    }
    Ok(&bytes[header + 4..])
}

fn parse_tags(bytes: &[u8]) -> Result<Vec<String>> {
    let data: Tags = serde_json::from_slice(local_body(bytes)?).map_err(|_| API)?;
    let mut names: Vec<String> = data
        .models
        .into_iter()
        .filter(|row| {
            row.size > 0
                && model_name(&row.name)
                && row.remote_host.as_deref().unwrap_or_default().is_empty()
                && row.remote_model.as_deref().unwrap_or_default().is_empty()
        })
        .map(|row| row.name)
        .take(256)
        .collect();
    names.sort_unstable();
    names.dedup();
    Ok(names)
}

pub fn list_models() -> Result<Vec<String>> {
    parse_tags(&local_request(None)?)
}

/// HTTP/1.0 with a fixed literal endpoint, no redirects, proxy, streaming or shell.
/// The only supported operations are model discovery and a bounded Studio chat.
pub fn local_request(chat: Option<&[u8]>) -> Result<Vec<u8>> {
    let address = SocketAddr::from(([127, 0, 0, 1], 11434));
    let (seconds, capacity) = if chat.is_some() {
        (12, 32768)
    } else {
        (3, 2_000_000)
    };
    let limit = Duration::from_secs(seconds);
    let started = Instant::now();
    let mut socket = TcpStream::connect_timeout(&address, limit).map_err(|_| API)?;
    socket.set_write_timeout(Some(limit)).map_err(|_| API)?;
    if let Some(body) = chat {
        write!(socket, "POST /api/chat HTTP/1.0\r\nHost: 127.0.0.1:11434\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\r\n", body.len()).map_err(|_| API)?;
        socket.write_all(body).map_err(|_| API)?;
    } else {
        socket
            .write_all(
                b"GET /api/tags HTTP/1.0\r\nHost: 127.0.0.1:11434\r\nConnection: close\r\n\r\n",
            )
            .map_err(|_| API)?;
    }
    let mut bytes = Vec::new();
    let mut buffer = [0u8; 8192];
    loop {
        socket
            .set_read_timeout(Some(limit.checked_sub(started.elapsed()).ok_or(API)?))
            .map_err(|_| API)?;
        let n = socket.read(&mut buffer).map_err(|_| API)?;
        if n == 0 {
            break;
        }
        if bytes.len() + n > capacity {
            return Err(API);
        }
        bytes.extend_from_slice(&buffer[..n]);
    }
    Ok(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn local_launch_and_tags_exclude_remote_routes() {
        let tmp = tempfile::TempDir::new().unwrap();
        let mut settings = Launch {
            model: Some("localname/model:4b".into()),
            models: BTreeMap::new(),
            target_mspt: 38,
            profile: "eco".into(),
            performance: "auto".into(),
            chat_triage: true,
            triage_model: None,
        };
        settings.save(tmp.path()).unwrap();
        assert_eq!(Launch::load(tmp.path()).unwrap(), settings);
        for bad in [
            "foo:cloud",
            "foo-CLOUD",
            "bar:local",
            "host/x/y",
            "https://example",
            "x\nstop",
        ] {
            settings.model = Some(bad.into());
            assert!(settings.save(tmp.path()).is_err());
        }
        let sample=b"HTTP/1.0 200 OK\r\n\r\n{\"models\":[{\"name\":\"real:8b\",\"size\":42},{\"name\":\"alias\",\"size\":12,\"remote_host\":\"remote\"},{\"name\":\"tiny-cloud\",\"size\":1}]}";
        assert_eq!(parse_tags(sample).unwrap(), vec!["real:8b"]);
        assert!(parse_tags(b"HTTP/1.1 301 Moved\r\n\r\n{}").is_err());
    }

    #[test]
    fn slot_routes_survive_relaunch_without_using_aliases_or_paid_routes() {
        let tmp = tempfile::TempDir::new().unwrap();
        let legacy = r#"{"model":"local:4b","profile":"balanced","performance":"auto"}"#;
        std::fs::write(tmp.path().join(FILE), legacy).unwrap();
        let mut settings = Launch::load(tmp.path()).unwrap();
        assert!(settings.models.is_empty());
        settings
            .models
            .insert("Atlas".into(), Some("other:1b".into()));
        settings.models.insert("Athena".into(), None);
        settings.save(tmp.path()).unwrap();
        let mut child = Command::new("node");
        Launch::load(tmp.path()).unwrap().apply(&mut child).unwrap();
        let env = child
            .get_envs()
            .filter_map(|(k, v)| Some((k.to_str()?, v?.to_str()?)))
            .collect::<BTreeMap<_, _>>();
        assert_eq!(env["OLYMPUS_MODEL"], "local:4b");
        assert_eq!(
            env["OLYMPUS_MODELS"],
            r#"{"Athena":null,"Atlas":"other:1b"}"#
        );
        for (slot, model) in [
            ("atlas", "small"),
            ("Zeus", "small"),
            ("Hermes", "bad:cloud"),
            ("Atlas", "bad\nstop"),
            ("Apollo", "https://example"),
        ] {
            settings.models = BTreeMap::from([(slot.into(), Some(model.into()))]);
            assert!(settings.save(tmp.path()).is_err());
        }
    }

    #[test]
    fn chat_categories_default_on_and_pass_only_a_local_model_to_the_controller() {
        let tmp = tempfile::TempDir::new().unwrap();
        let legacy = r#"{"model":"local:4b","profile":"balanced","performance":"auto"}"#;
        std::fs::write(tmp.path().join(FILE), legacy).unwrap();
        let mut settings = Launch::load(tmp.path()).unwrap();
        assert!(settings.chat_triage);
        assert_eq!(settings.triage_model, None);
        let env = |settings: Launch| {
            let mut child = Command::new("node");
            child.env("OLYMPUS_TRIAGE_MODEL", "ambient:1b");
            settings.apply(&mut child).unwrap();
            child
                .get_envs()
                .filter_map(|(k, v)| Some((k.to_str()?.to_owned(), v.map(|v| v.to_str().unwrap().to_owned()))))
                .collect::<BTreeMap<_, _>>()
        };
        let on = env(Launch::load(tmp.path()).unwrap());
        assert_eq!(on["OLYMPUS_CHAT_TRIAGE"].as_deref(), Some("1"));
        assert_eq!(on["OLYMPUS_TRIAGE_MODEL"], None);
        settings.chat_triage = false;
        settings.triage_model = Some("tiny:1b".into());
        settings.save(tmp.path()).unwrap();
        let saved = std::fs::read_to_string(tmp.path().join(FILE)).unwrap();
        assert!(saved.contains(r#""chatTriage":false"#) && saved.contains(r#""triageModel":"tiny:1b""#));
        let off = env(Launch::load(tmp.path()).unwrap());
        assert_eq!(off["OLYMPUS_CHAT_TRIAGE"].as_deref(), Some("0"));
        assert_eq!(off["OLYMPUS_TRIAGE_MODEL"].as_deref(), Some("tiny:1b"));
        for bad in ["x:cloud", "bad\nstop", "https://example", ""] {
            settings.triage_model = Some(bad.into());
            assert!(settings.save(tmp.path()).is_err());
        }
        let unknown = r#"{"model":null,"profile":"eco","performance":"auto","chatTriage":true,"triage":"x"}"#;
        std::fs::write(tmp.path().join(FILE), unknown).unwrap();
        assert!(Launch::load(tmp.path()).is_err());
    }
}
