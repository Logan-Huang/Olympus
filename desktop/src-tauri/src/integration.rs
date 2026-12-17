// Explicitly ignored developer integration test. The live checkout contributes sources and an
// existing EULA file only. The native Host operates exclusively in the disposable directory.
use super::*;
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

fn exercise(host: &Host) -> Result<()> {
    host.start()?;
    let initial = observe(
        host,
        |frame| {
            frame["online"] == true
                && frame["controller"] == "ready"
                && frame["agents"].as_array().is_some_and(|a| {
                    a.len() == 10 && a.iter().all(|agent| agent["online"] == false)
                })
        },
        if host.package.is_some() { 480 } else { 180 },
    )?;
    if !initial["humans"].as_array().is_some_and(Vec::is_empty) {
        return Err("Unexpected connected human");
    }
    println!("Desktop server is ready with authenticated controller and ten offline agents");
    let until = Instant::now() + Duration::from_secs(15);
    loop {
        if let Some(memory) = host.status()?.memory
            && initial["worldId"].is_string()
            && memory["worldId"] == initial["worldId"]
            && memory["agents"]
                .as_object()
                .is_some_and(|agents| agents.len() == 10)
        {
            println!("Confirmed current memory for the active world and ten configured agents");
            break;
        }
        if Instant::now() >= until {
            return Err("Missing same-world memory snapshot");
        }
        thread::sleep(Duration::from_millis(200));
    }
    host.action(Action::Spawn {
        agent: "Atlas".into(),
    })?;
    let joined = observe(
        host,
        |frame| {
            frame["agents"].as_array().is_some_and(|agents| {
                agents.iter().any(|agent| {
                    agent["alias"] == "Atlas"
                        && agent["online"] == true
                        && agent["inventory"].as_array().is_some_and(Vec::is_empty)
                })
            })
        },
        75,
    )?;
    println!(
        "Confirmed Atlas online with empty inventory, {} observed cells",
        joined["terrain"].as_array().map_or(0, Vec::len)
    );
    host.action(Action::Status {})?;
    let deadline = Instant::now() + Duration::from_secs(10);
    let log = host.root.join("server/run/logs/latest.log");
    loop {
        if let Some(events) = files::read(&log, 4 * 1024 * 1024)
            && events.contains("Starting Minecraft server on 127.0.0.1:0")
            && events.lines().any(|line| {
                line.contains("Olympus ready | active=1 joining=0")
                    && line.contains("controller=ready")
            })
        {
            println!("Verified loopback port 0 and typed server status for one active agent");
            break;
        }
        if Instant::now() >= deadline {
            return Err("Missing loopback or typed status evidence");
        }
        thread::sleep(Duration::from_millis(100));
    }
    host.action(Action::StopAll {})?;
    observe(host, |frame| frame["stopped"] == true, 15)?;
    println!("Verified agent emergency stop through the next live snapshot");
    Ok(())
}

#[test]
#[ignore = "Starts a disposable authenticated Minecraft server. Requires local EULA acceptance, Node 24, npm and JDK 25"]
fn disposable_server() {
    let project = isolated_project();
    let host = Host::new(project.path().to_path_buf());
    run_and_check(project, host);
}

#[cfg(all(feature = "packaged", target_os = "macos"))]
#[test]
#[ignore = "Runs the private macOS app resources in a disposable directory with fresh Gradle caches"]
fn packaged_server() {
    let source = files::repo().unwrap();
    assert!(
        files::eula(&source.join(EULA)),
        "Local EULA acceptance required for isolated tests"
    );
    let resources = source.join("distribution/dist/Olympus.app/Contents/Resources/runtime");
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
    run_and_check(project, host);
}

fn run_and_check(project: TempDir, host: Host) {
    let result = exercise(&host);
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
        host.backup(None).unwrap()
    };
    let summary = serde_json::to_value(backup).unwrap();
    assert_eq!(summary["includesMemory"], true);
    println!(
        "Verified clean exit, saved world and controller memory in {} backup files",
        summary["files"]
    );
}
