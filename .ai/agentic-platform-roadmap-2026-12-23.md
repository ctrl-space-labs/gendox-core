# Gendox as an agentic platform — roadmap

Current revision of the [original roadmap](agentic-platform-roadmap-2026-11-10.md), status of 24 December 2026.
Covers `feature-agent-platform-roadmap` through `657c2df1`. Artifacts, the desktop app and custom models are on
`main` (`v1.0.0`); the work listed under *On the branch, not on main* is not merged yet. Client releases are in the
[release plan](app-releases-2026-12-23.md).

**Architecture map with the tasks linked to each part:** https://claude.ai/artifact/NiR6dwBPTU4icrXbtVay9Z (public)

**Designs (2026-11-17):** the screens for the roadmap are drawn in the `gendox-agent-platform` prototype of the
`gendox-feature-prototypes` repository: Gendox v2 as built, with each roadmap task marked on the screens it changes
and a phase switch (Today, P1, P2, All). Its `ROADMAP.md` and `pages/roadmap.html` map every task to its screens.
Static HTML with fake data; nothing in it ships.

Goal: turn Gendox from "an agent that answers from documents" into an agent that **works**: connected to the
organization's apps, reachable from the places people already talk, able to run code and produce files, and safe
enough for enterprise use. Decision support is the reference scenario: it is not a separate product but one level
above these features — visualization, triggers and many skill files. It gets **one** ticket (section 8); everything
else here is a primitive it reuses.

**Implementation status**

This table tracks implementation. Release tags and build records are in the [release plan](app-releases-2026-12-23.md).
A feature can be available on this branch while the ticket still has work left.

| Task | State | Commit evidence |
|---|---|---|
| CORE-1 … CORE-4 | Done (2026-11-11) | `36b77d20` (loop tests), `dff7944a` (runtime resolver), `9f8839bd` (tool execution and unknown-tool result). |
| SRCH-1 | Done (2026-11-14) | `8fd48244`, `7fa123ef`, `ae3f8083`: thread file listings, automatic `gendox-files` skill, document-tool access, `list_files`, `view_page` and sub-agent file context. |
| SRCH-3 | Done (2026-11-14) | `8fd48244`, `7fa123ef`, `ae3f8083`: modified time and line ranges in search hits, file metadata in section templates, and the updated date on v2 citations. |
| PACK-1 | Export complete, import partial | `0ba53f4e`, `fd2cf34b`, `7a2986fa`: JSON/YAML export, v2 preview and download. `c06381c6`, `ebf533d7`: import of a definition as a new agent, validated before creation. The export instructions cover import in `cc323595`. Import preview and model fallback remain open (#567). Declaring the connections an agent needs was dropped on 2026-12-22. |
| SEC-1 | Done (2026-11-17) | `301c3fa3`, `5acd8e18`: every stored secret encrypted two-way, API keys found by hash and revealed on request, a re-encryption job. Operator guide: `documentation/docs/05-maintenance/secrets-encryption.md`. |
| APPR-1 | Done (2026-12-04) | `f5753268`: `ai_tools.requires_approval` and one approval flow for `CLIENT` and `ACTION` tools and for desktop commands. `c06381c6`: approval for tools run by Gendox (#558). `f9b18bce` and `44abe2fd` handle interrupted turns and late decisions. `cd55feb3` adds CLI approvals. |
| CLIENT-2 | Alpha 4 prerelease (2026-12-24) | `f3dfc900`, `7b1e55a4`, `6f387242`, `5c6ed60a`, `f5753268`, `08134bbb`: shell, terminal, folders, OS integration and sign-in. `49118483`: approval mode and model per agent (#613), with model eligibility in `ecb86a48` and composer controls in `1cea33d2`. `6a650d36`, `41b353e5`, `e740a58c`, `f3346af2`: tagged builds, signed updates and Linux (#583, #614). Native checks remain in #586–#588. |
| CLI | Alpha 4 prerelease (2026-12-24) | `c39d76f6`, `cd55feb3`, `16b2d209`, `66da5d04`, `e740a58c`: scrollback chat, jobs, approvals, model choice, installation and Linux builds (#606). How it works: `gendox-desktop/cli/README.md`. Native checks remain in #607–#609. |
| CLIENT-3g | iOS TestFlight | 1.1.0 (2612231917) is available to testers. `ada59bbc` adds Apple declarations and `e79f5a93` simplifies mobile sign-in. Platform sign-in (#596) and public stores remain open. |
| CLIENT-3a | Done (2026-11-22, polished 2026-11-23) | `759e9efe`, `7a8766d6`, `b8ccfd2f`: iOS and Android development builds from the same Tauri project, phone-sized chat, Android tester APKs, safe areas, swipeable workspace tabs and a Server quick action on the app icon (#595). |
| APPR-2 | Done (2026-12-04) | `f5753268`, `a19a38c2`, `c06381c6`: "Ask before running" on Agent → Tools for every tool, one approval card for the web app, the embedded chat and the desktop app; a pending call and its decision survive navigation (#518). |
| CORE-5 | Done (2026-12-04) | `c06381c6`: a message sent while a turn runs stops it and starts a new turn; the v2 input stays open. |
| GOV-2 | Partial | `be806a08` records the model in the audit log. `c06381c6` adds daily aggregates, `GET /organizations/{id}/usage` and Organization → Usage. Message counts, plan meters and document, page and member totals remain open (#531). |
| ART-1, ART-2 | Done (2026-11-26) | `59d492a4`, `0c01d248`, `3838fa14`, `d0aa7174`, `9c9791ce`, `959ac83b`, `3750915a`, `4e98417e`: artifacts with versions, the Artifacts page, shared artifacts with roles, *Change it in a chat*, *Restore this version*, public links, artifact data, and widgets apart from artifacts (#568, #569, #570, #600). Plan: [issue-523-artifacts-2026-11-25.md](issue-523-artifacts-2026-11-25.md). |
| CONN-1, CONN-3 (reads), MCP-1, MCP-2 | Done, live check pending (2026-12-18) | Backend: `28dbf9af`, `c0e6193b`, `87a20f1a`, `6175de72`. v2: `0f64a57f` (membership confirmation), `26184312` (accounts and project sharing). Tests and setup guide in `ecb23b30` and `1e911d8d`. The tests use simulated Google responses; a live briefing with a test mailbox is open (#530, client half). |
| RUN-1, RUN-2 (first trigger) | Done (2026-12-18) | `af045079`, `fc7596b8`: UTC schedules and idempotent event triggers through chat, with owner approvals. `3b1f2ed3`: schedules and run history in v2. |
| SKILL-1 | Done (2026-12-22) | `6c6b81dd`: `write_skill` in private chats, always with approval. |
| SRCH-4 | Done (2026-11-29) | `9b381441`: `web_search` (Perplexity or Brave) and `web_page_read` (Firecrawl), a per-agent switch, a per-channel rule, the organization's own key, every search counted in the audit log (#599). `e66ed0c3` moves the migration after the December changes. |

Validation of SRCH-1 and SRCH-3 (#550, #559): unit tests and mock-model API checks cover
the file listing and search-hit format. Real-model `view_page`, Document Insights with supporting files, the v2
citation date and direct uploaded-file checks for `regex_search` / `extract_relevant_sections` remain to be verified.
The December client release checks do not cover those search scenarios.

Also built between 2026-11-22 and 2026-12-04, outside the task list:

- **Custom and local models per organization (#597).** An organization adds its own servers (a base URL and a key)
  with chat, embedding and rerank models on them, tested before they are saved.
- **Usage groundwork.** `audit_logs.ai_model_id` records the model behind every token count; model prices are split
  into input, cached and output per 1M tokens. GOV-2 is built on these.
- **Deep Thinking is deprecated** in favour of the standard completion with streaming. Its endpoints remain, marked
  deprecated.
- **The chat is sturdier:** waiting client calls and their approvals are recovered after navigation (#518); an
  anonymous visitor's answer continues after a reload; tool calls are grouped and their results formatted; widgets
  are allowed in public threads.
- **The v2 web app can switch Gendox servers**, as the desktop app does, when the site allows it
  (`allowedServers` in `/public/client-config`).
- **The model catalogue** was refreshed and retired models replaced.

### Chat and clients, December

| Workflow | Branch commits |
|---|---|
| Order and filter conversations per person, then open them from any page (#525) | `d8fdc1e7`, `10b1a3a6`, `0cdae70d` |
| Arrange chats side by side and jump to a message in a wide pane (#525) | `2ebc46ee`, `657c2df1` |
| Keep drafts and references, switch models and choose commands | `25bf74ee`, `1cea33d2` |
| Find text on desktop and phones, restore image previews and avoid repeat uploads | `6f98dbe2`, `1742a7da`, `c6d80cb6`, `b59023a1`, `74a10acc` |
| Check context usage and compact a conversation on demand | `51151665`, `0f66d5a4` |
| Choose a server on mobile and keep menus in view (#596) | `16b2d209`, `e79f5a93` |
| Keep the desktop session on renewal and share folder grants with the CLI (#583) | `d9012d6f`, `e5cd8a87` |
| Recover missing Gemini titles (#549) and display site images in native widgets (#570) | `29f5838e`, `1b7a5a16` |

Desktop agents can use installed CLI assistants through the desktop skill (`25e5c3f2`). Selecting a CLI as the agent’s
model remains in the [subscription plan](ai-subscription-usage-2026-11-17.md). The [cross-device plan](agent-execution-2026-12-22.md)
covers live observation, remote approval and execution. Only saved history has been checked across clients.

### On the branch, not on main

This branch adds web search (`9b381441`), steering, server approvals, usage, agent import, connections,
MCP, schedules, `write_skill`, the CLI, signed releases and the December chat work. Before it is merged through `dev`:

- **Merge `origin/dev` again.** It has commits the branch lacks: bounded completion retries (`1a807dc2`) and failing a
  PDF page whose images cannot be decoded (`51626481`).
- **Migrations.** Test on a fresh database and on one already migrated by `main`. Keep every migration a shared
  environment has applied.
- **Interruption.** With a slow first turn and a fast second one, each answer keeps only its own sources and pending
  calls, and a repeated approval causes no second action.
- **Web search default.** It is on for every existing agent. Confirm that before provider keys are set in production.
- **Regression.** Smoke plus the search, approval, import, usage, connection and schedule suites on the merged tree.

### First product test, to agree with the product owner

Pick one user, one recurring task and one document source. The agent says what changed since a known version and cites
both; the user corrects it and keeps one shared artifact; an action shows its exact effect and waits for a decision.
Repeat with unchanged input and with a missing source: the user must be able to tell them apart. To settle first: who
the first user is, what the agent may do alone, what counts as a useful interruption, and what success and stopping
look like. The morning briefing (section 5, RUNS) is the nearest built workflow.

---

## 1. Where Gendox is today

The original baseline used the local development stack. The client update draws on committed code, CI and release artifacts.

| Area | What exists |
|---|---|
| **Completion core** | `CompletionService.getCompletion`: resolve context → moderation → history → loop (model call → audit → save → run tools → continue or wait). One path for JSON, SSE, deep thinking, task runs and sub-agents. |
| **Extension seams** | `CompletionRuntimeOverridesDTO` (what a caller changes), `CompletionListener` (who is listening), `AiToolRegistry` / `AiToolHandler` (tools that run in Gendox), `SkillService` (skills and the tools they bring), `CompletionTurn` (a turn that waits and resumes). |
| **Tools** | Run in Gendox: `advanced_search`, `read_document`, `regex_search`, `list_files`, `view_page`, `diff_documents`, `summarize`, `extract_relevant_sections`, `create_sub_agent`, 11 task tools, `read_skill`, `web_search`, `web_page_read`, `create_artifact`, `update_artifact`, `read_artifact`, `show_widget`, `write_skill` (private chats), and the tools of connected MCP servers and Google accounts. Run on the client: `ACTION` (async) and `CLIENT` (sync, the turn waits), and `run_command` in the desktop app and CLI. User-declared tools are JSON schemas on the agent and can only run on the client; they may require approval. |
| **Artifacts and widgets** | An artifact is a versioned document beside the chat (html, svg, markdown, code), rendered in a sealed frame; shared with the agent's members by role, with its own data, and public by link. A widget is a small interactive piece of the answer, not stored. Plan: `issue-523-artifacts-2026-11-25.md`. |
| **Models** | Gendox's catalogue per provider, the organization's own provider keys, and since #597 the organization's own servers and local models, tested before saving. |
| **Record of a turn** | Every assistant message, tool call and tool result is saved as a message in the thread. |
| **Skills** | `SKILL.md` with `allowed-tools`, a system library, per-agent copies, `read_skill` on demand. System skills: `gendox-assistant` and `gendox-files`; the latter attaches automatically when the thread has files. A skill may list built-in tools only. |
| **Knowledge** | Upload, write, crawled websites, WordPress, Git, S3, API integration. Google Drive and Dropbox exist as type names only. Search mode `ALWAYS` / `AUTO` / `OFF`, rerank, sources on answers. Thread uploads are listed in context and read through tools without embeddings; search hits include line ranges and modified time, and v2 citations show the updated date. |
| **Agent definitions** | JSON/YAML export of behaviour, named models, settings, chat settings, tools and skills, with preview and download in v2. A definition file creates a new agent (Create agent → Start from a file). Connections are not part of the file. |
| **Tasks** | Document Insights, Digitization, Earth Observation; deep thinking as a Spring Batch job, deprecated since 2026-11-27 in favour of streaming completions. |
| **Channels** | v2 web app (shared conversation sidebar, side-by-side chats and server selection where allowed), chat on every page, white-label widget with host-page tools, WordPress plugin, REST API with API keys, Python SDK, the desktop app and CLI (Mac and Linux alphas, Windows test targets), iOS TestFlight and Android tester builds. Discord exists but is poorly implemented and tested: not a base to build on. |
| **Org services** | `organization_connectors`: one row per type for Google Earth Engine, Firecrawl, Perplexity and Brave Search, and named connections (Gmail, Drive, MCP servers) an organization shares with chosen projects or a project owns. Model provider keys per organization. |
| **Governance** | Organizations, projects, roles, `@PreAuthorize`, API keys, rate limits, moderation, `audit_logs` with token counts, plans and limits. |
| **Sandbox precedent** | `public/gee-sandbox/gee-sandbox.html`: an iframe with a strict CSP that runs model-written Earth Engine code. |

Ticket states as of 24 December. "Done" and "Implemented" describe the code; several of these issues are still open on GitHub.

- **Done:** #519, #518, #493, #503, #548, #549, #452, #521, #512, #527, #562, #542, #529.
- **Implemented since review:** #559 / #550 attached documents (SRCH-1; validation limits above); #561 secrets at rest; #583 desktop app and #606 CLI with Mac and Linux alphas, #613 approval mode and model per agent, #558 ask before running a tool, #595 mobile builds and iOS TestFlight, #568, #569, #570, #600 artifacts and widgets; #599 web search; #597 custom and local models; #518 recovery of waiting client calls.
- **Workspace (#525).** The sidebar and split panes are built. Shared layouts are tracked under BOARD-2.
- **Usage (#531).** The page counts model calls. A single user message can lead to several calls. Message counts and plan meters remain open.
- **Agent definitions.** Export (#554) is complete. Import (#567) creates a new agent but has no preview and rejects unavailable models.
- **Pending and used below:** #522 browser code execution, #523 artifacts phases 3 to 6 (#571–#574) and the follow-ups #601, #602, #604, #524 document generation, #528 speech, #530 Gendox as an MCP server (the client is built), #532 plugin architecture and adapters, #555 unanswered questions, #563 visitor conversations, #564 search, #484 roles, #614 distribution, #586–#588 desktop verification, #607–#609 CLI verification, #596 mobile sign-in.

One gap found while reading the code: the chat inside the Gendox app does not answer `CLIENT` tool calls itself; only the embedded widget does, through its host page, and the desktop app and CLI, which run `run_command` as native hosts. The browser sandbox needs the web app to do it, so CODE-1 adds it.

## 2. What agent products offer

Looked at: Meta Muse, xAI Grok Bot and Team Bots, ChatGPT Enterprise, Claude, Microsoft 365 Copilot, Glean, Manus.

| Capability | Common in the market | Gendox today |
|---|---|---|
| Connectors to work apps | Yes, the headline feature | Gmail and Drive, read only |
| Custom connectors (MCP, or an API the user supplies) | Yes | MCP servers the operator registers; client-side tools |
| Approval before anything is sent, published or spent | Yes | Yes, for every tool (#558) |
| Agent inside Slack / Teams with its own handle | Yes, Slack first | Discord, poorly |
| Code execution, hosted VM or local | Yes | Local only: commands in the desktop app (#592); no server sandbox (#522) |
| Artifacts and files (docx, xlsx, pptx, pdf, html) | Yes | Artifacts and widgets (#523); office files no (#524) |
| Web search | Yes | Yes (#599) |
| Desktop and mobile apps | Yes | Desktop alphas; iOS on TestFlight |
| Scheduled and triggered runs, notifications | Yes | Schedules and an event endpoint; no notifications |
| Shared skills, memory | Yes | Skills, which an agent can also write; no memory |
| Admin view of what agents did, usage | Yes | Partly |
| Agent templates | Yes | JSON/YAML definition export and import (#554, #567) |
| Voice | Some | No (#528) |
| Computer use | Muse, Manus | Not planned |

Where Gendox is already ahead and should stay ahead: the widget with host-page tools (agentic websites), document
intelligence on scanned documents, batch document tasks, and a provider-neutral core that also runs local models.

## 3. Decision support: the scenario that defines the primitives

How it is meant to work, using only features an enterprise agent needs anyway:

1. **A data source is connected** to the agent: SharePoint, Google Drive, a mailbox, an MCP server, an API.
2. **The agent learns the source and writes a skill.** The first time it uses a source it explores it, then saves a small skill file: what the source is, how to query it, which fields matter, units, how fresh it is.
3. **Boards appear in the workspace.** The agent proposes, or a user asks for, a data visualization board. Boards sit side by side in the workspace so operators review them together.
4. **A controller agent monitors.** It runs on a schedule or when a source changes, and reads the sources with their skills.
5. **It draws attention.** It flags the board that matters most, opens a new feed in the workspace, and notifies people.
6. **Operators act through the chat.** They ask; the agent acts with MCP or APIs, after approval.

The primitives this needs, each useful on its own:

| Step | Primitive | Workstream |
|---|---|---|
| 1 | Connections owned by the organization or the project | CONNECT |
| 1 | Tools from MCP servers; APIs called with code in the terminal | MCP-CLIENT, CODE |
| 2 | A skill the agent writes; skills that list connector tools | SKILLS |
| 3 | Artifacts; a board is an artifact bound to a stored tool call that refreshes | ARTIFACTS, BOARDS |
| 3 | A workspace layout shared by the people of an agent | BOARDS |
| 4 | Scheduled and triggered runs | RUNS |
| 5 | Workspace tools (open, focus, flag for attention); notifications | BOARDS, RUNS |
| 6 | Approval before a tool runs | APPROVAL |

## 4. Protecting the core

The application is minimal, clean and readable today, and that is the property to keep. `CompletionService.getCompletion`
stays the one place a completion runs, readable from top to bottom.

Every new capability should be one of five things, outside the loop:

| It is a… | It plugs into | Examples |
|---|---|---|
| **Tool** | The tool engine | MCP tools, terminal commands, `run_code`, `create_artifact`, `write_skill` |
| **Skill** | `SkillService` | Contract review, a data-source skill, briefing format |
| **Channel** | `POST messages/completions` and a `CompletionListener` | Slack, Teams, email, widget, desktop and mobile apps |
| **Trigger** | Starts a run from a stored message | Schedule, webhook, new document, source changed |
| **Policy** | The one check before a tool runs | Requires approval, not allowed for this agent |

Rules:

1. **The core changes only for a strong architectural need**, stated in the plan of the workstream that asks for it. `getCompletion` is not frozen; it is not changed for convenience.
2. **Policy and security checks happen in one place**: where a tool call is about to run. Is this tool allowed here, does it need a yes, which connection does it use.
3. **No second record of tool calls.** They are already saved as messages, and an approval answer is a message from the person who gave it. Views of "what the agent did" read the messages.
4. No provider, channel or feature names inside the loop.
5. The loop knows two outcomes of a tool call: a result (continue) or pending (save the turn and stop).
6. **No seam before its first user.** A new interface is added by the first workstream that needs it, as the smallest change that works.

How changes are made: get it working on a branch, then iterate until the diff is minimal, then review. A pull request
that touches a core file says which and why.

### Workstream CORE

One owner, in series, reviewed line by line. Deliberately small. Done: #579 (implemented in the order CORE-1, CORE-3, CORE-2, CORE-4). CORE-5 was added on 2026-11-17 and is done.

| Task | What | Why |
|---|---|---|
| CORE-1 | Tests that pin down the loop with the mock model: plain answer, tool round, client wait and resume, iteration limit, cancel, skills, search modes. | Everything after this changes code these tests protect. |
| CORE-2 | Tool execution moves out of `CompletionService` into one class, which is also the single place for the policy and security check. Per call it returns a result or pending. | Decision D5. Approval, MCP and code execution hook here instead of into the loop. |
| CORE-3 | The `resolve*` family moves into a runtime-context resolver; the loop file keeps the loop and the chat entry points. | Decision D5. The file is 966 lines; the loop is about 150. |
| CORE-4 | A tool name the model invents returns an error result to the model instead of ending the turn. | More tools from more sources make this common. |
| CORE-5 | Steering during a turn. **Decided on 2026-12-04:** a message the user sends while a turn runs is sent at once; the running turn stops and a new turn starts with the message. (The first design queued the message into the running turn after its next tool round; it is dropped.) **Done (2026-12-04):** the v2 input stays open while the agent works. A turn that waits for tools is cancelled by the new message (`CompletionTurnService.cancelWaitingTurn`); a running turn checks for a newer question in its thread before and after each model call and stops, without saving a reply to the older question. The model call already running is not interrupted, so its tokens are still spent. | A long, tool-heavy turn can be corrected without waiting for it to finish. |

**Done on 2026-11-11.** `CompletionService` went from 966 to 533 lines. The runtime context is resolved by
`CompletionRuntimeContextResolver`, tool calls run through `ToolExecutionService`, and 25 loop tests pin the behaviour.
The only behaviour change is CORE-4. Details and verification are in the plan.

Left out on purpose until a workstream needs them: a tool-source interface (MCP-CLIENT adds it), an explicit run mode
replacing "a cancellation token means deep thinking" (RUNS adds it), a token budget for history and oversized tool
results (added when tool-heavy turns show the need).

## 5. Workstreams

New screens are in `gendox-frontend-v2` only. Task ids match the architecture map.

### APPROVAL — ask before a tool runs (#558)

- **APPR-1 Backend.** `ai_tools.requires_approval`; a pending call waiting for a yes; the answer is a `role: "tool"` message on the existing endpoint; a declined call gives the model "declined by the user". Checked in the CORE-2 class. Waits for CORE-2. **Done.** The pending call carries its execution (`CLIENT`, `ACTION` or `SERVER`) and whether it needs approval. An allowed `SERVER` call stays on the waiting turn and runs when the turn resumes. A client that runs no `CLIENT` tools (the web app) sends `approvals: true`, so a tool Gendox runs can still wait for its answer.
- **APPR-2 v2.** "Ask before running" switch on Agent → Tools; an approval card in chat and widget with the tool and its arguments in readable form. **Done.** The switch is offered for every tool, Gendox's own included, and a decision survives navigation (#518). Later: "allow for this conversation".
- Later: "allow for this conversation".

### CONNECT — connections to work apps

Decision D2: **a connection belongs to the organization, and a project may override it. Never to a user.** Everyone who
can talk to an agent uses the agent's connections; who may talk to the agent is the access control. An agent with
sensitive connections should be private; Deploy shows a warning when a public agent has connections that can act.

- **CONN-1 Connections.** Extend `organization_connectors` rather than add a table: an optional `project_id`, a `name` (several of one type, e.g. two MCP servers), credentials stored encrypted. Use the project's own connection or an explicit grant from the organization. Disconnecting an override never switches accounts automatically. OAuth authorization-code flow with refresh.
- **CONN-2 Knowledge sync.** Google Drive, SharePoint and OneDrive on the existing `IntegrationUpdateService` contract. Native code, not MCP: it needs change feeds, permissions and bulk download, which MCP does not give. Built on the official SDKs: the Google API Java client (the Drive changes API) and the Microsoft Graph Java SDK (delta queries). Synced documents belong to the agent; whoever has access to the agent has access to them (decision D6).
- **CONN-3 Live tools.** Google Workspace (Drive, Gmail, Calendar), Microsoft 365 (SharePoint, Outlook, Teams), Slack, and a mailbox for an agent: search, read, act. Through MCP (decision D1). Google through the MCP servers Google hosts (in developer preview as of 2026-11; Gmail creates drafts and does not send). Microsoft 365 through our own server, CONN-4. Tools that act default to "ask". Waits for MCP-1, APPR-1, and CONN-4 for Microsoft 365.
- **CONN-4 Microsoft 365 MCP server (new ticket).** Microsoft publishes no MCP server for Microsoft 365, and we do not run community servers we cannot control. Our own, built with Spring AI's MCP server (Streamable HTTP, tools as annotated methods) on the Microsoft Graph Java SDK. One module that runs as its own service or inside the API; Gendox reaches it over MCP in both cases, so there is one code path. It is stateless and holds no secrets: Gendox sends a short-lived Graph access token from the CONN-1 connection with each request. Opening it to other MCP clients later needs OAuth on the server, which Spring AI's MCP security module provides. Waits for CONN-1, MCP-1.
- **v2:** Organization → Connected services and Agent → Tools. **Built.**

**Built, and to be kept** (CONN-1 and the Gmail and Drive reads of CONN-3):

- A shared credential reaches only the projects named in `projectIds`. Missing or empty means none, and a new, imported
  or copied project gets no grant.
- Removing a project's own connection never switches it to the organization's account. The name stays disabled until
  the project selects the shared account.
- Everyone who can chat with the private agent uses the same account, so inviting or adding a member shows the active
  connections and asks for confirmation. No connections in public chats.
- Credentials go through the encrypted converter and never into definitions, chat, logs or tool schemas. A new revision
  of a connection invalidates its pending calls, and access is checked again before a call runs.
- Google uses the MCP servers Google hosts, with PKCE, offline access and read-only scopes. Setup:
  `gendox-compose-scripts/ephemeral/README.md`.

**Left:** a live briefing with a consenting test mailbox; exact changes since the last run, which needs Gmail history,
Drive changes or Graph delta cursors (CONN-2); a SharePoint source; Google's own approval prompts, which the client
cannot show.

### MCP-CLIENT — connect an agent to MCP servers (#530)

- **MCP-1 Backend — Done.** The operator registers exact HTTPS endpoints (`GENDOX_MCP_ENDPOINTS`); a connection names one and carries its own bearer. Discovery is explicit and only selected tools are stored and offered, under names tied to the connection's revision. JSON and finite event streams, with time and size bounds; a write is never retried after a transport failure.
- **MCP-2 v2 — Done.** Connected services and Agent → Tools: discovery and tool selection.
- **Left:** more protocol versions, questions and change notifications from a server, quotas. Local stdio servers would need a policy bound to the device.
- **Trust model.** descriptions and results from a third-party server are untrusted text. Requirement: a server cannot change what other tools do or reach another connection's credentials. Specifics belong in the private tracker.
- Generic remote calls always need approval; only known Google read tools run unattended. A remote annotation alone never authorizes a call. Built on the Java MCP SDK aligned with Spring AI.

### HTTP-TOOLS — dropped on 2026-11-17

No separate tool for API calls. The agent calls APIs with code it writes in the terminal, when the agent's network is on (CODE-2). Credentials it cannot read come with VAULT-1.

### SKILLS — skills the agent writes

- **SKILL-1 `write_skill` — implemented in `6c6b81dd`.** In a private chat, an agent editor can approve creating a custom skill or explicitly replacing one. Built-in skills stay protected. The result appears in Agent → Skills.
- **SKILL-2.** A skill may list connector tools (MCP) in `allowed-tools`; today only built-in tools pass validation.

### CODE — code execution

Two tickets, as decided in review:

- **CODE-1 Browser sandbox (#522).** The agent writes JavaScript; it runs in the chat's browser as a `CLIENT` tool, in an iframe with an opaque origin and a CSP that allows no network. No credential enters the box; data goes in and out by message. The Earth Engine sandbox is the precedent. Python through Pyodide is a follow-up.
  - **The web app answers client tools** (formerly APP-1, folded into CODE-1 on 2026-12-04). The chat in the web app answers `CLIENT` tool calls itself, with a small registry: tool name → handler, tool name → card. Today the embedded chat's host page, desktop app and CLI (`run_command`) answer them; in the web app a call waits with no one to answer it. Carried over from the streaming chat plan (#519 / #518 / #542): a timeout per tool is not designed yet (the backend sets no deadline; a client that gives up posts an error result), and one name for registering a handler is to be chosen (`window.gendox.tools.registerTool(name, fn)` in the widget, `GendoxChat.onTool(name, fn)` in the redesign). Streaming with a real provider other than OpenAI is still to be verified on a running stack.
- **CODE-2 Terminal (new ticket).** The agent runs commands and reads and writes files in a server sandbox (decision D3; requirements in section 7). The tool contract is written so a local runner can implement it later.
  - **Runner drivers, decided on 2026-11-17:** Docker for the open-source and self-hosted installation, AWS Bedrock AgentCore Code Interpreter for the SaaS (section 7).
  - **Network.** One setting per agent: the box reaches the internet, or nothing. Off by default. With it on, the agent calls APIs with code it writes; this replaces the HTTP tools. At first the user gives credentials in the chat and the agent writes its own authentication code. Until VAULT-1, such credentials stay in the thread's messages and reach the model provider; the setting says so.
  - **Commands are named tasks.** Every command carries a short description in plain words, written by the agent. A command can run in the background while the turn continues, and can be stopped.
  - **v2:** the workspace lists running and finished commands, under the name "Commands", with the description, the duration and a stop button; opening one shows the command, its output and the exit code.
- **Terminal in the desktop app — brought forward on 2026-11-19 as a `CLIENT` tool** (#585, #592). The desktop app and CLI run `run_command` under the selected approval policy. Browser, mobile and other channels await the CODE-2 sandbox. It needs neither the runner contract nor a connection of its own. First an example custom tool (#585), then a built-in tool the server routes to where the client can run it (#592); both are implemented. The cloud part of #592 waits for CODE-2. See CLIENT-2.
- **CODE-3 Desktop runner.** Later, an option. A third runner driver, "desktop", with the same six calls as Docker and AgentCore: the desktop app opens an outgoing connection to the Gendox server and registers as a runner, and the server sends the calls over it. So a chat on the phone, the web app or Slack can run commands on that computer while the app is not the one chatting. Nothing is opened on the computer or its network. Waits for CODE-2, CLIENT-2, APPR-1.
  - **Only its owner uses it.** A desktop runner serves its owner's own threads, never other members, public agents, the widget or scheduled runs. A deliberate exception to D2, because the computer is the user's own.
  - **Approval follows the owner's settings, as for any tool (APPR-1).** Commands that match a list the owner allowed run without asking; the rest ask, and the card appears on whichever device the owner is chatting from.
  - **The owner chooses the folders** the agent may use (CLIENT-2f, #589).
  - **The computer must be on and online.** Otherwise the command waits or fails, and the chat says so.
- **VAULT-1 Credentials the agent cannot read (new ticket).** A store of API credentials per organization, with a project override like CONN-1. The agent names a credential and never sees its value: a command gets a short-lived token (for example an OAuth access token minted from a stored refresh token), or a proxy on the box's way out adds the credential to the request. Credentials leave the thread's messages and the box's files. Also what lets a board or a scheduled run call an API with no one in the chat. Waits for CODE-2, CONN-1.

### ARTIFACTS — rendered output and files (#523, #524)

Plan for ART-1 and ART-2: [Artifacts and mini apps in the chat](issue-523-artifacts-2026-11-25.md), the current file; the [plan as first written](issue-523-artifacts-2026-11-13.md) is kept unchanged. It goes further than the lines below: mini apps that talk to the chat through a bridge, in six phases.

- **ART-1 Backend — Done** (#568, #570, #600). Artifacts with versions on a thread (html, svg, markdown, code); tools `create_artifact`, `update_artifact`, `read_artifact`; shared artifacts with roles (Viewer, Contributor, Editor, owner); artifact data beside the artifact, never a version; public links; a plan column gates them.
- **ART-2 v2 — Done** (#569, #570). An artifact opens beside the chat, by itself when the agent makes it in this turn; the Artifacts page; *Try to fix*, *Change it in a chat*, *Restore this version*. It renders in its own sealed frame, so it did not wait for CODE-1.
- **Widgets** (2026-11-25, #570). `show_widget`: a small interactive piece of the answer, not stored, with no versions or sharing. It replaced inline artifacts; a widget becomes an artifact only when the user asks.
- **Pending in the artifacts plan:** the organization's setting for public links (#601), the output floor (#602), sharing outside the agent (#604), and phases 3 to 6 (#571–#574): mini apps that talk to the chat, apps that call the agent, a separate origin, watching it being written.
- **ART-3 Document generation (#524).** docx, xlsx, pptx, pdf, with a skill per format. Runs in the terminal (CODE-2); backend templates with the libraries already used for parsing are the fallback for simple formats.

### BOARDS — live views in a shared workspace

- **BOARD-1 Boards.** A board is an artifact bound to a stored source with a refresh interval: a tool call (MCP, search) or a command (a script the agent wrote, run in the terminal). Gendox re-runs it without the model and the board redraws. A command that calls an API needs its credentials with no one in the chat, which VAULT-1 provides; until then a command board reads public data or data already in Gendox. Tools: `create_board`, `update_board`. Waits for ART-2 and a source (MCP-1 or CODE-2). It overlaps with phase 4 of the artifacts plan (apps that call the agent); the BOARD-1 plan decides whether it becomes part of that plan.
- **BOARD-2 Shared workspace.** The workspace layout of an agent is saved on the server, so its people see the same boards. Today it is kept per browser.
- **BOARD-3 Workspace tools.** Client tools the app handles: open a board or document in the workspace, bring one to the front, flag one for attention with a reason. Waits for CODE-1, which adds the web app's client-tool registry.

### RUNS — scheduled and triggered work

- **RUN-1 Scheduled runs — Done.** Each run is a private thread with the owner's current permissions, the agent's current configuration and the usual limits. Six cron fields in **UTC**, the seconds fixed to 0; only the display is local. Missed runs collapse into one, runs of one schedule never overlap, a failure is recorded and not repeated, and a run whose worker was lost is shown as uncertain. Client tools are not offered; the schedule's owner answers approvals.
- **RUN-2 Triggers.** **Done:** `POST …/automations/{id}/runs` with an `Idempotency-Key`; the caller supplies neither a prompt nor credentials. **Left:** new document, and "source changed": a stored tool call or command polled on an interval, starting a run when its result changes or meets a condition. Decide on debouncing, loops, and which event fields may reach the model.
- **First workflow, the morning briefing.** The `morning-briefing` skill on a private agent with Gmail and Drive, scheduled for example `0 0 6 * * MON-FRI`. Built; not yet run on live data.
- **RUN-3 Notifications.** In the app (the attention flag of BOARD-3), email, and the channels.
- **v2:** Agent → Schedules. **Built.** Left: expiry of approvals, another reviewer, escalation of failures.

### MEMORY

- **MEM-1 Project memory.** Facts the agent saves with a `remember` tool, visible and editable by project admins, added to the system prompt as a stable block. No per-user memory for now, in line with D2.

### CHANNELS — the agent where people talk (#532)

The Discord bot is not the model to extract from. The contract is written with Slack as its first implementation.

- **CHAN-1 Channel contract and Slack.** An inbound event resolves the agent and the thread, calls the same completion endpoint, renders the answer. A channel says what it can do: streaming, approval buttons, client tools (none: `CLIENT` tools behave as `ACTION`). Slack: mention and direct message, a Slack thread is a chat thread, files become thread documents. Whoever can reach the agent in Slack uses it, in line with D2.
  - **Install is part of the contract.** Each channel says how it is installed: an install link the workspace admin approves (Slack, Discord), an app package the admin uploads (Teams), or an invitation to the agent's own account (Matrix). Deploy shows it as one button or one step. Slack, Discord and Teams admit a bot only as a registered app, never as an ordinary user. The SaaS registers one app per platform, shared by many agents and routed by channel, with each answer carrying the agent's name and picture where the platform allows. A self-hosted installation registers its own app from a ready manifest.
- **CHAN-2 Microsoft Teams.** **CHAN-3 Email:** an address per agent; sender authorization is part of the feature.
- **CHAN-4 Discord** rebuilt on the contract, with tests; the `discord/` package leaves the core.
- **v2:** Deploy gains Slack, Teams and Email.

### CLIENT — desktop, CLI and mobile

Decided on 2026-11-17: the apps wrap the v2 web app; there is no second UI. Tauri 2 on every platform, with Capacitor
as the fallback for iOS and Android if Tauri's mobile support falls short on push notifications or store review. Rust
UI frameworks (Leptos, Dioxus) were looked at and left out: they would mean rewriting the v2 frontend in Rust.

- **CLIENT-2 Desktop app (#583) — implemented, alpha 4 published.** Tauri 2 for macOS, Windows and Linux, in `gendox-desktop/` (its README describes what is built). The v2 static export ships inside the app; the server comes from a list each build offers or one the user adds, read through `GET /public/client-config`, which also gives the lowest accepted app version. Sign-in in the system browser with PKCE and a loopback redirect, through the `gendox-pkce-public-client-desktop` Keycloak client.
  - **Done:** shell #584, terminal #585 and #592, settings and allowed folders #589, notifications, tray, deep links and launch at login #590, system-browser sign-in #591, session renewal #593. Unsigned builds for every OS in `.github/workflows/build-desktop.yml`.
  - **Mac verification (#586).** The universal DMG targets macOS 11.3+ on Apple Silicon and Intel. The published alphas passed signing, notarization and launch through the fixture configuration check. Test a downloaded install, browser sign-in, folder picker, notifications, approval badge (#598), tray, deep links, launch at login and a signed upgrade.
  - **Distribution (#614).** The [distribution plan](app-releases-2026-12-23.md) began in `ded89cc9`. The platform, desktop and CLI share a version. Tagged builds draft Mac and Linux files on GitHub since alpha 4 (alpha 3 failed). See the [release plan](app-releases-2026-12-23.md) for channel selection, publication and package managers. The signed updater checks on launch, every six hours and on demand. Automatic downloads apply at restart or quit. Manual mode waits for the user. Critical updates remain planned.
  - **Other platforms.** Linux (#588) ships since alpha 4 as signed AppImages, deb and rpm on x86_64 and arm64. The glib review was accepted on 22 December. Windows (#587) targets per-user NSIS with WebView2 for x64 and ARM64 and needs signing. Both have CI targets with WebDriver checks and need checks on native machines before a stable release.
- **CLI (#606).** The terminal client (`gendox-desktop/cli/README.md`) supports browser and device sign-in, scrollback chat, one-shot requests, JSON Lines, detached jobs and approvals. Install, update and uninstall work since alpha 2. A detached CLI turn differs from a long-running desktop command (#594).
- **Shared execution.** Desktop and CLI use the Rust runner. Ask is the default. Plan omits commands. Auto requires the macOS sandbox or Linux Bubblewrap. Windows offers Ask, Full access and Plan. Verify native behavior before enabling additional modes. Per-agent model choices stay on the device (#613).
- **CLIENT-3 Mobile apps.** iOS and iPadOS 16+, Android 8+, from the same Tauri project as the desktop app (`gendox-desktop/src-tauri`, identifier `dev.gendox.app`; code that only makes sense on a computer is compiled for desktop only). No terminal and no allowed folders: the app sends no desktop context, so the server offers no client tools from a phone.
  - **Done: CLIENT-3a (#595).** Development builds, phone-sized chat, server selection, the manual Android tester APK workflow `.github/workflows/build-mobile.yml`. Sign-in uses the desktop client inside the app's web view for now. Polished on 2026-11-23: a sign-in form that fits short screens, swipeable workspace tabs, no pinch zoom in the iOS app, iOS safe areas matched to the page, a Server quick action on the app icon, and opt-in signing for iOS Password AutoFill. Part of CLIENT-3c is therefore done.
  - **CLIENT-3b (#596) Platform sign-in — planned.** `ASWebAuthenticationSession` on iOS and Custom Tabs on Android, redirecting to `dev.gendox.app:/oauth/callback` (`dev.gendox.app.dev:` for test builds), received by the session itself. oidc-client-ts keeps PKCE and the code exchange, as on desktop. A `gendox-pkce-public-client-mobile` Keycloak client, its id a property like the desktop one; `/public/client-config` gains `mobileClientId` and `minMobileAppVersion`. A small plugin of our own (Swift and Kotlin), or a community one only after its code is read.
  - **CLIENT-3c Phone width.** Anchored menus and shared server selection are implemented. The app icon’s Server action works before sign-in and Profile → Server is available afterwards. Check safe areas, the keyboard above the chat input, Android's back gesture, external links in the in-app browser view, downloads through the share sheet, status bar colour. Task editor, Earth Observation and organization administration are view-only or hidden.
  - **CLIENT-3d Push** (waits for RUN-3). The API keeps device tokens per user and sends through APNs and FCM HTTP v1 as one of RUN-3's channels; the payload says what to open, not the message, unless the user allows previews. Approve and Deny on a notification. Plugin chosen in a spike.
  - **CLIENT-3e Share and camera.** An iOS Share Extension and an Android `ACTION_SEND` filter open a v2 page to pick a project and thread; the camera through the file input. A document scanner later.
  - **CLIENT-3f App lock** with Face ID or fingerprint.
  - **CLIENT-3g Signed builds and stores.** The Mac release script uploads a signed IPA to TestFlight. Check iPhone and iPad recovery, chat and attachments. App Store submission, Play App Signing, Play testing tracks and a distributable signed APK remain planned. Store review needs native features beyond the website, a demo account, account deletion in the app, no purchases in the app, and the privacy forms. Every frontend release is an app release.
  - **CLIENT-3h CarPlay voice** (waits for VOICE-1): a native CarPlay scene with Apple's entitlement. Android Auto has no category for this yet.
  - **Open questions:** rename `gendox-desktop` to `gendox-app`; `dev.gendox.app` cannot change after the first store release; whether Google or Microsoft sign-in is offered at submission (Apple 4.8).
- The terminal is a `CLIENT` tool in the CLIENT-2 app (#585, #592); the CODE-3 runner is a later option.
- No local terminal on mobile: iOS does not let an app start processes, and Android does not let current apps run binaries they downloaded. Server execution (CODE-2), browser execution (CODE-1) and a paired desktop (CODE-3) are future options.

### SEARCH (#564, #559, #550)

SRCH-1 and SRCH-3 are done (#550, #559). The context lists the files; tools read them.
Both are implemented (#550, #559, 2026-11-14); remaining validation is listed at the top of this roadmap.

- **SRCH-1 — Done.** Attached documents reach the model (#559, #550) through a thread-wide file listing and tools. Includes the automatic `gendox-files` skill, `list_files`, `view_page` and file context for sub-agents. Uploads are not embedded or inlined in the prompt.
- **SRCH-2.** #564 as written: metadata filters, markdown chunking, embedding migration.
- **SRCH-3 — Done.** Source time returned by search and shown with the citation: the document's last update (`modified`, also the sync time for a synced file), as agreed in #550 and #559. Search hits carry numbered text and line ranges; the default section template includes file metadata; v2 citations show the updated date.
- **SRCH-4 Web search — Done** (#599, 2026-11-29; added to the roadmap after it was built). `web_search` through Perplexity or Brave behind one interface, and `web_page_read`, which reads a page a section at a time through Firecrawl. On by default for every agent, offered in the app, the desktop app, the CLI, the API and scheduled runs, not yet in the embedded chat; the organization's own key wins over Gendox's. Results show as links in the tool call, not in the sources list. The channel rule is one line, `WEB_SEARCH_CHANNELS` in `CompletionRuntimeContextResolver`; a tool added to the agent by hand is offered in every channel. **Left:** plan limits for searches, a limit per turn, and a decision for the embedded chat, where a sub-agent started from it must then count as the embedded chat and not as the app.

### GOVERN (#531, #563, #555, #561, #484)

- **GOV-1 Activity.** "What the agent did" per thread and per organization, read from the saved messages. No new table.
- **GOV-2 Usage — Partial** (#531). `daily_model_usage` keeps model calls, tokens and web searches per day, organization, project and model; the batch that fills `organization_daily_usage` from the audit log queue fills it too, so reports never read `audit_logs`. `GET /organizations/{id}/usage` returns those rows with an estimated cost at the models' current prices; Organization → Usage shows totals, tokens per day, and the figures by agent and by model. Add message counts, plan meters and document, page and member totals.
- **GOV-3 Visitor conversations** (#563, #555).
- **GOV-4 Policies.** Which tool sources and connections an organization and an agent may use; enforced in the CORE-2 check.
- **GOV-5.** Several roles per member (#484). The API keys part moved to SEC-1.
- **SEC-1 Secrets at rest.** Every stored secret, API keys included, is encrypted two-way, with a key provider per deployment (environment, file, AWS KMS). Decided on 2026-11-13 in place of "API keys stored as a hash" (#561). Implemented; keys are listed in `GENDOX_SECRETS_KEYS`, the first one encrypts, and `secretsReencryptJob` moves stored values to it. Operator guide: `documentation/docs/05-maintenance/secrets-encryption.md`. CONN-1 can build on it.

### PACKS (#554 export, #567 import)

- **PACK-1 — Partial.** Export and import an agent: behaviour, model, tools and skills.
  - **Done:** JSON/YAML definition export, including behaviour, named models, settings, chat settings, tools and skills; v2 preview, copy and download. Commits: `0ba53f4e`, `fd2cf34b`, `7a2986fa` (2026-11-12).
  - **Import a new agent** ([#567](https://github.com/ctrl-space-labs/gendox-core/issues/567), 2026-12-04). `POST /organizations/{id}/projects/definition` takes the export's JSON or YAML and creates a new agent as any new agent is created, then applies the file through the agent update, so the existing checks apply (models by name and plan tier, settings, chat settings, tools, skills); one transaction, so a refusal leaves no agent. Only `formatVersion` 1 is read. v2: Create agent → "Start from a file". The file keeps the export's shape. Preview and a default model fallback are still open. Updating an existing agent is outside #567.
  - **Dropped on 2026-12-22:** declaring in the file which connections an agent needs.
- **PACK-2.** Skill packs for the domains Gendox is used in: contract review, financial analysis, historical ship-log digitization, briefing.

### MCP-SERVER (#530)

- **MCPS-1.** Gendox as an MCP server: an agent's search, document reading, tasks and "ask the agent", with API keys. Built on the same Spring AI MCP server setup as CONN-4.

### Later

- **VOICE-1** (#528): investigation and cost model. The desktop runner (CODE-3). Single sign-on per organization.

### Minor follow-ups

- **Attachment upload.** Two identical files chosen together are both uploaded, and choosing a failed file again adds a second reference without a retry (after `74a10acc`).
- **Tuned Gemini models on Vertex.** Only the implicit cache works. Vertex refuses an explicit context cache for a tuned endpoint (tested 2026-12-07), so there is nothing to build until it allows one.
- **Guest widget attachments.** Loading a guest conversation should render its history without an attachment-list error. Show attachments where guest access permits and treat an unavailable list as empty.
- **Approval card titles** ([#558](https://github.com/ctrl-space-labs/gendox-core/issues/558)). Let agent authors set a visitor-facing title per tool. Keep the generated title as the default for existing tools.
- **Widget SDK context callbacks.** Collect context from all registered callbacks by default so integrators no longer have to count responses. Make configuration updates issued before the iframe is ready take effect once it can receive them.
- **Widget typography.** Fix the missing bold Greek omega (`ω`) and check that Greek text renders in both regular and bold chat messages.

## 6. Order

| Phase | Tasks |
|---|---|
| 0 | Done: CORE-1 … CORE-4, SRCH-1, SRCH-3, SEC-1. (APP-1 was folded into CODE-1 on 2026-12-04.) |
| 1 | Done: CORE-5, APPR-1, APPR-2, ART-1, ART-2 (with widgets), SRCH-4 (added when built), CLIENT-2 (#583, moved from phase 2 on 2026-11-19; distribution in #614), CLI (#606), CONN-1, MCP-1, MCP-2 (live checks pending). Partial implementation of GOV-2 and PACK-1. Not started: CODE-1, CHAN-1, GOV-1, GOV-3. |
| 2 | Done: SKILL-1, RUN-1. Partial: RUN-2 (event endpoint), CONN-3 (Gmail and Drive reads). Not started: CONN-2, CONN-4, SKILL-2, BOARD-1, BOARD-2, BOARD-3, RUN-3, MEM-1, CODE-2, ART-3, CHAN-2, CHAN-3, MCPS-1, PACK-2, SRCH-2 |
| 3 | DSS-1, CHAN-4, CLIENT-3 (3a done, iOS in TestFlight under 3g), CODE-3, VAULT-1, GOV-4, GOV-5, VOICE-1 |

Where parallel branches would collide:

| Shared surface | Rule |
|---|---|
| `CompletionService`, the tool execution class, `CompletionTurnService` | Only CORE and APPR-1 change them. A later workstream that needs a change states the architectural need in its plan first. |
| `Chat.js`, `ChatTurn.js` | CODE-1 adds the client-tool handler and card registry; cards are then separate files. |
| Agent → Tools, Add tool dialog | APPR-2 first; MCP-2 adds a section after it. |
| Organization → Connected services, `organization_connectors` | CONN-1 first; MCP-1 builds on it. |
| `gendox-frontend-v2` build, Keycloak client | CLIENT-2 added the `gendox-pkce-public-client-desktop` Keycloak client; CLIENT-3b adds the mobile one. |
| Flyway migrations | One per workstream, timestamped the day it merges. |

## 7. Decisions

| | Question | Outcome |
|---|---|---|
| D1 | Extension boundary | **Agreed.** MCP for tools. Native adapters only for transports (Slack, Teams, Discord, mail) and knowledge sync. No plugin SDK. Where no first-party MCP server exists, we write our own (Microsoft 365, CONN-4) rather than run a community one. No HTTP tools: APIs are called from the terminal (2026-11-17). |
| D2 | Whose credentials | **Decided.** Organization credentials require an explicit project grant. A project may override. No user-level connections. Access to the agent is access to its connections. |
| D3 | Where code runs | **Decided, in two parts.** Browser sandbox for JavaScript (CODE-1). Terminal in a server sandbox first (CODE-2); the runner has two drivers: Docker for self-hosted installations, AWS Bedrock AgentCore Code Interpreter for the SaaS (2026-11-17). In the desktop app, a `CLIENT` tool that runs on the user's computer (2026-11-19, CLIENT-2); a desktop runner later (CODE-3). |
| D4 | Desktop shell | **Decided (2026-11-17).** The CLIENT workstream: Tauri 2 apps for desktop and mobile that wrap the v2 web app. The terminal in the desktop app is a `CLIENT` tool, brought forward with CLIENT-2 on 2026-11-19; the CODE-3 runner is a later option. |
| D5 | Split `CompletionService` | **Agreed.** Resolver and tool execution move out; the loop and chat entry points stay. |
| D6 | Access to synced documents | **Agreed.** Ownership sits with the agent; access to the agent is access to its documents. |
| D7 | First connectors | **Agreed.** Google Workspace, Microsoft 365, Slack. |

**D3, the terminal — decided: a server sandbox first, with one tool contract that a local runner can implement later.** Why:

| | Server sandbox | The user's machine |
|---|---|---|
| Works with Slack, Teams, schedules, the monitoring agent | Yes | No: nobody's machine is open |
| Works for every user of an agent | Yes | Only for whoever installed the app |
| Reaches local files and local tools | No | Yes, its real advantage |
| Where the risk sits | With the operator: isolation of untrusted code | With the customer: an agent with a shell on a work computer |
| What it costs | Running a sandbox service | Building and shipping a desktop app |

Triggers, channels and decision support all need a terminal that is there when no one is, which only the server
gives. The requirement for it: a separate runner, never the API's own host; one short-lived box per thread; no
network by default; no Gendox credentials inside; files in and out as artifacts. The local runner then arrives with
the desktop app as a third driver of the same contract (CODE-3), usable only by the computer's owner.

**The runner — decided on 2026-11-17: one contract, two drivers chosen by a setting.** Docker for the open-source
and self-hosted installation; AWS Bedrock AgentCore Code Interpreter for the SaaS. The CODE-2 plan settles the
details listed at the end.

- **The contract.** The API calls a runner service over HTTP with six calls: create a box, run a command, stop it,
  write a file, read a file, delete the box. The API never talks to Docker, Kubernetes or AWS, so what is behind the
  runner can change without touching Gendox.
- **Docker driver (open source, self-hosted).** Three kinds of container: the API (unchanged); the runner service,
  its own container, new in the Compose file; the boxes, one container per thread, started by the runner. gVisor is
  an optional runtime for the boxes: installed once on the VM that hosts the runner and registered with its Docker,
  not part of an image. One setting chooses the runtime, so a developer machine without gVisor uses plain
  containers. Plain containers share the host's kernel: acceptable on a dedicated VM where everyone who can reach the
  agents is trusted, not for public agents or shared hosting. In production the runner and its boxes sit on a VM
  apart from the API and the database, because the runner controls Docker on its host.
- **AgentCore driver (SaaS).** A box is an AgentCore Code Interpreter session, isolated by AWS. Sessions last 15
  minutes by default and up to 8 hours. Its "sandbox" network mode (AWS services only) and "public" mode map to the
  agent's network setting. Files go in and out through S3. No Docker host to run, and the API can stay on a managed
  container service.
- **Left for the CODE-2 plan.** Whether the Docker driver turns gVisor on by default. For AgentCore: whether we can
  add our own packages (for example the libraries ART-3 needs), the cost per hour of a session, and how a thread that
  lasts days maps to sessions that end (files are kept as artifacts and copied into the next session).
- **Later, with no new contract.** A Kubernetes driver (a pod per box, gVisor or Kata as its runtime) when a customer
  runs Kubernetes. A small VM per box only if a customer requires it.

## 8. The decision-support ticket (draft, not created)

**DSS-1 — Decision support workspace**

## Goal
Operators watch many data sources in one workspace, are told which one needs attention, and act through the chat.

## Scope
- An agent template, "Decision support", with the skills below and a controller run.
- **Source onboarding skill:** when a source is connected (SharePoint, Google Drive, a mailbox, an MCP server, an API), the agent explores it and writes one skill for it: what it is, how to query it, which fields matter, units, freshness.
- **Board skill:** how to propose and build a board for a source, and when to ask before adding one.
- **Controller run:** on a schedule and on "source changed", reads the sources through their skills, ranks what changed, flags the most important board with a reason, opens a new feed when one appears, notifies.
- **Actions:** operators ask in the chat; the agent acts with MCP tools or terminal commands after approval.
- **v2:** a workspace preset for this template: boards on the left, chat on the right, an attention strip on top.

## Notes
- No new backend primitive: this ticket assembles connections, connector tools, agent-written skills, boards, the shared workspace, workspace tools, runs, triggers, notifications and approval.
- Anything missing while building it is a gap in a primitive and is fixed there.
- Emergency-management content (source lists, report formats) is out of scope; it is a skill pack on top.

## Relationships
- Builds on: CONN-1, CONN-3, MCP-1, CODE-2, SKILL-1, SKILL-2, BOARD-1, BOARD-2, BOARD-3, RUN-1, RUN-2, RUN-3, APPR-1.

## 9. How to run this

1. Review the workstreams (section 5) and the architecture map. D1–D7 are settled, and so is the runner: Docker for self-hosted installations, AgentCore for the SaaS (section 7).
2. Per workstream, a plan file in `.ai/` with its contract (tables, endpoints, events, files owned), reviewed before code. Tickets are created only when asked, with `needs-review`.
3. CORE was implemented by one agent and reviewed line by line. It is done.
4. Phase 1 workstreams run as parallel agents, one branch each, verified on the branch's ephemeral stack (`gendox-compose-scripts/ephemeral`) with the unit tests and the API tests of `gendox-e2e-tests`, merged in dependency order.

## Sources for section 2

- https://techcrunch.com/2026/09/29/meta-is-expanding-its-ai-agent-muse-to-small-businesses/
- https://www.unite.ai/meta-adds-small-business-skills-and-app-connectors-to-muse-ai-agent
- https://x.ai/news/grok-bot-for-enterprise
- https://docs.x.ai/grok/connectors/microsoft-teams
- https://fourweekmba.com/ai-xai-team-bots-shared-skills-private-memory/
- https://www.glean.com/perspectives/comparing-leading-ai-agent-platforms-features-and-pricing
