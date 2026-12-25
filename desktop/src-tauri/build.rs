use sha2::{Digest, Sha256};

fn main() {
    let mut stamp = String::from("dev");
    if std::env::var_os("CARGO_FEATURE_PACKAGED").is_some() {
        use std::fmt::Write;
        const MANIFEST: &str = "target/olympus/runtime/manifest.json";
        println!("cargo:rerun-if-changed={MANIFEST}");
        let raw = std::fs::read(MANIFEST).expect("Run node distribution/prepare-runtime.mjs first");
        stamp.clear();
        for byte in Sha256::digest(raw) {
            write!(stamp, "{byte:02x}").unwrap();
        }
    }
    println!("cargo:rustc-env=OLYMPUS_MANIFEST_SHA256={stamp}");
    let manifest = tauri_build::AppManifest::new().commands(&[
        "save_launch",
        "save_maintenance",
        "save_rules",
        "list_local_models",
        "installed_textures",
        "studio_brief",
        "studio_draft",
        "save_schematic",
        "import_blueprint",
        "read_schematic",
        "open_eula",
        "open_dependency",
        "accept_eula",
        "server_status",
        "plan_account",
        "start_server",
        "stop_server",
        "send_action",
        "read_inbox",
        "backup_world",
        "restore_world",
    ]);
    tauri_build::try_build(tauri_build::Attributes::new().app_manifest(manifest))
        .expect("Failed to configure Olympus desktop capabilities");
}
