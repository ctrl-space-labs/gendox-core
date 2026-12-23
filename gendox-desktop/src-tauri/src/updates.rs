//! Desktop updates always come from the public Gendox release, independent of the chat server.
use crate::{
    desktop,
    terminal::{self, TerminalState},
};
use semver::Version;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::{fs, sync::Mutex, time::Duration};
use tauri::{AppHandle, Manager, State, WebviewWindow};
use tauri_plugin_updater::{Update, UpdaterExt};

const RELEASES: &str = "https://github.com/ctrl-space-labs/gendox-core/releases/download";
const CHECK_INTERVAL: Duration = Duration::from_secs(6 * 60 * 60);

#[derive(Clone, Copy, Debug, PartialEq, Deserialize, Serialize)]
#[serde(rename_all = "lowercase")]
enum Channel {
    Stable,
    Beta,
    Alpha,
}

impl Channel {
    fn of(version: &Version) -> Option<Self> {
        if version.pre.is_empty() {
            return Some(Self::Stable);
        }
        let (name, number) = version.pre.as_str().split_once('.')?;
        number.parse::<u64>().ok()?;
        match name {
            "alpha" => Some(Self::Alpha),
            "beta" => Some(Self::Beta),
            _ => None,
        }
    }

    fn accepts(self, release: Channel) -> bool {
        self == Self::Alpha || release == Self::Stable || self == release
    }
}

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    draft: bool,
    prerelease: bool,
    assets: Vec<Asset>,
}
#[derive(Deserialize)]
struct Asset {
    name: String,
}

impl Release {
    fn candidate(&self, channel: Channel, platform: &str) -> Option<Version> {
        let version = Version::parse(self.tag_name.strip_prefix('v')?).ok()?;
        let kind = Channel::of(&version)?;
        if self.draft
            || !version.build.is_empty()
            || !channel.accepts(kind)
            || self.prerelease != (kind != Channel::Stable)
        {
            return None;
        }
        let prefix = format!("gendox-desktop-{version}-{platform}");
        let has = |name: &str| self.assets.iter().any(|a| a.name == name);
        (has("latest.json") && has(&format!("{prefix}.sig")) && has(&prefix)).then_some(version)
    }
}

fn platform() -> &'static str {
    match (std::env::consts::OS, std::env::consts::ARCH) {
        ("macos", _) => "macos-universal.app.tar.gz",
        ("windows", "aarch64") => "windows-arm64-setup.exe",
        ("windows", _) => "windows-x64-setup.exe",
        ("linux", "aarch64") => "linux-arm64.AppImage",
        _ => "linux-x64.AppImage",
    }
}

type Error = Box<dyn std::error::Error + Send + Sync>;

async fn discover(app: &AppHandle, channel: Channel) -> Result<Option<Update>, Error> {
    let client = reqwest::Client::builder()
        .user_agent("Gendox Desktop")
        .timeout(Duration::from_secs(20))
        .build()?;
    let current = &app.package_info().version;
    let mut newest = current.clone();
    for page in 1.. {
        let releases: Vec<Release> = client.get(format!(
            "https://api.github.com/repos/ctrl-space-labs/gendox-core/releases?per_page=100&page={page}"
        )).send().await?.error_for_status()?.json().await?;
        for version in releases
            .iter()
            .filter_map(|r| r.candidate(channel, platform()))
        {
            newest = newest.max(version);
        }
        if releases.len() < 100 {
            break;
        }
    }
    if &newest == current {
        return Ok(None);
    }

    let base = format!("{RELEASES}/v{newest}");
    let update = app
        .updater_builder()
        .endpoints(vec![format!("{base}/latest.json").parse()?])?
        .timeout(Duration::from_secs(30))
        .build()?
        .check()
        .await?
        .ok_or("Missing update")?;
    if update.version != newest.to_string()
        || update.download_url.as_str() != format!("{base}/gendox-desktop-{newest}-{}", platform())
    {
        return Err("The update does not match the release".into());
    }
    Ok(Some(update))
}

#[derive(Clone, Copy, Debug, Serialize, Deserialize)]
pub struct Preferences {
    automatic: bool,
    channel: Channel,
}

#[derive(Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "lowercase")]
enum Phase {
    Idle,
    Checking,
    Available,
    Downloading,
    Ready,
    Installing,
    Error,
}

#[derive(Serialize)]
pub struct Status {
    #[serde(flatten)]
    preferences: Preferences,
    phase: Phase,
    version: Option<String>,
    error: Option<&'static str>,
}

// The webview can request an install, but cannot supply a URL, key, signature or package.
struct Updates {
    status: Status,
    update: Option<Update>,
    package: Option<Vec<u8>>,
}

impl Updates {
    fn publish(&mut self, app: &AppHandle, phase: Phase, error: Option<&'static str>) {
        self.status.phase = phase;
        self.status.error = error;
        self.status.version = self.update.as_ref().map(|u| u.version.clone());
        desktop::emit(app, json!({"type":"update", "status":self.status}));
    }
}

pub fn enabled(app: &AppHandle) -> bool {
    // Tauri builds the menu before it registers app.env(). Read the same launch
    // environment directly so the menu and updater agree on AppImage support.
    #[cfg(target_os = "linux")]
    if tauri::Env::default().appimage.is_none() {
        return false;
    }
    app.config().plugins.0.contains_key("updater")
}

pub fn start(app: &AppHandle) -> tauri::Result<()> {
    if !enabled(app) {
        return Ok(());
    }
    app.plugin(tauri_plugin_updater::Builder::new().build())?;
    let file = app.path().app_config_dir()?.join("updates.json");
    let preferences = fs::read(file)
        .ok()
        .and_then(|b| serde_json::from_slice(&b).ok())
        .unwrap_or(Preferences {
            automatic: true,
            channel: Channel::of(&app.package_info().version).unwrap_or(Channel::Stable),
        });
    app.manage(Mutex::new(Updates {
        status: Status {
            preferences,
            phase: Phase::Idle,
            version: None,
            error: None,
        },
        update: None,
        package: None,
    }));
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        loop {
            let _ = check(&app, None).await;
            tokio::time::sleep(CHECK_INTERVAL).await;
        }
    });
    Ok(())
}

async fn check(app: &AppHandle, preferences: Option<Preferences>) -> Result<(), String> {
    let state = app.state::<Mutex<Updates>>();
    let preferences = {
        let mut data = state.lock().unwrap();
        if matches!(
            data.status.phase,
            Phase::Checking | Phase::Downloading | Phase::Installing
        ) {
            return Err("An update operation is already in progress.".into());
        }
        if let Some(settings) = preferences {
            let dir = app
                .path()
                .app_config_dir()
                .map_err(|_| "Cannot find app settings.")?;
            fs::create_dir_all(&dir)
                .and_then(|_| fs::write(dir.join("updates.json"), json!(settings).to_string()))
                .map_err(|_| "Cannot save update preferences.")?;
            data.status.preferences = settings;
            data.update = None;
            data.package = None;
        } else if data.package.is_some() {
            return Ok(());
        }
        data.publish(app, Phase::Checking, None);
        data.status.preferences
    };
    let result = discover(app, preferences.channel).await;
    {
        let mut data = state.lock().unwrap();
        match result {
            Err(_) => {
                let message = "Could not check for updates. Try again later.";
                let phase = if data.update.is_some() {
                    Phase::Available
                } else {
                    Phase::Error
                };
                data.publish(app, phase, Some(message));
                return Err(message.into());
            }
            Ok(update) => data.update = update,
        }
        if data.update.is_none() {
            data.publish(app, Phase::Idle, None);
            return Ok(());
        }
        if !preferences.automatic {
            data.publish(app, Phase::Available, None);
            return Ok(());
        }
        data.publish(app, Phase::Downloading, None);
    }
    download(app).await
}

async fn download(app: &AppHandle) -> Result<(), String> {
    let state = app.state::<Mutex<Updates>>();
    let update = state
        .lock()
        .unwrap()
        .update
        .clone()
        .ok_or("No update available.")?;
    // Tauri checks the package signature and the signed version before returning any bytes.
    let result =
        tokio::time::timeout(Duration::from_secs(900), update.download(|_, _| {}, || {})).await;
    let mut data = state.lock().unwrap();
    match result {
        Ok(Ok(bytes)) => {
            data.package = Some(bytes);
            if data.status.preferences.automatic {
                data.publish(app, Phase::Ready, None);
            }
            Ok(())
        }
        _ => {
            let message = "Could not download or verify the update. Try again later.";
            data.publish(app, Phase::Available, Some(message));
            Err(message.into())
        }
    }
}

async fn install(app: &AppHandle) -> Result<(), String> {
    let state = app.state::<Mutex<Updates>>();
    let needs_download = {
        let mut data = state.lock().unwrap();
        match data.status.phase {
            Phase::Available => {
                data.publish(app, Phase::Downloading, None);
                true
            }
            Phase::Ready => false,
            _ => return Err("No update is ready.".into()),
        }
    };
    if needs_download {
        download(app).await?;
    }
    let (update, package) = {
        let mut data = state.lock().unwrap();
        if app.state::<TerminalState>().running() {
            let phase = if data.status.preferences.automatic {
                Phase::Ready
            } else {
                Phase::Available
            };
            if phase == Phase::Available {
                data.package = None;
            }
            data.publish(app, phase, None);
            return Err("Finish running commands before restarting Gendox.".into());
        }
        let update = data.update.clone().ok_or("No update available.")?;
        let package = data.package.take().ok_or("No update downloaded.")?;
        data.publish(app, Phase::Installing, None);
        (update, package)
    };
    // Windows hands off to the installer, which handles the restart itself.
    let result = tauri::async_runtime::spawn_blocking(move || {
        update.restart_after_install(true).install(package)
    })
    .await;
    if !matches!(result, Ok(Ok(()))) {
        let message = "Could not install the update. Check that Gendox is in a writable location.";
        state
            .lock()
            .unwrap()
            .publish(app, Phase::Available, Some(message));
        return Err(message.into());
    }
    state.lock().unwrap().status.phase = Phase::Idle;
    app.request_restart();
    Ok(())
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum Action {
    Status,
    Check,
    Configure(Preferences),
    Install,
}

#[tauri::command]
pub async fn desktop_update(
    app: AppHandle,
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
    action: Action,
) -> Result<serde_json::Value, String> {
    terminal::authorize(&webview, &session_token, state.session_token())?;
    let Some(updates) = app.try_state::<Mutex<Updates>>() else {
        return Ok(serde_json::Value::Null);
    };
    match action {
        Action::Status => return Ok(json!(updates.lock().unwrap().status)),
        Action::Check => check(&app, None).await?,
        Action::Configure(settings) => check(&app, Some(settings)).await?,
        Action::Install => install(&app).await?,
    }
    Ok(serde_json::Value::Null)
}

// A quit that can still be refused waits for an install in progress.
pub fn on_exit_requested(app: &AppHandle, api: tauri::ExitRequestApi) {
    let Some(state) = app.try_state::<Mutex<Updates>>() else {
        return;
    };
    if state
        .try_lock()
        .is_ok_and(|data| data.status.phase == Phase::Installing)
    {
        api.prevent_exit();
    }
}

// Applies a verified automatic download without opening the app again. Every quit ends here;
// on macOS, Cmd+Q and the Dock skip the exit request.
pub fn on_exit(app: &AppHandle) {
    let Some(state) = app.try_state::<Mutex<Updates>>() else {
        return;
    };
    let Ok(mut data) = state.try_lock() else {
        return;
    };
    if data.status.phase != Phase::Ready {
        return;
    }
    if let (Some(update), Some(package)) = (data.update.clone(), data.package.take()) {
        let _ = update.restart_after_install(false).install(package);
    }
}

// This also works from the offline page when the server requires a newer app.
pub fn menu_check(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        let (message, offer_install) = match check(&app, None).await {
            Err(error) => (error, false),
            Ok(()) => {
                let state = app.state::<Mutex<Updates>>();
                let status = &state.lock().unwrap().status;
                match &status.version {
                    None => ("Gendox is up to date.".to_string(), false),
                    Some(version) if status.preferences.automatic => (
                        format!("Gendox {version} is ready. Restart to update?"),
                        true,
                    ),
                    Some(version) => (format!("Download Gendox {version} and restart?"), true),
                }
            }
        };
        let mut dialog = rfd::AsyncMessageDialog::new()
            .set_title("Gendox")
            .set_description(&message);
        if offer_install {
            dialog = dialog.set_buttons(rfd::MessageButtons::YesNo);
        }
        if dialog.show().await == rfd::MessageDialogResult::Yes {
            if let Err(error) = install(&app).await {
                rfd::AsyncMessageDialog::new()
                    .set_title("Gendox")
                    .set_description(error)
                    .show()
                    .await;
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn settings_from_the_desktop_bridge_disable_automatic_downloads() {
        let action: Action = serde_json::from_value(json!({
            "type": "configure", "automatic": false, "channel": "beta"
        }))
        .unwrap();
        assert!(matches!(
            action,
            Action::Configure(Preferences {
                automatic: false,
                channel: Channel::Beta
            })
        ));
    }

    #[test]
    fn channels_require_published_signed_assets_for_this_platform() {
        for (v, stable, beta, alpha) in [
            ("1.2.0", true, true, true),
            ("1.2.0-beta.1", false, true, true),
            ("1.2.0-alpha.1", false, false, true),
            ("1.2.0-rc.1", false, false, false),
        ] {
            let name = format!("gendox-desktop-{v}-{}", platform());
            let mut release = Release {
                tag_name: format!("v{v}"),
                prerelease: v.contains('-'),
                draft: false,
                assets: vec!["latest.json".into(), name.clone(), format!("{name}.sig")]
                    .into_iter()
                    .map(|name| Asset { name })
                    .collect(),
            };
            for (channel, allowed) in [
                (Channel::Stable, stable),
                (Channel::Beta, beta),
                (Channel::Alpha, alpha),
            ] {
                assert_eq!(release.candidate(channel, platform()).is_some(), allowed);
            }
            release.draft = true;
            assert!(release.candidate(Channel::Alpha, platform()).is_none());
            release.draft = false;
            release.assets.pop();
            assert!(release.candidate(Channel::Alpha, platform()).is_none());
        }
    }
}
