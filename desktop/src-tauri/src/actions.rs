use crate::{Result, files};
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::path::Path;

const WOODS: [&str; 13] = [
    "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak",
    "poplar", "crimson", "warped", "bamboo",
];

pub(crate) fn blueprint(name: &str) -> bool {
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

pub(crate) const LIBRARY_ENTRIES: usize = 512;
pub(crate) const LIBRARY_FILES: usize = 128;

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
        .take(LIBRARY_ENTRIES)
        .flatten()
        .filter_map(|entry| {
            let name = entry.file_name().into_string().ok()?;
            (blueprint(&name) && files::regular(&entry.path())).then_some(name)
        })
        .collect::<Vec<_>>();
    names.sort_unstable();
    names.truncate(LIBRARY_FILES);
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

pub const SLOTS: [&str; 25] = [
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
    "Iris",
    "Daedalus",
    "Persephone",
    "Orion",
    "Hestia",
    "bot16",
    "bot17",
    "bot18",
    "bot19",
    "bot20",
    "bot21",
    "bot22",
    "bot23",
    "bot24",
    "bot25",
];

fn canonical_uuid(value: &str) -> bool {
    value.len() == 36 && uuid::Uuid::parse_str(value).is_ok_and(|id| id.to_string() == value)
}

/// A design carries the measured site and a section of a master plan. Talk stays a short line.
fn body_limit(purpose: &str) -> usize {
    if purpose == "design" { 8000 } else { 512 }
}

/// Only fixed fields and an opaque URL-safe token cross the Minecraft console boundary.
fn message(agent: &str, nonce: &str, world: &str, purpose: &str, text: &str) -> Result<String> {
    if !canonical_uuid(nonce)
        || nonce.as_bytes()[14] != b'4'
        || !matches!(nonce.as_bytes()[19], b'8' | b'9' | b'a' | b'b')
        || !canonical_uuid(world)
        || !matches!(purpose, "talk" | "design")
        || text.trim().is_empty()
        || text.trim_start().starts_with(['/', '／'])
        || text.len() > 4 * body_limit(purpose)
        || text.encode_utf16().count() > body_limit(purpose)
        || text
            .chars()
            .any(|c| c.is_control() || matches!(c, '§' | '\u{2028}' | '\u{2029}'))
    {
        return Err("Expected a single line within the message limit for the current world");
    }
    let token = URL_SAFE_NO_PAD.encode(text.as_bytes());
    Ok(format!(
        "inbox {} {nonce} {world} {purpose} {token}",
        alias(agent)?
    ))
}

#[derive(Serialize, Debug)]
pub struct Member {
    pub slot: &'static str,
    pub alias: String,
}

/// A closed technical build code. Mirrors TechBuild.java: only canonical, in-range codes pass.
pub(crate) fn technical(code: &str) -> bool {
    fn number(text: &str, min: i64, max: i64) -> bool {
        text.parse::<i64>()
            .is_ok_and(|n| (min..=max).contains(&n) && n.to_string() == text)
    }
    let facing = |text: &str| matches!(text, "north" | "east" | "south" | "west");
    let parts: Vec<&str> = code.split('/').collect();
    code.len() <= 80
        && match parts.as_slice() {
            ["creeper_farm", arm, layers, drop, collect] => {
                number(arm, 3, 7) && number(layers, 1, 3) && number(drop, 23, 40) && facing(collect)
            }
            ["spawner_xp", mob, side, fall, at] => {
                matches!(*mob, "skeleton" | "zombie")
                    && facing(side)
                    && number(fall, 6, 11)
                    && (*at == "latest"
                        || matches!(at.split(',').collect::<Vec<_>>().as_slice(),
                            [x, y, z] if number(x, -29_999_984, 29_999_984)
                                && number(y, -64, 319)
                                && number(z, -29_999_984, 29_999_984)))
            }
            ["cane_farm", length, side] => number(length, 3, 7) && facing(side),
            ["cobble_generator", side] => facing(side),
            _ => false,
        }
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
    let mut names = [None; SLOTS.len()];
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
        names[index] = Some(alias(value.trim_start())?);
    }
    let mut seen = HashSet::new();
    SLOTS
        .into_iter()
        .enumerate()
        .map(|(i, slot)| {
            let alias = names[i]
                .map(str::to_owned)
                .unwrap_or_else(|| format!("bot{}", i + 1));
            if !seen.insert(alias.to_ascii_lowercase())
                || SLOTS.iter().enumerate().any(|(j, other)| {
                    i != j && names[j].is_none() && other.eq_ignore_ascii_case(&alias)
                })
            {
                return Err("Duplicate alias");
            }
            Ok(Member { slot, alias })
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

impl Mode {
    fn keyword(&self) -> &'static str {
        match self {
            Self::Manual => "manual",
            Self::Assisted => "assisted",
            Self::Autonomous => "autonomous",
            Self::Civilization => "civilization",
        }
    }
}

impl Priority {
    fn keyword(&self) -> &'static str {
        match self {
            Self::Balanced => "balanced",
            Self::Wood => "wood",
            Self::Stone => "stone",
            Self::Tools => "tools",
        }
    }
}

fn follow_target(name: &str) -> bool {
    word(name, 16)
        || name
            .strip_prefix("AI.")
            .is_some_and(|value| word(value, 13))
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", deny_unknown_fields)]
pub enum Group {
    Combat { allowed: bool },
    Home {},
    Resume {},
    Mode { mode: Mode },
    Priority { priority: Priority },
    Follow { player: String },
}

impl Group {
    fn command(self) -> Result<String> {
        Ok(match self {
            Self::Combat { allowed } => format!("combat {allowed}"),
            Self::Home {} => "home".into(),
            Self::Resume {} => "resume".into(),
            Self::Mode { mode } => format!("mode {}", mode.keyword()),
            Self::Priority { priority } => format!("priority {}", priority.keyword()),
            Self::Follow { player } if follow_target(&player) => format!("follow {player}"),
            Self::Follow { .. } => return Err("Choose a valid player to follow"),
        })
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ConstructionAction {
    Start,
    Stop,
    /// Moves one part of a large base to the front of its queue.
    First,
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", deny_unknown_fields)]
pub enum Action {
    Group {
        task: Group,
    },
    Spawn {
        agent: String,
    },
    Join {
        agents: Vec<String>,
    },
    FinishRoof {
        agent: String,
    },
    ContinueGallery {
        agent: String,
        count: u16,
    },
    Equip {
        agent: String,
    },
    Inbox {
        agent: String,
        nonce: String,
        world: String,
        purpose: String,
        text: String,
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
    Work {
        agent: String,
        job: String,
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
        near: Option<[i32; 3]>,
    },
    HallCrew {
        agents: Vec<String>,
        near: Option<[i32; 3]>,
    },
    Construction {
        action: ConstructionAction,
        x: i32,
        y: i32,
        z: i32,
        fingerprint: String,
        section: Option<u8>,
    },
    Design {
        width: u8,
        depth: u8,
        wood: String,
        turns: u8,
    },
    House {
        style: String,
        width: u8,
        depth: u8,
        wood: String,
        turns: i8,
        finish: Option<[u16; 2]>,
        decor: Option<u8>,
    },
    Preview {
        file: String,
    },
    Technical {
        code: String,
    },
    TechnicalApprove {},
    TechnicalClear {},
    /// Stop the active project for the owner's Studio design. Its receipts stay for "finish the house".
    ReplaceProject {},
    TechnicalKill {
        agent: String,
    },
    Expand {
        count: u8,
    },
    Works {
        agent: String,
        kind: String,
        x: i32,
        y: i32,
        z: i32,
        direction: String,
        length: u8,
    },
    StopAll {},
    Resume {},
    List {},
    Status {},
}

impl Action {
    pub fn urgent(&self) -> bool {
        matches!(
            self,
            Self::StopAll {}
                | Self::Stop { .. }
                | Self::Construction {
                    action: ConstructionAction::Stop,
                    ..
                }
        )
    }

    pub fn line(self) -> Result<String> {
        let command = match self {
            Self::Group { task } => format!("group {}", task.command()?),
            Self::Spawn { agent } => format!("spawn {}", alias(&agent)?),
            Self::Join { agents } if (1..=SLOTS.len()).contains(&agents.len()) => {
                let mut seen = HashSet::new();
                let mut commands = String::new();
                for agent in agents {
                    let name = alias(&agent)?;
                    if !seen.insert(name.to_ascii_lowercase()) {
                        return Err("Choose distinct agents");
                    }
                    commands.push_str(&format!("olympus spawn {name}\n"));
                }
                return Ok(commands);
            }
            Self::FinishRoof { agent } => format!("roof {}", alias(&agent)?),
            Self::ContinueGallery { agent, count } if count < 768 => {
                format!("gallery {} {count}", alias(&agent)?)
            }
            Self::Equip { agent } => format!("equip {}", alias(&agent)?),
            Self::Expand { count } if count <= 5 => format!("expand {count}"),
            Self::Works {
                agent,
                kind,
                x,
                y,
                z,
                direction,
                length,
            } if matches!(
                kind.as_str(),
                "road"
                    | "garden"
                    | "bench"
                    | "bridge"
                    | "wall"
                    | "lamps"
                    | "workshop"
                    | "porch"
                    | "balcony"
            ) && matches!(direction.as_str(), "north" | "east" | "south" | "west")
                && x.unsigned_abs() < 30_000_000
                && z.unsigned_abs() < 30_000_000
                && (-64..=319).contains(&y)
                && (1..=12).contains(&length)
                && (!matches!(kind.as_str(), "porch" | "balcony") || matches!(length, 5 | 7))
                && (kind != "workshop" || length == 3) =>
            {
                format!(
                    "works {} {kind} {x} {y} {z} {direction} {length}",
                    alias(&agent)?
                )
            }
            Self::Inbox {
                agent,
                nonce,
                world,
                purpose,
                text,
            } => message(&agent, &nonce, &world, &purpose, &text)?,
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
            Self::Mode { agent, mode } => format!("mode {} {}", alias(&agent)?, mode.keyword()),
            Self::Priority { agent, priority } => {
                format!("priority {} {}", alias(&agent)?, priority.keyword())
            }
            Self::Follow { agent, player } if follow_target(&player) => {
                format!("follow {} {player}", alias(&agent)?)
            }
            Self::Combat { agent, allowed } => format!("combat {} {allowed}", alias(&agent)?),
            Self::Work { agent, job }
                if matches!(
                    job.as_str(),
                    "water"
                        | "water_chest"
                        | "sort"
                        | "sort_chest"
                        | "fish"
                        | "tame"
                        | "tame_wolf"
                        | "tame_cat"
                        | "tame_parrot"
                        | "redstone"
                        | "mob_farm"
                        | "gold_farm"
                        | "nether"
                        | "overworld"
                        | "barter"
                        | "netherite"
                        | "mending"
                        | "trading_hall"
                        | "beacon"
                        | "nether_portal"
                        | "blaze_rods"
                        | "ender_pearls"
                        | "eyes_of_ender"
                        | "stronghold"
                        | "end_portal"
                        | "enter_end"
                        | "end_crystals"
                        | "enchanting_table"
                        | "enchant"
                        | "brew_fire_resistance"
                        | "brew_long_fire_resistance"
                        | "brew_healing"
                        | "brew_strong_healing"
                        | "brew_strength"
                        | "brew_long_strength"
                        | "brew_strong_strength"
                ) =>
            {
                format!("work {} {job}", alias(&agent)?)
            }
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
            Self::Construction {
                action,
                x,
                y,
                z,
                fingerprint,
                section,
            } if x.unsigned_abs() < 30_000_000
                && z.unsigned_abs() < 30_000_000
                && (-64..=319).contains(&y)
                && section.is_none_or(|index| index < 128)
                && (section.is_some() || !matches!(action, ConstructionAction::First))
                && fingerprint.len() == 16
                && fingerprint
                    .bytes()
                    .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) =>
            {
                let operation = match action {
                    ConstructionAction::Start => "start",
                    ConstructionAction::Stop => "stop",
                    ConstructionAction::First => "first",
                };
                let part = section.map_or_else(String::new, |index| format!(" {index}"));
                format!("construction {operation} {x} {y} {z} {fingerprint}{part}")
            }
            Self::HallCrew { agents, near } if (1..=SLOTS.len()).contains(&agents.len()) => {
                let mut seen = HashSet::new();
                for agent in &agents {
                    if !seen.insert(alias(agent)?.to_ascii_lowercase()) {
                        return Err("Choose distinct agents");
                    }
                }
                let crew = agents.join("+");
                match near {
                    Some(
                        [x @ -29_999_900..=29_999_900, y @ -63..=308, z @ -29_999_900..=29_999_900],
                    ) => format!("hallcrew {crew} near {x} {y} {z}"),
                    None => format!("hallcrew {crew}"),
                    _ => return Err("Invalid custom site"),
                }
            }
            Self::Build {
                leader,
                left,
                right,
                near,
            } => {
                let crew = team(&leader, &left, &right)?;
                match near {
                    Some(
                        [
                            x @ -29_999_900..=29_999_900,
                            y @ -63..=319,
                            z @ -29_999_900..=29_999_900,
                        ],
                    ) => {
                        format!("build {crew} near {x} {y} {z}")
                    }
                    None => format!("build {crew}"),
                    _ => return Err("Invalid meeting point"),
                }
            }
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
            Self::Technical { code } if technical(&code) => format!("technical preview {code}"),
            Self::TechnicalApprove {} => "technical approve".into(),
            Self::TechnicalClear {} => "technical clear".into(),
            Self::ReplaceProject {} => "project replace".into(),
            Self::TechnicalKill { agent } => format!("technical kill {}", alias(&agent)?),
            Self::House {
                style,
                width,
                depth,
                wood,
                turns,
                finish,
                decor,
            } if WOODS.contains(&wood.as_str())
                && (-1..=3).contains(&turns)
                && decor.is_none_or(|choice| choice < 27 && finish.is_some())
                && finish.is_none_or(|[p, t]| p <= 4096 && t <= 4096 &&
                    matches!(style.as_str(), "hearth" | "hearthwest" | "tide" | "tidewest" | "briar" | "briarwest"))
                && match style.as_str() {
                    "hearth" | "hearthwest" | "tide" | "tidewest" | "briar" | "briarwest" => {
                        matches!((width, depth), (7 | 11, 7) | (15, 9))
                            || turns == 0 && (7..=64).contains(&width) && (7..=64).contains(&depth)
                    }
                    "lodge" => (width, depth) == (15, 9),
                    "watchtower" => (width, depth) == (7, 7),
                    "medieval" | "nordic" | "rustic" | "japanese" | "modern" | "greek"
                    | "gothic" | "fantasy" => matches!((width, depth), (5 | 7, 5..=7) | (11, 7)),
                    _ => false,
                } =>
            {
                let choice = finish.map_or_else(String::new, |[p, t]| format!(" {p} {t}"));
                let details = decor.map_or_else(String::new, |c| format!(" {c}"));
                format!("house {style} {width} {depth} {wood} {turns}{choice}{details}")
            }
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
    fn construction_orders_target_an_exact_schematic_and_origin() {
        let mut input = json!({"type":"construction","action":"stop","x":-41,"y":96,"z":0,
                                "fingerprint":"0123456789abcdef"});
        for operation in ["stop", "start"] {
            input["action"] = json!(operation);
            let action = from_value::<Action>(input.clone()).unwrap();
            assert_eq!(action.urgent(), operation == "stop");
            assert_eq!(
                action.line().unwrap(),
                format!("olympus construction {operation} -41 96 0 0123456789abcdef\n")
            );
        }
        // One part of a large base, by its place in the file.
        for operation in ["stop", "start", "first"] {
            let mut part = input.clone();
            part["action"] = json!(operation);
            part["section"] = json!(7);
            assert_eq!(
                from_value::<Action>(part).unwrap().line().unwrap(),
                format!("olympus construction {operation} -41 96 0 0123456789abcdef 7\n")
            );
        }
        for (field, value) in [
            ("action", json!("resume")),
            ("x", json!(-30_000_000)),
            ("y", json!(320)),
            ("z", json!(30_000_000)),
            ("fingerprint", json!(null)),
            ("fingerprint", json!("0123456789abcde")),
            ("fingerprint", json!("0123456789abcdeF")),
            ("fingerprint", json!("0123456789a\nstop")),
            ("agents", json!(["Atlas"])),
            ("section", json!(128)),
            ("section", json!(-1)),
            ("section", json!("keep")),
            ("action", json!("first")),
        ] {
            let mut bad = input.clone();
            bad[field] = value;
            assert!(
                from_value::<Action>(bad)
                    .ok()
                    .and_then(|action| action.line().ok())
                    .is_none()
            );
        }
    }

    #[test]
    fn inbox_body_is_a_single_opaque_token_with_fixed_routing() {
        let key = "099f59aa-b213-4acf-a8b9-2b42de59e123";
        let raw = "Can you say /stop @a? Très bien. 天";
        let line = message("Atlas", key, key, "talk", raw).unwrap();
        let token = line.split(' ').next_back().unwrap();
        assert_eq!(line.split(' ').count(), 6);
        assert!(
            token
                .bytes()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, b'-' | b'_'))
        );
        assert_eq!(URL_SAFE_NO_PAD.decode(token).unwrap(), raw.as_bytes());
        for text in [
            "",
            "  ",
            " /stop",
            "／admin",
            "§ab",
            "t\nstop",
            "\r",
            &"a".repeat(513),
            &"🌿".repeat(257),
        ] {
            assert!(message("Atlas", key, key, "talk", text).is_err());
        }
        // Only a design may carry the measured site.
        assert!(message("Atlas", key, key, "design", &"·".repeat(8000)).is_ok());
        assert!(message("Atlas", key, key, "design", &"a".repeat(8001)).is_err());
        assert!(message("Atlas", key, key, "execute", raw).is_err());
        assert!(message("Atlas", "x", key, "talk", raw).is_err());
        assert!(
            message(
                "Atlas",
                "099f59aa-b213-3acf-a8b9-2b42de59e123",
                key,
                "talk",
                raw
            )
            .is_err()
        );
        assert!(message("Atlas", key, "x", "talk", raw).is_err());
        assert!(message("Atlas\nstop", key, key, "talk", raw).is_err());
    }

    #[test]
    fn grouped_joins_validate_every_member_before_writing() {
        let group = |agents: &[&str]| {
            Action::Join {
                agents: agents.iter().map(|s| s.to_string()).collect(),
            }
            .line()
        };
        assert_eq!(
            group(&["Atlas", "Hermes", "Athena"]).unwrap(),
            "olympus spawn Atlas\nolympus spawn Hermes\nolympus spawn Athena\n"
        );
        assert!(group(&["Atlas", "atlas"]).is_err());
        assert!(group(&["Atlas", "Ares\nstop"]).is_err());
        assert!(group(&[]).is_err());
        assert!(group(&["Atlas"; 11]).is_err());
    }

    #[test]
    fn group_accepts_typed_player_settings_only() {
        let deliver = |json: &str| {
            serde_json::from_str::<Action>(json)
                .ok()
                .and_then(|a| a.line().ok())
        };
        assert_eq!(
            deliver(r#"{"type":"group","task":{"type":"combat","allowed":true}}"#).as_deref(),
            Some("olympus group combat true\n")
        );
        assert_eq!(
            deliver(r#"{"type":"group","task":{"type":"mode","mode":"civilization"}}"#).as_deref(),
            Some("olympus group mode civilization\n")
        );
        assert_eq!(
            deliver(r#"{"type":"group","task":{"type":"follow","player":"AI.Hermes"}}"#).as_deref(),
            Some("olympus group follow AI.Hermes\n")
        );
        for invalid in [
            r#"{"type":"group","task":{"type":"talk","text":"foo"}}"#,
            r#"{"type":"group","task":{"type":"follow","player":"Me\nstop"}}"#,
            r#"{"type":"group","task":{"type":"follow","player":"@p"}}"#,
            r#"{"type":"group","task":{"type":"home","extra":3}}"#,
        ] {
            assert!(deliver(invalid).is_none())
        }
    }

    #[test]
    fn site_work_accepts_only_known_shapes_bearings_and_coordinates() {
        let work = |kind: &str, x, y, direction: &str, length| {
            Action::Works {
                agent: "Atlas".into(),
                kind: kind.into(),
                x,
                y,
                z: -1,
                direction: direction.into(),
                length,
            }
            .line()
        };
        assert_eq!(
            work("workshop", 0, -32, "south", 3).unwrap(),
            "olympus works Atlas workshop 0 -32 -1 south 3\n"
        );
        for span in 1..=12 {
            assert_eq!(
                work("balcony", 0, 64, "east", span).is_ok(),
                matches!(span, 5 | 7)
            );
        }
        for (kind, x, y, direction, length) in [
            ("bridge", i32::MIN, 64, "east", 1),
            ("road", 0, -65, "west", 3),
            ("road", 0, 320, "west", 3),
            ("garden", 0, 3, "north\nstop", 1),
            ("workshop", 0, 2, "east", 4),
            ("porch", 0, 2, "north", 6),
            ("wall", 0, 2, "west", 13),
            ("other", 0, 2, "north", 1),
        ] {
            assert!(work(kind, x, y, direction, length).is_err());
        }
        assert_eq!(
            Action::Expand { count: 0 }.line().unwrap(),
            "olympus expand 0\n"
        );
        assert!(Action::Expand { count: 6 }.line().is_err());
        let resume = |count| {
            Action::ContinueGallery {
                agent: "Atlas".into(),
                count,
            }
            .line()
        };
        assert_eq!(resume(11).unwrap(), "olympus gallery Atlas 11\n");
        assert_eq!(resume(0).unwrap(), "olympus gallery Atlas 0\n");
        assert_eq!(resume(767).unwrap(), "olympus gallery Atlas 767\n");
        assert!(resume(768).is_err());
    }

    #[test]
    fn only_bounded_house_arguments_reach_the_console() {
        let plan = |style: &str, width, depth, wood: &str, turns| {
            Action::House {
                style: style.into(),
                width,
                depth,
                wood: wood.into(),
                turns,
                finish: None,
                decor: None,
            }
            .line()
        };
        assert_eq!(
            plan("rustic", 5, 7, "oak", -1).unwrap(),
            "olympus house rustic 5 7 oak -1\n"
        );
        assert!(plan("watchtower", 7, 7, "spruce", -1).is_ok());
        for style in [
            "hearth",
            "hearthwest",
            "tide",
            "tidewest",
            "briar",
            "briarwest",
        ] {
            for (width, depth) in [(7, 7), (11, 7), (15, 9)] {
                assert!(plan(style, width, depth, "oak", -1).is_ok());
            }
            assert!(plan(style, 7, 5, "oak", -1).is_err());
            assert!(plan(style, 19, 34, "spruce", 0).is_ok());
            assert!(plan(style, 34, 19, "oak", 0).is_ok());
            assert!(plan(style, 64, 64, "birch", 0).is_ok());
            assert!(plan(style, 19, 34, "oak", -1).is_err());
            assert!(plan(style, 65, 19, "oak", 0).is_err());
        }
        for turns in -1..=3 {
            assert!(plan("lodge", 15, 9, "spruce", turns).is_ok());
            assert!(plan("medieval", 11, 7, "birch", turns).is_ok());
        }
        for invalid in [
            plan("lodge", 7, 7, "spruce", -1),
            plan("lodge", 9, 15, "oak", 2),
            plan("lodge", 15, 9, "oak", 4),
            plan("rustic", 15, 9, "oak", 0),
            plan("watchtower", 5, 7, "spruce", -1),
            plan("rustic", 6, 7, "oak", -1),
            plan("rustic", 11, 6, "oak", 0),
            plan("watchtower", 11, 7, "oak", 0),
            plan("custom", 5, 7, "oak", 0),
            plan("gothic", 7, 8, "oak", 2),
            plan("rustic", 5, 7, "oak", -2),
            plan("rustic", 5, 7, "oak\nstop", 0),
        ] {
            assert!(invalid.is_err());
        }
    }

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
    fn technical_builds_send_only_closed_canonical_codes() {
        for code in [
            "creeper_farm/7/2/24/south",
            "creeper_farm/3/1/23/north",
            "spawner_xp/skeleton/east/11/latest",
            "spawner_xp/zombie/west/6/-120,-31,4410",
            "cane_farm/7/north",
            "cobble_generator/west",
        ] {
            let action: Action = from_value(json!({ "type": "technical", "code": code })).unwrap();
            assert_eq!(action.line().unwrap(), format!("olympus technical preview {code}\n"));
        }
        for code in [
            "creeper_farm/8/2/24/south",
            "creeper_farm/07/2/24/south",
            "creeper_farm/7/2/22/south",
            "spawner_xp/spider/east/11/latest",
            "spawner_xp/skeleton/east/12/latest",
            "spawner_xp/skeleton/east/11/nearest",
            "spawner_xp/skeleton/east/11/-0,1,2",
            "spawner_xp/skeleton/east/11/+1,1,2",
            "spawner_xp/skeleton/east/11/1,400,2",
            "spawner_xp/skeleton/east/11/30000000,1,2",
            "spawner_xp/skeleton/east/11/1,2",
            "cane_farm/9/east",
            "cobble_generator/up",
            "cobble_generator/west ",
            "cobble_generator/west\nstop",
            "COBBLE_GENERATOR/west",
            "cobble_generator/west/1",
            "",
        ] {
            assert!(!technical(code), "{code}");
            assert!(Action::Technical { code: code.into() }.line().is_err());
        }
        let approve: Action = from_value(json!({ "type": "technicalApprove" })).unwrap();
        assert_eq!(approve.line().unwrap(), "olympus technical approve\n");
        let clear: Action = from_value(json!({ "type": "technicalClear" })).unwrap();
        assert_eq!(clear.line().unwrap(), "olympus technical clear\n");
        let replace: Action = from_value(json!({ "type": "replaceProject" })).unwrap();
        assert_eq!(replace.line().unwrap(), "olympus project replace\n");
        assert!(from_value::<Action>(json!({ "type": "replaceProject", "file": "x" })).is_err());
        let kill: Action = from_value(json!({ "type": "technicalKill", "agent": "Atlas" })).unwrap();
        assert_eq!(kill.line().unwrap(), "olympus technical kill Atlas\n");
        assert!(Action::TechnicalKill { agent: "Atlas stop".into() }.line().is_err());
        assert!(from_value::<Action>(json!({ "type": "technicalApprove", "code": "x" })).is_err());
        let java = include_str!("../../../server/src/main/java/dev/olympus/server/TechBuild.java");
        for kind in ["creeper_farm/", "spawner_xp/", "cane_farm/", "cobble_generator/"] {
            assert!(java.contains(kind));
        }
    }

    #[test]
    fn fixed_console_vocabulary_rejects_untrusted_input() {
        let delivery: Action =
            from_value(json!({"type":"work","agent":"Atlas","job":"water_chest"})).unwrap();
        assert_eq!(delivery.line().unwrap(), "olympus work Atlas water_chest\n");
        for job in ["nether_portal", "blaze_rods"] {
            let nether: Action = from_value(json!({"type":"work","agent":"Hades","job":job})).unwrap();
            assert_eq!(nether.line().unwrap(), format!("olympus work Hades {job}\n"));
        }
        for job in ["ender_pearls", "eyes_of_ender", "stronghold", "end_portal", "enter_end", "end_crystals"] {
            let end: Action = from_value(json!({"type":"work","agent":"Hades","job":job})).unwrap();
            assert_eq!(end.line().unwrap(), format!("olympus work Hades {job}\n"));
        }
        assert!(Action::Work { agent: "Hades".into(), job: "end_portal stop".into() }.line().is_err());
        for job in [
            "enchanting_table",
            "enchant",
            "brew_fire_resistance",
            "brew_long_fire_resistance",
            "brew_healing",
            "brew_strong_healing",
            "brew_strength",
            "brew_long_strength",
            "brew_strong_strength",
        ] {
            let craft: Action = from_value(json!({"type":"work","agent":"Atlas","job":job})).unwrap();
            assert_eq!(craft.line().unwrap(), format!("olympus work Atlas {job}\n"));
        }
        assert!(Action::Work { agent: "Atlas".into(), job: "brew_long_healing".into() }.line().is_err());
        for invalid in [
            json!({"type":"stopAll","command":"op"}),
            json!({"type":"run","text":"help"}),
            json!({"type":"spawn","agent":"Atlas\nstop"}),
            json!({"type":"follow","agent":"Atlas","player":"@a"}),
            json!({"type":"craft","agent":"Atlas","recipe":"x y","times":1}),
            json!({"type":"base","leader":"Atlas","left":"atlas","right":"Ares"}),
            json!({"type":"gather","agent":"Ares","count":65}),
            json!({"type":"finishRoof","agent":"Ares\nstop"}),
            json!({"type":"work","agent":"Ares","job":"gold_farm\nstop"}),
            json!({"type":"work","agent":"Ares\nstop","job":"fish"}),
            json!({"type":"work","agent":"Ares","job":"craft"}),
            json!({"type":"work","agent":"Ares","job":"fish","count":2}),
            json!({"type":"build","leader":"Atlas","left":"Ares","right":"aRES"}),
            json!({"type":"hallCrew","agents":[]}),
            json!({"type":"hallCrew","agents":["Atlas","ATLAS"]}),
            json!({"type":"hallCrew","agents":["Ares+Atlas"]}),
            json!({"type":"hallCrew","agents":["Ares\nstop"]}),
            json!({"type":"hallCrew","agents":["Atlas"],"near":[0,309,0]}),
            json!({"type":"build","leader":"Atlas","left":"Ares","right":"Hermes","near":[-2,329,0]}),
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
                json!({"type":"hallCrew","agents":["Atlas"]}),
                "hallcrew Atlas",
            ),
            (
                json!({"type":"hallCrew","agents":["Ares","Atlas","Hermes","Athena"],"near":[-8,94,28]}),
                "hallcrew Ares+Atlas+Hermes+Athena near -8 94 28",
            ),
            (
                json!({"type":"build","leader":"Atlas","left":"Ares","right":"Hermes","near":[-8,94,28]}),
                "build Atlas Ares Hermes near -8 94 28",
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
        assert_eq!(roster.len(), 25);
        for (i, member) in super::roster("").unwrap().iter().enumerate() {
            assert_eq!(member.alias, format!("bot{}", i + 1));
        }
        assert!(super::roster("Atlas=BOT25").is_err());
        let login = Action::Join {
            agents: roster.iter().map(|member| member.alias.clone()).collect(),
        }
        .line()
        .unwrap();
        assert_eq!(login.lines().count(), SLOTS.len());
        assert!(login.ends_with("olympus spawn bot25\n"));
        for member in &roster {
            assert!(java.contains(&format!("\"{}\"", member.slot)));
        }
        assert_eq!(roster[0].alias, "Pilot");
        assert!(super::roster("Atlas=apollo").is_err());
        assert!(super::roster("Atlas=bad\\u0010").is_err());
    }
}
