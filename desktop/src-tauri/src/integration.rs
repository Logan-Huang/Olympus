// Explicitly ignored developer integration test. The live checkout contributes sources and an
// existing EULA file only. The native Host operates exclusively in the disposable directory.
use super::*;
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use tempfile::TempDir;

const SETTINGS: &str = r#"server-ip=127.0.0.1
server-port=0
online-mode=true
gamemode=survival
enable-rcon=false
enable-query=false
management-server-enabled=false
level-name=world
level-seed=20261217
level-type=minecraft:flat
generate-structures=false
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}
difficulty=normal
view-distance=4
simulation-distance=4
pause-when-empty-seconds=-1
"#;

fn copy_source(from: &Path, to: &Path) {
    if files::directory(from) {
        fs::create_dir_all(to).unwrap();
        for item in fs::read_dir(from).unwrap() {
            let item = item.unwrap();
            copy_source(&item.path(), &to.join(item.file_name()));
        }
    } else {
        assert!(files::regular(from), "Only unlinked sources are supported");
        fs::create_dir_all(to.parent().unwrap()).unwrap();
        fs::copy(from, to).unwrap();
    }
}

fn isolated_project() -> TempDir {
    let source = files::repo().unwrap();
    assert!(
        files::eula(&source.join(EULA)),
        "Accept the EULA for isolated tests before launch"
    );
    let temp = TempDir::with_prefix("olympus-native-server-").unwrap();
    let root = temp.path();
    for relative in [
        "gradle/wrapper",
        "gradle/verification-metadata.xml",
        "gradlew",
        "gradlew.bat",
        "gradle.properties",
        "settings.gradle",
        "server/build.gradle",
        "server/run.gradle",
        "server/src/main",
        "controller/src",
        "controller/package.json",
        "controller/package-lock.json",
        "controller/tsconfig.json",
        EULA,
    ] {
        copy_source(&source.join(relative), &root.join(relative));
    }
    for optional in [
        "build.gradle",
        "build.gradle.kts",
        "buildSrc/build.gradle",
        "buildSrc/build.gradle.kts",
        "buildSrc/settings.gradle",
        "buildSrc/settings.gradle.kts",
        "buildSrc/src",
        "gradle/libs.versions.toml",
    ] {
        if source.join(optional).exists() {
            copy_source(&source.join(optional), &root.join(optional));
        }
    }
    assert!(!root.join("server/run/world").exists());
    assert!(!root.join("controller/run").exists());
    fs::write(root.join("server/run/server.properties"), SETTINGS).unwrap();
    let npm = if cfg!(windows) { "npm.cmd" } else { "npm" };
    for args in [
        &["ci", "--ignore-scripts", "--no-audit", "--no-fund"][..],
        &["run", "build"],
    ] {
        let ok = Command::new(npm)
            .args(args)
            .current_dir(root.join("controller"))
            .status()
            .unwrap();
        assert!(ok.success(), "Unable to build disposable controller");
    }
    temp
}

fn observe(host: &Host, check: impl Fn(&Value) -> bool, timeout: u64) -> Result<Value> {
    let deadline = Instant::now() + Duration::from_secs(timeout);
    loop {
        let status = host.status()?;
        if matches!(status.phase, Phase::Failed | Phase::Stopped) {
            return Err("Launcher exited before expected live state");
        }
        if let Some(frame) = status.live
            && check(&frame)
        {
            return Ok(frame);
        }
        if Instant::now() >= deadline {
            return Err("Timed out waiting for live state");
        }
        thread::sleep(Duration::from_millis(250));
    }
}

fn ask(
    host: &Host,
    world: &str,
    nonce: &str,
    purpose: &str,
    text: &str,
    alias: &str,
    source: &str,
) -> Result<()> {
    thread::sleep(Duration::from_millis(150));
    host.action(Action::Inbox {
        agent: alias.into(),
        nonce: nonce.into(),
        world: world.into(),
        purpose: purpose.into(),
        text: text.into(),
    })?;
    let deadline = Instant::now() + Duration::from_secs(if source == "ollama" { 45 } else { 12 });
    loop {
        if let Some(value) = host.inbox(world)?
            && let Some(reply) = value["replies"].as_array().and_then(|rows| {
                rows.iter()
                    .find(|r| r["nonce"] == nonce && r["status"] != "pending")
            })
        {
            if reply["alias"] != alias
                || reply["purpose"] != purpose
                || reply["status"] != "succeeded"
                || reply["source"] != source
                || reply["text"].as_str().is_none_or(str::is_empty)
            {
                return Err("Private answer failed verification");
            }
            println!(
                "Private {purpose} for {alias} via {source} confirmed in {} ms",
                reply["elapsedMs"]
            );
            let log = files::read(
                &host.root.join("server/run/logs/latest.log"),
                4 * 1024 * 1024,
            )
            .ok_or("Missing logs")?;
            let live = host.status()?.live.ok_or("Missing telemetry")?.to_string();
            for sensitive in [
                text,
                &URL_SAFE_NO_PAD.encode(text),
                reply["text"].as_str().unwrap(),
            ] {
                if live.contains(sensitive) || log.contains(sensitive) {
                    return Err("Private conversation leaked into public activity or logs");
                }
            }
            return Ok(());
        }
        if Instant::now() >= deadline {
            return Err("No private response received");
        }
        thread::sleep(Duration::from_millis(100));
    }
}

fn exercise(host: &Host, local: bool) -> Result<()> {
    let mut rules = host.status()?.rules.ok_or("Missing initial settings")?;
    if rules.seed.as_deref() != Some("20261217") {
        return Err("Unexpected seed in the local fixture");
    }
    rules.max_players = 14;
    host.save_rules(rules)?;
    // Ambient model preferences must not turn a smoke test into real inference.
    let models = if local {
        serde_json::json!({"Atlas":"qwen3:0.6b","Athena":"qwen2.5:1.5b"})
    } else {
        serde_json::json!({"Atlas":null})
    };
    host.save_launch(
        serde_json::from_value(serde_json::json!({
            "model": null, "models":models, "profile":"balanced", "performance":"auto", "chatTriage": false
        }))
        .unwrap(),
    )?;
    host.start()?;
    let initial = observe(
        host,
        |frame| {
            frame["online"] == true
                && frame["controller"] == "ready"
                && frame["agents"].as_array().is_some_and(|a| {
                    a.len() == actions::SLOTS.len()
                        && a.iter().all(|agent| agent["online"] == false)
                })
        },
        if host.package.is_some() { 480 } else { 180 },
    )?;
    if !initial["humans"].as_array().is_some_and(Vec::is_empty) {
        return Err("Unexpected connected human");
    }
    let rules = host
        .status()?
        .rules
        .ok_or("Cannot read normalized world settings")?;
    if rules.max_players != 14 || rules.view_distance != 4 || rules.seed.is_some() {
        return Err("World settings were lost on start or the seed was not locked");
    }
    println!(
        "Desktop server is ready with preserved settings, authenticated controller and 25 offline bots"
    );
    let until = Instant::now() + Duration::from_secs(15);
    loop {
        if let Some(memory) = host.status()?.memory
            && initial["worldId"].is_string()
            && memory["worldId"] == initial["worldId"]
            && memory["agents"]
                .as_object()
                .is_some_and(|agents| agents.len() == actions::SLOTS.len())
        {
            println!("Confirmed current memory for the active world and 25 configured bots");
            break;
        }
        if Instant::now() >= until {
            return Err("Missing same-world memory snapshot");
        }
        thread::sleep(Duration::from_millis(200));
    }
    host.action(Action::Join {
        agents: vec!["bot1".into(), "bot2".into(), "bot9".into()],
    })?;
    let joined = observe(
        host,
        |frame| {
            frame["agents"].as_array().is_some_and(|agents| {
                ["bot1", "bot9", "bot2"].iter().all(|name| {
                    agents.iter().any(|agent| {
                        agent["alias"] == *name
                            && agent["online"] == true
                            && agent["mode"] == "civilization"
                            && agent["combat"] == true
                            && agent["inventory"].as_array().is_some_and(Vec::is_empty)
                    })
                })
            })
        },
        75,
    )?;
    println!(
        "Confirmed three online players with empty inventories, {} observed cells",
        joined["terrain"].as_array().map_or(0, Vec::len)
    );
    // Keep the explicit follow and design scenarios independent of settlement work.
    host.action(Action::Group {
        task: actions::Group::Mode {
            mode: actions::Mode::Manual,
        },
    })?;
    // Mode and status are consecutive non-urgent requests. Respect the host's 125 ms limit.
    thread::sleep(Duration::from_millis(150));
    host.action(Action::Status {})?;
    let deadline = Instant::now() + Duration::from_secs(10);
    let log = host.root.join("server/run/logs/latest.log");
    loop {
        if let Some(events) = files::read(&log, 4 * 1024 * 1024)
            && events.contains("Starting Minecraft server on 127.0.0.1:0")
            && events.lines().any(|line| {
                line.contains("Olympus ready | active=3 joining=0")
                    && line.contains("controller=ready")
            })
        {
            println!("Verified loopback port 0 and typed server status for three active agents");
            break;
        }
        if Instant::now() >= deadline {
            return Err("Missing loopback or typed status evidence");
        }
        thread::sleep(Duration::from_millis(100));
    }
    let world = initial["worldId"]
        .as_str()
        .ok_or("No active world identity")?;
    thread::sleep(Duration::from_millis(150));
    host.action(Action::Follow {
        agent: "bot1".into(),
        player: "AI.bot9".into(),
    })?;
    let working = |frame: &Value| {
        frame["agents"].as_array().is_some_and(|agents| {
            agents.iter().any(|agent| {
                agent["alias"] == "bot1"
                    && agent["state"]
                        .as_str()
                        .is_some_and(|state| state.starts_with("following "))
            })
        })
    };
    observe(host, working, 10)?;
    let source = if local { "ollama" } else { "deterministic" };
    ask(
        host,
        world,
        "9516b90b-b1b5-4fcc-9b7e-dc085af7fb03",
        "talk",
        "How are you doing?",
        "bot1",
        "server",
    )?;
    // With chat triage off, greetings are local. Exercise controller routing separately.
    ask(
        host,
        world,
        "f78b73f7-198f-45a3-970c-ff5be2a4bff8",
        "talk",
        "What is your role?",
        "bot1",
        source,
    )?;
    if local {
        ask(
            host,
            world,
            "ada52647-a946-49b7-bc2e-3137a0cc5ed8",
            "talk",
            "What is your favorite building material?",
            "bot2",
            source,
        )?;
    }
    ask(
        host,
        world,
        "38f6bb21-f308-459b-b964-e6eed39dff87",
        "design",
        "Design a 5 by 7 Japanese house in dark oak",
        "bot1",
        source,
    )?;
    observe(
        host,
        |frame| {
            working(frame)
                && (local || frame["project"]["name"] == "Japanese house")
                && frame["project"]["status"] == "preview ready"
        },
        15,
    )?;
    if local {
        let until = Instant::now() + Duration::from_secs(10);
        loop {
            if let Some(memory) = host.status()?.memory
                && memory["worldId"] == world
                && joined["agents"].as_array().is_some_and(|members| {
                    ["Atlas", "Athena"].iter().all(|slot| {
                        members
                            .iter()
                            .find(|agent| agent["slot"] == *slot)
                            .and_then(|agent| agent["id"].as_str())
                            .is_some_and(|id| {
                                let stats = &memory["agents"][id]["inference"];
                                stats["model"] == models[*slot]
                                    && stats["lastSource"] == "ollama"
                                    && stats["completed"].as_u64().unwrap_or_default() > 0
                            })
                    })
                })
            {
                println!("Confirmed separate Ollama routes for bot1 and bot2 in the current world");
                break;
            }
            if Instant::now() >= until {
                return Err("Could not verify distinct model assignments");
            }
            thread::sleep(Duration::from_millis(200));
        }
    }
    println!("Verified private messages and preview without interrupting follow");
    host.action(Action::Group {
        task: actions::Group::Priority {
            priority: actions::Priority::Wood,
        },
    })?;
    observe(
        host,
        |frame| {
            working(frame)
                && frame["agents"].as_array().is_some_and(|agents| {
                    agents
                        .iter()
                        .filter(|agent| agent["online"] == true && agent["priority"] == "wood")
                        .count()
                        == 3
                })
        },
        15,
    )?;
    println!("Verified a shared supply priority on three agents during active work");
    host.action(Action::House {
        style: "nordic".into(),
        width: 7,
        depth: 6,
        wood: "spruce".into(),
        turns: -1,
        finish: None,
        decor: None,
    })?;
    observe(
        host,
        |frame| {
            frame["project"]["name"] == "Nordic house"
                && frame["project"]["status"] == "preview ready"
        },
        15,
    )?;
    host.action(Action::Expand { count: 2 })?;
    observe(
        host,
        |frame| frame["expansion"] == 2 && frame["buildings"].is_array(),
        15,
    )?;
    host.action(Action::StopAll {})?;
    observe(
        host,
        |frame| frame["stopped"] == true && frame["expansion"] == 0,
        15,
    )?;
    println!("Verified settlement queue and emergency stop through the next live snapshot");
    Ok(())
}

#[test]
#[ignore = "Starts a disposable authenticated Minecraft server. Requires local EULA acceptance, Node 24, npm and JDK 25"]
fn disposable_server() {
    let project = isolated_project();
    let host = Host::new(project.path().to_path_buf());
    run_and_check(project, host, false);
}

#[test]
#[ignore = "Explicit opt-in only. Requires local qwen3:0.6b and qwen2.5:1.5b in loopback Ollama"]
fn disposable_local_models() {
    assert_eq!(
        std::env::var("OLYMPUS_TEST_LOCAL_MODELS").as_deref(),
        Ok("1"),
        "Local-only inference requires OLYMPUS_TEST_LOCAL_MODELS=1"
    );
    let installed = crate::settings::list_models().unwrap();
    for tag in ["qwen3:0.6b", "qwen2.5:1.5b"] {
        assert!(
            installed.iter().any(|name| name == tag),
            "Missing a required local model"
        );
    }
    let project = isolated_project();
    let host = Host::new(project.path().to_path_buf());
    run_and_check(project, host, true);
}

#[cfg(all(feature = "packaged", windows))]
fn windows_resources() -> PathBuf {
    use std::path::{Component, Prefix};
    let path=std::env::var_os("OLYMPUS_TEST_RUNTIME")
        .map(PathBuf::from)
        .expect("Set OLYMPUS_TEST_RUNTIME to the local runtime folder from the matching Windows package");
    assert!(
        path.is_absolute()
            && matches!(path.components().next(),Some(Component::Prefix(p)) if matches!(p.kind(),Prefix::Disk(_)))
            && !path
                .components()
                .any(|part| matches!(part, Component::ParentDir))
            && path.file_name().is_some_and(|name| name == "runtime")
            && files::directory(&path),
        "Expected an absolute unlinked local drive path ending in runtime"
    );
    path
}

#[cfg(all(feature = "packaged", any(target_os = "macos", windows)))]
#[test]
#[ignore = "Runs matching macOS or Windows package resources in a disposable directory with fresh Gradle caches"]
fn packaged_server() {
    let source = files::repo().unwrap();
    assert!(
        files::eula(&source.join(EULA)),
        "Local EULA acceptance required for isolated tests"
    );
    #[cfg(target_os = "macos")]
    let resources = source.join("distribution/dist/Olympus.app/Contents/Resources/runtime");
    #[cfg(windows)]
    let resources = windows_resources();
    use sha2::{Digest, Sha256};
    use std::fmt::Write as _;
    // Never execute fixtures from a different runtime build. Host::packaged rechecks
    // this pin and every individual file while copying into the isolated workspace.
    let manifest = files::read(&resources.join("manifest.json"), 2 * 1024 * 1024)
        .expect("Missing the built private runtime manifest");
    let mut pin = String::with_capacity(64);
    for byte in Sha256::digest(manifest.as_bytes()) {
        write!(pin, "{byte:02x}").unwrap();
    }
    assert_eq!(
        pin,
        env!("OLYMPUS_MANIFEST_SHA256"),
        "The runtime manifest differs from the one pinned by this build"
    );
    let project = TempDir::with_prefix("olympus-standalone-").unwrap();
    let root = project.path().join("Disposable Olympus");
    let host = Host::packaged(root.clone(), &resources);
    let status = host.status().unwrap();
    assert!(status.packaged);
    assert_eq!(status.prerequisite_error, None);
    assert!(status.controller_built);
    assert!(!status.eula_accepted);
    assert!(host.start().is_err());
    assert!(host.accept_eula(false).is_err());
    assert!(!root.join(EULA).exists());
    fs::write(root.join(EULA), "eula=false").unwrap();
    assert!(host.accept_eula(true).is_err());
    assert_eq!(fs::read_to_string(root.join(EULA)).unwrap(), "eula=false");
    fs::remove_file(root.join(EULA)).unwrap();
    // The operator's acceptance covers this disposable test only, never an actual app installation.
    host.accept_eula(true).unwrap();
    assert!(host.status().unwrap().eula_accepted);
    assert!(host.code().starts_with(&root));
    assert!(!host.code().join("server/run").exists());
    host.save_maintenance(Maintenance {
        backup_on_stop: true,
        background: false,
        keep_automatic: 0,
    })
    .unwrap();
    fs::write(root.join("server/run/server.properties"), SETTINGS).unwrap();
    assert!(
        root.join("gradle-home")
            .read_dir()
            .unwrap()
            .next()
            .is_none()
    );
    println!("Verified explicit first-run EULA and isolated empty Gradle cache");
    run_and_check(project, host, false);
}

fn run_and_check(project: TempDir, host: Host, local: bool) {
    let result = exercise(&host, local);
    let _ = host.stop();
    if !host.wait_for_exit() {
        let path = project.keep();
        panic!(
            "Launcher did not stop. Preserved isolated project at {}",
            path.display()
        );
    }
    let status = host.status().unwrap();
    if let Err(error) = result {
        let path = project.keep();
        panic!(
            "{error}. Sanitized events {:?}. Preserved test logs in {}",
            status.logs,
            path.display()
        );
    }
    assert_eq!(status.exit_code, Some(0));
    assert_eq!(status.phase, Phase::Stopped);
    let final_snapshot = files::read(&host.root.join(SNAPSHOT), 2 * 1024 * 1024).unwrap();
    assert_eq!(
        serde_json::from_str::<Value>(&final_snapshot).unwrap()["online"],
        false
    );
    assert!(files::regular(
        &host.root.join("server/run/world/level.dat")
    ));
    if status.packaged {
        assert!(!host.code().join("server/run/world").exists());
        assert!(!host.code().join("controller/run/memory.sqlite").exists());
    }
    let backup = if status.packaged {
        assert!(status.logs.iter().any(|s| s == "Automatic backup verified"));
        assert_eq!(status.backups.len(), 1);
        println!("Confirmed exactly one verified automatic backup after clean shutdown");
        status.backups[0].clone()
    } else {
        host.backup().unwrap()
    };
    let summary = serde_json::to_value(backup).unwrap();
    assert_eq!(summary["includesMemory"], true);
    println!(
        "Verified clean exit, saved world and controller memory in {} backup files",
        summary["files"]
    );
}
