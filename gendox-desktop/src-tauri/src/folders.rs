//! Desktop folder commands. The CLI uses the same native folder settings.
use crate::terminal::{self, TerminalState};
pub use gendox_runner::folders::{grant_directory, resolve_directory, Folders, WriteScope};
use std::path::{Path, PathBuf};
use tauri::{AppHandle, Manager, State, WebviewWindow};

fn home(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .home_dir()
        .map_err(|_| "The home folder is unavailable".into())
}

pub(crate) fn config_dir(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(gendox_runner::folders::config_dir(&home(app)?))
}

fn settings_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(config_dir(app)?.join("folders.json"))
}

pub fn load(app: &AppHandle) -> Result<Folders, String> {
    let legacy = app
        .path()
        .app_config_dir()
        .ok()
        .map(|dir| dir.join("folders.json"));
    gendox_runner::folders::load(&settings_path(app)?, legacy.as_deref(), &home(app)?)
}

pub(crate) fn save(app: &AppHandle, settings: &Folders) -> Result<(), String> {
    gendox_runner::folders::save(&settings_path(app)?, settings)
}

#[tauri::command]
pub fn get_folders(
    app: AppHandle,
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
) -> Result<Folders, String> {
    terminal::authorize(&webview, &session_token, state.session_token())?;
    load(&app)
}

#[tauri::command]
pub async fn choose_folder(
    app: AppHandle,
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
    directory: Option<String>,
) -> Result<serde_json::Value, String> {
    terminal::authorize(&webview, &session_token, state.session_token())?;
    let chosen = if let Some(directory) = directory {
        let requested = Path::new(&directory);
        let folder = grant_directory(requested)?;
        let answer = rfd::AsyncMessageDialog::new()
            .set_title("Allow Gendox to write in this folder?")
            .set_description(format!(
                "{folder:?}\n\nThis adds the folder to Allowed write folders for future commands on this device."
            ))
            .set_parent(&webview)
            .set_buttons(rfd::MessageButtons::OkCancel)
            .show()
            .await;
        if answer == rfd::MessageDialogResult::Ok {
            if grant_directory(requested)? != folder {
                return Err("The requested folder changed. Run the command again to review the new location.".into());
            }
            Some(folder)
        } else {
            None
        }
    } else {
        rfd::AsyncFileDialog::new()
            .set_title("Open the folder to grant Gendox write access")
            .set_parent(&webview)
            .pick_folder()
            .await
            .map(|folder| grant_directory(folder.path()))
            .transpose()?
    };
    terminal::authorize(&webview, &session_token, state.session_token())?;
    let mut settings = load(&app)?;
    let selected = chosen.is_some();
    if let Some(folder) = chosen {
        let folder = folder
            .to_str()
            .ok_or("The folder path must be valid UTF-8")?
            .to_owned();
        if !settings.folders.contains(&folder) {
            settings.folders.push(folder);
        }
        save(&app, &settings)?;
    }
    let mut value = serde_json::to_value(settings).map_err(|_| "Cannot read folder permissions")?;
    value["chosen"] = selected.into();
    Ok(value)
}

#[tauri::command]
pub fn remove_folder(
    app: AppHandle,
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
    path: String,
) -> Result<Folders, String> {
    terminal::authorize(&webview, &session_token, state.session_token())?;
    let mut settings = load(&app)?;
    if settings.working_directory == path {
        return Err("Choose a different working folder before removing this one.".into());
    }
    settings.folders.retain(|folder| folder != &path);
    save(&app, &settings)?;
    Ok(settings)
}

#[tauri::command]
pub fn set_working_directory(
    app: AppHandle,
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
    path: String,
) -> Result<Folders, String> {
    terminal::authorize(&webview, &session_token, state.session_token())?;
    let mut settings = load(&app)?;
    if !settings.folders.contains(&path) {
        return Err("Select an allowed folder.".into());
    }
    settings.working_directory = path;
    save(&app, &settings)?;
    Ok(settings)
}
