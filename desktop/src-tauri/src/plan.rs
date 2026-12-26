use crate::{Result, actions::SLOTS};
use serde::{Deserialize, Serialize};
use std::io::Read;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

const SCRIPT: &str = "controller/build/src/desktop-cli.js";

#[derive(Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "lowercase", deny_unknown_fields)]
pub enum Action {
    Accounts,
    Login {
        #[serde(skip_serializing_if = "Option::is_none")]
        id: Option<String>,
    },
    Models {
        id: String,
    },
    Logout {
        id: String,
    },
    Welcome,
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Draft {
    id: String,
    consent: bool,
    instruction: String,
    /// One drawing and at most two repairs of it.
    #[serde(default = "single")]
    requests: u8,
}

fn single() -> u8 {
    1
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Launch {
    id: String,
    model: String,
    cap: u8,
    slots: Vec<String>,
    consent: bool,
    #[serde(default, rename = "designOnly")]
    design_only: bool,
}

#[derive(Clone, Serialize)]
pub struct Active {
    #[serde(rename = "designOnly")]
    pub design_only: bool,
    model: String,
    cap: u8,
    slots: Vec<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Label {
    id: String,
    email: String,
    connected: bool,
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Summary {
    accounts: Vec<Label>,
    selected: Option<String>,
    welcome: bool,
    models: Vec<String>,
    revoked: Option<bool>,
}

fn configure(cmd: &mut Command, op: &str, options: &impl Serialize) -> Result<()> {
    let json = serde_json::to_string(options).map_err(|_| "Invalid plan options")?;
    if json.len() > 24_576 {
        return Err("Plan options are too long");
    }
    cmd.args([SCRIPT, op]).env("OLYMPUS_DESKTOP_PLAN", json);
    Ok(())
}

impl Launch {
    pub fn apply(self, cmd: &mut Command) -> Result<Active> {
        if !self.consent
            || self.cap > 100
            || (!self.design_only && self.cap == 0)
            || !(1..=SLOTS.len()).contains(&self.slots.len())
            || self
                .slots
                .iter()
                .enumerate()
                .any(|(i, slot)| !SLOTS.contains(&slot.as_str()) || self.slots[..i].contains(slot))
            || (self.design_only
                && (self.model != "gpt-6.3-astra" || self.slots.len() != SLOTS.len()))
        {
            return Err("Choose agents and authorize a request cap");
        }
        configure(cmd, "start", &self)?;
        Ok(Active {
            model: self.model,
            slots: self.slots,
            cap: self.cap,
            design_only: self.design_only,
        })
    }
}

pub fn account(mut cmd: Command, action: Action, closing: impl Fn() -> bool) -> Result<Summary> {
    configure(&mut cmd, "account", &action)?;
    request(cmd, closing, 220)
}

pub fn draft(mut cmd: Command, input: Draft, closing: impl Fn() -> bool) -> Result<String> {
    if !input.consent
        || !(1..=3).contains(&input.requests)
        || !["Studio draft ", "Studio master plan "]
            .iter()
            .any(|start| input.instruction.starts_with(start))
        || input.instruction.encode_utf16().count() > 8000
        || input.instruction.chars().any(char::is_control)
    {
        return Err("Invalid Studio draft");
    }
    configure(&mut cmd, "draft", &input)?;
    // Allow the controller its full design budget and time to start and exit.
    request(cmd, closing, 15 * 60 + 20)
}

fn request<T: serde::de::DeserializeOwned>(
    mut cmd: Command,
    closing: impl Fn() -> bool,
    timeout: u64,
) -> Result<T> {
    let mut child = cmd
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .map_err(|_| "Cannot start the account helper")?;
    let mut pipe = child.stdout.take().expect("piped output").take(65537);
    let read = std::thread::spawn(move || {
        let mut bytes = Vec::new();
        pipe.read_to_end(&mut bytes).map(|_| bytes)
    });
    let started = Instant::now();
    loop {
        match child.try_wait() {
            Ok(Some(status)) if status.success() => break,
            Ok(Some(_)) => {
                return Err(
                    "ChatGPT request failed. Check browser approval, account access and the OS vault. Close any other plan session.",
                );
            }
            Ok(None) if !closing() && started.elapsed() < Duration::from_secs(timeout) => {
                std::thread::sleep(Duration::from_millis(120))
            }
            _ => {
                let _ = child.kill();
                let _ = child.wait();
                return Err("Account request cancelled or timed out");
            }
        }
    }
    let bytes = read
        .join()
        .ok()
        .and_then(|r| r.ok())
        .filter(|b| b.len() <= 65536)
        .ok_or("Cannot read account status")?;
    serde_json::from_slice(&bytes).map_err(|_| "Invalid account status")
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn all_designers_must_be_distinct_known_slots() {
        let grant = |slots| Launch {
            id: "a".repeat(64),
            model: "gpt-6.3-astra".into(),
            slots,
            cap: 20,
            consent: true,
            design_only: true,
        };
        let slots = SLOTS.map(String::from).to_vec();
        let mut cmd = Command::new("node");
        let mut unlimited = grant(slots.clone());
        unlimited.cap = 0;
        assert!(unlimited.apply(&mut cmd).is_ok());
        let mut chat = grant(slots.clone());
        chat.design_only = false;
        chat.cap = 0;
        assert!(chat.apply(&mut cmd).is_err());
        assert!(grant(slots.clone()).apply(&mut cmd).is_ok());
        assert!(grant(slots[..10].to_vec()).apply(&mut cmd).is_err());
        let mut invalid = slots;
        invalid[0] = invalid[1].clone();
        assert!(grant(invalid.clone()).apply(&mut cmd).is_err());
        invalid[0] = "Unknown".into();
        assert!(grant(invalid).apply(&mut cmd).is_err());
    }

    #[test]
    fn drafts_are_one_bounded_line_for_a_design_or_a_master_plan() {
        let draft = |instruction: String, requests| Draft {
            id: "a".repeat(64),
            consent: true,
            instruction,
            requests,
        };
        for input in [
            draft("Build a house".into(), 1),
            draft("Studio draft Custom 48x40 · Hall\nstop".into(), 1),
            draft(format!("Studio draft {}", "x".repeat(8000)), 1),
            draft("Studio draft Custom 48x40 · Hall · Drawing".into(), 0),
            draft("Studio master plan 128x128 · Castle · Plan".into(), 4),
        ] {
            assert_eq!(
                super::draft(Command::new("node"), input, || true).err(),
                Some("Invalid Studio draft")
            );
        }
        let old: Draft = serde_json::from_str(
            r#"{"id":"a","consent":true,"instruction":"Studio draft Custom 9x9 · Hut · Drawing"}"#,
        )
        .unwrap();
        assert_eq!(old.requests, 1);
        let mut cmd = Command::new("node");
        let long = draft(format!("Studio master plan {}", "x".repeat(7900)), 3);
        assert!(configure(&mut cmd, "draft", &long).is_ok());
    }

    #[test]
    fn reject_secrets_and_implicit_consent() {
        assert!(serde_json::from_str::<Action>(r#"{"type":"login","password":"bad"}"#).is_err());
        assert!(
            serde_json::from_str::<Summary>(
                r#"{"accounts":[],"models":[],"welcome":false,"token":"bad"}"#
            )
            .is_err()
        );
        let launch = Launch {
            id: "a".repeat(64),
            model: "x".into(),
            slots: vec!["Atlas".into()],
            cap: 1,
            consent: false,
            design_only: false,
        };
        assert!(launch.apply(&mut Command::new("node")).is_err());
        assert_eq!(
            serde_json::to_string(&Action::Login { id: None }).unwrap(),
            r#"{"type":"login"}"#
        );
    }
}
