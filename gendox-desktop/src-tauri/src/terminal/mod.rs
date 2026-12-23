//! Tauri IPC authorization and events for the shared local runner.

use gendox_runner::{validate_request, Live, Outcome, RunRequest, RunResult, Runner};
use std::{collections::HashSet, sync::Arc};
use tauri::{AppHandle, Manager, State, WebviewWindow};
use tokio::sync::{Mutex, Notify};
use url::Url;

/// Install only in the bundled main document. The native proof stays in a closure,
/// separate from public runtime configuration and the exposed tool registry.
pub fn init_script(session_token: &str) -> String {
    include_str!("../client-tool-bootstrap.js")
        .replace(
            "__GENDOX_TOOL_INSTALLER__",
            include_str!("../client-tool-host.js"),
        )
        .replace(
            "__GENDOX_TOOL_ORIGIN__",
            &serde_json::to_string(crate::server::app_origin()).unwrap(),
        )
        .replace(
            "__GENDOX_TOOL_SESSION__",
            &serde_json::to_string(session_token).unwrap(),
        )
}

/// Managed once per native app session. The proof is installed only in the main-frame
/// bridge's private closure; it is never part of the public frontend configuration.
pub struct TerminalState {
    session_token: String,
    runner: Arc<Runner>,
    active: Mutex<Vec<(String, RunRequest, Arc<Notify>)>>,
    // Calls this app process has seen. A call replayed after a restart is not among them:
    // the app was closed while it waited, so it is answered as such and never run.
    received: Mutex<HashSet<String>>,
}

impl TerminalState {
    pub fn new() -> Result<Self, &'static str> {
        let mut bytes = [0_u8; 32];
        getrandom::fill(&mut bytes).map_err(|_| "Cannot initialize the terminal session")?;
        let session_token = bytes.iter().map(|byte| format!("{byte:02x}")).collect();
        Ok(Self {
            session_token,
            runner: Arc::new(Runner::default()),
            active: Mutex::new(Vec::new()),
            received: Mutex::new(HashSet::new()),
        })
    }

    /// Ends every running command's process tree; each returns the output it had so far.
    pub async fn stop(&self) {
        for (_, _, stop) in self.active.lock().await.iter() {
            stop.notify_one();
        }
    }

    pub fn running(&self) -> bool {
        self.active.try_lock().map_or(true, |commands| !commands.is_empty())
    }

    pub fn session_token(&self) -> &str {
        &self.session_token
    }
}

fn authorized(label: &str, url: &Url, supplied: &str, expected: &str) -> bool {
    label == "main"
        && crate::links::origin_of(url.as_str()).as_deref() == Some(crate::server::app_origin())
        && supplied.len() == expected.len()
        && supplied
            .bytes()
            .zip(expected.bytes())
            .fold(0, |difference, (a, b)| difference | (a ^ b))
            == 0
}

pub(crate) fn authorize(
    window: &WebviewWindow,
    supplied: &str,
    expected: &str,
) -> Result<(), String> {
    let valid = window
        .url()
        .is_ok_and(|url| authorized(window.label(), &url, supplied, expected));
    if valid {
        Ok(())
    } else {
        Err("The terminal is available only in the main desktop app".into())
    }
}

/// Frontend owns approval policy; native code enforces origin, grants and process lifetime.
#[tauri::command]
pub async fn run_command(
    app: AppHandle,
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    request: RunRequest,
    execution_id: String,
    session_token: String,
    approved: bool,
) -> Outcome {
    authorize(&webview, &session_token, state.session_token())?;
    validate_request(&execution_id, &request)?;
    if !approved {
        return Ok(RunResult::Declined { declined: true });
    }
    let folders = crate::folders::load(&app)?;
    let requested = request.cwd.as_deref().unwrap_or(&folders.working_directory);
    let Some(directory) = crate::folders::resolve_directory(requested, &folders)? else {
        return Ok(RunResult::PermissionRequired {
            permission_required: true,
            directory: requested.into(),
        });
    };
    let mut folders = folders;
    // Save canonical grants before execution so later symlink changes cannot widen them.
    folders.folders = folders
        .folders
        .iter()
        .filter_map(|path| std::path::Path::new(path).canonicalize().ok())
        .map(|path| path.to_string_lossy().into_owned())
        .collect();
    folders.working_directory = std::path::Path::new(&folders.working_directory)
        .canonicalize()
        .map_err(|_| "The working folder is unavailable")?
        .to_string_lossy()
        .into_owned();
    crate::folders::save(&app, &folders)?;
    let writable = crate::folders::WriteScope {
        roots: folders.canonical_roots()?,
        protected: [
            crate::folders::config_dir(&app).ok(),
            app.path().app_config_dir().ok(),
            app.path().app_data_dir().ok(),
            app.path().app_cache_dir().ok(),
        ]
        .into_iter()
        .flatten()
        .collect(),
    };
    let runner = state.runner.clone();
    let stop = Arc::new(Notify::new());
    let output_id = execution_id.clone();
    let live = Live {
        on_output: Box::new(move |stream, text| {
            crate::desktop::emit(
                &app,
                serde_json::json!({
                    "type": "command-output",
                    "executionId": output_id,
                    "stream": stream,
                    "text": text,
                }),
            );
        }),
        stop: stop.clone(),
    };
    state
        .active
        .lock()
        .await
        .push((execution_id.clone(), request.clone(), stop.clone()));
    let deadline = request.deadline();
    let result = tauri::async_runtime::spawn(async move {
        runner
            .run_scoped(execution_id, request, directory, deadline, writable, live)
            .await
    })
    .await
    .map_err(|_| "The command was stopped".to_string());
    state
        .active
        .lock()
        .await
        .retain(|(_, _, active)| !Arc::ptr_eq(active, &stop));
    result?
}

#[tauri::command]
pub async fn command_status(
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
    request: RunRequest,
    execution_id: String,
    replayed: Option<bool>,
) -> Result<serde_json::Value, String> {
    authorize(&webview, &session_token, state.session_token())?;
    validate_request(&execution_id, &request)?;
    let first_seen = state.received.lock().await.insert(execution_id.clone());
    if let Some(result) = state.runner.cached_result(&execution_id, &request) {
        return Ok(serde_json::json!({ "known": true, "result": result.ok() }));
    }
    let known = state
        .active
        .lock()
        .await
        .iter()
        .any(|(id, previous, _)| id == &execution_id && previous == &request);
    // Seen first as a replay of a waiting turn: the call is older than this app process.
    let closed = !known && first_seen && replayed == Some(true);
    Ok(serde_json::json!({ "known": known, "closed": closed }))
}

#[tauri::command]
pub async fn stop_command(
    webview: WebviewWindow,
    state: State<'_, TerminalState>,
    session_token: String,
) -> Result<(), String> {
    authorize(&webview, &session_token, state.session_token())?;
    state.stop().await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn proof_and_window_origin_must_all_match() {
        let state = TerminalState::new().unwrap();
        assert_eq!(state.session_token().len(), 64);
        assert_ne!(
            state.session_token(),
            TerminalState::new().unwrap().session_token()
        );
        let url = Url::parse(&format!(
            "{}/gendox/agent-home/",
            crate::server::app_origin()
        ))
        .unwrap();
        assert!(authorized(
            "main",
            &url,
            state.session_token(),
            state.session_token()
        ));
        assert!(!authorized(
            "child",
            &url,
            state.session_token(),
            state.session_token()
        ));
        assert!(!authorized("main", &url, "wrong", state.session_token()));
        assert!(!authorized(
            "main",
            &Url::parse("https://auth.example/").unwrap(),
            state.session_token(),
            state.session_token()
        ));
    }
}
