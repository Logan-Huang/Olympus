//! Design Studio is independent of the game bridge. No chat, model output, world
//! data, shell commands or files cross between Studio and a running server.
use crate::{Managed, Result, settings};
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::sync::Mutex;
use std::time::Instant;

const INVALID: &str = "Invalid Studio request";
const UNUSABLE: &str = "The local model did not return a supported design";
const OFFLINE: &str = "This local model is not installed or Ollama is unavailable";
static IN_FLIGHT: Mutex<()> = Mutex::new(());

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
enum Theme {
    Hearth,
    Tide,
    Briar,
}
#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
enum Side {
    Left,
    Right,
}
#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
enum Garden {
    Rose,
    Meadow,
    Lavender,
}

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
enum Facade {
    Clock,
    Rose,
    Timber,
}

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
enum Skyline {
    Grand,
    Twin,
    Country,
}

#[derive(Serialize, Deserialize, Debug, PartialEq)]
#[serde(deny_unknown_fields)]
struct Design {
    theme: Theme,
    tower: Side,
    garden: Garden,
    facade: Facade,
    skyline: Skyline,
}

#[derive(Default, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Choices {
    theme: Option<Theme>,
    tower: Option<Side>,
    garden: Option<Garden>,
    facade: Option<Facade>,
    skyline: Option<Skyline>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Request {
    slot: String,
    model: String,
    brief: String,
    seed: u32,
    locked: Choices,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Answer {
    design: Design,
    model: String,
    elapsed_ms: u64,
}

fn authorized(request: &Request, assigned: &str) -> Result<()> {
    if request.model != assigned
        || request.brief.trim().is_empty()
        || request.brief.encode_utf16().count() > 512
        || request.brief.chars().any(char::is_control)
        || !(1..=9_999_999).contains(&request.seed)
    {
        return Err(INVALID);
    }
    Ok(())
}

fn installed(assigned: &str, tags: Vec<String>) -> Result<String> {
    tags.into_iter()
        .find(|tag| {
            tag == assigned
                || (!assigned.contains(':') && tag.strip_suffix(":latest") == Some(assigned))
        })
        .ok_or(OFFLINE)
}

fn payload(request: &Request, model: &str) -> Result<Vec<u8>> {
    let mut choices = json!({
        "type": "object",
        "properties": {
            "theme": {"type":"string","enum":["hearth","tide","briar"]},
            "tower": {"type":"string","enum":["left","right"]},
            "garden": {"type":"string","enum":["rose","meadow","lavender"]},
            "facade": {"type":"string","enum":["clock","rose","timber"]},
            "skyline": {"type":"string","enum":["grand","twin","country"]}
        },
        "required":["theme","tower","garden","facade","skyline"],"additionalProperties":false
    });
    // Fixed details become singleton enums. Only unmentioned dimensions need inference.
    let locked = json!(request.locked);
    for key in ["theme", "tower", "garden", "facade", "skyline"] {
        if !locked[key].is_null() {
            choices["properties"][key]["enum"] = json!([locked[key]]);
        }
    }
    let instruction = format!(
        "You are {}, a fantasy manor designer. Pick the theme that best matches the client.\n\
        Warm terracotta, fire, autumn -> hearth\n\
        Teal verdigris, sea, sky -> tide\n\
        Plum, amethyst, enchanted forest -> briar\n\
        Choose tower side (left/right) and garden (rose/meadow/lavender) from the request or mood. \
        Facade: clock face -> clock, stained glass window -> rose, crossed beams -> timber.\n\
        Skyline: tall spires -> grand, matching or twin turrets -> twin, low roofs and chimney -> country. \
        Return JSON only: theme, tower, garden, facade, skyline.",
        request.slot
    );
    serde_json::to_vec(&json!({
        "model":model,"stream":false,"think":false,"format":choices,"keep_alive":120,
        "options":{"num_ctx":2048,"num_predict":96,"temperature":0.55,"seed":request.seed},
        "messages":[{"role":"system","content":instruction},{"role":"user","content":request.brief}]
    }))
    .map_err(|_| INVALID)
}

#[derive(Deserialize)]
struct Response {
    model: String,
    done: bool,
    message: Message,
}
#[derive(Deserialize)]
struct Message {
    role: String,
    content: String,
}
fn decode(bytes: &[u8], model: &str) -> Result<Design> {
    let chat: Response = serde_json::from_slice(bytes).map_err(|_| UNUSABLE)?;
    if !chat.done
        || chat.model != model
        || chat.message.role != "assistant"
        || chat.message.content.len() > 256
    {
        return Err(UNUSABLE);
    }
    serde_json::from_str(&chat.message.content).map_err(|_| UNUSABLE)
}

fn propose(request: Request, assigned: &str) -> Result<Answer> {
    authorized(&request, assigned)?;
    let _guard = IN_FLIGHT
        .try_lock()
        .map_err(|_| "A Studio design is already in progress")?;
    let started = Instant::now();
    // Recheck local installation on every request, including explicitly selected aliases.
    let local = installed(assigned, settings::list_models().map_err(|_| OFFLINE)?)?;
    let response =
        settings::local_request(Some(&payload(&request, &local)?)).map_err(|_| OFFLINE)?;
    let design = decode(
        settings::local_body(&response).map_err(|_| UNUSABLE)?,
        &local,
    )?;
    Ok(Answer {
        design,
        model: local,
        elapsed_ms: started.elapsed().as_millis() as u64,
    })
}

#[tauri::command]
pub async fn studio_brief(host: Managed<'_>, request: Request) -> Result<Answer> {
    let host = host.inner().clone();
    tauri::async_runtime::spawn_blocking(move || {
        let assigned = host.studio_model(&request.slot)?;
        propose(request, &assigned)
    })
    .await
    .map_err(|_| UNUSABLE)?
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request() -> Request {
        Request {
            slot: "Atlas".into(),
            model: "qwen3:0.6b".into(),
            brief: "A verdigris manor, rose terraces and a spire on the right.".into(),
            seed: 827,
            locked: Choices::default(),
        }
    }
    #[test]
    fn only_the_saved_slot_assignment_and_installed_tag_can_be_used() {
        let launch: settings::Launch = serde_json::from_value(json!({
            "model":"base","models":{"Atlas":"qwen3:0.6b","Hermes":null},
            "profile":"balanced","performance":"auto"
        }))
        .unwrap();
        assert_eq!(launch.studio_model("Atlas").unwrap(), "qwen3:0.6b");
        assert_eq!(launch.studio_model("Athena").unwrap(), "base");
        assert!(launch.studio_model("Hermes").is_err());
        assert!(launch.studio_model("random").is_err());
        assert_eq!(
            installed("base", vec!["base:latest".into()]).unwrap(),
            "base:latest"
        );
        assert!(installed("base", vec!["base:cloud".into()]).is_err());
        let mut r = request();
        assert!(authorized(&r, "qwen2.5:1.5b").is_err());
        for brief in [" ".into(), "foo\nbar".into(), "a".repeat(513)] {
            r.brief = brief;
            assert!(authorized(&r, &r.model).is_err());
        }
    }
    #[test]
    fn prompt_is_data_and_only_strict_permitted_designs_leave_the_runtime() {
        let mut r = request();
        r.brief = r#"a house", "model":"other", "tools":[{}]"#.into();
        r.locked.facade = Some(Facade::Rose);
        let body: serde_json::Value =
            serde_json::from_slice(&payload(&r, &r.model).unwrap()).unwrap();
        assert_eq!(body["model"], r.model);
        assert_eq!(
            body["format"]["properties"]["facade"]["enum"],
            json!(["rose"])
        );
        assert_eq!(
            body["format"]["properties"]["theme"]["enum"],
            json!(["hearth", "tide", "briar"])
        );
        assert_eq!(body["messages"][1]["content"], r.brief);
        assert!(body.get("tools").is_none());
        let response = |content: &str, done: bool| {
            serde_json::to_vec(&json!({
                "model":r.model,"done":done,"message":{"content":content,"role":"assistant"}
            }))
            .unwrap()
        };
        let design = Design {
            theme: Theme::Tide,
            tower: Side::Right,
            garden: Garden::Rose,
            skyline: Skyline::Twin,
            facade: Facade::Rose,
        };
        let safe = serde_json::to_string(&design).unwrap();
        assert_eq!(decode(&response(&safe, true), &r.model).unwrap(), design);
        assert!(decode(&response(&safe, false), &r.model).is_err());
        assert!(decode(&response(&safe, true), "other").is_err());
        for text in [
            "command",
            r#"{"theme":"other","tower":"left","garden":"rose","facade":"clock","skyline":"grand"}"#,
            r#"{"theme":"tide","tower":"right","garden":"rose","facade":"clock","skyline":"grand","text":"command"}"#,
        ] {
            assert!(decode(&response(text, true), &r.model).is_err());
        }
    }
    #[test]
    #[ignore = "requires explicit local Ollama opt-in and installed qwen3:0.6b and qwen2.5:1.5b"]
    fn local_studio() {
        assert_eq!(
            std::env::var("OLYMPUS_TEST_LOCAL_MODELS").as_deref(),
            Ok("1")
        );
        for (slot, tag) in [("Atlas", "qwen3:0.6b"), ("Athena", "qwen2.5:1.5b")] {
            let mut r = request();
            r.slot = slot.into();
            r.model = tag.into();
            let skyline = if slot == "Atlas" {
                Skyline::Twin
            } else {
                Skyline::Country
            };
            r.locked.skyline = Some(skyline);
            r.locked.facade = Some(if slot == "Atlas" {
                Facade::Rose
            } else {
                Facade::Timber
            });
            r.locked.tower = Some(Side::Left);
            r.brief = if slot == "Atlas" {
                "An enchanted forest manor with a left tower, stained glass and twin turrets."
            } else {
                "A firelit country house with a chimney, timber gable and a tower on the left."
            }
            .into();
            let result = propose(r, tag).unwrap();
            assert_eq!(result.model, tag);
            assert_eq!(result.design.skyline, skyline);
            assert_eq!(result.design.tower, Side::Left);
            println!("{slot} {tag} {:?}, {} ms", result.design, result.elapsed_ms);
        }
    }
}
