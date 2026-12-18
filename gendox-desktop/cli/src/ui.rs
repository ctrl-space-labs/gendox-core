//! What the CLI shows, written into the terminal's own scrollback: no full-screen view, so scrolling,
//! search and copy work as everywhere else. Colors only on a terminal, and never with NO_COLOR.

use crate::{jobs::JobLog, markdown::Markdown};
use crossterm::style::Stylize;
use serde_json::{json, Value};
use std::{
    io::{self, BufRead, IsTerminal, Write},
    path::PathBuf,
    sync::{Arc, Mutex, Weak},
    time::Duration,
};
use tokio::sync::mpsc::{self, UnboundedReceiver};

#[derive(Clone)]
pub struct View(Arc<Mutex<State>>);

enum Output {
    /// text as it comes, for a pipe or a file
    Plain,
    /// colors, Markdown and a spinner, for a person at a terminal
    Styled,
    /// one JSON event per line, for scripts
    Json,
    /// a background job's log, read by `gendox watch`
    Job(Arc<JobLog>),
}

struct State {
    output: Output,
    markdown: Markdown,
    busy: Option<String>,
    frame: usize,
    spinner: bool,
}

const FRAMES: [&str; 10] = ["⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"];

impl View {
    pub fn new(json: bool, job: Option<Arc<JobLog>>) -> Self {
        let output = match job {
            Some(job) => Output::Job(job),
            None if json => Output::Json,
            None if io::stdout().is_terminal() && std::env::var_os("NO_COLOR").is_none() => {
                Output::Styled
            }
            None => Output::Plain,
        };
        let styled = matches!(output, Output::Styled);
        let view = Self(Arc::new(Mutex::new(State {
            output,
            markdown: Markdown::default(),
            busy: None,
            frame: 0,
            spinner: false,
        })));
        if styled {
            let weak: Weak<Mutex<State>> = Arc::downgrade(&view.0);
            tokio::spawn(async move {
                while let Some(state) = weak.upgrade() {
                    state.lock().unwrap().tick();
                    drop(state);
                    tokio::time::sleep(Duration::from_millis(90)).await;
                }
            });
        }
        view
    }

    pub fn styled(&self) -> bool {
        matches!(self.0.lock().unwrap().output, Output::Styled)
    }

    pub fn event(&self, kind: &str, value: Value) -> io::Result<()> {
        let mut state = self.0.lock().unwrap();
        let styled = match &state.output {
            Output::Json => {
                let mut out = io::stdout().lock();
                serde_json::to_writer(&mut out, &json!({"event": kind, "data": value}))?;
                writeln!(out)?;
                return out.flush();
            }
            Output::Job(job) => {
                job.event(kind, &value);
                return Ok(());
            }
            Output::Styled => true,
            Output::Plain => false,
        };
        state.hide_spinner()?;
        let text = match kind {
            "delta" if value["field"] == "content" || value["field"] == "value" => {
                let text = field(&value, "text");
                if styled {
                    state.markdown.push(text)
                } else {
                    terminal_text(text)
                }
            }
            "history"
                if value["role"] == "assistant"
                    || value["role"] == "you"
                    || value["role"] == "user" =>
            {
                let text = state.markdown.finish();
                let message = field(&value, "value");
                if value["role"] == "assistant" {
                    let mut markdown = Markdown::default();
                    let body = if styled {
                        markdown.push(message) + &markdown.finish()
                    } else {
                        terminal_text(message) + "\n"
                    };
                    format!("{text}{body}\n")
                } else if styled {
                    format!(
                        "{text}{} {}\n",
                        "›".cyan().bold(),
                        terminal_text(message).bold()
                    )
                } else {
                    format!("{text}you: {}\n", terminal_text(message))
                }
            }
            "done" => {
                let text = state.markdown.finish();
                format!("{text}\n")
            }
            _ => {
                let rendered = render(kind, &value, styled);
                let Some(rendered) = rendered else {
                    return Ok(());
                };
                let mut text = state.markdown.finish();
                if !text.is_empty() && !text.ends_with('\n') {
                    text.push('\n');
                }
                text + &rendered
            }
        };
        let mut out = io::stdout().lock();
        out.write_all(text.as_bytes())?;
        out.flush()
    }

    pub fn notice(&self, message: impl AsRef<str>) -> io::Result<()> {
        self.event("notice", json!({"message": message.as_ref()}))
    }

    pub fn error(&self, message: impl AsRef<str>) -> io::Result<()> {
        self.event("error", json!({"message": message.as_ref()}))
    }

    /// The spinner's label while the agent works, or None when it waits for the user.
    pub fn busy(&self, label: Option<&str>) {
        let mut state = self.0.lock().unwrap();
        state.busy = label.map(str::to_owned);
        if label.is_none() {
            let _ = state.hide_spinner();
        }
    }

    /// Writes a line as it is, styled by the caller; for the header and the pickers.
    pub fn line(&self, text: impl AsRef<str>) -> io::Result<()> {
        let mut state = self.0.lock().unwrap();
        if !matches!(state.output, Output::Styled | Output::Plain) {
            return Ok(());
        }
        state.hide_spinner()?;
        let mut out = io::stdout().lock();
        writeln!(out, "{}", text.as_ref())?;
        out.flush()
    }

    fn prompt(&self, prompt: &str) -> io::Result<()> {
        let mut state = self.0.lock().unwrap();
        let styled = match state.output {
            Output::Styled => true,
            Output::Plain => false,
            _ => return Ok(()),
        };
        state.busy = None;
        state.hide_spinner()?;
        let pending = state.markdown.finish();
        let mut out = io::stdout().lock();
        out.write_all(pending.as_bytes())?;
        if styled {
            write!(out, "{}", prompt.cyan().bold())?;
        } else {
            write!(out, "{prompt}")?;
        }
        out.flush()
    }
}

impl State {
    fn tick(&mut self) {
        let Some(label) = self.busy.clone() else {
            return;
        };
        if self.markdown.line_open() {
            return;
        }
        self.frame = (self.frame + 1) % FRAMES.len();
        let mut out = io::stdout().lock();
        let _ = write!(
            out,
            "\r\x1b[2K{} {}",
            FRAMES[self.frame].cyan(),
            label.dark_grey()
        );
        let _ = out.flush();
        self.spinner = true;
    }

    fn hide_spinner(&mut self) -> io::Result<()> {
        if self.spinner {
            self.spinner = false;
            let mut out = io::stdout().lock();
            write!(out, "\r\x1b[2K")?;
            out.flush()?;
        }
        Ok(())
    }
}

/// How an event other than the answer's text reads; None when it shows nothing.
fn render(kind: &str, value: &Value, styled: bool) -> Option<String> {
    let text = match kind {
        "command_output" => {
            let text = terminal_text(field(value, "text"));
            return Some(if styled {
                format!("{}", text.dark_grey())
            } else {
                text
            });
        }
        "tool" => {
            let line = terminal_text(&tool_call_text(value));
            return Some(if styled {
                format!("{} {}\n", "●".dark_cyan(), line.trim().dark_cyan())
            } else {
                line
            });
        }
        "tool_result" => {
            let text = tool_result_text(value)?;
            return Some(if styled {
                format!("{}", terminal_text(&text).dark_grey())
            } else {
                terminal_text(&text)
            });
        }
        "approval" if value["command"].is_null() => {
            let name = terminal_text(field(value, "name"));
            let arguments = terminal_text(&approval_arguments(value));
            return Some(if styled {
                format!(
                    "\n{}\n  {}\n{}\n",
                    "Allow the agent to use this tool?".yellow().bold(),
                    name.bold(),
                    arguments.dark_grey()
                )
            } else {
                format!("\nAllow the agent to use this tool?\n  {name}\n{arguments}\n")
            });
        }
        "approval" => {
            let description = terminal_text(field(value, "description"));
            let command = terminal_text(field(value, "command"));
            let cwd = terminal_text(field(value, "cwd"));
            return Some(if styled {
                format!(
                    "\n{}\n  {}\n  {} {}\n  {}\n",
                    "Run this command on your computer?".yellow().bold(),
                    description.dark_grey(),
                    "$".dark_grey(),
                    command.bold(),
                    format!("in {cwd}").dark_grey()
                )
            } else {
                format!("\n{description}\n$ {command}\nFolder: {cwd}\n")
            });
        }
        "folder_approval" => {
            let directory = terminal_text(field(value, "directory"));
            return Some(if styled {
                format!(
                    "\n{}\n  {}\n  {}\n",
                    "Allow Gendox to write in this folder?".yellow().bold(),
                    directory.bold(),
                    "This adds it to the allowed write folders for future commands on this device."
                        .dark_grey()
                )
            } else {
                format!("\nAllow Gendox to write in this folder?\n{directory}\nThis adds it to the allowed write folders for future commands on this device.\n")
            });
        }
        "notice" => terminal_text(field(value, "message")),
        "error" => {
            let message = terminal_text(field(value, "message"));
            return Some(if styled {
                format!("{}\n", format!("✗ {message}").red())
            } else {
                format!("Error: {message}\n")
            });
        }
        _ => return None,
    };
    Some(if styled {
        format!("{}\n", text.dark_grey())
    } else {
        format!("{text}\n")
    })
}

/// Where answers to prompts come from: the terminal, or a background job's answer file.
pub struct Input {
    lines: Option<UnboundedReceiver<String>>,
    job: Option<PathBuf>,
    /// a person at a terminal: lines are edited with the cursor keys
    editor: bool,
    /// the messages sent in this session, for Up and Down
    history: Vec<String>,
}

impl Input {
    /// Lines typed at the terminal (or piped in), when `read` is set. At a terminal, unless the output
    /// is JSON for a script, the line editor reads them; otherwise whole lines are read as they come.
    pub fn terminal(read: bool, json: bool) -> Self {
        let editor = read && !json && io::stdin().is_terminal() && io::stdout().is_terminal();
        if !read || editor {
            return Self {
                lines: None,
                job: None,
                editor,
                history: Vec::new(),
            };
        }
        let (sender, receiver) = mpsc::unbounded_channel();
        std::thread::spawn(move || {
            for line in io::stdin()
                .lock()
                .lines()
                .map_while(std::result::Result::ok)
            {
                if sender.send(line).is_err() {
                    return;
                }
            }
        });
        Self {
            lines: Some(receiver),
            job: None,
            editor: false,
            history: Vec::new(),
        }
    }

    /// A background job: approvals arrive as an answer file, a stop request as a stop file.
    pub fn job(dir: PathBuf) -> Self {
        Self {
            lines: None,
            job: Some(dir),
            editor: false,
            history: Vec::new(),
        }
    }

    pub fn interactive(&self) -> bool {
        self.editor || (self.lines.is_some() && io::stdin().is_terminal())
    }

    /// The next line, or None at the end of input or on Ctrl+C.
    pub async fn line(&mut self, view: &View, prompt: &str) -> io::Result<Option<String>> {
        if let Some(dir) = &self.job {
            let answer = dir.join("answer.json");
            loop {
                if let Ok(text) = std::fs::read_to_string(&answer) {
                    let _ = std::fs::remove_file(&answer);
                    return Ok(Some(text));
                }
                if dir.join("stop").exists() {
                    return Ok(None);
                }
                tokio::time::sleep(Duration::from_millis(300)).await;
            }
        }
        view.prompt(prompt)?;
        if self.editor {
            // only the chat's own prompt keeps a history; answers to a question do not
            let main = prompt == "› ";
            let history = if main { self.history.as_slice() } else { &[] };
            let line = crate::editor::read_line(prompt.chars().count(), history).await?;
            if let Some(text) = line.as_ref().filter(|text| main && !text.trim().is_empty()) {
                if self.history.last() != Some(text) {
                    self.history.push(text.clone());
                }
            }
            return Ok(line);
        }
        let Some(lines) = &mut self.lines else {
            return Ok(None);
        };
        tokio::select! {
            line = lines.recv() => Ok(line),
            _ = tokio::signal::ctrl_c() => {
                println!();
                Ok(None)
            }
        }
    }

    /// Resolves when the user asks to stop: Ctrl+C, or a job's stop file.
    pub async fn interrupt(&self) {
        match &self.job {
            Some(dir) => {
                while !dir.join("stop").exists() {
                    tokio::time::sleep(Duration::from_millis(300)).await;
                }
            }
            None => {
                let _ = tokio::signal::ctrl_c().await;
            }
        }
    }
}

/// A numbered list to choose from; typing text instead of a number narrows the list.
pub async fn choose(
    view: &View,
    input: &mut Input,
    title: &str,
    items: &[(String, String)],
) -> io::Result<Option<usize>> {
    let styled = view.styled();
    let mut filter = String::new();
    loop {
        let matching: Vec<usize> = (0..items.len())
            .filter(|index| {
                let (label, detail) = &items[*index];
                filter.is_empty()
                    || label.to_lowercase().contains(&filter)
                    || detail.to_lowercase().contains(&filter)
            })
            .collect();
        let shown: Vec<usize> = matching.iter().copied().take(20).collect();
        view.line("")?;
        view.line(if styled {
            format!("{}", title.bold())
        } else {
            title.to_owned()
        })?;
        if shown.is_empty() {
            view.line("  Nothing matches.")?;
        }
        for (number, index) in shown.iter().enumerate() {
            let (label, detail) = &items[*index];
            let label = terminal_text(label);
            let detail = terminal_text(detail);
            view.line(if styled {
                format!(
                    "  {} {}  {}",
                    format!("{:>2}", number + 1).cyan(),
                    label,
                    detail.dark_grey()
                )
            } else {
                format!("  {:>2} {label}  {detail}", number + 1)
            })?;
        }
        if matching.len() > shown.len() {
            let more = format!(
                "  … {} more: type part of a name to narrow the list",
                matching.len() - shown.len()
            );
            view.line(if styled {
                format!("{}", more.dark_grey())
            } else {
                more
            })?;
        }
        let Some(answer) = input
            .line(view, "Number, text to filter, or Enter to cancel › ")
            .await?
        else {
            return Ok(None);
        };
        let answer = answer.trim();
        if answer.is_empty() {
            return Ok(None);
        }
        if let Ok(number) = answer.parse::<usize>() {
            if let Some(index) = number.checked_sub(1).and_then(|n| shown.get(n)) {
                return Ok(Some(*index));
            }
            continue;
        }
        filter = answer.to_lowercase();
    }
}

/// The question for an `approval` event: a command on this computer, or a tool Gendox runs.
pub fn approval_prompt(value: &Value) -> &'static str {
    if value["command"].is_null() {
        "Allow it? [y/N] › "
    } else {
        "Run it? [y/N] › "
    }
}

/// What an `approval` event would run, in one line.
pub fn approval_subject(value: &Value) -> String {
    match value["command"].as_str() {
        Some(command) => format!("$ {command}"),
        None => format!("{} {}", field(value, "name"), field(value, "arguments")),
    }
}

/// A tool's arguments in full, one per line: the user allows exactly what is shown.
fn approval_arguments(value: &Value) -> String {
    let raw = field(value, "arguments");
    match serde_json::from_str::<Value>(raw) {
        Ok(Value::Object(arguments)) => arguments
            .iter()
            .map(|(name, value)| {
                let text = value
                    .as_str()
                    .map(str::to_owned)
                    .unwrap_or_else(|| value.to_string());
                format!("  {name}: {}", text.replace('\n', "\n    "))
            })
            .collect::<Vec<_>>()
            .join("\n"),
        _ => format!("  {raw}"),
    }
}

/// How long ago, in a few characters.
pub fn ago(seconds: i64) -> String {
    match seconds.max(0) {
        s if s < 60 => "just now".into(),
        s if s < 3600 => format!("{} min ago", s / 60),
        s if s < 86_400 => format!("{} h ago", s / 3600),
        s => format!("{} d ago", s / 86_400),
    }
}

/// A tool call as a line: what it does, for the tools whose arguments say it in a few words.
fn tool_call_text(value: &Value) -> String {
    let arguments = &value["arguments"];
    let arguments = match arguments.as_str() {
        Some(text) => serde_json::from_str(text).unwrap_or(Value::Null),
        None => arguments.clone(),
    };
    match field(value, "name") {
        "web_search" => format!("\nSearching the web: {}\n", field(&arguments, "query")),
        "advanced_search" => format!(
            "\nSearching the knowledge: {}\n",
            field(&arguments, "search_query")
        ),
        "run_command" => "\nA command on this computer\n".into(),
        "web_page_read" => format!("\nReading {}\n", field(&arguments, "url")),
        "create_artifact" => format!("\nWriting an artifact: {}\n", field(&arguments, "title")),
        "update_artifact" => "\nChanging an artifact\n".into(),
        name => format!("\nTool: {name}\n"),
    }
}

/// How a tool's result reads in a terminal, by tool; None when there is nothing to add (a command's
/// output was already shown live).
fn tool_result_text(value: &Value) -> Option<String> {
    const MAX: usize = 400;
    let raw = &value["result"];
    let raw_text = raw
        .as_str()
        .map(str::to_owned)
        .unwrap_or_else(|| raw.to_string());
    let result: Value = serde_json::from_str(&raw_text).unwrap_or(Value::Null);
    if result["error"] == "CLIENT_TOOL_CANCELLED" {
        return Some("  Cancelled when you sent a new message.\n".into());
    }
    let text = match field(value, "name") {
        "run_command" => return None,
        _ if result["error"].is_string() => format!(
            "  Error: {}",
            result["message"]
                .as_str()
                .unwrap_or_else(|| field(&result, "error"))
        ),
        "advanced_search" if result["sections"].is_array() => {
            match result["sections"].as_array().map(Vec::len).unwrap_or(0) {
                0 => "  Nothing found.".into(),
                1 => "  Found 1 section.".into(),
                count => format!("  Found {count} sections."),
            }
        }
        "web_search" => match result["results"].as_array() {
            Some(results) if !results.is_empty() => results
                .iter()
                .enumerate()
                .map(|(index, page)| {
                    let url = field(page, "url");
                    let title = Some(field(page, "title"))
                        .filter(|t| !t.is_empty())
                        .unwrap_or(url);
                    format!("  {}. {title}\n     {url}", index + 1)
                })
                .collect::<Vec<_>>()
                .join("\n"),
            _ => "  No results.".into(),
        },
        "web_page_read" if result["text"].is_string() => {
            let lines = result["text"].as_str().unwrap_or_default().lines().count();
            let more = if result["next"].is_string() {
                ", more to read"
            } else {
                ""
            };
            format!("  Read {lines} lines{more}.")
        }
        "create_artifact" | "update_artifact" if result["artifactId"].is_string() => {
            let mut text = format!("  Artifact: {}", field(&result, "title"));
            if let Some(version) = result["version"].as_i64() {
                text.push_str(&format!(" (version {version})"));
            }
            match value["link"].as_str() {
                Some(link) => text.push_str(&format!("\n  Open in the browser: {link}")),
                None => text.push_str("\n  Open it from Artifacts in the Gendox web app."),
            }
            text
        }
        "show_widget" => {
            "  A widget was shown in the Gendox app. Open this chat there to see it.".into()
        }
        _ if raw_text.chars().count() > MAX => format!("  {}…", short(&raw_text, MAX)),
        _ => format!("  {raw_text}"),
    };
    Some(format!("{text}\n"))
}

fn field<'a>(value: &'a Value, key: &str) -> &'a str {
    value[key].as_str().unwrap_or("")
}

fn short(text: &str, count: usize) -> String {
    text.chars().take(count).collect()
}

/// Text from the server or a command, without control characters: it cannot move the cursor or
/// change colors.
pub fn terminal_text(text: &str) -> String {
    text.chars()
        .filter_map(|character| match character {
            '\n' => Some('\n'),
            '\t' => Some(' '),
            '\r' => None,
            value if value.is_control() => None,
            value => Some(value),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tool_approval_shows_every_argument_and_a_command_its_command() {
        let tool = json!({"toolCallId":"1","name":"send_email","arguments":"{\"to\":\"a@example.com\",\"body\":\"one\\ntwo\\u001b[2J\",\"copies\":2}"});
        let text = render("approval", &tool, false).unwrap();
        for part in [
            "send_email",
            "to: a@example.com",
            "one\n    two",
            "copies: 2",
        ] {
            assert!(text.contains(part), "{text}");
        }
        assert!(!text.contains('\x1b'));
        assert!(approval_prompt(&tool).starts_with("Allow it?"));
        assert!(approval_subject(&tool).starts_with("send_email {"));

        let command = json!({"toolCallId":"2","description":"List","command":"ls","cwd":"/work"});
        assert!(render("approval", &command, false)
            .unwrap()
            .contains("$ ls"));
        assert!(approval_prompt(&command).starts_with("Run it?"));
        assert_eq!(approval_subject(&command), "$ ls");
    }

    #[test]
    fn tool_labels_cannot_send_terminal_commands() {
        let payload = "Ελληνικά\x1b]52;c;Y2xpcGJvYXJk\x07\x1b[2J";
        let calls = [
            json!({"name":"web_search","arguments":{"query":payload}}),
            json!({"name":"advanced_search","arguments":json!({"search_query":payload}).to_string()}),
            json!({"name":"web_page_read","arguments":{"url":payload}}),
            json!({"name":"create_artifact","arguments":{"title":payload}}),
            json!({"name":payload}),
        ];
        for call in calls {
            for styled in [false, true] {
                let rendered = render("tool", &call, styled).unwrap();
                assert!(rendered.contains("Ελληνικά"));
                assert!(!rendered.contains("\x1b]52;"));
                assert!(!rendered.contains("\x1b[2J"));
                assert!(!rendered.contains('\x07'));
            }
        }
    }

    #[test]
    fn a_web_search_reads_as_numbered_titles_and_links() {
        let result = json!({"query":"rust","results":[
            {"title":"The Rust Book","url":"https://doc.rust-lang.org/book/"},
            {"title":"","url":"https://example.com/"}]});
        let text =
            tool_result_text(&json!({"name":"web_search","result":result.to_string()})).unwrap();
        assert_eq!(
            text,
            "  1. The Rust Book\n     https://doc.rust-lang.org/book/\n  2. https://example.com/\n     https://example.com/\n"
        );
        let none = json!({"query":"x","results":[]}).to_string();
        assert_eq!(
            tool_result_text(&json!({"name":"web_search","result":none})).unwrap(),
            "  No results.\n"
        );
        assert_eq!(
            tool_call_text(&json!({"name":"web_search","arguments":"{\"query\":\"rust\"}"})),
            "\nSearching the web: rust\n"
        );
    }

    #[test]
    fn an_artifact_reads_as_its_title_and_link() {
        let result =
            json!({"artifactId":"a1","version":2,"title":"Sales report","kind":"html"}).to_string();
        let linked =
            json!({"name":"create_artifact","result":result,"link":"https://app.example/x"});
        assert_eq!(
            tool_result_text(&linked).unwrap(),
            "  Artifact: Sales report (version 2)\n  Open in the browser: https://app.example/x\n"
        );
        let unlinked = json!({"name":"update_artifact","result":result});
        assert!(tool_result_text(&unlinked)
            .unwrap()
            .contains("Open it from Artifacts"));
    }

    #[test]
    fn a_knowledge_search_reads_as_its_query_and_how_much_it_found() {
        let call = json!({"name":"advanced_search","arguments":"{\"search_query\":\"refunds\"}"});
        assert_eq!(
            tool_call_text(&call),
            "\nSearching the knowledge: refunds\n"
        );
        let none = json!({"search_query":"refunds","sections":[]}).to_string();
        assert_eq!(
            tool_result_text(&json!({"name":"advanced_search","result":none})).unwrap(),
            "  Nothing found.\n"
        );
        let two = json!({"search_query":"refunds","sections":[{},{}]}).to_string();
        assert_eq!(
            tool_result_text(&json!({"name":"advanced_search","result":two})).unwrap(),
            "  Found 2 sections.\n"
        );
    }

    #[test]
    fn commands_cancellations_errors_and_long_results() {
        assert!(tool_result_text(&json!({"name":"run_command","result":"{}"})).is_none());
        let cancelled = json!({"error":"CLIENT_TOOL_CANCELLED","message":"..."}).to_string();
        assert_eq!(
            tool_result_text(&json!({"name":"run_command","result":cancelled})).unwrap(),
            "  Cancelled when you sent a new message.\n"
        );
        let failed = json!({"error":"WEB_SEARCH_FAILED","message":"No key"}).to_string();
        assert_eq!(
            tool_result_text(&json!({"name":"web_search","result":failed})).unwrap(),
            "  Error: No key\n"
        );
        let long = "x".repeat(1000);
        let text = tool_result_text(&json!({"name":"advanced_search","result":long})).unwrap();
        assert_eq!(text.chars().count(), 2 + 400 + 1 + 1);
    }
}
