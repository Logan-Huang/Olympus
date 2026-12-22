#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod actions;
mod backup;
mod blueprint;
mod files;
mod gpu;
mod package;
mod plan;
mod rules;
mod runtime;
mod schematic;
mod settings;
mod studio;
mod textures;
mod upgrade;

use actions::Action;
use backup::Backup;
use runtime::{Host, ServerStatus};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};
use tauri::{Manager, RunEvent, State, WindowEvent};
use tauri::{
    menu::{Menu, MenuItem},
    tray::TrayIconBuilder,
};

type Result<T> = std::result::Result<T, &'static str>;
type Managed<'a> = State<'a, Arc<Host>>;

fn millis() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}

#[tauri::command(async)]
fn save_maintenance(host: Managed<'_>, settings: settings::Maintenance) -> Result<()> {
    host.save_maintenance(settings)
}

#[tauri::command(async)]
fn save_rules(host: Managed<'_>, settings: rules::Rules) -> Result<()> {
    host.save_rules(settings)
}

#[tauri::command(async)]
fn save_launch(host: Managed<'_>, settings: settings::Launch) -> Result<()> {
    host.save_launch(settings)
}
#[tauri::command]
async fn list_local_models() -> Result<Vec<String>> {
    tauri::async_runtime::spawn_blocking(settings::list_models)
        .await
        .map_err(|_| "Local model probe failed")?
}
#[tauri::command(async)]
fn open_eula() -> Result<()> {
    tauri_plugin_opener::open_url("https://www.minecraft.net/en-us/eula", None::<String>)
        .map_err(|_| "Could not open the Minecraft EULA in your system browser")
}

#[tauri::command(async)]
fn open_dependency(name: String) -> Result<()> {
    let url = match name.as_str() {
        "usage" => "https://chatgpt.com/settings/usage",
        "jdk" => "https://adoptium.net/temurin/releases/?version=25",
        "ollama" => "https://ollama.com/download",
        _ => return Err("Unknown dependency"),
    };
    tauri_plugin_opener::open_url(url, None::<String>)
        .map_err(|_| "Could not open the download page in your system browser")
}
#[tauri::command(async)]
fn accept_eula(host: Managed<'_>, accepted: bool) -> Result<()> {
    host.accept_eula(accepted)
}

#[tauri::command(async)]
fn server_status(host: Managed<'_>) -> Result<ServerStatus> {
    host.status()
}
#[tauri::command(async)]
fn plan_account(host: Managed<'_>, action: plan::Action) -> Result<plan::Summary> {
    host.plan_account(action)
}
#[tauri::command(async)]
fn studio_draft(host: Managed<'_>, draft: plan::Draft) -> Result<String> {
    host.studio_draft(draft)
}
#[tauri::command(async)]
fn start_server(host: Managed<'_>, plan: Option<plan::Launch>) -> Result<()> {
    if let Some(options) = plan {
        host.start_with_plan(Some(options))?;
    } else {
        host.start()?;
    }
    host.inner().monitor();
    Ok(())
}
#[tauri::command(async)]
fn stop_server(host: Managed<'_>) -> Result<()> {
    host.stop()
}
#[tauri::command(async)]
fn send_action(host: Managed<'_>, action: Action) -> Result<()> {
    host.action(action)
}

#[tauri::command(async)]
fn import_blueprint(host: Managed<'_>, name: String, data: String) -> Result<String> {
    host.import_blueprint(blueprint::Import::decode(&name, &data)?)
}

#[tauri::command(async)]
fn read_schematic(host: Managed<'_>, name: String) -> Result<tauri::ipc::Response> {
    host.read_schematic(&name).map(tauri::ipc::Response::new)
}

#[tauri::command(async)]
fn read_inbox(host: Managed<'_>, world: String) -> Result<Option<serde_json::Value>> {
    host.inbox(&world)
}

#[tauri::command]
async fn backup_world(host: Managed<'_>) -> Result<Backup> {
    let host = host.inner().clone();
    tauri::async_runtime::spawn_blocking(move || host.backup())
        .await
        .map_err(|_| "Backup operation failed")?
}

#[tauri::command]
async fn restore_world(host: Managed<'_>, id: String) -> Result<backup::Restore> {
    let host = host.inner().clone();
    tauri::async_runtime::spawn_blocking(move || host.restore(&id))
        .await
        .map_err(|_| "Restore operation failed")?
}

fn close(app: &tauri::AppHandle) {
    let host = app.state::<Arc<Host>>().inner().clone();
    if host.begin_close() {
        let handle = app.clone();
        std::thread::spawn(move || {
            if host.wait_for_exit() {
                handle.exit(0);
            } else {
                restore_window(&handle);
            }
        });
    }
}

fn restore_window(app: &tauri::AppHandle) {
    if let Some(main) = app.get_webview_window("main")
        && main.show().is_ok()
    {
        let _ = main.unminimize();
        let _ = main.set_focus();
        if let Some(tray) = app.tray_by_id("olympus") {
            let _ = tray.set_visible(false);
        }
    }
}

/// Only allow hiding if the user opted in and the OS accepted a recovery menu.
fn tray(app: &tauri::AppHandle) -> tauri::Result<()> {
    if let Some(tray) = app.tray_by_id("olympus") {
        return tray.set_visible(true);
    }
    let open = MenuItem::with_id(app, "open-olympus", "Open Olympus", true, None::<&str>)?;
    let quit = MenuItem::with_id(
        app,
        "stop-and-quit",
        "Stop server and quit Olympus",
        true,
        None::<&str>,
    )?;
    let menu = Menu::with_items(app, &[&open, &quit])?;
    let icon = app
        .default_window_icon()
        .ok_or_else(|| std::io::Error::other("Missing Olympus icon"))?;
    TrayIconBuilder::with_id("olympus")
        .icon(icon.clone())
        .tooltip("Olympus")
        .menu(&menu)
        .show_menu_on_left_click(true)
        .on_menu_event(|app, action| match action.id.as_ref() {
            "open-olympus" => restore_window(app),
            "stop-and-quit" => {
                restore_window(app);
                close(app)
            }
            _ => {}
        })
        .build(app)?;
    Ok(())
}

fn main() {
    tauri::Builder::default()
        .setup(|app| {
            let host = if cfg!(feature = "packaged") {
                let root = app.path().app_local_data_dir()?;
                let resources = app.path().resource_dir()?.join("runtime");
                Host::packaged(root, &resources)
            } else {
                Host::new(files::repo()?)
            };
            host.enable_counters();
            app.manage(Arc::new(host));
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            save_maintenance,
            save_rules,
            save_launch,
            list_local_models,
            studio::studio_brief,
            textures::installed_textures,
            schematic::save_schematic,
            import_blueprint,
            read_schematic,
            open_eula,
            open_dependency,
            accept_eula,
            server_status,
            plan_account,
            studio_draft,
            start_server,
            stop_server,
            send_action,
            read_inbox,
            backup_world,
            restore_world
        ])
        .build(tauri::generate_context!())
        .expect("Olympus desktop initialization failed")
        .run(|app, event| match event {
            RunEvent::WindowEvent {
                event: WindowEvent::CloseRequested { api, .. },
                ..
            } => {
                api.prevent_close();
                if app.state::<Arc<Host>>().background() {
                    if tray(app).is_ok()
                        && let Some(main) = app.get_webview_window("main")
                    {
                        let _ = main.hide();
                    }
                } else {
                    close(app);
                }
            }
            #[cfg(target_os = "macos")]
            RunEvent::Reopen { .. } => restore_window(app),
            RunEvent::ExitRequested {
                api, code: None, ..
            } => {
                api.prevent_exit();
                close(app);
            }
            _ => {}
        });
}
