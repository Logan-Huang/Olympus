use crate::{Result, files};
use serde::{Deserialize, Serialize};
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
    profile: String,
    performance: String,
}

#[derive(Clone, Copy, Default, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Maintenance {
    pub backup_on_stop: bool,
    pub background: bool,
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
    fn valid(&self) -> bool {
        self.model.as_deref().is_none_or(model_name)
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
            Self {
                model: std::env::var("OLYMPUS_MODEL")
                    .ok()
                    .filter(|s| model_name(s)),
                profile: std::env::var("OLYMPUS_PROFILE")
                    .ok()
                    .filter(|s| matches!(s.as_str(), "eco" | "balanced" | "maximum"))
                    .unwrap_or_else(|| "balanced".into()),
                performance: std::env::var("OLYMPUS_PERFORMANCE")
                    .ok()
                    .filter(|s| matches!(s.as_str(), "eco" | "balanced" | "maximum" | "auto"))
                    .unwrap_or_else(|| "auto".into()),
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

    pub fn apply(self, cmd: &mut Command) {
        cmd.env_remove("OLYMPUS_MODEL");
        if let Some(model) = self.model {
            cmd.env("OLYMPUS_MODEL", model);
        }
        cmd.env("OLYMPUS_PROFILE", self.profile)
            .env("OLYMPUS_PERFORMANCE", self.performance);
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

fn parse_tags(bytes: &[u8]) -> Result<Vec<String>> {
    let header = bytes
        .windows(4)
        .position(|chunk| chunk == b"\r\n\r\n")
        .ok_or(API)?;
    let head = std::str::from_utf8(&bytes[..header]).map_err(|_| API)?;
    if !head.starts_with("HTTP/1.1 200 ") && !head.starts_with("HTTP/1.0 200 ") {
        return Err(API);
    }
    let data: Tags = serde_json::from_slice(&bytes[header + 4..]).map_err(|_| API)?;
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

/// One read-only HTTP/1.0 query to the literal loopback address, with no redirects or proxy.
pub fn list_models() -> Result<Vec<String>> {
    let address = SocketAddr::from(([127, 0, 0, 1], 11434));
    let limit = Duration::from_secs(3);
    let started = Instant::now();
    let mut socket = TcpStream::connect_timeout(&address, limit).map_err(|_| API)?;
    socket.set_write_timeout(Some(limit)).map_err(|_| API)?;
    socket
        .write_all(b"GET /api/tags HTTP/1.0\r\nHost: 127.0.0.1:11434\r\nConnection: close\r\n\r\n")
        .map_err(|_| API)?;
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
        if bytes.len() + n > 2_000_000 {
            return Err(API);
        }
        bytes.extend_from_slice(&buffer[..n]);
    }
    parse_tags(&bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn local_launch_and_tags_exclude_remote_routes() {
        let tmp = tempfile::TempDir::new().unwrap();
        let mut settings = Launch {
            model: Some("localname/model:4b".into()),
            profile: "eco".into(),
            performance: "auto".into(),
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
}
