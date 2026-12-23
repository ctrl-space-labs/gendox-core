mod api;
mod auth;
mod chat;
mod editor;
mod herdr;
mod installation;
mod jobs;
mod markdown;
mod recovery;
mod settings;
mod ui;

use api::{Api, Result};
use clap::{Parser, Subcommand};
use serde_json::json;
use settings::{FolderChange, Mode, Settings};
use std::{ffi::OsString, io::IsTerminal, path::PathBuf, sync::Arc, time::Duration};
use uuid::Uuid;

#[derive(Parser)]
#[command(
    version,
    about = "Chat with your Gendox agents from a terminal",
    after_help = "With no command, gendox opens a new chat with the agent you used last."
)]
struct Arguments {
    #[arg(long, global = true, env = "GENDOX_SERVER")]
    server: Option<String>,
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    /// Check for or install a newer Gendox CLI.
    Update {
        /// Select a release channel. Installs remember the choice.
        #[arg(long, value_parser = ["stable", "beta", "alpha"])]
        channel: Option<String>,
        /// Show the available version without changing the installation.
        #[arg(long)]
        check: bool,
    },
    /// Remove this CLI installation and keep shared credentials and data.
    Uninstall {
        /// Also sign out and erase local CLI settings and job logs shared by all installations.
        #[arg(long)]
        purge: bool,
    },
    /// Sign in. Over SSH, or with no display, you enter a code on any device instead.
    Login {
        /// Sign in with a code entered on any device.
        #[arg(long, conflicts_with_all = ["browser", "no_browser", "callback_port"])]
        device: bool,
        /// Sign in with the browser on this computer.
        #[arg(long, conflicts_with = "no_browser")]
        browser: bool,
        /// Print the browser sign-in address without opening it.
        #[arg(long)]
        no_browser: bool,
        /// Callback port to forward over SSH for a browser sign-in.
        #[arg(long, value_parser = clap::value_parser!(u16).range(1..))]
        callback_port: Option<u16>,
    },
    /// Sign out: end this computer's session and remove the saved sign-in.
    Logout,
    /// Open a chat: a new one with the agent you used last, unless you pick a thread or project.
    Chat(ChatArgs),
    /// Send one message, show the answer as it comes, and exit.
    Ask(AskArgs),
    /// Follow a background job and answer its approvals.
    Watch { job: String },
    /// List background jobs.
    Status,
    /// Approve the command or tool a background job waits to run.
    Approve {
        job: String,
        /// Decline it instead.
        #[arg(long)]
        decline: bool,
    },
    /// Stop a background job.
    Stop { job: String },
    /// Manage where local tools can write.
    Folders {
        #[command(subcommand)]
        action: FolderAction,
    },
}

#[derive(clap::Args, Default)]
pub struct ChatArgs {
    #[arg(long)]
    thread: Option<Uuid>,
    #[arg(long)]
    project: Option<Uuid>,
    /// A new chat (the default).
    #[arg(long, hide = true, conflicts_with = "thread")]
    new: bool,
    /// Accepted for chats Herdr saved before the full-screen view was removed.
    #[arg(long, hide = true)]
    tui: bool,
    /// Emit JSON Lines with chat events; read approval replies from stdin.
    #[arg(long)]
    json: bool,
    #[arg(long, value_enum)]
    mode: Option<Mode>,
    /// Answer with this model instead of the agent's; /model in a chat keeps the choice.
    #[arg(long)]
    model: Option<String>,
    #[arg(long)]
    cwd: Option<PathBuf>,
    /// Send one message and exit after the turn ends.
    message: Option<String>,
}

#[derive(clap::Args)]
pub struct AskArgs {
    /// Continue this thread; without it, a new chat with --project or the agent you used last.
    #[arg(long)]
    thread: Option<Uuid>,
    #[arg(long)]
    project: Option<Uuid>,
    #[arg(long, value_enum)]
    mode: Option<Mode>,
    /// Answer with this model instead of the agent's.
    #[arg(long)]
    model: Option<String>,
    #[arg(long)]
    cwd: Option<PathBuf>,
    /// Emit JSON Lines with chat events.
    #[arg(long, conflicts_with = "detach")]
    json: bool,
    /// Run in the background; follow it with gendox watch.
    #[arg(long)]
    detach: bool,
    /// The background job this process runs (set by --detach).
    #[arg(long, hide = true)]
    job: Option<String>,
    message: String,
}

#[derive(Subcommand)]
enum FolderAction {
    List,
    Allow { path: PathBuf },
    Use { path: PathBuf },
    Remove { path: PathBuf },
}

#[tokio::main]
async fn main() -> std::process::ExitCode {
    let args = Arguments::parse();
    let json = matches!(&args.command, Some(Command::Chat(chat)) if chat.json)
        || matches!(&args.command, Some(Command::Ask(ask)) if ask.json);
    match run(args).await {
        Ok(()) => std::process::ExitCode::SUCCESS,
        Err(error) => {
            if json {
                println!(
                    "{}",
                    json!({"event":"error", "data":{"message":error.to_string()}})
                );
            } else {
                eprintln!("Gendox: {}", ui::terminal_text(&error.to_string()));
            }
            std::process::ExitCode::FAILURE
        }
    }
}

async fn run(args: Arguments) -> Result<()> {
    let command = args
        .command
        .unwrap_or_else(|| Command::Chat(ChatArgs::default()));
    match &command {
        Command::Update { channel, check } => {
            return installation::update(channel.as_deref(), *check)
        }
        Command::Uninstall { purge } => return installation::uninstall(*purge).await,
        _ => {}
    }
    let settings = Settings::new()?;
    match &command {
        Command::Folders { action } => return folders(&settings, action),
        Command::Status => return jobs::status(&settings),
        Command::Watch { job } => return jobs::watch(&settings, job).await,
        Command::Approve { job, decline } => return jobs::approve(&settings, job, !decline),
        Command::Stop { job } => return jobs::stop(&settings, job).await,
        _ => {}
    }
    let credentials = settings.credentials();
    if matches!(command, Command::Logout) {
        return logout(&credentials).await;
    }
    let server = auth::server(args.server.as_deref(), &credentials)?;
    let http = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(10))
        .read_timeout(Duration::from_secs(60))
        .redirect(reqwest::redirect::Policy::none())
        .build()?;
    match command {
        Command::Login {
            device,
            browser,
            no_browser,
            callback_port,
        } => {
            let method = if device {
                auth::Method::Device
            } else if no_browser {
                auth::Method::Browser { open: false }
            } else if browser || callback_port.is_some() {
                auth::Method::Browser { open: true }
            } else {
                auth::default_method()
            };
            auth::login(&http, server, &credentials, method, callback_port).await?;
            println!("Signed in to Gendox.");
        }
        Command::Chat(chat) => {
            if chat.message.is_none() && (chat.json || !std::io::stdin().is_terminal()) {
                return Err("Pass a message when using --json or redirected input".into());
            }
            let read = chat.message.is_none() || chat.json || std::io::stdin().is_terminal();
            let api = Api::new(http, server.clone(), credentials);
            let integration = if chat.json {
                None
            } else {
                herdr::Herdr::in_pane(server.to_string())
            };
            let options = chat::Options {
                thread: chat.thread,
                project: chat.project,
                mode: chat.mode,
                model: chat.model,
                cwd: chat.cwd,
                json: chat.json,
                message: chat.message,
            };
            let input = ui::Input::terminal(read, chat.json);
            let result = chat::run(
                api,
                &settings,
                server.as_str(),
                options,
                integration.as_ref(),
                None,
                input,
            )
            .await;
            if matches!(result?, chat::Exit::Finished) {
                if let Some(integration) = integration {
                    integration.release().await;
                }
            }
        }
        Command::Ask(ask) => {
            let api = Api::new(http, server.clone(), credentials);
            match (ask.job.clone(), ask.detach) {
                (Some(job), _) => run_job(api, &settings, server.as_str(), &job, ask).await?,
                (None, true) => detach(&settings, server.as_str(), ask).await?,
                (None, false) => {
                    let read = ask.json || std::io::stdin().is_terminal();
                    let input = ui::Input::terminal(read, ask.json);
                    let options = chat::Options {
                        thread: ask.thread,
                        project: ask.project,
                        mode: ask.mode,
                        model: ask.model,
                        cwd: ask.cwd,
                        json: ask.json,
                        message: Some(ask.message),
                    };
                    chat::run(api, &settings, server.as_str(), options, None, None, input).await?;
                }
            }
        }
        _ => unreachable!(),
    }
    Ok(())
}

async fn logout(credentials: &std::path::Path) -> Result<()> {
    let http = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(10))
        .timeout(Duration::from_secs(20))
        .redirect(reqwest::redirect::Policy::none())
        .build()?;
    match auth::logout(&http, credentials).await? {
        None => println!("Not signed in."),
        Some((server, true)) => println!("Signed out of {server}."),
        Some((server, false)) => println!(
            "Signed out of {server} on this computer. The server could not be reached to end the session; it ends when it expires."
        ),
    }
    if std::env::var_os("GENDOX_TOKEN").is_some() {
        println!("GENDOX_TOKEN is still set in this shell and is used until you unset it.");
    }
    Ok(())
}

fn folders(settings: &Settings, action: &FolderAction) -> Result<()> {
    match action {
        FolderAction::List => {
            let folders = settings.folders()?;
            println!(
                "Working folder: {}",
                ui::terminal_text(&folders.working_directory)
            );
            println!(
                "Local execution: {}",
                if folders.enforcement_available {
                    "available"
                } else if folders.full_access_available {
                    "available, without folder write protection"
                } else {
                    "unavailable"
                }
            );
            for folder in folders.folders {
                println!("{}", ui::terminal_text(&folder));
            }
        }
        FolderAction::Allow { path } => settings.change_folder(path, FolderChange::Allow)?,
        FolderAction::Use { path } => settings.change_folder(path, FolderChange::Use)?,
        FolderAction::Remove { path } => settings.change_folder(path, FolderChange::Remove)?,
    }
    Ok(())
}

/// Starts this ask again as a background job and says how to follow it.
async fn detach(settings: &Settings, server: &str, ask: AskArgs) -> Result<()> {
    let (id, dir) = jobs::create(
        settings,
        server,
        ask.project.map(|p| p.to_string()),
        ask.thread.map(|t| t.to_string()),
        &ask.message,
    )?;
    let mut args: Vec<OsString> = vec![
        "--server".into(),
        server.into(),
        "ask".into(),
        "--job".into(),
        id.clone().into(),
    ];
    if let Some(thread) = ask.thread {
        args.extend(["--thread".into(), thread.to_string().into()]);
    }
    if let Some(project) = ask.project {
        args.extend(["--project".into(), project.to_string().into()]);
    }
    if let Some(mode) = ask.mode {
        args.extend(["--mode".into(), mode.to_string().into()]);
    }
    if let Some(model) = ask.model {
        args.extend(["--model".into(), model.into()]);
    }
    if let Some(cwd) = ask.cwd {
        args.extend(["--cwd".into(), cwd.canonicalize()?.into_os_string()]);
    }
    args.extend(["--".into(), ask.message.into()]);
    let record = jobs::spawn(&dir, args).await?;
    if record.shown_state() == "failed" {
        return Err(record
            .error
            .unwrap_or_else(|| "The job failed to start".into())
            .into());
    }
    let id = jobs::display_id(&id);
    println!(
        "Job {id} started{}.",
        record
            .thread
            .map(|t| format!(" in thread {t}"))
            .unwrap_or_default()
    );
    println!("  gendox watch {id}    follow it and answer its approvals");
    println!("  gendox status        list jobs");
    Ok(())
}

/// The background process of a job: one turn, its events written to the job's folder.
async fn run_job(
    api: Api,
    settings: &Settings,
    server: &str,
    id: &str,
    ask: AskArgs,
) -> Result<()> {
    let dir = jobs::find(settings, id)?;
    let log = Arc::new(jobs::JobLog::open(dir.clone())?);
    let heartbeat = log.clone();
    tokio::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(5)).await;
            heartbeat.heartbeat();
        }
    });
    let stopping = log.clone();
    tokio::spawn(async move {
        while !stopping.dir().join("stop").exists() {
            tokio::time::sleep(Duration::from_millis(300)).await;
        }
        // a running command is stopped first, through the same stop file, and its output kept
        tokio::time::sleep(Duration::from_secs(3)).await;
        stopping.finish("stopped", None);
        std::process::exit(0);
    });
    let options = chat::Options {
        thread: ask.thread,
        project: ask.project,
        mode: ask.mode,
        model: ask.model,
        cwd: ask.cwd,
        json: false,
        message: Some(ask.message),
    };
    let result = chat::run(
        api,
        settings,
        server,
        options,
        None,
        Some(log.clone()),
        ui::Input::job(dir),
    )
    .await;
    match result {
        Ok(_) if log.dir().join("stop").exists() => log.finish("stopped", None),
        Ok(_) => log.finish("done", None),
        Err(error) => {
            let disconnected = error.is::<chat::RecoveryTimeout>();
            log.event("error", &json!({"message": error.to_string()}));
            log.finish(
                if disconnected {
                    "disconnected"
                } else {
                    "failed"
                },
                Some(error.to_string()),
            );
        }
    }
    Ok(())
}
