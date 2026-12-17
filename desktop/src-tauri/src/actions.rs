use crate::{Result, files};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::path::Path;

const WOODS: [&str; 13] = [
    "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak",
    "poplar", "crimson", "warped", "bamboo",
];

fn blueprint(name: &str) -> bool {
    let Some((stem, extension)) = name.split_once('.') else {
        return false;
    };
    if !matches!(extension, "json" | "nbt" | "schem" | "litematic")
        || stem.len() > 48
        || !stem
            .as_bytes()
            .first()
            .is_some_and(u8::is_ascii_alphanumeric)
        || !stem
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, b'_' | b'-'))
    {
        return false;
    }
    let stem = stem.to_ascii_lowercase();
    !matches!(stem.as_str(), "con" | "prn" | "aux" | "nul")
        && !(stem.len() == 4
            && stem.as_bytes()[3].is_ascii_digit()
            && (stem.starts_with("com") || stem.starts_with("lpt")))
}

/// Display bounded names only. Java opens the chosen file and validates the actual data.
pub fn blueprints(run: &Path) -> Vec<String> {
    let config = run.join("config");
    let directory = config.join("olympus-blueprints");
    if !files::directory(&config) || !files::directory(&directory) {
        return vec![];
    }
    let Ok(entries) = std::fs::read_dir(directory) else {
        return vec![];
    };
    let mut names = entries
        .take(512)
        .flatten()
        .filter_map(|entry| {
            let name = entry.file_name().into_string().ok()?;
            (blueprint(&name) && files::regular(&entry.path())).then_some(name)
        })
        .collect::<Vec<_>>();
    names.sort_unstable();
    names.truncate(128);
    names
}

fn team(leader: &str, left: &str, right: &str) -> Result<String> {
    if leader.eq_ignore_ascii_case(left)
        || leader.eq_ignore_ascii_case(right)
        || left.eq_ignore_ascii_case(right)
    {
        return Err("Three distinct agents required");
    }
    Ok(format!(
        "{} {} {}",
        alias(leader)?,
        alias(left)?,
        alias(right)?
    ))
}

const SLOTS: [&str; 10] = [
    "Atlas",
    "Athena",
    "Apollo",
    "Hephaestus",
    "Hades",
    "Demeter",
    "Artemis",
    "Ares",
    "Hermes",
    "Poseidon",
];

#[derive(Serialize, Debug)]
pub struct Member {
    pub slot: &'static str,
    pub alias: String,
}

fn word(value: &str, max: usize) -> bool {
    !value.is_empty()
        && value.len() <= max
        && value
            .bytes()
            .all(|ch| ch.is_ascii_alphanumeric() || ch == b'_')
}

fn alias(value: &str) -> Result<&str> {
    if word(value, 13) {
        Ok(value)
    } else {
        Err("Invalid player alias")
    }
}

/// Read only the simple slot=alias form. Leave escaped or ambiguous Java properties to the server.
pub fn roster(data: &str) -> Result<Vec<Member>> {
    let mut names = SLOTS;
    for line in data.lines() {
        let line = line.trim_start();
        if line.is_empty() || line.starts_with(['#', '!']) {
            continue;
        }
        let (slot, value) = line
            .split_once(['=', ':'])
            .ok_or("Unsupported roster syntax")?;
        let index = SLOTS
            .iter()
            .position(|name| *name == slot.trim_end())
            .ok_or("Unknown roster slot")?;
        names[index] = alias(value.trim_start())?;
    }
    let mut seen = HashSet::new();
    SLOTS
        .into_iter()
        .zip(names)
        .map(|(slot, name)| {
            if !seen.insert(name.to_ascii_lowercase()) {
                return Err("Duplicate alias");
            }
            Ok(Member {
                slot,
                alias: name.to_string(),
            })
        })
        .collect()
}

#[derive(Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Mode {
    Manual,
    Assisted,
    Autonomous,
    Civilization,
}

#[derive(Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Priority {
    Balanced,
    Wood,
    Stone,
    Tools,
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", deny_unknown_fields)]
pub enum Action {
    Spawn {
        agent: String,
    },
    Remove {
        agent: String,
    },
    Inspect {
        agent: String,
    },
    Stop {
        agent: String,
    },
    Profile {
        profile: String,
    },
    ResumeAgent {
        agent: String,
    },
    SetHome {
        agent: String,
    },
    Home {
        agent: String,
    },
    Mode {
        agent: String,
        mode: Mode,
    },
    Priority {
        agent: String,
        priority: Priority,
    },
    Follow {
        agent: String,
        player: String,
    },
    Combat {
        agent: String,
        allowed: bool,
    },
    Gather {
        agent: String,
        count: u8,
    },
    Craft {
        agent: String,
        recipe: String,
        times: u8,
    },
    Base {
        leader: String,
        left: String,
        right: String,
    },
    Build {
        leader: String,
        left: String,
        right: String,
    },
    Design {
        width: u8,
        depth: u8,
        wood: String,
        turns: u8,
    },
    Preview {
        file: String,
    },
    StopAll {},
    Resume {},
    List {},
    Status {},
}

impl Action {
    pub fn line(self) -> Result<String> {
        let command = match self {
            Self::Spawn { agent } => format!("spawn {}", alias(&agent)?),
            Self::Remove { agent } => format!("remove {}", alias(&agent)?),
            Self::Inspect { agent } => format!("inspect {}", alias(&agent)?),
            Self::Stop { agent } => format!("stop {}", alias(&agent)?),
            Self::Profile { profile }
                if matches!(profile.as_str(), "eco" | "balanced" | "maximum" | "auto") =>
            {
                format!("profile {profile}")
            }
            Self::ResumeAgent { agent } => format!("resume {}", alias(&agent)?),
            Self::SetHome { agent } => format!("sethome {}", alias(&agent)?),
            Self::Home { agent } => format!("home {}", alias(&agent)?),
            Self::Mode { agent, mode } => {
                let value = match mode {
                    Mode::Manual => "manual",
                    Mode::Assisted => "assisted",
                    Mode::Autonomous => "autonomous",
                    Mode::Civilization => "civilization",
                };
                format!("mode {} {value}", alias(&agent)?)
            }
            Self::Priority { agent, priority } => {
                let value = match priority {
                    Priority::Balanced => "balanced",
                    Priority::Wood => "wood",
                    Priority::Stone => "stone",
                    Priority::Tools => "tools",
                };
                format!("priority {} {value}", alias(&agent)?)
            }
            Self::Follow { agent, player }
                if word(&player, 16)
                    || player
                        .strip_prefix("AI.")
                        .is_some_and(|value| word(value, 13)) =>
            {
                format!("follow {} {player}", alias(&agent)?)
            }
            Self::Combat { agent, allowed } => format!("combat {} {allowed}", alias(&agent)?),
            Self::Gather { agent, count } if (1..=64).contains(&count) => {
                format!("gather {} {count}", alias(&agent)?)
            }
            Self::Craft {
                agent,
                recipe,
                times,
            } if (1..=64).contains(&times)
                && word(&recipe, 64)
                && recipe.starts_with(|c: char| c.is_ascii_lowercase())
                && recipe.to_ascii_lowercase() == recipe =>
            {
                format!("craft {} {recipe} {times}", alias(&agent)?)
            }
            Self::Base {
                leader,
                left,
                right,
            } => format!("base {}", team(&leader, &left, &right)?),
            Self::Build {
                leader,
                left,
                right,
            } => format!("build {}", team(&leader, &left, &right)?),
            Self::Design {
                width,
                depth,
                wood,
                turns,
            } if (3..=16).contains(&width)
                && (3..=16).contains(&depth)
                && (width, depth) != (3, 3)
                && WOODS.contains(&wood.as_str())
                && turns <= 3 =>
            {
                format!("design {width} {depth} {wood} {turns}")
            }
            Self::Preview { file } if blueprint(&file) => format!("preview {file}"),
            Self::StopAll {} => "stop".into(),
            Self::Resume {} => "resume".into(),
            Self::List {} => "list".into(),
            Self::Status {} => "status".into(),
            _ => return Err("Invalid management arguments"),
        };
        Ok(format!("olympus {command}\n"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{from_value, json};

    #[test]
    fn preview_lists_only_safe_unlinked_names_and_validates_actions() {
        let tmp = tempfile::TempDir::new().unwrap();
        let dir = tmp.path().join("config/olympus-blueprints");
        std::fs::create_dir_all(&dir).unwrap();
        for file in [
            "starter.schem",
            "roof 2.json",
            "a.exe",
            "_hidden.nbt",
            "plan-2.litematic",
        ] {
            std::fs::write(dir.join(file), []).unwrap();
        }
        #[cfg(unix)]
        std::os::unix::fs::symlink(dir.join("starter.schem"), dir.join("link.nbt")).unwrap();
        assert_eq!(
            blueprints(tmp.path()),
            vec!["plan-2.litematic", "starter.schem"]
        );
        for file in [
            "NUL.json",
            "CoM8.nbt",
            "con.litematic",
            "../unsafe.json",
            "a.nbt\nstop",
            "a.txt.json",
        ] {
            assert!(Action::Preview { file: file.into() }.line().is_err());
        }
        let java = include_str!("../../../server/src/main/java/dev/olympus/server/CraftPlan.java");
        for name in WOODS {
            assert!(java.contains(&format!("\"{name}\"")));
        }
    }

    #[test]
    fn fixed_console_vocabulary_rejects_untrusted_input() {
        for invalid in [
            json!({"type":"stopAll","command":"op"}),
            json!({"type":"run","text":"help"}),
            json!({"type":"spawn","agent":"Atlas\nstop"}),
            json!({"type":"follow","agent":"Atlas","player":"@a"}),
            json!({"type":"craft","agent":"Atlas","recipe":"x y","times":1}),
            json!({"type":"base","leader":"Atlas","left":"atlas","right":"Ares"}),
            json!({"type":"gather","agent":"Ares","count":65}),
            json!({"type":"build","leader":"Atlas","left":"Ares","right":"aRES"}),
            json!({"type":"design","width":3,"depth":3,"wood":"oak","turns":0}),
            json!({"type":"design","width":5,"depth":5,"wood":"oak\\nstop","turns":1}),
            json!({"type":"design","width":5,"depth":17,"wood":"oak","turns":1}),
            json!({"type":"design","width":5,"depth":5,"wood":"oak","turns":4}),
        ] {
            assert!(
                from_value::<Action>(invalid)
                    .ok()
                    .and_then(|a| a.line().ok())
                    .is_none()
            );
        }
        assert_eq!(Action::StopAll {}.line().unwrap(), "olympus stop\n");
        let project: Action =
            from_value(json!({"type":"base","leader":"Atlas","left":"Apollo","right":"Athena"}))
                .unwrap();
        assert_eq!(
            project.line().unwrap(),
            "olympus base Atlas Apollo Athena\n"
        );
    }

    #[test]
    fn management_actions_have_finite_arguments() {
        for (input, expected) in [
            (
                json!({"type":"mode","agent":"Atlas","mode":"assisted"}),
                "mode Atlas assisted",
            ),
            (
                json!({"type":"priority","agent":"Atlas","priority":"stone"}),
                "priority Atlas stone",
            ),
            (
                json!({"type":"resumeAgent","agent":"Atlas"}),
                "resume Atlas",
            ),
            (json!({"type":"setHome","agent":"Atlas"}), "sethome Atlas"),
            (json!({"type":"home","agent":"Atlas"}), "home Atlas"),
            (
                json!({"type":"preview","file":"starter.schem"}),
                "preview starter.schem",
            ),
            (
                json!({"type":"build","leader":"Atlas","left":"Ares","right":"Hermes"}),
                "build Atlas Ares Hermes",
            ),
            (
                json!({"type":"design","width":3,"depth":16,"wood":"pale_oak","turns":3}),
                "design 3 16 pale_oak 3",
            ),
        ] {
            assert_eq!(
                from_value::<Action>(input).unwrap().line().unwrap(),
                format!("olympus {expected}\n")
            );
        }
        for input in [
            json!({"type":"mode","agent":"Atlas","mode":"manual\nstop"}),
            json!({"type":"priority","agent":"Atlas","priority":"diamonds"}),
            json!({"type":"setHome","agent":"Atlas","x":0}),
            json!({"type":"resume","agent":"Atlas"}),
        ] {
            assert!(from_value::<Action>(input).is_err());
        }
    }

    #[test]
    fn roster_tracks_java_slots_and_rejects_collisions() {
        let java = include_str!("../../../server/src/main/java/dev/olympus/server/Roster.java");
        let roster = roster(" # test\nAtlas = Pilot").unwrap();
        assert_eq!(roster.len(), 10);
        for member in &roster {
            assert!(java.contains(&format!("\"{}\"", member.slot)));
        }
        assert_eq!(roster[0].alias, "Pilot");
        assert!(super::roster("Atlas=apollo").is_err());
        assert!(super::roster("Atlas=bad\\u0010").is_err());
    }
}
