use crate::{
    api::{Api, Call, Model, Page, Result, Stream, Thread, Waiting},
    herdr::Herdr,
    jobs::JobLog,
    recovery::Recovery,
    settings::{self, FolderChange, Mode, Settings},
    ui::{self, Input, View},
};
use crossterm::style::Stylize;
use gendox_runner::{folders, validate_request, Live, RunRequest, RunResult, Runner};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::{HashMap, HashSet},
    io::IsTerminal,
    path::{Path, PathBuf},
    sync::Arc,
};
use tokio::sync::Notify;
use url::Url;
use uuid::Uuid;

pub enum Exit {
    Finished,
    Disconnected,
}

#[derive(Debug)]
pub struct RecoveryTimeout {
    thread: String,
}

impl std::fmt::Display for RecoveryTimeout {
    fn fmt(&self, out: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(out, "Stopped following after five minutes of recovery. The server task may still be running. Reopen it with: gendox chat --thread {}", self.thread)
    }
}

impl std::error::Error for RecoveryTimeout {}

/// What to open: a thread, or a new chat in a project (the last one used when none is given).
pub struct Options {
    pub thread: Option<Uuid>,
    pub project: Option<Uuid>,
    pub mode: Option<Mode>,
    /// answers this run instead of the agent's model
    pub model: Option<String>,
    pub cwd: Option<PathBuf>,
    pub json: bool,
    /// one message, then exit when its turn ends
    pub message: Option<String>,
}

/// The organization and project a chat belongs to.
#[derive(Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct Scope {
    organization_id: String,
    #[serde(default)]
    organization_name: String,
    project_id: String,
    #[serde(default)]
    project_name: String,
}

/// The message the server answers with a summary that takes the place of the earlier ones.
const COMPACT: &str = "/compact";

const HELP: &[(&str, &str)] = &[
    ("/new", "start a new chat"),
    (
        "/threads",
        "open one of this agent's chats, in the sidebar's order",
    ),
    ("/pin", "keep this chat at the top of the list"),
    ("/settle", "move this chat to the settled ones"),
    ("/reopen", "undo /pin or /settle"),
    ("/compact", "summarize this chat to free up context"),
    (
        "/project",
        "switch to another agent (project) in this organization",
    ),
    ("/org", "switch organization"),
    (
        if cfg!(windows) {
            "/mode ask|full|plan"
        } else {
            "/mode ask|auto|plan"
        },
        "how commands on this computer are approved",
    ),
    (
        "/model [NAME]",
        "the model this agent answers with on this computer",
    ),
    ("/allow PATH", "allow writing in a folder"),
    ("/quit", "exit; Ctrl+C or Ctrl+D also"),
];

pub async fn run(
    api: Api,
    settings: &Settings,
    server: &str,
    options: Options,
    herdr: Option<&Herdr>,
    job: Option<Arc<JobLog>>,
    input: Input,
) -> Result<Exit> {
    let view = View::new(options.json, job.clone());
    let profile: Value = api.get("profile", &[]).await?;
    let original = match options.thread {
        Some(id) => Some(api.get::<Thread>(&format!("threads/{id}"), &[]).await?),
        None => None,
    };
    let one_shot = options.message.is_some();
    let project = match (&original, options.project) {
        (Some(thread), Some(project)) if thread.project_id != project.to_string() => {
            return Err("The selected thread belongs to a different project".into())
        }
        (Some(thread), _) => Some(thread.project_id.clone()),
        (None, Some(project)) => Some(project.to_string()),
        (None, None) => settings::load::<Scope>(&settings.last_scope_file(server))?
            .map(|scope| scope.project_id)
            .filter(|project| scope_of(&profile, project).is_some()),
    };
    let mut input = input;
    let scope = match project {
        Some(project) => scope_of(&profile, &project).ok_or("You have no access to that project")?,
        None if one_shot => {
            return Err("Specify --project for a new chat, or --thread to continue one. Running gendox once to choose an agent also sets the default".into())
        }
        None => match pick_scope(&profile, &view, &mut input, None).await? {
            Some(scope) => scope,
            None => return Ok(Exit::Disconnected),
        },
    };
    settings::save(&settings.last_scope_file(server), &scope)?;
    let thread = original.as_ref().map(|thread| thread.id.clone());
    let mode = match (options.mode, &thread) {
        (Some(mode), _) => mode,
        (None, Some(thread)) => {
            settings::load(&settings.thread_mode_file(server, thread))?.unwrap_or_default()
        }
        (None, None) => Mode::default(),
    };
    let model = match &options.model {
        Some(wanted) => Some(
            find_model(&models(&api, &scope).await?, wanted)
                .ok_or_else(|| format!("No model {wanted} for this agent. See /model in a chat"))?
                .name
                .clone(),
        ),
        None => settings.agent_model(server, &scope.project_id)?,
    };
    let interactive = !one_shot && !options.json && job.is_none();
    let mut chat = Chat {
        api,
        settings,
        herdr,
        server,
        profile,
        scope,
        thread,
        thread_name: original.and_then(|thread| thread.name),
        turn_id: None,
        mode,
        model,
        view,
        input,
        json: options.json,
        job,
        interactive,
        cwd: options.cwd.map(|path| path.canonicalize()).transpose()?,
        runner: Runner::default(),
        calls: HashMap::new(),
        web: None,
    };
    if let Some(reason) = chat.usable_mode()? {
        if options.mode.is_some() {
            chat.view.notice(format!("{reason}. Using ask mode."))?;
        }
    }
    if options.mode.is_some() {
        chat.save_mode()?;
    }
    chat.report("idle", None);
    if let Some(message) = options.message {
        if chat.json || chat.job.is_some() {
            chat.view
                .event("history", json!({"role":"you", "value":message}))?;
        }
        chat.turn(&message).await?;
        if !chat.json && chat.job.is_none() {
            if let Some(thread) = &chat.thread {
                chat.dim(format!(
                    "Continue this chat: gendox ask --thread {thread} \"…\""
                ))?;
            }
        }
        return Ok(Exit::Finished);
    }
    chat.header()?;
    if let Some(thread) = chat.thread.clone() {
        chat.open_thread(&thread).await?;
    }
    while let Some(message) = chat.input.line(&chat.view, "› ").await? {
        let message = message.trim().to_owned();
        if message.is_empty() {
            continue;
        }
        let (command, argument) = match message.split_once(' ') {
            Some((command, argument)) => (command, argument.trim()),
            None => (message.as_str(), ""),
        };
        let result = match command {
            "/quit" | "/exit" => return Ok(Exit::Finished),
            "/help" => chat.help(),
            "/new" => chat.new_chat(),
            "/threads" => chat.pick_thread().await,
            "/pin" => chat.organize("PINNED", "Pinned.").await,
            "/settle" => chat.organize("SETTLED", "Settled.").await,
            "/reopen" => chat.organize("ACTIVE", "Back among the open chats.").await,
            COMPACT if chat.thread.is_none() => Err("This chat has nothing to compact yet".into()),
            COMPACT => chat.turn(COMPACT).await,
            "/project" => chat.switch(false).await,
            "/org" => chat.switch(true).await,
            "/mode" => chat.set_mode(argument),
            "/model" => chat.set_model(argument).await,
            "/allow" if !argument.is_empty() => chat
                .settings
                .change_folder(Path::new(argument), FolderChange::Allow)
                .map(|()| {
                    chat.dim(format!("Gendox may now write in {argument}"))
                        .unwrap_or(())
                }),
            "/allow" => Err("Give the folder: /allow PATH".into()),
            // a path such as /usr/bin is a message, not a command
            _ if command.starts_with('/') && !command[1..].contains('/') => {
                Err(format!("Unknown command {command}. Type /help for the list").into())
            }
            _ => chat.turn(&message).await,
        };
        if let Err(error) = result {
            chat.view.busy(None);
            chat.view.error(error.to_string())?;
        }
        chat.report("idle", None);
    }
    // EOF also occurs when Herdr shuts down its terminal for session restore.
    Ok(Exit::Disconnected)
}

struct Chat<'a> {
    api: Api,
    settings: &'a Settings,
    herdr: Option<&'a Herdr>,
    server: &'a str,
    profile: Value,
    scope: Scope,
    thread: Option<String>,
    thread_name: Option<String>,
    turn_id: Option<String>,
    mode: Mode,
    /// the model chosen here by its API name; None for the agent's own
    model: Option<String>,
    view: View,
    input: Input,
    json: bool,
    job: Option<Arc<JobLog>>,
    /// a person at a terminal, chatting
    interactive: bool,
    cwd: Option<PathBuf>,
    runner: Runner,
    /// The tool calls of this chat by id: their name and arguments, to show each result.
    calls: HashMap<String, (String, Value)>,
    /// The web app and the organization of the project, for artifact links; None until first needed.
    web: Option<Option<(Url, String)>>,
}

enum Phase {
    Done,
    Waiting(Waiting),
    Interrupted,
    /// the user stopped following the answer (Ctrl+C); it goes on on the server
    Left,
}

impl Chat<'_> {
    fn report(&self, state: &'static str, reason: Option<&'static str>) {
        if let Some(herdr) = self.herdr {
            herdr.report(state, self.thread.as_deref(), reason);
        }
    }

    fn dim(&self, text: impl AsRef<str>) -> Result<()> {
        let text = ui::terminal_text(text.as_ref());
        self.view.line(if self.view.styled() {
            format!("{}", text.dark_grey())
        } else {
            text
        })?;
        Ok(())
    }

    /// The organization, agent, chat, mode and folder this chat works in.
    fn header(&self) -> Result<()> {
        let styled = self.view.styled();
        let place = format!(
            "{} / {}",
            self.scope.organization_name, self.scope.project_name
        );
        let chat = self
            .thread_name
            .clone()
            .filter(|name| !name.is_empty())
            .unwrap_or_else(|| {
                if self.thread.is_some() {
                    "Chat".into()
                } else {
                    "New chat".into()
                }
            });
        let folder = self
            .cwd
            .as_ref()
            .map(|path| path.to_string_lossy().into_owned())
            .or_else(|| {
                self.settings
                    .folders()
                    .ok()
                    .map(|folders| folders.working_directory)
            })
            .map(|path| {
                match dirs::home_dir().and_then(|home| {
                    path.strip_prefix(&*home.to_string_lossy())
                        .map(str::to_owned)
                }) {
                    Some(rest) => format!("~{rest}"),
                    None => path,
                }
            })
            .unwrap_or_default();
        let model = self
            .model
            .as_ref()
            .map(|model| format!(" · {model}"))
            .unwrap_or_default();
        let place = ui::terminal_text(&place);
        let chat = ui::terminal_text(&chat);
        self.view.line("")?;
        if styled {
            self.view
                .line(format!("{} {}", "Gendox".cyan().bold(), place.bold()))?;
            self.view.line(format!(
                "{}",
                format!(
                    "{chat} · {} mode{model} · {folder} · /help for commands",
                    self.mode
                )
                .dark_grey()
            ))?;
        } else {
            self.view.line(format!("Gendox {place}"))?;
            self.view.line(format!(
                "{chat} · {} mode{model} · {folder} · /help for commands",
                self.mode
            ))?;
        }
        self.view.line("")?;
        Ok(())
    }

    fn help(&self) -> Result<()> {
        let styled = self.view.styled();
        self.view.line("")?;
        for (command, text) in HELP {
            self.view.line(if styled {
                format!(
                    "  {}  {}",
                    format!("{command:<20}").cyan(),
                    text.dark_grey()
                )
            } else {
                format!("  {command:<20}  {text}")
            })?;
        }
        let keys = "Enter sends · Shift+Enter, Alt+Enter or \\ then Enter: a new line · Up/Down: earlier messages";
        self.view.line("")?;
        self.view.line(if styled {
            format!("  {}", keys.dark_grey())
        } else {
            format!("  {keys}")
        })?;
        self.view.line("")?;
        Ok(())
    }

    fn new_chat(&mut self) -> Result<()> {
        self.thread = None;
        self.thread_name = None;
        self.turn_id = None;
        self.mode = Mode::default();
        self.header()
    }

    async fn pick_thread(&mut self) -> Result<()> {
        let page: Page<Value> = self
            .api
            .get(
                "threads",
                &[
                    ("projectIdIn", &self.scope.project_id),
                    ("size", "50"),
                    ("sort", "conversationOrder"),
                ],
            )
            .await?;
        if page.content.is_empty() {
            return Ok(self.dim("No chats yet with this agent.")?);
        }
        let items: Vec<(String, String)> = page
            .content
            .iter()
            .map(|thread| {
                let name = thread["name"]
                    .as_str()
                    .filter(|n| !n.is_empty())
                    .unwrap_or("Untitled");
                let when = thread["latestMessageCreatedAt"]
                    .as_str()
                    .or(thread["updatedAt"].as_str())
                    .and_then(epoch)
                    .map(|at| ui::ago(crate::jobs::now() as i64 - at))
                    .unwrap_or_default();
                let preview: String = thread["latestMessageValue"]
                    .as_str()
                    .unwrap_or_default()
                    .replace("**", "")
                    .replace('`', "")
                    .split_whitespace()
                    .collect::<Vec<_>>()
                    .join(" ")
                    .chars()
                    .take(60)
                    .collect();
                let status = status_label(thread);
                (name.to_owned(), format!("{status}{when} · {preview}"))
            })
            .collect();
        let Some(index) = ui::choose(&self.view, &mut self.input, "Chats", &items).await? else {
            return Ok(());
        };
        let thread = &page.content[index];
        let id = thread["id"]
            .as_str()
            .ok_or("The chat has no id")?
            .to_owned();
        self.thread = Some(id.clone());
        self.thread_name = thread["name"].as_str().map(str::to_owned);
        self.turn_id = None;
        self.mode =
            settings::load(&self.settings.thread_mode_file(self.server, &id))?.unwrap_or_default();
        self.usable_mode()?;
        self.header()?;
        self.open_thread(&id).await
    }

    /// Where this chat stands in the list every Gendox app shows.
    async fn organize(&mut self, status: &str, done: &str) -> Result<()> {
        let thread = self
            .thread
            .as_deref()
            .ok_or("Send a message first: a new chat is not in the list yet")?;
        self.api
            .put(
                &format!("threads/{thread}/preference"),
                &json!({ "status": status }),
            )
            .await?;
        self.dim(done)
    }

    /// Another agent in this organization, or (`organization`) another organization first.
    async fn switch(&mut self, organization: bool) -> Result<()> {
        let current = (!organization).then(|| self.scope.organization_id.clone());
        let Some(scope) = pick_scope(
            &self.profile,
            &self.view,
            &mut self.input,
            current.as_deref(),
        )
        .await?
        else {
            return Ok(());
        };
        self.scope = scope;
        settings::save(&self.settings.last_scope_file(self.server), &self.scope)?;
        self.model = self
            .settings
            .agent_model(self.server, &self.scope.project_id)?;
        self.web = None;
        self.new_chat()
    }

    fn set_mode(&mut self, value: &str) -> Result<()> {
        let mode = match value.trim() {
            "ask" => Mode::Ask,
            "auto" => Mode::Auto,
            "full" => Mode::Full,
            "plan" => Mode::Plan,
            _ if cfg!(windows) => return Err("Choose ask, full, or plan".into()),
            _ => return Err("Choose ask, auto, or plan".into()),
        };
        if let Some(reason) = mode.unavailable(&self.settings.folders()?) {
            return Err(reason.into());
        }
        self.mode = mode;
        self.save_mode()?;
        self.dim(format!("Approval mode: {}", self.mode))
    }

    /// A saved or requested mode this computer cannot use becomes Ask, as in the desktop app; says why.
    fn usable_mode(&mut self) -> Result<Option<&'static str>> {
        let reason = self.mode.unavailable(&self.settings.folders()?);
        if reason.is_some() {
            self.mode = Mode::Ask;
        }
        Ok(reason)
    }

    /// The model this agent answers with on this computer: the one named, or one picked from a list.
    async fn set_model(&mut self, wanted: &str) -> Result<()> {
        let models = models(&self.api, &self.scope).await?;
        let chosen = if wanted.is_empty() {
            let mut items = vec![("The agent's own model".to_owned(), String::new())];
            items.extend(models.iter().map(|model| {
                let current = if self.model.as_ref() == Some(&model.name) {
                    " · in use"
                } else {
                    ""
                };
                (
                    model.label().to_owned(),
                    format!("{}{current}", model.provider()),
                )
            }));
            match ui::choose(&self.view, &mut self.input, "Model", &items).await? {
                None => return Ok(()),
                Some(0) => None,
                Some(index) => Some(&models[index - 1]),
            }
        } else if wanted == "default" {
            None
        } else {
            Some(
                find_model(&models, wanted)
                    .ok_or("No such model for this agent. Type /model for the list")?,
            )
        };
        self.model = chosen.map(|model| model.name.clone());
        self.settings
            .save_agent_model(self.server, &self.scope.project_id, &self.model)?;
        self.dim(match chosen {
            Some(model) => format!("This agent now answers with {}", model.label()),
            None => "This agent now answers with its own model".to_owned(),
        })
    }

    fn save_mode(&self) -> Result<()> {
        if let Some(thread) = &self.thread {
            settings::save(
                &self.settings.thread_mode_file(self.server, thread),
                &self.mode,
            )?;
        }
        Ok(())
    }

    async fn open_thread(&mut self, thread: &str) -> Result<()> {
        self.show_history(thread).await?;
        let status = self.api.status(thread, None).await?;
        if status.status == "WAITING_FOR_TOOLS" || status.status == "GENERATING" {
            self.view.notice("A previous turn is still active in this chat. Its answer shows here when you reopen it.")?;
        }
        Ok(())
    }

    async fn show_history(&self, thread: &str) -> Result<()> {
        let page: Page<Value> = self
            .api
            .get(
                &format!("threads/{thread}/messages"),
                &[("page", "0"), ("size", "50"), ("sort", "createdAt,desc")],
            )
            .await?;
        for value in page.content.into_iter().rev() {
            if value["role"] != "tool"
                && value["value"].as_str().is_some_and(|text| !text.is_empty())
            {
                self.view.event("history", value)?;
            }
        }
        Ok(())
    }

    async fn turn(&mut self, message: &str) -> Result<()> {
        if message.trim().is_empty() {
            return Err("Enter a message".into());
        }
        self.report("working", None);
        self.view.busy(Some(if message == COMPACT {
            "Compacting"
        } else {
            "Thinking"
        }));
        self.turn_id = None;
        let folders = self.settings.folders()?;
        let commands = self.mode != Mode::Plan
            && (folders.enforcement_available || folders.full_access_available);
        let context = json!({
            "source":"gendox-cli", "approvalMode":self.mode, "localCommandsAvailable":commands,
            "clientTools": if commands { vec!["run_command"] } else { vec![] }
        });
        let request = json!({"value":message, "threadId":self.thread, "stream":true, "clientToolResults":true,
            // tools Gendox runs that need an approval wait for it here, instead of being declined
            "approvals":true, "completionModelName":self.model,
            // The desktop's context too: a server that predates GENDOX_CLI offers run_command only through it.
            // A newer one prefers GENDOX_CLI and shows the model one of the two.
            "localContexts":[{"contextType":"GENDOX_CLI", "value":context.to_string()},
                {"contextType":"GENDOX_DESKTOP", "value":context.to_string()}]
        });
        let mut next = self
            .api
            .completion(&self.scope.project_id, &request, None)
            .await?;
        let mut displayed = HashSet::new();
        let mut results = HashMap::new();
        let mut recovery = Recovery::default();
        loop {
            let phase = match next.take() {
                Some(stream) => {
                    // A resumed stream starts a fresh recovery budget if it disconnects later.
                    recovery = Recovery::default();
                    self.listen(stream, &mut displayed).await?
                }
                None => self.recover(&mut recovery).await?,
            };
            let pending = match phase {
                Phase::Done => {
                    self.view.busy(None);
                    self.report("idle", None);
                    return Ok(());
                }
                Phase::Left => {
                    self.view.busy(None);
                    self.view.notice("Stopped following this answer. It goes on on the server; reopen the chat with /threads to see it.")?;
                    return Ok(());
                }
                Phase::Waiting(waiting) => waiting,
                Phase::Interrupted => continue,
            };
            if pending.pending_calls.is_empty() {
                return Err("The server is waiting for tools owned by another client".into());
            }
            if self.thread.as_deref() != Some(&pending.thread_id)
                || self.turn_id.is_none()
                || self.turn_id != pending.turn_id
            {
                return Err("A tool request belongs to a different chat turn".into());
            }
            for call in pending.pending_calls {
                if displayed.insert(call.id.clone()) {
                    self.view
                        .event("tool", json!({"toolCallId":call.id,"name":call.name}))?;
                }
                let result = if let Some(result) = results.get(&call.id) {
                    result
                } else {
                    let result = self.tool(&call, commands).await?;
                    self.view.event(
                        "local_result",
                        json!({"toolCallId":call.id,"result":result}),
                    )?;
                    if result.get("declined").is_some() {
                        self.view.notice(if call.name == "run_command" {
                            "Command declined."
                        } else {
                            "Tool call declined."
                        })?;
                    }
                    if let Some(error) = result["error"].as_str() {
                        self.view.error(error)?;
                    }
                    results.entry(call.id.clone()).or_insert(result)
                };
                self.report("working", None);
                self.view.busy(Some("Thinking"));
                // the model again: the turn goes on with the one this request names
                let request = json!({"threadId":pending.thread_id, "role":"tool", "toolCallId":call.id, "value":result.to_string(),
                    "stream":true, "completionModelName":self.model});
                match self
                    .api
                    .completion(
                        &self.scope.project_id,
                        &request,
                        pending.resume_token.as_deref(),
                    )
                    .await
                {
                    Ok(Some(stream)) => {
                        next = Some(stream);
                        break;
                    }
                    Ok(None) => {}
                    Err(error) => {
                        self.view
                            .notice(format!("Tool result delivery interrupted: {error}"))?;
                        break;
                    }
                }
            }
        }
    }

    async fn recover(&mut self, recovery: &mut Recovery) -> Result<Phase> {
        let thread = self
            .thread
            .as_deref()
            .ok_or("Connection closed before the server identified the thread")?;
        let status = tokio::select! {
            status = recovery.poll(|| async {
                let status = self.api.status(thread, None).await?;
                if matches!(status.status.as_str(), "IDLE" | "FAILED") {
                    // Retry a failed history fetch before publishing the end, as in the browser.
                    // Fetching the saved answer also stays inside the recovery deadline.
                    self.show_history(thread).await?;
                }
                Ok(status)
            }) => status,
            _ = self.input.interrupt() => return Ok(Phase::Left),
        };
        let Some(status) = status else {
            self.view.busy(None);
            return Err(RecoveryTimeout {
                thread: thread.to_owned(),
            }
            .into());
        };
        match status.status.as_str() {
            "WAITING_FOR_TOOLS" => Ok(Phase::Waiting(status)),
            "IDLE" => {
                self.view
                    .event("done", json!({"threadId":thread,"recovered":true}))?;
                Ok(Phase::Done)
            }
            "FAILED" => Err("The server reported that this completion failed".into()),
            _ => Err(format!("Unexpected completion status: {}", status.status).into()),
        }
    }

    async fn listen(
        &mut self,
        mut stream: Stream,
        displayed: &mut HashSet<String>,
    ) -> Result<Phase> {
        let mut streamed_text = false;
        loop {
            let next = if self.interactive {
                tokio::select! {
                    next = stream.next() => next,
                    _ = tokio::signal::ctrl_c() => return Ok(Phase::Left),
                }
            } else {
                stream.next().await
            };
            let (event, mut data) = match next {
                Ok(Some(event)) => event,
                Ok(None) => return Ok(Phase::Interrupted),
                Err(error) => {
                    self.view
                        .notice(format!("Chat stream interrupted: {error}"))?;
                    return Ok(Phase::Interrupted);
                }
            };
            match event.as_str() {
                "start" => {
                    let id = data["threadId"]
                        .as_str()
                        .ok_or("The server did not identify the thread")?;
                    uuid::Uuid::parse_str(id)?;
                    if self.thread.as_ref().is_some_and(|current| current != id) {
                        return Err("Completion stream belongs to a different thread".into());
                    }
                    let first_thread = self.thread.is_none();
                    let turn = data["turnId"]
                        .as_str()
                        .ok_or("The server did not identify the turn")?;
                    if self
                        .turn_id
                        .as_deref()
                        .is_some_and(|current| current != turn)
                    {
                        return Err("Completion stream belongs to a different chat turn".into());
                    }
                    self.turn_id = Some(turn.into());
                    self.thread = Some(id.into());
                    if first_thread {
                        self.save_mode()?;
                    }
                    self.report("working", None);
                }
                "delta" => {
                    streamed_text |= data["field"] == "value" || data["field"] == "content";
                }
                "message" => {
                    let message = &data["message"];
                    if let Some(calls) = message["toolCalls"].as_array() {
                        for call in calls {
                            if let (Some(id), Some(name)) =
                                (call["id"].as_str(), call["function"]["name"].as_str())
                            {
                                let arguments = call["function"]["arguments"]
                                    .as_str()
                                    .and_then(|text| serde_json::from_str(text).ok())
                                    .unwrap_or(Value::Null);
                                self.calls.insert(id.into(), (name.into(), arguments));
                                if displayed.insert(id.into()) {
                                    self.view.busy(Some(busy_label(name)));
                                    self.view.event(
                                        "tool",
                                        json!({"toolCallId":id,"name":name,"arguments":call["function"]["arguments"]}),
                                    )?;
                                }
                            }
                        }
                    }
                    if message["role"] == "assistant"
                        && !streamed_text
                        && message["value"]
                            .as_str()
                            .is_some_and(|value| !value.is_empty())
                    {
                        self.view
                            .event("delta", json!({"field":"value","text":message["value"]}))?;
                    }
                    streamed_text = false;
                    if message["role"] == "tool" {
                        let event = self.tool_result(message).await;
                        self.view.event("tool_result", event)?;
                        self.view.busy(Some("Thinking"));
                    }
                }
                "waiting_for_tools" => {
                    let waiting = serde_json::from_value(data.clone())?;
                    data.as_object_mut().unwrap().remove("resumeToken");
                    self.view.event(&event, data)?;
                    return Ok(Phase::Waiting(waiting));
                }
                "done" => {
                    self.view.event(&event, data)?;
                    return Ok(Phase::Done);
                }
                "error" => {
                    return Err(data["message"]
                        .as_str()
                        .unwrap_or("Completion failed")
                        .to_owned()
                        .into())
                }
                _ => {}
            }
            self.view.event(&event, data)?;
        }
    }

    async fn tool(&mut self, call: &Call, enabled: bool) -> Result<Value> {
        if call.execution.as_deref() == Some("SERVER") {
            return self.server_tool(call).await;
        }
        if call.name != "run_command" {
            return Ok(json!({"error":"This client does not implement the requested tool"}));
        }
        if !enabled || self.mode == Mode::Plan {
            return Ok(json!({"declined":true}));
        }
        match self.command(call).await {
            Ok(result) => Ok(serde_json::to_value(result)?),
            Err(error) => Ok(json!({"error":error.to_string()})),
        }
    }

    /// A tool Gendox runs once the user allows it, in every mode: the answer is only the decision.
    async fn server_tool(&mut self, call: &Call) -> Result<Value> {
        let approved = self
            .approved(
                call,
                "Tool approval",
                json!({"toolCallId":call.id,"name":call.name,"arguments":call.arguments}),
            )
            .await?;
        Ok(if approved {
            json!({"approved":true})
        } else {
            json!({"declined":true,"message":"The user did not allow this tool call. Nothing ran."})
        })
    }

    /// Shows what would run and waits for the user's answer; anything but a clear yes declines.
    async fn approved(&mut self, call: &Call, reason: &'static str, event: Value) -> Result<bool> {
        self.view.busy(None);
        let prompt = ui::approval_prompt(&event);
        self.view.event("approval", event)?;
        self.report("blocked", Some(reason));
        let decision = self.input.line(&self.view, prompt).await?;
        Ok(if self.json || self.job.is_some() {
            decision
                .and_then(|line| serde_json::from_str::<Approval>(&line).ok())
                .is_some_and(|approval| approval.tool_call_id == call.id && approval.approved)
        } else {
            decision.is_some_and(|answer| {
                matches!(answer.trim().to_ascii_lowercase().as_str(), "y" | "yes")
            })
        })
    }

    async fn command(&mut self, call: &Call) -> Result<RunResult> {
        let mut request: RunRequest = serde_json::from_str(&call.arguments)?;
        validate_request(&call.id, &request)?;
        let mut list = self.settings.folders()?;
        let cwd = request
            .cwd
            .clone()
            .or_else(|| {
                self.cwd
                    .as_ref()
                    .map(|path| path.to_string_lossy().into_owned())
            })
            .unwrap_or_else(|| list.working_directory.clone());
        if self.mode == Mode::Ask || call.requires_approval == Some(true) {
            let event = json!({"toolCallId":call.id,"description":request.description,"command":request.command,"cwd":cwd});
            if !self.approved(call, "Command approval", event).await? {
                return Ok(RunResult::Declined { declined: true });
            }
        }
        let mut directory = folders::resolve_directory(&cwd, &list)?;
        if directory.is_none() && !self.json && self.job.is_none() && std::io::stdin().is_terminal()
        {
            if self.allow_folder(call, &cwd).await? {
                list = self.settings.folders()?;
                directory = folders::resolve_directory(&cwd, &list)?;
            }
        }
        let Some(directory) = directory else {
            return Ok(RunResult::PermissionRequired {
                permission_required: true,
                directory: cwd,
            });
        };
        let scope = self.settings.scope(&list)?;
        request.cwd = Some(directory.to_string_lossy().into_owned());
        self.report("working", None);
        self.view.busy(None);
        self.view.event(
            "command_start",
            json!({"toolCallId":call.id,"cwd":request.cwd,"command":request.command}),
        )?;
        let stop = Arc::new(Notify::new());
        let view = self.view.clone();
        let id = call.id.clone();
        let live = Live {
            stop: stop.clone(),
            on_output: Box::new(move |stream, text| {
                let _ = view.event(
                    "command_output",
                    json!({"toolCallId":id,"stream":stream,"text":text}),
                );
            }),
        };
        let deadline = request.deadline();
        let command =
            self.runner
                .run_scoped(call.id.clone(), request, directory, deadline, scope, live);
        tokio::pin!(command);
        let result = tokio::select! {
            result = &mut command => result,
            _ = self.input.interrupt() => { stop.notify_one(); command.await }
        }?;
        if let RunResult::Completed { exit_code, .. } = &result {
            self.view.notice(format!("Command exited {exit_code}."))?;
        }
        Ok(result)
    }

    /// Asks to allow writing in the exact folder the command requested, as the desktop app does. Only that
    /// folder: never one inferred from the command's output. True when the user allowed it.
    async fn allow_folder(&mut self, call: &Call, cwd: &str) -> Result<bool> {
        let requested = Path::new(cwd);
        let folder = match folders::grant_directory(requested) {
            Ok(folder) => folder,
            Err(error) => {
                self.view
                    .notice(format!("The command asked to run in {cwd}. {error}"))?;
                return Ok(false);
            }
        };
        self.report("blocked", Some("Folder permission"));
        self.view.event(
            "folder_approval",
            json!({"toolCallId":call.id, "directory":folder.to_string_lossy()}),
        )?;
        let answer = self
            .input
            .line(&self.view, "Allow writing in this folder? [y/N] › ")
            .await?;
        if !answer.is_some_and(|answer| {
            matches!(answer.trim().to_ascii_lowercase().as_str(), "y" | "yes")
        }) {
            return Ok(false);
        }
        if folders::grant_directory(requested)? != folder {
            return Err(
                "The requested folder changed. Run the command again to review the new location."
                    .into(),
            );
        }
        self.settings.change_folder(&folder, FolderChange::Allow)?;
        Ok(true)
    }

    /// A tool result to show: its tool's name and arguments, and for an artifact a link to it in the web app.
    async fn tool_result(&mut self, message: &Value) -> Value {
        let id = message["toolCallId"].as_str().unwrap_or_default();
        let (name, arguments) = self.calls.get(id).cloned().unwrap_or_default();
        let mut event =
            json!({"toolCallId":id, "name":name, "arguments":arguments, "result":message["value"]});
        if name == "create_artifact" || name == "update_artifact" {
            let artifact = message["value"]
                .as_str()
                .and_then(|value| serde_json::from_str::<Value>(value).ok())
                .and_then(|value| value["artifactId"].as_str().map(str::to_owned));
            if let Some(artifact) = artifact {
                if let Some(link) = self.artifact_link(&artifact).await {
                    event["link"] = link.into();
                }
            }
        }
        event
    }

    /// The artifact as a tab of the agent home, as the web app opens it; None when the server names no web app.
    async fn artifact_link(&mut self, artifact: &str) -> Option<String> {
        let thread = self.thread.clone()?;
        if self.web.is_none() {
            let web = self.api.web_app_url().await.ok().flatten();
            self.web = Some(web.map(|web| (web, self.scope.organization_id.clone())));
        }
        let (web, organization) = self.web.clone().flatten()?;
        let mut link = web.join("gendox/agent-home/").ok()?;
        link.query_pairs_mut()
            .append_pair("organizationId", &organization)
            .append_pair("projectId", &self.scope.project_id);
        let tab = url::form_urlencoded::Serializer::new(String::new())
            .append_pair("threadId", &thread)
            .append_pair("artifactId", artifact)
            .finish();
        link.set_fragment(Some(&format!("/artifact?{tab}")));
        Some(link.into())
    }
}

/// The models an agent can answer with, as the web app lists them.
async fn models(api: &Api, scope: &Scope) -> Result<Vec<Model>> {
    let path = format!(
        "organizations/{}/projects/{}/ai-models",
        scope.organization_id, scope.project_id
    );
    let mut models: Vec<Model> = api.get(&path, &[]).await?;
    models.retain(Model::answers);
    models.sort_by_key(|model| (model.provider().to_owned(), model.label().to_lowercase()));
    Ok(models)
}

/// A model by the name the API takes or the one people know it by, in any case.
fn find_model<'a>(models: &'a [Model], wanted: &str) -> Option<&'a Model> {
    let is = |name: &str| name.eq_ignore_ascii_case(wanted);
    models
        .iter()
        .find(|model| is(&model.name))
        .or_else(|| models.iter().find(|model| is(model.label())))
}

fn busy_label(tool: &str) -> &'static str {
    match tool {
        "web_search" => "Searching the web",
        "web_page_read" => "Reading a page",
        "advanced_search" => "Searching the knowledge",
        "create_artifact" | "update_artifact" => "Writing an artifact",
        "run_command" => "Preparing a command",
        _ => "Working",
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Approval {
    tool_call_id: String,
    approved: bool,
}

/// The organization and project of a project id, from the profile; None when the user has no access.
fn scope_of(profile: &Value, project: &str) -> Option<Scope> {
    organizations(profile).find_map(|org| {
        projects(org).find(|p| p["id"] == project).map(|p| Scope {
            organization_id: org["id"].as_str().unwrap_or_default().into(),
            organization_name: org["name"].as_str().unwrap_or("Organization").into(),
            project_id: project.into(),
            project_name: p["name"].as_str().unwrap_or("Agent").into(),
        })
    })
}

fn organizations(profile: &Value) -> impl Iterator<Item = &Value> {
    profile["organizations"].as_array().into_iter().flatten()
}

fn projects(org: &Value) -> impl Iterator<Item = &Value> {
    org["projects"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|p| p["id"].is_string())
}

/// An organization (unless `organization` is given), then one of its agents; a list of one is not shown.
async fn pick_scope(
    profile: &Value,
    view: &View,
    input: &mut Input,
    organization: Option<&str>,
) -> Result<Option<Scope>> {
    let orgs: Vec<&Value> = organizations(profile)
        .filter(|org| projects(org).next().is_some())
        .collect();
    if orgs.is_empty() {
        return Err("Your account has no agents (projects) you can chat with".into());
    }
    let org = match organization {
        Some(id) => orgs
            .iter()
            .find(|org| org["id"] == id)
            .copied()
            .ok_or("That organization is not available")?,
        None if orgs.len() == 1 => orgs[0],
        None => {
            let items: Vec<(String, String)> = orgs
                .iter()
                .map(|org| {
                    let count = projects(org).count();
                    (
                        org["name"].as_str().unwrap_or("Organization").into(),
                        format!("{count} agent{}", if count == 1 { "" } else { "s" }),
                    )
                })
                .collect();
            match ui::choose(view, input, "Organization", &items).await? {
                Some(index) => orgs[index],
                None => return Ok(None),
            }
        }
    };
    let mut list: Vec<&Value> = projects(org).collect();
    list.sort_by_key(|p| p["name"].as_str().unwrap_or_default().to_lowercase());
    let project = if list.len() == 1 {
        list[0]
    } else {
        let items: Vec<(String, String)> = list
            .iter()
            .map(|p| {
                (
                    p["name"].as_str().unwrap_or("Agent").into(),
                    p["description"]
                        .as_str()
                        .unwrap_or_default()
                        .chars()
                        .take(60)
                        .collect(),
                )
            })
            .collect();
        match ui::choose(view, input, "Agent", &items).await? {
            Some(index) => list[index],
            None => return Ok(None),
        }
    };
    Ok(scope_of(
        profile,
        project["id"].as_str().unwrap_or_default(),
    ))
}

/// How the list marks a chat that is pinned or settled.
fn status_label(thread: &Value) -> &'static str {
    match thread["preference"]["status"].as_str() {
        Some("PINNED") => "pinned · ",
        Some("SETTLED") => "settled · ",
        _ => "",
    }
}

/// Seconds since 1970 for an ISO 8601 time such as 2026-12-04T13:22:11.123Z (UTC, or with an offset).
fn epoch(text: &str) -> Option<i64> {
    let (date, time) = text.split_once('T')?;
    let mut date = date.split('-').map(|part| part.parse::<i64>());
    let (year, month, day) = (date.next()?.ok()?, date.next()?.ok()?, date.next()?.ok()?);
    let clock = &time[..time
        .find(|c: char| !(c.is_ascii_digit() || c == ':'))
        .unwrap_or(time.len())];
    let mut clock = clock
        .split(':')
        .map(|part| part.parse::<i64>().unwrap_or(0));
    let (hour, minute, second) = (
        clock.next()?,
        clock.next().unwrap_or(0),
        clock.next().unwrap_or(0),
    );
    let offset = time
        .rfind(['+', '-'])
        .filter(|at| *at > 5)
        .map(|at| {
            let sign = if time[at..].starts_with('-') { -1 } else { 1 };
            let mut parts = time[at + 1..]
                .split(':')
                .map(|part| part.parse::<i64>().unwrap_or(0));
            sign * (parts.next().unwrap_or(0) * 3600 + parts.next().unwrap_or(0) * 60)
        })
        .unwrap_or(0);
    // days from the civil date (Howard Hinnant's algorithm)
    let year = if month <= 2 { year - 1 } else { year };
    let era = year.div_euclid(400);
    let yoe = year - era * 400;
    let doy = (153 * (month + if month > 2 { -3 } else { 9 }) + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    Some(days * 86_400 + hour * 3600 + minute * 60 + second - offset)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn iso_times_read_as_seconds_since_1970() {
        assert_eq!(epoch("1970-01-01T00:00:00Z"), Some(0));
        assert_eq!(epoch("2026-12-04T13:22:11.123Z"), Some(1_796_390_531));
        assert_eq!(epoch("2026-12-04T15:22:11+02:00"), Some(1_796_390_531));
        assert_eq!(epoch("not a date"), None);
    }

    #[test]
    fn the_list_marks_pinned_and_settled_chats() {
        let thread = |status| json!({"preference":{"status":status}});
        assert_eq!(status_label(&thread("PINNED")), "pinned · ");
        assert_eq!(status_label(&thread("SETTLED")), "settled · ");
        assert_eq!(status_label(&thread("ACTIVE")), "");
        assert_eq!(status_label(&json!({})), "");
    }

    #[test]
    fn a_project_resolves_to_its_organization() {
        let profile = json!({"organizations":[{"id":"o1","name":"Acme","projects":[{"id":"p1","name":"Support"}]}]});
        let scope = scope_of(&profile, "p1").unwrap();
        assert_eq!(
            (
                scope.organization_name.as_str(),
                scope.project_name.as_str()
            ),
            ("Acme", "Support")
        );
        assert!(scope_of(&profile, "p2").is_none());
    }
}
