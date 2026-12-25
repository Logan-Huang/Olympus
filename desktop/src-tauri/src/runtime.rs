use crate::{
    package::Package,
    plan,
    settings::{Launch, Maintenance},
};
use serde::Serialize;
use serde_json::Value;
use std::collections::VecDeque;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{
    Arc, Mutex, MutexGuard,
    atomic::{AtomicBool, Ordering},
};
use std::thread;
use std::time::{Duration, Instant, UNIX_EPOCH};
use sysinfo::System;

use crate::{
    Result,
    actions::{self, Action, Member},
    backup::{self, Backup},
    files, gpu, millis, rules, upgrade,
};

const CLI: &str = "controller/build/src/cli.js";
const EULA: &str = "server/run/eula.txt";
const SNAPSHOT: &str = "server/run/olympus-live.json";
const READY: &str = "[Server thread/INFO]: Done (";
const MAX_LINES: usize = 100;

/// Drop all ambient credentials, proxy settings and executable injection options. The
/// launcher adds its validated preferences and, in packaged mode, private paths later.
fn child_environment(command: &mut Command) {
    const OS: &[&str] = &[
        "PATH",
        "HOME",
        "USER",
        "LOGNAME",
        "LANG",
        "LC_CTYPE",
        "LC_ALL",
        "TZ",
        "TERM",
        "TMP",
        "TEMP",
        "TMPDIR",
        "JAVA_HOME",
        "GRADLE_USER_HOME",
        "SYSTEMROOT",
        "WINDIR",
        "COMSPEC",
        "PATHEXT",
        "OS",
        "PROGRAMDATA",
        "PROGRAMFILES",
        "PROGRAMFILES(X86)",
        "PROGRAMW6432",
        "APPDATA",
        "LOCALAPPDATA",
        "USERPROFILE",
        "USERNAME",
        "HOMEDRIVE",
        "HOMEPATH",
        "NUMBER_OF_PROCESSORS",
        "PROCESSOR_ARCHITECTURE",
        "OLYMPUS_OWNER_IDS",
    ];
    command.env_clear();
    for (name, value) in std::env::vars_os() {
        if name
            .to_str()
            .is_some_and(|s| OS.iter().any(|key| s.eq_ignore_ascii_case(key)))
        {
            command.env(name, value);
        }
    }
}

#[derive(Clone, Copy, Serialize, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
enum Phase {
    Stopped,
    Starting,
    Running,
    Stopping,
    Failed,
    External,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct Metrics {
    cpu_percent: f32,
    used_memory_bytes: u64,
    total_memory_bytes: u64,
    gpu: Option<gpu::Reading>,
}

struct Samples {
    system: System,
    last: Instant,
    metrics: Option<Metrics>,
    gpu: Option<gpu::Probe>,
}

impl Samples {
    fn new() -> Option<Self> {
        let mut system = System::new().ok()?;
        system.refresh_cpu_usage();
        Some(Self {
            system,
            last: Instant::now(),
            metrics: None,
            gpu: None,
        })
    }

    fn refresh(&mut self) -> Option<Metrics> {
        if self.last.elapsed() > Duration::from_millis(500) {
            self.system.refresh_cpu_usage();
            self.system.refresh_memory();
            self.last = Instant::now();
            self.metrics = (self.system.total_memory() > 0).then(|| Metrics {
                cpu_percent: self.system.global_cpu_usage().clamp(0., 100.),
                used_memory_bytes: self.system.used_memory(),
                total_memory_bytes: self.system.total_memory(),
                gpu: self.gpu.as_ref().and_then(gpu::Probe::latest),
            });
        }
        self.metrics.clone()
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ServerStatus {
    plan: Option<plan::Active>,
    require_astra: bool,
    app_version: &'static str,
    runtime_id: &'static str,
    upgrade_pending: bool,
    rules: Option<rules::Rules>,
    phase: Phase,
    pid: Option<u32>,
    started_at: Option<u64>,
    exit_code: Option<i32>,
    eula_path: String,
    eula_accepted: bool,
    packaged: bool,
    prerequisite_error: Option<&'static str>,
    launch: Launch,
    maintenance: Maintenance,
    disk_free_bytes: Option<u64>,
    blueprint_files: Vec<String>,
    controller_built: bool,
    roster: Vec<Member>,
    logs: Vec<String>,
    live: Option<Value>,
    memory: Option<Value>,
    backups: Vec<Backup>,
    metrics: Option<Metrics>,
}

#[derive(Default)]
struct Output {
    ready: bool,
    started: bool,
    startup_failure: bool,
    entries: VecDeque<&'static str>,
}

impl Output {
    fn push(&mut self, event: &'static str) {
        if self.entries.len() == MAX_LINES {
            self.entries.pop_front();
        }
        self.entries.push_back(event);
    }

    // Only known lifecycle markers become UI events. Never relay raw process output, chat or credentials.
    fn line(&mut self, line: &str) {
        let rest = line.split_once("] ").map(|(_, rest)| rest).unwrap_or(line);
        let event = if rest.starts_with(READY) && rest.ends_with(")! For help, type \"help\"") {
            self.ready = true;
            self.started = true;
            "Minecraft server ready"
        } else if line.starts_with("Olympus controller ready on loopback") {
            "Controller listening on loopback"
        } else if rest.starts_with("[Server thread/INFO]: Starting minecraft server version ") {
            "Minecraft server starting"
        } else if rest.starts_with("[Olympus controller link/INFO]: event=controller_connected ") {
            "Controller authenticated"
        } else if rest.starts_with("[Olympus controller link/WARN]: event=controller_disconnected")
        {
            "Controller disconnected"
        } else if rest == "[Server thread/INFO]: Stopping server" {
            self.ready = false;
            "Minecraft server stopping"
        } else if rest.starts_with("[Server thread/INFO]: Saving worlds") {
            "Saving worlds"
        } else if line == "Olympus plan limit" {
            "ChatGPT usage limit reached. Manage usage in AI providers"
        } else if line == "Olympus plan cap" {
            "Last authorized ChatGPT request this launch"
        } else if line == "Olympus plan session" {
            "Reconnect ChatGPT in AI providers after stopping the server"
        } else if line.starts_with("BUILD FAILED") {
            self.startup_failure = true;
            "Gradle failed. Inspect local build output"
        } else if line.starts_with("Olympus launcher failed.") {
            self.startup_failure = true;
            "Controller startup failed"
        } else if rest.starts_with("[Server thread/ERROR]") {
            "Server error. Inspect the local server log"
        } else {
            return;
        };
        self.push(event);
    }
}

fn watch(mut reader: impl Read + Send + 'static, output: Arc<Mutex<Output>>) {
    thread::spawn(move || {
        let mut line = Vec::new();
        let mut chunk = [0; 4096];
        while let Ok(n) = reader.read(&mut chunk) {
            if n == 0 {
                break;
            }
            for b in &chunk[..n] {
                if *b == b'\n' {
                    if line.len() <= 4096
                        && let Ok(text) = std::str::from_utf8(&line)
                        && let Ok(mut output) = output.lock()
                    {
                        output.line(text.trim_end_matches('\r'));
                    }
                    line.clear();
                } else if line.len() <= 4096 {
                    line.push(*b);
                }
            }
        }
    });
}

#[derive(Default)]
struct Session {
    plan: Option<plan::Active>,
    process: Option<Child>,
    guard: Option<files::DesktopLock>,
    marker: Option<PathBuf>,
    backup_after_exit: Option<(PathBuf, u16)>,
    checkpoint: Option<thread::JoinHandle<Result<Backup>>>,
    backup_error: bool,
    output: Arc<Mutex<Output>>,
    started_at: Option<u64>,
    exit_code: Option<i32>,
    failed: bool,
    stopping: bool,
    last_action: Option<Instant>,
}

impl Session {
    fn active(&self) -> bool {
        self.process.is_some() || self.checkpoint.is_some()
    }

    fn log(&self, event: &'static str) {
        if let Ok(mut output) = self.output.lock() {
            output.push(event);
        }
    }

    fn reap(&mut self) -> Result<()> {
        if self
            .checkpoint
            .as_ref()
            .is_some_and(thread::JoinHandle::is_finished)
            && let Some(done) = self.checkpoint.take()
        {
            match done.join() {
                Ok(Ok(_)) => self.log("Automatic backup verified"),
                Ok(Err(reason)) => {
                    self.backup_error = true;
                    self.log("Automatic backup failed");
                    self.log(reason);
                }
                Err(_) => {
                    self.backup_error = true;
                    self.log("Automatic backup worker failed");
                }
            }
        }
        if let Some(child) = &mut self.process
            && let Some(status) = child
                .try_wait()
                .map_err(|_| "Cannot read launcher status")?
        {
            self.exit_code = status.code();
            self.failed = !status.success();
            self.process = None;
            let guard = self.guard.take();
            self.started_at = None;
            self.plan = None;
            self.stopping = false;
            let (started, startup_failure) = self
                .output
                .lock()
                .map(|o| (o.started, o.startup_failure))
                .unwrap_or_default();
            // A regular startup error before Minecraft became ready can be retried. Loss
            // of the supervisor or a failed server after readiness requires inspection.
            let released = (status.success()
                || (!started && startup_failure && status.code() == Some(1)))
                && self
                    .marker
                    .take()
                    .is_some_and(|path| files::clear_session(&path).is_ok());
            self.log(if self.failed {
                "Launcher exited with an error"
            } else {
                "Launcher exited cleanly"
            });
            if !released {
                self.log(files::INTERRUPTED);
            }
            if released
                && !self.failed
                && started
                && let (Some((root, keep)), Some(guard)) = (self.backup_after_exit.take(), guard)
            {
                self.log("Saving an automatic backup after shutdown");
                match thread::Builder::new()
                    .name("Olympus backup".into())
                    .spawn(move || backup::automatic(&root, guard, keep))
                {
                    Ok(worker) => self.checkpoint = Some(worker),
                    Err(_) => {
                        self.backup_error = true;
                        self.log("Automatic backup worker could not start");
                    }
                }
            }
        }
        Ok(())
    }

    fn phase(&self) -> Phase {
        if self.checkpoint.is_some() {
            Phase::Stopping
        } else if self.process.is_none() {
            if self.failed {
                Phase::Failed
            } else {
                Phase::Stopped
            }
        } else if self.stopping {
            Phase::Stopping
        } else if self.output.lock().is_ok_and(|o| o.ready) {
            Phase::Running
        } else {
            Phase::Starting
        }
    }

    fn write(&mut self, line: &str) -> Result<()> {
        let stdin = self
            .process
            .as_mut()
            .and_then(|child| child.stdin.as_mut())
            .ok_or("No managed launcher")?;
        stdin
            .write_all(line.as_bytes())
            .and_then(|_| stdin.flush())
            .map_err(|_| "Launcher input unavailable")
    }

    fn stop(&mut self) -> Result<()> {
        if !self.stopping && self.process.is_some() {
            self.write("stop\n")?;
            self.stopping = true;
            self.log("Clean shutdown requested");
        }
        Ok(())
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        let _ = self.stop();
    }
}

pub struct Host {
    root: PathBuf,
    package: Option<Result<Package>>,
    current: Mutex<Session>,
    samples: Mutex<Option<Samples>>,
    account: Mutex<()>,
    closing: AtomicBool,
}

impl Host {
    pub fn enable_counters(&self) {
        if let Ok(mut source) = self.samples.lock()
            && let Some(samples) = source.as_mut()
        {
            samples.gpu = gpu::Probe::start();
        }
    }

    pub fn new(root: PathBuf) -> Self {
        Self {
            root,
            package: None,
            current: Mutex::default(),
            samples: Mutex::new(Samples::new()),
            account: Mutex::new(()),
            closing: AtomicBool::new(false),
        }
    }

    pub fn packaged(root: PathBuf, resources: &Path) -> Self {
        let package = Package::prepare(&root, resources);
        let mut host = Self::new(root);
        host.package = Some(package);
        host
    }

    fn prerequisite_error(&self) -> Option<&'static str> {
        match &self.package {
            Some(Ok(install)) => install.error(),
            Some(Err(message)) => Some(*message),
            None => None,
        }
    }

    fn code(&self) -> &Path {
        match &self.package {
            Some(Ok(install)) => install.code(),
            _ => &self.root,
        }
    }

    pub fn accept_eula(&self, accepted: bool) -> Result<()> {
        if !accepted || !matches!(self.package, Some(Ok(_))) {
            return Err("Explicit packaged installation acceptance is required");
        }
        let session = self.session()?;
        if session.active() {
            return Err("Stop the server before changing acceptance");
        }
        let run = self.root.join("server/run");
        let _guard = files::lock_desktop(&run)?;
        let _world = files::lock_world(&run)?;
        let path = self.root.join(EULA);
        if files::eula(&path) {
            return Ok(());
        }
        let mut tmp = tempfile::NamedTempFile::new_in(run).map_err(|_| "Cannot save acceptance")?;
        tmp.write_all(b"eula=true\n")
            .map_err(|_| "Cannot write acceptance")?;
        tmp.as_file()
            .sync_all()
            .map_err(|_| "Cannot write acceptance")?;
        tmp.persist_noclobber(path)
            .map_err(|_| "An existing EULA file needs manual review")?;
        Ok(())
    }

    pub fn save_launch(&self, settings: Launch) -> Result<()> {
        self.preferences(|run| settings.save(run))
    }

    fn astra_required(&self) -> bool {
        self.root.join("controller/run/astra-designs-only").exists()
    }

    pub fn studio_model(&self, slot: &str) -> Result<String> {
        if self.astra_required() || self.session()?.plan.as_ref().is_some_and(|p| p.design_only) {
            return Err("Request agent designs through Messages with Astra");
        }
        files::layout(&self.root)?;
        Launch::load(&self.root.join("server/run"))?.studio_model(slot)
    }

    pub fn save_rules(&self, settings: rules::Rules) -> Result<()> {
        self.preferences(|run| settings.save(run))
    }

    pub fn save_maintenance(&self, settings: Maintenance) -> Result<()> {
        self.preferences(|run| settings.save(run))
    }

    pub fn read_schematic(&self, name: &str) -> Result<Vec<u8>> {
        files::layout(&self.root)?;
        crate::blueprint::read_schematic(&self.root.join("server/run"), name)
    }

    pub fn import_blueprint(&self, file: crate::blueprint::Import) -> Result<String> {
        let session = self.session()?;
        if self.closing.load(Ordering::SeqCst)
            || (session.active() && session.phase() != Phase::Running)
        {
            return Err("Wait for the server to finish starting or stopping");
        }
        let run = self.root.join("server/run");
        files::ensure(&run)?;
        // A managed launch already owns this installation. Offline imports must take the same locks.
        let _offline = if session.active() {
            None
        } else {
            Some((files::lock_desktop(&run)?, files::lock_world(&run)?))
        };
        file.save(&run)
    }

    pub fn background(&self) -> bool {
        !self.closing.load(Ordering::SeqCst)
            && files::layout(&self.root).is_ok()
            && Maintenance::load(&self.root.join("server/run"))
                .is_ok_and(|settings| settings.background)
    }

    fn preferences(&self, save: impl FnOnce(&Path) -> Result<()>) -> Result<()> {
        let session = self.session()?;
        if session.active() || self.closing.load(Ordering::SeqCst) {
            return Err("Stop the server to change desktop preferences");
        }
        let run = self.root.join("server/run");
        files::ensure(&run)?;
        let _guard = files::lock_desktop(&run)?;
        let _world = files::lock_world(&run)?;
        save(&run)
    }

    fn session(&self) -> Result<MutexGuard<'_, Session>> {
        files::layout(&self.root)?;
        let mut current = self
            .current
            .try_lock()
            .map_err(|_| "Another desktop operation is in progress")?;
        current.reap()?;
        Ok(current)
    }

    fn controller_built(&self) -> bool {
        files::directory(&self.code().join("controller/build"))
            && files::directory(&self.code().join("controller/build/src"))
            && files::regular(&self.code().join(CLI))
    }

    fn node_command(&self) -> Result<Command> {
        let mut command = match &self.package {
            Some(Ok(install)) => Command::new(install.node()),
            Some(Err(error)) => return Err(error),
            None => Command::new("node"),
        };
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            command.creation_flags(0x08000000);
        }
        command.current_dir(self.code());
        child_environment(&mut command);
        Ok(command)
    }

    pub fn plan_account(&self, action: plan::Action) -> Result<plan::Summary> {
        self.with_account(|cmd| plan::account(cmd, action, || self.closing.load(Ordering::SeqCst)))
    }

    pub fn studio_draft(&self, draft: plan::Draft) -> Result<String> {
        self.with_account(|cmd| plan::draft(cmd, draft, || self.closing.load(Ordering::SeqCst)))
    }

    fn with_account<T>(&self, run: impl FnOnce(Command) -> Result<T>) -> Result<T> {
        let _guard = self
            .account
            .try_lock()
            .map_err(|_| "Finish the current account request first")?;
        if self.session()?.plan.is_some() || self.closing.load(Ordering::SeqCst) {
            return Err("Stop the plan session before changing accounts");
        }
        run(self.node_command()?)
    }

    pub fn start(&self) -> Result<()> {
        self.start_with_plan(None)
    }

    pub fn start_with_plan(&self, options: Option<plan::Launch>) -> Result<()> {
        let _guard = if options.is_some() {
            Some(
                self.account
                    .try_lock()
                    .map_err(|_| "Finish the current account request first")?,
            )
        } else {
            None
        };
        let mut session = self.session()?;
        if session.active() || self.closing.load(Ordering::SeqCst) {
            return Err("Launcher already active or closing");
        }
        if let Some(error) = self.prerequisite_error() {
            return Err(error);
        }
        if !files::eula(&self.root.join(EULA)) {
            return Err(
                "Read the Minecraft EULA and accept it for this installation before launching",
            );
        }
        if !self.controller_built() {
            return Err("Build the TypeScript controller before launching");
        }
        let run = self.root.join("server/run");
        let guard = files::lock_desktop(&run)?;
        files::lock_world(&run)?;
        let maintenance = Maintenance::load(&run)?;
        let mut command = self.node_command()?;
        let plan = match options {
            Some(options) => Some(options.apply(&mut command)?),
            None => {
                command.args([CLI, "dev"]);
                None
            }
        };
        command
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        Launch::load(&run)?.apply(&mut command)?;
        let mut upgraded = false;
        if let Some(Ok(install)) = &self.package {
            install.configure(&mut command, &self.root)?;
            upgraded = upgrade::prepare(&self.root, &guard, env!("OLYMPUS_MANIFEST_SHA256"))?;
            if self.closing.load(Ordering::SeqCst) {
                return Err("Launch cancelled while closing");
            }
        }
        let marker = files::mark_session(&run)?;
        let mut process = command.spawn().map_err(|_| {
            let _ = files::clear_session(&marker);
            if self.package.is_some() {
                "Cannot start bundled Node. Check application permissions or reinstall"
            } else {
                "Cannot launch Node 24 from PATH"
            }
        })?;
        let output = Arc::new(Mutex::new(Output::default()));
        if let Some(pipe) = process.stdout.take() {
            watch(pipe, output.clone());
        }
        if let Some(pipe) = process.stderr.take() {
            watch(pipe, output.clone());
        }
        *session = Session {
            process: Some(process),
            guard: Some(guard),
            marker: Some(marker),
            backup_after_exit: maintenance
                .backup_on_stop
                .then(|| (self.root.clone(), maintenance.keep_automatic)),
            checkpoint: None,
            output,
            plan,
            started_at: Some(millis()),
            ..Session::default()
        };
        if upgraded {
            session.log("Verified pre-upgrade backup saved");
        }
        session.log("Controller process started");
        Ok(())
    }

    /// Native monitoring runs independently of webview polling, including when it is hidden.
    pub fn monitor(self: &Arc<Self>) {
        let owner = Arc::downgrade(self);
        thread::spawn(move || {
            loop {
                thread::sleep(Duration::from_secs(1));
                let Some(host) = owner.upgrade() else { break };
                if let Ok(mut current) = host.current.try_lock()
                    && (current.reap().is_err() || !current.active())
                {
                    break;
                }
            }
        });
    }

    pub fn stop(&self) -> Result<()> {
        // A concurrent status read must never cause a shutdown request to be discarded.
        let mut session = self
            .current
            .lock()
            .map_err(|_| "Launcher state unavailable")?;
        session.reap()?;
        session.stop()
    }

    pub fn action(&self, action: Action) -> Result<()> {
        let urgent = action.urgent();
        let mut session = if urgent {
            let mut current = self
                .current
                .lock()
                .map_err(|_| "Launcher state unavailable")?;
            current.reap()?;
            current
        } else {
            self.session()?
        };
        if session.phase() != Phase::Running || self.closing.load(Ordering::SeqCst) {
            return Err("Managed server is not ready");
        }
        if !urgent
            && session
                .last_action
                .is_some_and(|t| t.elapsed() < Duration::from_millis(125))
        {
            return Err("Too many actions. Retry shortly");
        }
        let line = action.line()?;
        session.write(&line)?;
        session.last_action = Some(Instant::now());
        session.log("Management request delivered to launcher");
        Ok(())
    }

    // Separate from periodic server telemetry. Only a waiting private conversation
    // polls this small file, and only during the same managed server launch.
    pub fn inbox(&self, world: &str) -> Result<Option<Value>> {
        let session = self.session()?;
        if session.phase() != Phase::Running || self.closing.load(Ordering::SeqCst) {
            return Ok(None);
        }
        let started_at = session.started_at;
        drop(session);
        Ok(started_at.and_then(|start| {
            read_replies(
                &self.root.join("server/run/olympus-inbox.json"),
                start,
                world,
            )
        }))
    }

    fn stopped_for_backup(&self) -> Result<MutexGuard<'_, Session>> {
        let session = self.session()?;
        if session.active() || self.closing.load(Ordering::SeqCst) {
            return Err("Stop the managed server before changing backups");
        }
        Ok(session)
    }

    pub fn backup(&self) -> Result<Backup> {
        let session = self.stopped_for_backup()?;
        let snapshot = backup::offline(&self.root)?;
        session.log("Backup verified");
        Ok(snapshot)
    }

    pub fn restore(&self, id: &str) -> Result<backup::Restore> {
        let session = self.stopped_for_backup()?;
        let restored = backup::restore(&self.root, id)?;
        session.log(match (&restored.rollback, &restored.retained) {
            (Some(_), None) => "Backup restored. Rollback copy verified",
            (Some(_), Some(_)) => "Backup restored. Rollback verified. Temporary files remain",
            (None, Some(_)) => "Backup restored. Incomplete previous data retained for recovery",
            (None, None) => "Backup restored into an empty world directory",
        });
        Ok(restored)
    }

    pub fn status(&self) -> Result<ServerStatus> {
        let session = self.session()?;
        let run = self.root.join("server/run");
        let mut phase = session.phase();
        let mut prerequisite_error = self.prerequisite_error();
        if !session.active() && files::directory(&run) {
            match files::lock_desktop(&run).and_then(|_guard| files::lock_world(&run)) {
                Ok(_) => (),
                Err(files::DESKTOP_BUSY | files::WORLD_BUSY) => phase = Phase::External,
                Err(files::INTERRUPTED) => {
                    prerequisite_error = Some(files::INTERRUPTED);
                    if phase != Phase::Failed {
                        phase = Phase::External;
                    }
                }
                Err(error) => return Err(error),
            }
        }
        let logs = session
            .output
            .lock()
            .map_err(|_| "Unavailable log buffer")?
            .entries
            .iter()
            .map(|s| s.to_string())
            .collect();
        let snapshot = self.root.join(SNAPSHOT);
        let live = match phase {
            Phase::Running | Phase::External => fresh_snapshot(&snapshot, session.started_at),
            _ => None,
        };
        let memory = live.as_ref().and_then(|frame| {
            fresh_memory(&self.root, session.started_at, frame["worldId"].as_str()?)
        });
        let eula = self.root.join(EULA);
        let config = run.join("config/olympus.properties");
        let roster = if run.join("config").exists() && !files::directory(&run.join("config")) {
            vec![]
        } else if config.exists() {
            files::read(&config, 32_768)
                .and_then(|raw| actions::roster(&raw).ok())
                .unwrap_or_default()
        } else {
            actions::roster("")?
        };
        let digest = env!("OLYMPUS_MANIFEST_SHA256");
        Ok(ServerStatus {
            app_version: env!("CARGO_PKG_VERSION"),
            runtime_id: &digest[..digest.len().min(12)],
            upgrade_pending: self.package.is_some()
                && !session.active()
                && upgrade::pending(&self.root, digest),
            rules: rules::load(&run),
            phase,
            pid: session.process.as_ref().map(Child::id),
            plan: session.plan.clone(),
            require_astra: self.astra_required() || session.plan.as_ref().is_some_and(|p| p.design_only),
            started_at: session.started_at,
            exit_code: session.exit_code,
            eula_path: eula.to_string_lossy().into_owned(),
            eula_accepted: files::eula(&eula),
            packaged: self.package.is_some(),
            prerequisite_error,
            launch: Launch::load(&run)?,
            maintenance: Maintenance::load(&run)?,
            disk_free_bytes: files::disk_free(&self.root),
            blueprint_files: actions::blueprints(&run),
            controller_built: self.controller_built(),
            roster,
            logs,
            live,
            memory,
            backups: backup::list(&self.root),
            metrics: self
                .samples
                .lock()
                .ok()
                .and_then(|mut samples| samples.as_mut()?.refresh()),
        })
    }

    pub fn begin_close(&self) -> bool {
        !self.closing.swap(true, Ordering::SeqCst)
    }

    pub fn wait_for_exit(&self) -> bool {
        let deadline = Instant::now() + Duration::from_secs(90);
        loop {
            if let Ok(mut session) = self.current.lock() {
                let _ = session.reap();
                if !session.active() {
                    if std::mem::take(&mut session.backup_error) {
                        session.log("Check the backup error before closing again");
                        self.closing.store(false, Ordering::SeqCst);
                        return false;
                    }
                    return true;
                }
                let _ = session.stop();
                if Instant::now() >= deadline {
                    session.log("Shutdown pending. Check the server before closing again");
                    self.closing.store(false, Ordering::SeqCst);
                    return false;
                }
            } else {
                return false;
            }
            thread::sleep(Duration::from_millis(150));
        }
    }
}

fn fresh_snapshot(path: &Path, started: Option<u64>) -> Option<Value> {
    fresh_json(path, started, 15, 8 * 1024 * 1024)
}

fn read_replies(path: &Path, start: u64, world: &str) -> Option<Value> {
    // Forty replies, some of them drawings of up to 48,000 characters.
    let page = fresh_json(path, Some(start), 180, 2 * 1024 * 1024)?;
    let timestamp = page["timestamp"].as_u64()?;
    let replies = page["replies"].as_array()?;
    if page["version"] != 1
        || page["worldId"] != world
        || timestamp < start
        || millis().checked_sub(timestamp)? > 180_000
        || replies.len() > 40
        || replies
            .iter()
            .any(|reply| reply["timestamp"].as_u64().is_none_or(|sent| sent < start))
    {
        return None;
    }
    Some(page)
}

fn fresh_memory(root: &Path, started: Option<u64>, world: &str) -> Option<Value> {
    let controller = root.join("controller");
    let data = controller.join("run");
    if !files::directory(&controller) || !files::directory(&data) {
        return None;
    }
    let memory = fresh_json(&data.join("olympus-memory.json"), started, 10, 256 * 1024)?;
    let timestamp = memory["timestamp"].as_u64()?;
    (memory["worldId"] == world
        && millis().checked_sub(timestamp)? <= 10_000
        && started.is_none_or(|start| timestamp >= start))
    .then_some(memory)
}

fn fresh_json(path: &Path, started: Option<u64>, age: u64, limit: u64) -> Option<Value> {
    if !files::regular(path) {
        return None;
    }
    let modified = fs::metadata(path).ok()?.modified().ok()?;
    let timestamp = modified.duration_since(UNIX_EPOCH).ok()?.as_millis() as u64;
    if modified.elapsed().ok()? > Duration::from_secs(age)
        || started.is_some_and(|start| timestamp < start)
    {
        return None;
    }
    serde_json::from_str(&files::read(path, limit)?).ok()
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn replies_do_not_cross_world_or_launcher_boundaries() {
        let root = TempDir::new().unwrap();
        let path = root.path().join("olympus-inbox.json");
        let started = millis() - 1000;
        let write = |ts, count| {
            std::fs::write(
                &path,
                serde_json::json!({"worldId":"example","version":1,"timestamp":millis(),
                "replies":vec![serde_json::json!({"timestamp":ts}); count]})
                .to_string(),
            )
            .unwrap()
        };
        write(started, 1);
        assert!(read_replies(&path, started, "example").is_some());
        assert!(read_replies(&path, started, "other").is_none());
        write(started - 1, 1);
        assert!(read_replies(&path, started, "example").is_none());
        write(started, 41);
        assert!(read_replies(&path, started, "example").is_none());
    }

    // A fixed, isolated stdin consumer exercises the launcher contract without running Minecraft.
    fn fixture() -> TempDir {
        let root = TempDir::new().unwrap();
        for path in ["controller/build/src", "server/run"] {
            fs::create_dir_all(root.path().join(path)).unwrap();
        }
        fs::write(
            root.path().join(CLI),
            r#"
          const fs = require('node:fs');
          require('node:readline').createInterface({input:process.stdin}).on('line', line=>{
            fs.appendFileSync('received.txt',line+'\n');
            if(line==='stop') process.exit(0);
          });
          console.log('credential=secret-test-value');
          console.log('[01:02:03] [Server thread/INFO]: Done (0.33s)! For help, type "help"');
        "#,
        )
        .unwrap();
        root
    }

    fn until(host: &Host, phase: Phase) -> ServerStatus {
        let until = Instant::now() + Duration::from_secs(5);
        loop {
            let status = host.status().unwrap();
            if status.phase == phase {
                return status;
            }
            assert!(
                Instant::now() < until,
                "waiting for {phase:?}, saw {:?}",
                status.phase
            );
            thread::sleep(Duration::from_millis(30));
        }
    }

    #[test]
    fn child_inherits_only_explicit_operating_system_settings() {
        let mut cmd = Command::new("node");
        let excluded = [
            "OLYMPUS_PAID_SERVICES",
            "OLYMPUS_PROVIDERS_FILE",
            "OLYMPUS_INSTANCE_DIR",
            "FOO_SESSION",
            "SECRET_STORAGE",
            "NODE_PATH",
            "NODE_OPTIONS",
            "JAVA_TOOL_OPTIONS",
            "DB_PASSWORD",
            "API_TOKEN",
            "SSH_AUTH_SOCK",
            "HTTP_PROXY",
            "DYLD_INSERT_LIBRARIES",
        ];
        for key in excluded {
            cmd.env(key, "test");
        }
        child_environment(&mut cmd);
        assert!(
            cmd.get_envs()
                .all(|(name, _)| !excluded.contains(&name.to_str().unwrap()))
        );
        assert!(
            cmd.get_envs()
                .any(|(name, _)| name.eq_ignore_ascii_case("PATH"))
        );
    }

    #[test]
    fn launch_wait_for_ready_issue_typed_input_shutdown_and_reap() {
        let root = fixture();
        let host = Host::new(root.path().to_path_buf());
        assert!(!host.status().unwrap().eula_accepted);
        assert!(host.start().is_err());
        fs::write(root.path().join(EULA), "eula=true\neula=false\n").unwrap();
        assert!(host.start().is_err());
        fs::write(root.path().join(EULA), "# Disposable fixture\neula=true\n").unwrap();
        assert!(host.action(Action::List {}).is_err());
        host.start().unwrap();
        assert!(host.start().is_err());
        let ready = until(&host, Phase::Running);
        assert!(ready.pid.is_some());
        assert!(ready.started_at.is_some());
        assert!(ready.live.is_none());
        assert!(!ready.logs.join(" ").contains("secret"));
        assert!(host.backup().is_err());
        fs::write(root.path().join(SNAPSHOT), r#"{"hello":"world"}"#).unwrap();
        assert_eq!(host.status().unwrap().live.unwrap()["hello"], "world");
        let observer = Host::new(root.path().to_path_buf());
        assert_eq!(observer.status().unwrap().phase, Phase::External);
        assert!(observer.start().is_err());
        assert!(observer.action(Action::StopAll {}).is_err());
        host.action(Action::Spawn {
            agent: "Atlas".to_string(),
        })
        .unwrap();
        host.action(Action::StopAll {}).unwrap();
        host.stop().unwrap();
        let stopped = until(&host, Phase::Stopped);
        assert_eq!(stopped.exit_code, Some(0));
        assert!(stopped.pid.is_none() && stopped.live.is_none());
        assert_eq!(
            fs::read_to_string(root.path().join("received.txt")).unwrap(),
            "olympus spawn Atlas\nolympus stop\nstop\n"
        );
        host.start().unwrap();
        assert!(host.begin_close());
        assert!(!host.begin_close());
        assert!(host.wait_for_exit());
        assert!(host.start().is_err());
    }

    #[test]
    fn background_monitor_saves_one_opt_in_checkpoint_without_ui_polling() {
        let root = fixture();
        let host = Arc::new(Host::new(root.path().to_path_buf()));
        assert!(!host.background());
        let initial = host.status().unwrap();
        assert_eq!(initial.maintenance, Maintenance::default());
        assert!(initial.disk_free_bytes.is_some_and(|n| n > 0));
        let enabled = Maintenance {
            backup_on_stop: true,
            background: true,
            keep_automatic: 0,
        };
        host.save_maintenance(enabled).unwrap();
        assert!(host.background());
        assert_eq!(host.status().unwrap().maintenance, enabled);
        fs::write(root.path().join(EULA), "eula=true").unwrap();
        let world = root.path().join("server/run/world");
        fs::create_dir(&world).unwrap();
        fs::write(world.join("level.dat"), b"saved-world").unwrap();
        host.start().unwrap();
        until(&host, Phase::Running);
        host.monitor();
        assert!(host.save_maintenance(Maintenance::default()).is_err());
        host.stop().unwrap();
        // Only inspect files, since a status call would reap the process itself.
        let deadline = Instant::now() + Duration::from_secs(8);
        while backup::list(root.path()).is_empty() {
            assert!(Instant::now() < deadline);
            thread::sleep(Duration::from_millis(40));
        }
        let done = until(&host, Phase::Stopped);
        assert!(done.logs.iter().any(|s| s == "Automatic backup verified"));
        assert_eq!(done.backups.len(), 1);
        host.save_maintenance(Maintenance::default()).unwrap();
        host.start().unwrap();
        until(&host, Phase::Running);
        host.stop().unwrap();
        assert!(host.wait_for_exit());
        assert_eq!(host.status().unwrap().backups.len(), 1);
    }

    #[test]
    fn launcher_failures_surface_without_raw_logs() {
        let root = fixture();
        fs::write(root.path().join(EULA), "eula=true").unwrap();
        fs::write(
            root.path().join(CLI),
            "console.error('password');process.exit(19)",
        )
        .unwrap();
        let host = Host::new(root.path().to_path_buf());
        host.save_maintenance(Maintenance {
            backup_on_stop: true,
            background: false,
            keep_automatic: 0,
        })
        .unwrap();
        host.start().unwrap();
        let failed = until(&host, Phase::Failed);
        assert_eq!(failed.exit_code, Some(19));
        assert!(failed.pid.is_none());
        assert!(!failed.logs.join(" ").contains("password"));
        assert!(!failed.logs.join(" ").contains("backup"));
        assert_eq!(failed.prerequisite_error, Some(files::INTERRUPTED));
        let another = Host::new(root.path().to_path_buf());
        assert_eq!(another.status().unwrap().phase, Phase::External);
        assert_eq!(another.start().unwrap_err(), files::INTERRUPTED);
        assert_eq!(
            another
                .save_maintenance(Maintenance::default())
                .unwrap_err(),
            files::INTERRUPTED
        );
        assert_eq!(another.backup().unwrap_err(), files::INTERRUPTED);
    }

    #[test]
    fn ordinary_gradle_startup_failure_can_be_retried_without_recovery() {
        let root = fixture();
        fs::write(root.path().join(EULA), "eula=true").unwrap();
        fs::write(
            root.path().join(CLI),
            "console.error('BUILD FAILED');setTimeout(()=>process.exit(1),50)",
        )
        .unwrap();
        let host = Host::new(root.path().to_path_buf());
        host.start().unwrap();
        let failed = until(&host, Phase::Failed);
        assert_eq!(failed.prerequisite_error, None);
        assert!(host.save_maintenance(Maintenance::default()).is_ok());
    }

    #[test]
    fn failed_automatic_backup_surfaces_before_quit() {
        let root = fixture();
        fs::write(root.path().join(EULA), "eula=true").unwrap();
        let host = Host::new(root.path().to_path_buf());
        host.save_maintenance(Maintenance {
            backup_on_stop: true,
            background: false,
            keep_automatic: 0,
        })
        .unwrap();
        host.start().unwrap();
        until(&host, Phase::Running);
        assert!(host.begin_close());
        assert!(!host.wait_for_exit());
        let stopped = host.status().unwrap();
        assert_eq!(stopped.phase, Phase::Stopped);
        assert!(
            stopped
                .logs
                .iter()
                .any(|entry| entry == "Automatic backup failed")
        );
        assert!(host.begin_close());
        assert!(host.wait_for_exit());
    }

    #[test]
    fn published_memory_is_bounded_fresh_and_from_the_current_session() {
        let root = fixture();
        let data = root.path().join("controller/run");
        fs::create_dir(&data).unwrap();
        let path = data.join("olympus-memory.json");
        let sample = serde_json::json!({"worldId":"active", "test": true, "timestamp": millis()});
        fs::write(&path, sample.to_string()).unwrap();
        assert_eq!(
            fresh_memory(root.path(), None, "active").unwrap()["test"],
            true
        );
        assert!(fresh_memory(root.path(), None, "other").is_none());
        assert!(fresh_memory(root.path(), Some(millis() + 1_000), "active").is_none());
        let old = std::time::SystemTime::now() - Duration::from_secs(11);
        fs::File::options()
            .write(true)
            .open(&path)
            .unwrap()
            .set_modified(old)
            .unwrap();
        assert!(fresh_memory(root.path(), None, "active").is_none());
        fs::write(&path, format!("{}{{}}", " ".repeat(256 * 1024))).unwrap();
        assert!(fresh_memory(root.path(), None, "active").is_none());
    }

    #[test]
    fn bounded_live_data_log_buffer_and_freshness() {
        let root = fixture();
        let file = root.path().join(SNAPSHOT);
        for raw in ["{".to_string(), " ".repeat(8 * 1024 * 1024) + "{}"] {
            fs::write(&file, raw).unwrap();
            assert!(fresh_snapshot(&file, None).is_none());
        }
        fs::write(&file, "{}").unwrap();
        assert!(fresh_snapshot(&file, Some(millis() + 10_000)).is_none());
        let mut output = Output::default();
        for _ in 0..200 {
            output.line("BUILD FAILED secret");
        }
        assert_eq!(output.entries.len(), MAX_LINES);
        assert!(!output.entries.iter().any(|s| s.contains("secret")));
        output.line("[12:00] [Server thread/INFO]: <Player> Done (3s)! For help, type \"help\"");
        assert!(!output.ready);
    }
}

#[cfg(test)]
#[path = "integration.rs"]
mod integration;
