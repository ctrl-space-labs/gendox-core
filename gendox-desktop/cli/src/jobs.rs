//! Background chats: `gendox ask --detach` starts the CLI again as a process of its own, not tied to the
//! terminal, which runs one turn and writes everything it shows to a job folder. `watch`, `status`,
//! `approve` and `stop` read and answer that folder: files only, the same on every platform.
//!
//! A job folder holds `job.json` (its state, kept current by the job), `events.jsonl` (the events as
//! `--json` prints them), and, written by the other commands, `answer.json` (an approval) and `stop`.

use crate::{
    api::Result,
    herdr::Herdr,
    settings::{self, Settings},
    ui::{self, Input, View},
};
use crossterm::style::Stylize;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::HashSet,
    ffi::OsString,
    fs::{self, OpenOptions},
    io::{self, IsTerminal, Read, Seek, SeekFrom, Write},
    path::{Path, PathBuf},
    process::Stdio,
    sync::Mutex,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

const FINAL: [&str; 4] = ["done", "failed", "stopped", "disconnected"];
/// Finished jobs are removed after a week.
const KEEP_FINISHED: u64 = 7 * 86_400;
/// A running job updates its record at least every few seconds; one that stopped doing so has ended.
const LOST_AFTER: u64 = 30;

#[derive(Clone, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Record {
    pub id: String,
    pub server: String,
    pub project: Option<String>,
    pub thread: Option<String>,
    pub message: String,
    pub state: String,
    pub pid: u32,
    pub started_at: u64,
    pub updated_at: u64,
    /// the approval it waits for: the `approval` event
    pub pending: Option<Value>,
    pub last: Option<String>,
    pub error: Option<String>,
}

impl Record {
    pub fn shown_state(&self) -> &str {
        if !FINAL.contains(&self.state.as_str())
            && now().saturating_sub(self.updated_at) > LOST_AFTER
        {
            "lost"
        } else {
            &self.state
        }
    }

    pub fn finished(&self) -> bool {
        let state = self.shown_state();
        FINAL.contains(&state) || state == "lost"
    }
}

fn root(settings: &Settings) -> PathBuf {
    settings.root.join("jobs")
}

/// UUIDs are stored in full; their prefix keeps terminal output and commands compact.
pub fn display_id(id: &str) -> &str {
    id.get(..8).unwrap_or(id)
}

pub fn load(dir: &Path) -> Result<Record> {
    settings::load(&dir.join("job.json"))?.ok_or_else(|| "The job has no record".into())
}

/// A job folder by its id, or by the start of it.
pub fn find(settings: &Settings, id: &str) -> Result<PathBuf> {
    if id.is_empty() || !id.chars().all(|c| c.is_ascii_hexdigit() || c == '-') {
        return Err(format!("{id} is not a job id. See gendox status").into());
    }
    let exact = root(settings).join(id);
    if exact.is_dir() {
        return Ok(exact);
    }
    let matches: Vec<PathBuf> = fs::read_dir(root(settings))
        .into_iter()
        .flatten()
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| {
            path.file_name()
                .and_then(|name| name.to_str())
                .is_some_and(|name| name.starts_with(id))
        })
        .collect();
    match matches.as_slice() {
        [dir] => Ok(dir.clone()),
        [] => Err(format!("No job {id}. See gendox status").into()),
        _ => Err(format!("More than one job starts with {id}: give more of its id").into()),
    }
}

/// The jobs, the newest first; finished ones older than a week are removed.
pub fn list(settings: &Settings) -> Vec<Record> {
    let mut records = Vec::new();
    for dir in fs::read_dir(root(settings))
        .into_iter()
        .flatten()
        .flatten()
        .map(|entry| entry.path())
    {
        let Ok(record) = load(&dir) else { continue };
        if record.finished() && now().saturating_sub(record.updated_at) > KEEP_FINISHED {
            let _ = fs::remove_dir_all(&dir);
            continue;
        }
        records.push(record);
    }
    records.sort_by(|a, b| b.started_at.cmp(&a.started_at));
    records
}

/// A new job's folder and record.
pub fn create(
    settings: &Settings,
    server: &str,
    project: Option<String>,
    thread: Option<String>,
    message: &str,
) -> Result<(String, PathBuf)> {
    let root = root(settings);
    fs::create_dir_all(&root)?;
    let (id, dir) = loop {
        let id = uuid::Uuid::new_v4().to_string();
        let dir = root.join(&id);
        match fs::create_dir(&dir) {
            Ok(()) => break (id, dir),
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists => continue,
            Err(error) => return Err(error.into()),
        }
    };
    let record = Record {
        id: id.clone(),
        server: server.into(),
        project,
        thread,
        message: message.into(),
        state: "starting".into(),
        started_at: now(),
        updated_at: now(),
        ..Record::default()
    };
    settings::save(&dir.join("job.json"), &record)?;
    Ok((id, dir))
}

/// Starts the CLI again with `args`, as a background process for the job, and waits until it has
/// a thread (or ended), so the caller can say where it runs.
pub async fn spawn(dir: &Path, args: Vec<OsString>) -> Result<Record> {
    let stderr = fs::File::create(dir.join("stderr.log"))?;
    let mut command = std::process::Command::new(std::env::current_exe()?);
    command
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(stderr);
    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        // its own process group: Ctrl+C in this terminal does not reach it
        command.process_group(0);
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const DETACHED_PROCESS: u32 = 0x0000_0008;
        const CREATE_NEW_PROCESS_GROUP: u32 = 0x0000_0200;
        command.creation_flags(DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP);
    }
    command.spawn()?;
    for _ in 0..100 {
        let record = load(dir)?;
        if record.thread.is_some() || record.finished() {
            return Ok(record);
        }
        tokio::time::sleep(Duration::from_millis(200)).await;
    }
    load(dir)
}

/// The job's side: every event goes to its log, and the record follows what happens.
pub struct JobLog {
    dir: PathBuf,
    record: Mutex<Record>,
    events: Mutex<fs::File>,
}

impl JobLog {
    pub fn open(dir: PathBuf) -> Result<Self> {
        let mut record = load(&dir)?;
        record.pid = std::process::id();
        record.state = "working".into();
        record.updated_at = now();
        settings::save(&dir.join("job.json"), &record)?;
        let events = OpenOptions::new()
            .create(true)
            .append(true)
            .open(dir.join("events.jsonl"))?;
        Ok(Self {
            dir,
            record: Mutex::new(record),
            events: Mutex::new(events),
        })
    }

    pub fn dir(&self) -> &Path {
        &self.dir
    }

    pub fn event(&self, kind: &str, value: &Value) {
        if let Ok(mut file) = self.events.lock() {
            let _ = writeln!(file, "{}", json!({"event": kind, "data": value}));
        }
        let mut record = self.record.lock().unwrap();
        match kind {
            "start" => record.thread = value["threadId"].as_str().map(str::to_owned),
            "approval" => {
                record.state = "waiting".into();
                record.pending = Some(value.clone());
                record.last = Some(format!("Waiting to run: {}", ui::approval_subject(value)));
            }
            "command_start" | "local_result" => {
                record.state = "working".into();
                record.pending = None;
            }
            "tool" => record.last = value["name"].as_str().map(|name| format!("Tool: {name}")),
            "notice" => record.last = value["message"].as_str().map(str::to_owned),
            "error" => record.error = value["message"].as_str().map(str::to_owned),
            "done" => record.last = Some("Answered".into()),
            // the answer's text is in the log; the record is not rewritten for every piece of it
            _ => return,
        }
        record.updated_at = now();
        let _ = settings::save(&self.dir.join("job.json"), &*record);
    }

    pub fn heartbeat(&self) {
        let mut record = self.record.lock().unwrap();
        record.updated_at = now();
        let _ = settings::save(&self.dir.join("job.json"), &*record);
    }

    pub fn finish(&self, state: &str, error: Option<String>) {
        let mut record = self.record.lock().unwrap();
        if FINAL.contains(&record.state.as_str()) {
            return;
        }
        record.state = state.into();
        record.pending = None;
        if error.is_some() {
            record.error = error;
        }
        record.updated_at = now();
        let _ = settings::save(&self.dir.join("job.json"), &*record);
    }
}

fn styled() -> bool {
    io::stdout().is_terminal() && std::env::var_os("NO_COLOR").is_none()
}

fn state_label(state: &str) -> String {
    let label = format!("{state:<8}");
    if !styled() {
        return label;
    }
    match state {
        "done" => format!("{}", label.green()),
        "waiting" => format!("{}", label.yellow().bold()),
        "working" | "starting" => format!("{}", label.cyan()),
        _ => format!("{}", label.red()),
    }
}

fn short(text: &str, count: usize) -> String {
    let line = ui::terminal_text(text).replace('\n', " ");
    if line.chars().count() > count {
        format!("{}…", line.chars().take(count - 1).collect::<String>())
    } else {
        line
    }
}

pub fn status(settings: &Settings) -> Result<()> {
    let records = list(settings);
    if records.is_empty() {
        println!("No background jobs. Start one with gendox ask --detach \"…\"");
        return Ok(());
    }
    for record in records {
        let label = display_id(&record.id);
        let id = if styled() {
            format!("{}", label.cyan())
        } else {
            label.to_owned()
        };
        let age = ui::ago(now().saturating_sub(record.started_at) as i64);
        println!(
            "{id}  {}  {age:<10}  {}",
            state_label(record.shown_state()),
            short(&record.message, 48)
        );
        let detail = match (record.shown_state(), &record.error, &record.last) {
            ("waiting", _, _) => format!("gendox watch {label}  ·  gendox approve {label}"),
            (_, Some(error), _) => short(error, 70),
            (_, _, Some(last)) => short(last, 70),
            _ => String::new(),
        };
        if !detail.is_empty() {
            println!(
                "        {}",
                if styled() {
                    format!("{}", detail.dark_grey())
                } else {
                    detail
                }
            );
        }
    }
    Ok(())
}

pub fn approve(settings: &Settings, id: &str, approved: bool) -> Result<()> {
    let dir = find(settings, id)?;
    let record = load(&dir)?;
    let waiting = record.shown_state() == "waiting";
    let pending = record
        .pending
        .filter(|_| waiting)
        .ok_or("This job is not waiting for an approval")?;
    let call = pending["toolCallId"]
        .as_str()
        .ok_or("The approval has no tool call")?;
    settings::save(
        &dir.join("answer.json"),
        &json!({"toolCallId": call, "approved": approved}),
    )?;
    println!(
        "{} {}",
        if approved { "Approved:" } else { "Declined:" },
        ui::terminal_text(&ui::approval_subject(&pending))
    );
    Ok(())
}

pub async fn stop(settings: &Settings, id: &str) -> Result<()> {
    let dir = find(settings, id)?;
    if load(&dir)?.finished() {
        println!("Job {id} has already ended.");
        return Ok(());
    }
    fs::write(dir.join("stop"), b"")?;
    for _ in 0..40 {
        if load(&dir)?.finished() {
            println!("Job {id} stopped.");
            return Ok(());
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
    println!("Asked job {id} to stop; it has not ended yet. Check gendox status.");
    Ok(())
}

/// Shows a job as it runs, from its first event, and answers its approvals at this terminal.
/// Ctrl+C stops watching; the job keeps running.
pub async fn watch(settings: &Settings, id: &str) -> Result<()> {
    let dir = find(settings, id)?;
    // In a Herdr pane, the pane shows the job's state, and Herdr watches the job again after a restart.
    let herdr = Herdr::in_pane(load(&dir)?.server);
    let result = follow(&dir, herdr.as_ref()).await;
    if let Some(herdr) = herdr {
        herdr.release().await;
    }
    result
}

/// The job's state as Herdr shows a pane: working, blocked on an approval, or idle; sent on a change.
struct HerdrState<'a> {
    herdr: Option<&'a Herdr>,
    job: String,
    sent: &'static str,
}

fn waiting_for(record: &Record) -> &'static str {
    match &record.pending {
        Some(pending) if pending["command"].is_null() => "Tool approval",
        _ => "Command approval",
    }
}

impl HerdrState<'_> {
    fn report(&mut self, record: &Record) {
        let (state, reason) = match record.shown_state() {
            "waiting" => ("blocked", Some(waiting_for(record))),
            "working" | "starting" => ("working", None),
            _ => ("idle", None),
        };
        if let Some(herdr) = self.herdr.filter(|_| self.sent != state) {
            herdr.report_job(state, &self.job, reason);
            self.sent = state;
        }
    }
}

async fn follow(dir: &Path, herdr: Option<&Herdr>) -> Result<()> {
    let dir = dir.to_path_buf();
    let view = View::new(false, None);
    let mut input = Input::terminal(io::stdin().is_terminal(), false);
    let record = load(&dir)?;
    let title = format!(
        "Job {} · {}",
        display_id(&record.id),
        short(&record.message, 60)
    );
    view.line(if view.styled() {
        format!("{}", title.bold())
    } else {
        title
    })?;
    let hint = "Ctrl+C stops watching; the job keeps running.";
    view.line(if view.styled() {
        format!("{}", hint.dark_grey())
    } else {
        hint.into()
    })?;
    let mut log = Tail::new(dir.join("events.jsonl"));
    let mut answered = HashSet::new();
    let mut pane = HerdrState {
        herdr,
        job: record.id.clone(),
        sent: "",
    };
    loop {
        log.show(&view)?;
        let record = load(&dir)?;
        pane.report(&record);
        if record.finished() {
            log.show(&view)?;
            view.busy(None);
            let end = match record.shown_state() {
                "done" => "The job is done.".to_owned(),
                "lost" => "The job ended without finishing (its process stopped).".to_owned(),
                state => format!(
                    "The job {state}{}",
                    record
                        .error
                        .clone()
                        .map(|e| format!(": {e}"))
                        .unwrap_or_default()
                ),
            };
            view.notice(end)?;
            if let Some(thread) = record.thread {
                view.notice(format!("Continue it with: gendox chat --thread {thread}"))?;
            }
            return Ok(());
        }
        let waiting = record
            .pending
            .as_ref()
            .and_then(|p| p["toolCallId"].as_str())
            .map(str::to_owned);
        match (record.shown_state(), waiting) {
            ("waiting", Some(call)) if !answered.contains(&call) && input.interactive() => {
                view.busy(None);
                let prompt = record.pending.as_ref().map(ui::approval_prompt);
                let answer = tokio::select! {
                    answer = input.line(&view, prompt.unwrap_or_default()) => Some(answer?),
                    _ = answered_elsewhere(&dir, &call) => None,
                };
                match answer {
                    Some(None) => return Ok(()),
                    Some(Some(text)) => {
                        let approved =
                            matches!(text.trim().to_ascii_lowercase().as_str(), "y" | "yes");
                        settings::save(
                            &dir.join("answer.json"),
                            &json!({"toolCallId": call, "approved": approved}),
                        )?;
                    }
                    None => {
                        println!();
                        view.notice("Answered elsewhere.")?;
                    }
                }
                answered.insert(call);
                continue;
            }
            ("waiting", _) => view.busy(None),
            _ => view.busy(Some("Working")),
        }
        tokio::select! {
            _ = tokio::time::sleep(Duration::from_millis(300)) => {}
            _ = tokio::signal::ctrl_c() => {
                view.busy(None);
                println!();
                return Ok(());
            }
        }
    }
}

async fn answered_elsewhere(dir: &Path, call: &str) {
    loop {
        tokio::time::sleep(Duration::from_millis(300)).await;
        let Ok(record) = load(dir) else { return };
        let still = record.shown_state() == "waiting"
            && record
                .pending
                .as_ref()
                .and_then(|p| p["toolCallId"].as_str())
                == Some(call);
        if !still {
            return;
        }
    }
}

/// The events written to a job's log since the last read.
struct Tail {
    path: PathBuf,
    offset: u64,
    partial: String,
}

impl Tail {
    fn new(path: PathBuf) -> Self {
        Self {
            path,
            offset: 0,
            partial: String::new(),
        }
    }

    fn show(&mut self, view: &View) -> Result<()> {
        let Ok(mut file) = fs::File::open(&self.path) else {
            return Ok(());
        };
        file.seek(SeekFrom::Start(self.offset))?;
        let mut bytes = Vec::new();
        file.read_to_end(&mut bytes)?;
        self.offset += bytes.len() as u64;
        self.partial.push_str(&String::from_utf8_lossy(&bytes));
        while let Some(end) = self.partial.find('\n') {
            let line: String = self.partial.drain(..=end).collect();
            let Ok(event) = serde_json::from_str::<Value>(&line) else {
                continue;
            };
            let kind = event["event"].as_str().unwrap_or_default().to_owned();
            if kind == "approval" {
                view.busy(None);
            }
            view.event(&kind, event["data"].clone())?;
        }
        Ok(())
    }
}

pub fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}
