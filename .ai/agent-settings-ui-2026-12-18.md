# Connections, member access and schedules in the v2 frontend

18 December 2026 · Current implementation plan for [connection access](connection-access-2026-12-18.md), [MCP](mcp-client-2026-12-18.md) and [scheduled agents](agent-automations-2026-12-18.md). The [execution plan](agent-execution-2026-12-18.md) governs UTC scheduling. Cross-device execution remains separate.

## A private morning briefing

An organization administrator opens Connected services and authorizes Gmail and Drive separately. No projects are selected initially. A project editor can instead connect an account directly on the agent, disable a shared connection or explicitly restore it. Explain access before setup. Show the effective provider, connection name, scope and selected tools. Keep existing organization keys separate. MCP discovery uses registered endpoints and explicit tool selection. Require human approval for generic MCP tools.

Use a dedicated Google callback, with matching state and origin. Exchange the code through the signed-in Gendox session. Avoid persisting OAuth responses or bearer credentials in browser storage, Redux actions and logs. Configure the OAuth client, callback URL, encryption and registered endpoints on the API. Verify the flow with synthetic responses first, then a consenting test account.

## Membership

Both invitation dialogs and direct additions use one access summary. Require confirmation when an agent has active connections. Disclose names and services, with no tool arguments or credentials. Check that the selected project and connection revisions still match at submission. Block submission while the check is unavailable. Test keyboard submission, changed agents, changed grants, excluded connections and normal unconnected invitations. Never send live invitations during testing.

## Schedules

Agent editors manage their own schedules and event prompts. Use UTC for configuration and calculation, show local times for upcoming and past runs. Provide a morning template and a link to the agent's skills. Run on demand with an idempotency key, pause, resume or retire. Show recent states and link to the existing conversation for approvals and results. Verify a real local clock run with mock models, permissions, a fresh browser session and small screens.
