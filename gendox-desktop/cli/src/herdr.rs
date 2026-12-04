use std::{
    ffi::OsString,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::{process::Command, sync::watch, task::JoinHandle};

#[derive(Clone)]
struct Report {
    state: &'static str,
    reason: Option<&'static str>,
    /// the session Herdr restores and the gendox arguments that restore it
    resume: Option<(String, Vec<String>)>,
}

/// Status for Herdr, when the CLI runs in one of its panes: working, blocked on the user, or idle,
/// and the command that opens the same thing again after Herdr restarts.
pub struct Herdr {
    tx: watch::Sender<Option<Report>>,
    worker: JoinHandle<()>,
    server: String,
}

impl Herdr {
    pub fn in_pane(server: String) -> Option<Self> {
        if std::env::var("HERDR_ENV").ok().as_deref() != Some("1") {
            return None;
        }
        let program = std::env::var_os("HERDR_BIN_PATH")?;
        let pane = std::env::var_os("HERDR_PANE_ID")?;
        std::env::var_os("HERDR_SOCKET_PATH")?;
        let (tx, mut rx) = watch::channel(None::<Report>);
        let worker = tokio::spawn(async move {
            let mut seq = 0;
            while rx.changed().await.is_ok() {
                let mut args = vec![OsString::from("pane")];
                let report = rx.borrow_and_update().clone();
                let release = {
                    match report.as_ref() {
                        Some(report) => {
                            args.extend([
                                "report-agent".into(),
                                pane.clone(),
                                "--source".into(),
                                "gendox".into(),
                                "--agent".into(),
                                "gendox".into(),
                                "--state".into(),
                                report.state.into(),
                            ]);
                            if let Some(reason) = report.reason {
                                args.extend(["--message".into(), reason.into()]);
                            }
                            false
                        }
                        None => {
                            args.extend([
                                "release-agent".into(),
                                pane.clone(),
                                "--source".into(),
                                "gendox".into(),
                                "--agent".into(),
                                "gendox".into(),
                            ]);
                            true
                        }
                    }
                };
                seq = (SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .unwrap_or_default()
                    .as_micros())
                .max(seq + 1);
                args.extend(["--seq".into(), seq.to_string().into()]);
                if let Some((session, resume)) = report.and_then(|report| report.resume) {
                    args.extend([
                        "--agent-session-id".into(),
                        session.into(),
                        "--".into(),
                        "gendox".into(),
                    ]);
                    args.extend(resume.into_iter().map(OsString::from));
                }
                let _ = tokio::time::timeout(
                    Duration::from_millis(750),
                    Command::new(&program)
                        .args(args)
                        .kill_on_drop(true)
                        .output(),
                )
                .await;
                if release {
                    break;
                }
            }
        });
        Some(Self { tx, worker, server })
    }

    /// A chat: Herdr reopens its thread.
    pub fn report(&self, state: &'static str, thread: Option<&str>, reason: Option<&'static str>) {
        let resume = thread.map(|thread| {
            let args = ["--server", &self.server, "chat", "--thread", thread];
            (thread.to_owned(), args.map(str::to_owned).to_vec())
        });
        let _ = self.tx.send(Some(Report {
            state,
            reason,
            resume,
        }));
    }

    /// `gendox watch` of a background job: Herdr watches the same job again.
    pub fn report_job(&self, state: &'static str, job: &str, reason: Option<&'static str>) {
        let resume = (
            format!("job-{job}"),
            vec!["watch".to_owned(), job.to_owned()],
        );
        let _ = self.tx.send(Some(Report {
            state,
            reason,
            resume: Some(resume),
        }));
    }

    pub async fn release(self) {
        let _ = self.tx.send(None);
        let _ = self.worker.await;
    }
}
