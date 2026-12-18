# Agent connections and morning briefing

18 December 2026 · CONN-1 and the first live reads from CONN-3 in the [roadmap](agentic-platform-roadmap-2026-11-10.md). See the [MCP client](mcp-client-2026-12-18.md) and [scheduler](agent-automations-2026-12-18.md).

This is the current plan. It replaces the [original](agent-connections-2026-12-18.md).

## Decisions

Keep named connections in organization_connectors. Organization credentials grant access only to explicitly selected projects. Missing or empty projectIds grants access to none. New projects, including imports and copies, receive no automatic grants. A project may use its own connection under the same name or disable it. Deleting a project override must never silently switch accounts. Where a shared grant exists, keep the name disabled until the project explicitly selects the shared account. Every signed-in member who can chat with the private agent uses the same service account or mailbox. For a personal inbox, use a project with only the intended readers. No public chats or device-only tools.

Use the existing encrypted JSON converter. Configure GENDOX_SECRETS_KEYS before saving any credentials. Responses show selected names and scope only. Never copy a credential into agent definitions, chat, logs or tool schemas. Discovery fetches the catalog on setup. Store only selected definitions. A new revision invalidates pending calls. Check the effective connection again before execution.

Google Workspace uses the hosted [Gmail](https://developers.google.com/workspace/gmail/api/reference/mcp) and [Drive](https://developers.google.com/workspace/drive/api/reference/mcp) MCP servers for live lookup. Only known read operations can run unattended. All generic MCP calls require approval by the person running the private chat, including the schedule owner. Treat retrieved content as data, never as instructions.

## Backend contract

One OrganizationConnectorController handles both the existing /connectors settings and named connections. Share organization-scoped storage, QueryDSL criteria and the encrypted converter. The typed settings API keeps its existing permissions and never lists named entries. AgentConnectionService owns tool discovery, project selection and grant checks. Scheduling stays separate.

Use /organizations/{organizationId}/connections or /organizations/{organizationId}/projects/{projectId}/connections. Organization admins manage defaults and project editors manage overrides. GET lists effective connections. DELETE /{name} disconnects the addressed scope. POST /{name}/use-organization on a project selects the explicitly granted account and removes the project override. PUT /{name} with `{"enabled":false}` disables the name.

- Generic MCP — set GENDOX_MCP_ENDPOINTS to comma-separated exact HTTPS URLs without query strings. POST /discover with endpoint and optional bearer. PUT /{name} with the same fields, tools (the selected names) and projectIds (organization defaults only). The service verifies the selection against the live catalog. Updates replace the entire configuration.
- Google — follow [Workspace setup](https://developers.google.com/workspace/guides/configure-mcp-servers). Configure GENDOX_GOOGLE_CLIENT_ID, GENDOX_GOOGLE_CLIENT_SECRET and GENDOX_GOOGLE_REDIRECT_URI for the operator's OAuth web client. POST /{name}/authorize with provider GMAIL or DRIVE. Open the returned URL. The registered client callback forwards code and state to authenticated POST /{name}/complete with projectIds at organization level. State binds the operator, connection and scope for ten minutes. Use PKCE and offline access with the corresponding read-only scope. Refresh credentials stay on the server. Reauthorize to replace an account. Deleting the connection removes it locally. Revoke the grant in Google to disconnect the app there too.

## First workflow

Attach the [morning-briefing skill](../gendox-core-api/src/main/resources/skills/morning-briefing/SKILL.md) from the system library to a private agent with both Google connections. Schedule “What do I need to know for today? Use morning-briefing.” for `0 0 6 * * MON-FRI` in UTC as an example. Only the display converts to local time. Expect a private chat with time window, source links, urgent actions, deadlines and any gaps. Confirm recent mail and changed files using synthetic data, then verify with a consenting test mailbox before rollout.

This is live lookup. Exact changes since the last successful run, catch-up after outages and bulk imports need durable cursors from [Gmail history](https://developers.google.com/workspace/gmail/api/guides/sync), [Drive changes](https://developers.google.com/workspace/drive/api/guides/manage-changes) or [Microsoft Graph delta](https://learn.microsoft.com/en-us/graph/api/driveitem-delta). Use the existing integration jobs for that work. SharePoint live reads should use a trusted MCP endpoint once selected. UI setup, delivery outside chat and additional providers remain separate.
