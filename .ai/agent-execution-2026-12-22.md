# One conversation across devices

22 December 2026 · Extension of the [agent roadmap](agentic-platform-roadmap-2026-12-23.md) for RUN-1/3, CODE-2/3, CLIENT-3d and CHAN-1. See [the CLI](gendox-cli-2026-12-23.md) and [the first scheduler design](agent-automations-2026-12-18.md). This is the current design, replacing the [original](cross-device-execution-2026-12-18.md). Cross-device delivery remains planned. UTC scheduling supersedes the earlier local cron examples, including the [briefing](agent-connections-2026-12-18.md).

## The behavior to prove

Start work in the CLI on a server. Close the laptop. The process on the server keeps running. On completion the phone receives a notification, opens the same private thread and shows the answer. Send a follow-up from the phone to that server's workspace. The CLI shows the message exactly once and the phone follows the same turn live. A schedule can submit the same prompt. Neither sender has to emulate a terminal.

A foreground process that exits on SSH disconnect cannot receive work. Use an existing detached job for a running turn. Receiving later turns requires an opted-in long-lived CLI process, or an explicit offline state.

## Separate three decisions

1. **Who sent the turn?** Keep the signed-in user or schedule owner, organization, project, thread and a stable submission ID. Validate the assignment on receipt and again on execution and approval. A schedule supplies timing and a prompt.
2. **Where does the work run?** The backend always runs the agent loop and owns conversation history, model calls, connection credentials and turn state. A chosen executor supplies workspace context and local tools. Keep backend tools available without a device. Bind an approval to the actor, call, arguments, target and workspace. A change of target requires a new decision.
3. **Who can observe it?** Authorized clients subscribe to the thread. Viewing grants no execution privileges. The signed-in owner can decide a pending call. The proposed phone flow needs a security review before rollout. Keep private notifications minimal and fetch content after sign-in.

## One path from submission to completion

- Chat, events and schedules submit through the same backend path. Deduplicate by owner and submission ID. Resolve a one-turn override first, then the thread's pinned device and workspace, then an optional agent default. An override leaves the thread unchanged. Without a target, run with backend capabilities only.
- When a chosen device is offline, fail immediately. Do not queue or choose another machine. A future routing policy could select an equivalent authorized workspace before any work starts.
- The backend saves one user message. The target receives a reference and supplies the workspace context and local tool handlers the CLI already uses. Render the message as if entered locally, after command parsing. Never inject keystrokes, interpret it as a CLI command or submit it again.
- Stream an approval request to the owner's authorized devices. The backend verifies the decision once against the pending turn, call, arguments, owner, project and executor claim. Relay the accepted decision to the chosen client through its local approval handler. The device enforces local restrictions. A viewer cannot approve by virtue of receiving the stream. Test replay, revocation and target changes before enabling this flow.
- Stream the saved thread's progress to authorized viewers. Use the existing completion listener, message history, waiting turns and status API. A reconnect fetches saved messages and resumes from a sequence number. Persist important state transitions and tool decisions. Ephemeral text deltas may be replaced by a snapshot.
- Only one executor holds a time-limited claim per call. Check its current claim ID before accepting results. An offline target fails the request before execution. Offer an explicit retry. If work might already have run, show an uncertain outcome and reconcile it before any replay. Never move a local write to another machine automatically.
- If a service has no connected action handler, omit that action when offering tools and give an explicit unavailable result for stale calls. Human approval and device availability are independent.

## Presence and delivery

Give each installation a revocable identity per account and server. Track short-lived sessions separately from installations. Show device name, client type, last seen, approved workspace and current capabilities. Connected, authorized and available for this workspace are distinct. A browser tab can view and approve while the CLI owns a working directory.

Start with an authenticated outbound connection or short polling for pending assignments. A WebSocket can carry heartbeats and wake-ups. Use expiring presence shared across API instances. Keep durable assignments in PostgreSQL so reconnects and restarts do not lose requests. Introduce a shared event relay when connections span nodes. Recheck access for each subscription and operation, including after logout or revocation. See [OWASP WebSocket guidance](https://cheatsheetseries.owasp.org/cheatsheets/WebSocket_Security_Cheat_Sheet.html).

Publish completion, approval-needed, failure and target-unavailable events with a thread link. The in-app inbox and push delivery consume the same events. Deduplicate notifications and suppress redundant alerts for someone already watching. Mobile push delivery, device registration and deep links still need provider-specific work.

## Scheduling now

Store cron and evaluate its six fields in UTC. Persist instants and exchange UTC timestamps. Only display converts to local time. For example, `0 0 6 * * MON-FRI` fires at 06:00 UTC every weekday. Its local display shifts with daylight saving. A fixed local wall-clock recurrence would be a different product requirement. Existing non-UTC recurring schedules need review before being enabled with UTC semantics.

## Verified baseline and first regression test

On 19 December at `34c07546`, a detached Rust CLI job completed after its launcher exited. A separately signed-in phone-sized browser opened the saved thread and sent a follow-up. The CLI continued that thread and a browser reload showed all three prompts and replies in order, without duplicates. This was a one-off local check with mock models and local commands disabled. It exercised saved history. Live observation, native push and remote commands remain unverified.

Make this scenario a repeatable test using the existing isolated E2E workspace and CLI. Keep it as a baseline while adding live delivery. The full local Playwright run at that revision passed 185 of 187 checks. Both failures concerned document source metadata. The CLI experiment was separate.

## Proposed delivery order and acceptance checks

1. **Watch anywhere.** Start a slow CLI turn and open the same thread on a second client. Show progress before completion without a reload. Reuse completion events and saved history. Disconnect and reconnect the viewer, check that messages appear once, and verify that revocation stops delivery. Observers must never dispatch local tools.
2. **Choose a workspace.** Pair an opted-in long-lived CLI, then a desktop client. Show presence and pin a thread to a workspace. Send a phone follow-up after the SSH session closes. Verify one harmless action in the chosen directory, with local approval. Test duplicate deliveries, two competing clients, an offline target and a stale result.
3. **Approve and notify anywhere.** Reuse the approval UI, local restrictions and existing conversation links. Start with an in-app inbox, then deliver a generic push to a closed mobile app. Open the thread and approve or deny as its owner. Test simultaneous decisions, changed arguments, revocation and no sensitive content in the push.
4. **Schedule on a chosen device.** Repeat the phone workflow from a schedule. Verify UTC timing, owner-visible threads, recovery after approval and duplicate submission handling. Untargeted schedules keep working without devices and exclude local tools.
5. **Add managed execution.** Register a microVM as another executor. Reuse assignment, events and approvals. Provisioning, isolation, workspace persistence, network and secret policy, teardown, resource limits and cost accounting remain cloud-specific.

The preliminary estimate for one experienced developer is 1–2 weeks for a working prototype and 4–7 weeks for production cross-device support, excluding managed VM infrastructure. Revisit after proving live observation and the first remote command.

## Open questions

- Which local actions require a confirmation on the executing device even when the owner approves on a phone?
- When a user has several clients open, which should notify them and which should quietly update?
