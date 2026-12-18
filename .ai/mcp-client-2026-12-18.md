# Gendox as an MCP client

18 December 2026 · MCP-1 in the [agent roadmap](agentic-platform-roadmap-2026-11-10.md).

Gendox calls remote servers from the backend, including for scheduled jobs. The browser and desktop show the existing approval cards. Local stdio servers and browser sessions would require a separate device-bound execution policy.

## Contract

- The operator registers exact HTTPS endpoints. A connection names a registered endpoint and carries its own bearer credential. No user-supplied destination in chat, no forwarded Gendox token and no redirects. A missing credential is allowed only for a public endpoint.
- Use the tools subset of [Streamable HTTP](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports). Initialize, negotiate a supported revision, send the initialized notification, enumerate paginated tools and call by name. Support JSON and finite event streams with time and size bounds. No requests from the server to the client. Never retry a write on transport failure.
- Keep the transport separate from connection storage. A server catalog comes from explicit discovery. A connection selects the names to expose and stores their schemas. Unselected tools and new tools stay unavailable. Use a short namespaced identifier tied to the connection revision so changes invalidate pending calls.
- The runtime resolver adds selected tools to eligible private chats and unattended runs. The tool registry routes them through the existing approval path. A remote call must still belong to the same effective connection when it runs. The model receives tool data only. Remote descriptions and results are untrusted.
- Start with approval on every remote call. Only explicitly trusted read tools may be considered for unattended execution. A remote annotation alone cannot authorize an action.
- Verify discovery, session handling, authorization, error responses, pagination, execution after approval, revoked grants and stale decisions. Use a local test server with synthetic credentials.

## Decisions for later

Consider provider-specific OAuth consent and renewal, support for additional protocol versions, server-initiated user questions, change notifications and quotas. The client uses the Java MCP SDK version aligned with Spring AI. Each operation has an isolated session. The connection service owns endpoint registration, credentials and grants.
