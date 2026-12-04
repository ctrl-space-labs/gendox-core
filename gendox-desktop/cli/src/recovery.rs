//! Status polling after a stream disconnects. Active turns and transient request failures are
//! retried, as in the browser. The CLI additionally bounds the time it spends recovering.

use crate::api::{Result, Waiting};
use std::{future::Future, time::Duration};
use tokio::time::{sleep_until, timeout, Instant};

pub struct Recovery {
    remaining: Duration,
    next_poll: Instant,
}

impl Default for Recovery {
    fn default() -> Self {
        Self {
            remaining: Duration::from_secs(5 * 60),
            next_poll: Instant::now(),
        }
    }
}

impl Recovery {
    /// None means the client stopped waiting, not that the server task failed. The budget includes
    /// stalled HTTP requests and repeated tool-result delivery recovery, but excludes time spent
    /// running commands or waiting for the user's approval between polls.
    pub async fn poll<F, Fut>(&mut self, mut status: F) -> Option<Waiting>
    where
        F: FnMut() -> Fut,
        Fut: Future<Output = Result<Waiting>>,
    {
        if self.remaining.is_zero() {
            return None;
        }
        let started = Instant::now();
        let result = timeout(self.remaining, async {
            loop {
                sleep_until(self.next_poll).await;
                self.next_poll = Instant::now() + Duration::from_secs(5);
                match status().await {
                    Ok(status) if status.status != "GENERATING" => return status,
                    // A healthy active turn is not a failed retry. A later poll also retries a
                    // request that failed, without resending the question or executing a tool.
                    _ => {}
                }
            }
        })
        .await;
        self.remaining = self.remaining.saturating_sub(started.elapsed());
        result.ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{collections::VecDeque, future};

    fn status(value: &str) -> Waiting {
        serde_json::from_value(serde_json::json!({
            "status":value, "threadId":"thread", "pendingCalls":[]
        }))
        .unwrap()
    }

    #[tokio::test(start_paused = true)]
    async fn a_healthy_turn_can_take_more_than_five_polls() {
        let mut recovery = Recovery::default();
        let started = Instant::now();
        let mut calls = 0;
        let result = recovery
            .poll(|| {
                calls += 1;
                future::ready(Ok(status(if calls > 6 { "IDLE" } else { "GENERATING" })))
            })
            .await
            .unwrap();
        assert_eq!(result.status, "IDLE");
        assert_eq!(calls, 7);
        assert_eq!(started.elapsed(), Duration::from_secs(30));
    }

    #[tokio::test(start_paused = true)]
    async fn transient_errors_are_retried_and_terminal_or_tool_states_are_returned() {
        for end in ["IDLE", "FAILED", "WAITING_FOR_TOOLS"] {
            let mut replies = VecDeque::from([
                Err("temporary connection failure".into()),
                Ok(status("GENERATING")),
                Ok(status(end)),
            ]);
            let result = Recovery::default()
                .poll(|| future::ready(replies.pop_front().unwrap()))
                .await
                .unwrap();
            assert_eq!(result.status, end);
            assert!(replies.is_empty());
        }
    }

    #[tokio::test(start_paused = true)]
    async fn endless_generation_and_stalled_requests_are_bounded_by_five_minutes() {
        let started = Instant::now();
        assert!(Recovery::default()
            .poll(|| future::ready(Ok(status("GENERATING"))))
            .await
            .is_none());
        assert_eq!(started.elapsed(), Duration::from_secs(300));
        let started = Instant::now();
        assert!(Recovery::default()
            .poll(future::pending::<Result<Waiting>>)
            .await
            .is_none());
        assert_eq!(started.elapsed(), Duration::from_secs(300));
    }

    #[tokio::test(start_paused = true)]
    async fn repeated_tool_delivery_recovery_is_paced_and_does_not_restart_the_budget() {
        let mut recovery = Recovery::default();
        let started = Instant::now();
        let mut polls = 0;
        loop {
            let result = recovery
                .poll(|| {
                    polls += 1;
                    future::ready(Ok(status("WAITING_FOR_TOOLS")))
                })
                .await;
            if result.is_none() {
                break;
            }
        }
        assert_eq!(started.elapsed(), Duration::from_secs(300));
        assert!(polls <= 61);
    }

    #[tokio::test(start_paused = true)]
    async fn waiting_for_user_input_does_not_consume_the_recovery_budget() {
        let mut recovery = Recovery::default();
        assert!(recovery
            .poll(|| future::ready(Ok(status("WAITING_FOR_TOOLS"))))
            .await
            .is_some());
        tokio::time::advance(Duration::from_secs(3600)).await;
        let started = Instant::now();
        assert!(recovery
            .poll(|| future::ready(Ok(status("GENERATING"))))
            .await
            .is_none());
        assert_eq!(started.elapsed(), Duration::from_secs(300));
    }
}
