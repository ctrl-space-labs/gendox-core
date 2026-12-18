# Scheduled agents and triggers

18 December 2026 · RUN-1 and first RUN-2 trigger in the [agent roadmap](agentic-platform-roadmap-2026-11-10.md).

## First workflow

The first requested automation asks “What do I need to know for today?” every morning. A skill should summarize new Gmail messages, identify changed Google Drive documents and highlight actions for the reader, with links. These lookups depend on the connections work. The time and time zone are configurable. The service runs while their computer is asleep. Each occurrence creates a new ordinary private thread using the owner's current permissions, the agent's current configuration and normal usage limits. The owner can follow the thread from any signed-in client. Approval stays in the existing waiting-turn flow. No local browser or shell command is offered.

## API and storage

Use the project route under organizations/{organizationId}/projects/{projectId}/automations. A project editor manages only their own entries. POST takes name, prompt, cron and zone. Omit cron for an event-only automation. GET lists entries. PATCH /{id} with enabled pauses or resumes. DELETE /{id} retires the entry. POST /{id}/runs takes an Idempotency-Key. The caller supplies no prompt or credentials. GET /{id}/runs returns recent runs including thread links and approval status.

Use Spring cron with six fields, seconds fixed to zero, and an IANA zone. Persist next occurrence as an instant. Claim due entries under a database row lock. Coalesce missed occurrences and serialize work per automation. Record failures without automatically repeating effects. A worker lost during execution leaves an uncertain outcome to review. Pausing prevents future dispatch. It does not undo work already started.

Reuse the completion path. The runtime resolver needs a server-only mode because the loop otherwise treats some client calls as delivered. Keep the agent's approval settings when adding built-in search. Validate tool availability again on resume.

## Further decisions

- A source system can call the authenticated endpoint when a document finishes processing, an inbox label changes or a ticket changes state. Later, add native subscriptions for these events. Deduplicate by source event ID, debounce batches, prevent loops and decide which payload fields can reach the model.
- Start with run history and the existing chat approval. Decide whether to send notifications, expire approvals, allow an alternate reviewer or escalate failures.
- Agreed on 18 December. The server executes the run. The signed-in schedule owner answers approvals. Exclude device-only tools.
- Verify spring and autumn time changes, duplicate deliveries, revoked membership, simultaneous workers, pause and resume, model failures and approval recovery.
