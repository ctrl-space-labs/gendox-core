// Exercise a disposable copy, never the developer's CLI or settings.
use std::{fs, path::Path, process::Command};

fn install(root: &Path, channel: &str) -> Command {
    let bin = root.join(channel);
    fs::create_dir(&bin).unwrap();
    let exe = bin.join(format!("gendox{}", std::env::consts::EXE_SUFFIX));
    fs::copy(env!("CARGO_BIN_EXE_gendox"), &exe).unwrap();
    fs::write(
        bin.join(".gendox-install"),
        format!("{} {channel}\n", env!("CARGO_PKG_VERSION")),
    )
    .unwrap();
    let session = serde_json::json!({
        "server": "https://example.org/", "token_endpoint": "https://example.org/token",
        "client_id": "test", "access_token": "fixture", "expires_at": 0
    });
    fs::write(root.join("cli-credentials.json"), session.to_string()).unwrap();
    fs::write(root.join("folders.json"), "shared").unwrap();
    let mut cli = Command::new(exe);
    cli.env("GENDOX_CONFIG_DIR", root)
        .env_remove("GENDOX_TOKEN");
    cli
}

fn job(root: &Path, state: &str) -> std::path::PathBuf {
    let id = uuid::Uuid::new_v4().to_string();
    let dir = root.join("jobs").join(&id);
    fs::create_dir_all(&dir).unwrap();
    let record = serde_json::json!({"id": id, "server":"test", "message":"fixture", "state":state,
        "pid":1, "startedAt":1, "updatedAt": u64::MAX});
    fs::write(dir.join("job.json"), record.to_string()).unwrap();
    fs::write(dir.join("events.jsonl"), "private").unwrap();
    dir
}

#[test]
fn logout_only_removes_the_cli_session() {
    let tmp = tempfile::tempdir().unwrap();
    let root = tmp.path();
    let mut cli = install(root, "stable");
    fs::write(root.join("cli-server.json"), "keep").unwrap();
    assert!(cli.arg("logout").status().unwrap().success());
    assert!(!root.join("cli-credentials.json").exists());
    assert!(root.join("cli-server.json").exists());
    assert!(root.join("stable/.gendox-install").exists());
}

#[test]
fn uninstall_leaves_the_other_installation_signed_in_with_its_jobs() {
    let tmp = tempfile::tempdir().unwrap();
    let root = tmp.path();
    let stable = install(root, "stable");
    let mut alpha = install(root, "alpha");
    let active = job(root, "working");
    let result = alpha.arg("uninstall").output().unwrap();
    assert!(result.status.success());
    assert!(String::from_utf8_lossy(&result.stdout).contains("credentials"));
    assert!(!Path::new(alpha.get_program()).exists());
    assert!(!root.join("alpha/.gendox-install").exists());
    assert!(Path::new(stable.get_program()).exists());
    assert!(root.join("stable/.gendox-install").exists());
    assert!(root.join("cli-credentials.json").exists());
    assert!(active.join("events.jsonl").exists());
}

#[test]
fn normal_uninstall_does_not_open_or_create_a_settings_folder() {
    let tmp = tempfile::tempdir().unwrap();
    let mut cli = install(tmp.path(), "stable");
    let missing = tmp.path().join("no-settings");
    assert!(cli
        .env("GENDOX_CONFIG_DIR", &missing)
        .arg("uninstall")
        .output()
        .unwrap()
        .status
        .success());
    assert!(!missing.exists());
}

#[test]
fn only_purge_removes_cli_owned_data() {
    for purge in [false, true] {
        let tmp = tempfile::tempdir().unwrap();
        let root = tmp.path();
        let mut cli = install(root, "stable");
        let finished = job(root, "done");
        fs::write(root.join("jobs/notes.txt"), "keep").unwrap();
        fs::write(root.join("cli-server.json"), "last server").unwrap();
        let preferences = ["last-scope", "agent-models", "chat-modes"].map(|name| {
            let dir = root.join(name);
            fs::create_dir(&dir).unwrap();
            fs::write(dir.join("unrelated.json"), "keep").unwrap();
            let file = dir.join(format!("{}.json", "a".repeat(64)));
            fs::write(&file, "{}").unwrap();
            file
        });
        cli.arg("uninstall");
        if purge {
            cli.arg("--purge");
        }
        let result = cli.output().unwrap();
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
        assert!(!Path::new(cli.get_program()).exists());
        assert!(!root.join("stable/.gendox-install").exists());
        assert_eq!(root.join("cli-credentials.json").exists(), !purge);
        assert_eq!(finished.join("events.jsonl").exists(), !purge);
        assert!(root.join("jobs/notes.txt").exists());
        assert!(root.join("folders.json").exists());
        assert_eq!(root.join("cli-server.json").exists(), !purge);
        for file in preferences {
            assert_eq!(file.exists(), !purge);
            assert!(file.with_file_name("unrelated.json").exists());
        }
    }
}

#[test]
fn unmanaged_copies_and_active_jobs_block_purge_before_logout() {
    let tmp = tempfile::tempdir().unwrap();
    let root = tmp.path();
    let mut cli = install(root, "stable");
    cli.args(["uninstall", "--purge"]);
    let active = job(root, "working");
    assert!(!cli.output().unwrap().status.success());
    assert!(active.join("job.json").exists());
    fs::remove_dir_all(active).unwrap();
    fs::remove_file(root.join("stable/.gendox-install")).unwrap();
    assert!(!cli.output().unwrap().status.success());
    assert!(root.join("cli-credentials.json").exists());
    assert!(Path::new(cli.get_program()).exists());
}

#[cfg(unix)]
#[test]
fn purge_checks_for_linked_settings_before_logging_out() {
    let tmp = tempfile::tempdir().unwrap();
    let root = tmp.path();
    let mut cli = install(root, "stable");
    let finished = job(root, "done");
    std::os::unix::fs::symlink(root, root.join("chat-modes")).unwrap();
    assert!(!cli
        .args(["uninstall", "--purge"])
        .output()
        .unwrap()
        .status
        .success());
    assert!(finished.join("job.json").exists());
    assert!(root.join("cli-credentials.json").exists());
    assert!(Path::new(cli.get_program()).exists());
}
