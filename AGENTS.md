# AGENTS.md

Guidance for coding agents (Codex, Claude Code and others) working in this repository. `CLAUDE.md` only points here.

## Feature design

Start with the user's concrete workflow and ask which other workflows need the same behavior. Identify what they share, what varies and who owns each decision. For example, a scheduled prompt and a follow-up from a phone can both submit a turn to the same conversation on a chosen machine. Keep the source of the request, the place work runs and the clients watching it independent. Implement the smallest shared operation that solves today's case and check it against the next likely use cases. Leave speculative infrastructure until a real workflow needs it.

## Coding style

Follow the existing architecture and reuse its services, components and conventions. Get one complete path working with the smallest practical change, then refactor in small steps until the code reads in terms of the concepts a developer uses to explain the feature. When two features rely on the same behavior, tell the user what you intend to share, add any missing tests for both paths and run them before changing the implementation. Rerun those tests after each refactor. Stop when responsibilities are clear, the code is small and readable, and another abstraction would add more work than it saves.

## Issue Tracker Rules (MANDATORY)

**NEVER create any ticket/issue (GitHub, or any other tracker) unless the user explicitly asks you to create it.**

- Planning, drafting, brainstorming, or writing out proposed tickets is fine — but stop at the draft. Do not call `gh issue create` or any equivalent without an explicit "create the tickets" instruction from the user.
- When the user *does* explicitly ask, every created ticket MUST carry the label `needs-review`.
- This applies to issues, sub-issues, epics, and any bulk/scripted creation.

## Planning Documents (`.ai/`)

Implementation plans and audits live in `.ai/`, one file per topic, named `<topic>-<YYYY-MM-DD>.md`. Read the relevant plan before starting work on a ticket it covers — the plan holds the design decisions and grounding, while the GitHub issue deliberately carries only Goal / Scope / Notes / Relationships.

When implementation changes a plan substantially, leave the original file exactly as written and continue in a new file dated the day of the revision. The design as first agreed stays readable next to what it became; **Pending plans** below always links the current file.

Two files per topic, no more: **the original, which never changes, and the current one, which is self-contained.** A revision carries forward everything still true from the file it replaces, and that file is then deleted — so a reader never has to assemble the design from a chain, and no superseded file can be mistaken for the plan.

**`.ai/` is committed to a PUBLIC repository.** Before writing or editing anything there:

- No secrets, tokens, or API keys — env var *names* are fine, values never.
- No absolute local paths, usernames, home directories, or session/scratchpad paths.
- No references to private trackers or private-repo issues (e.g. `gendox-development-management`); keep public plans pointing at public issues only.
- **No details of unfixed security weaknesses.** Describing an exploitable gap and its call site publishes it before the fix ships. State the design requirement that follows from it and note that the specifics belong in the private tracker.
- Internal pricing or plan limits stay abstract (`Pro n`), not actual figures.

### Pending plans

- [Agent settings in v2](.ai/agent-settings-ui-2026-12-18.md) — Connection setup, membership confirmation, schedules and run history.

- [Cross-device chat and execution](.ai/agent-execution-2026-12-22.md) — Shared turn submission, device presence, notifications, remote clients and cloud runners. Includes the current UTC scheduling decision.

- [Agent connections](.ai/connection-access-2026-12-18.md) — Explicit project access, shared connector management and live Gmail and Drive reads.

- [MCP client](.ai/mcp-client-2026-12-18.md) — Server-side discovery and calls with explicit tool selection.

- [Scheduled agents and triggers](.ai/agent-automations-2026-12-18.md) — Server runs, approval recovery and authenticated events.

- [Agent platform integration and next milestone](.ai/agent-platform-integration-2026-12-17.md) — the merges were done on 2026-12-18; the release checks and the first workflow to validate with the product owner are still open.

- [Artifacts and mini apps in the chat — #523](.ai/issue-523-artifacts-2026-11-25.md) — phase 1 implemented: backend (#568) and v2 frontend (#569), verified in Chrome, Firefox and Safari. Phase 2 (#570) implemented: shared artifacts with roles and Change it in a chat, sizes, Restore this version, the public page. Widgets, separate from artifacts, replace inline artifacts. Artifact data (#600) is built. The organization's setting for public links, the output floor and sharing outside the agent are left for later. Self-contained: it replaces the [original 2026-11-13 plan](.ai/issue-523-artifacts-2026-11-13.md), which is kept unchanged.

- [Gendox CLI and terminal chat — #606](.ai/gendox-cli-2026-12-04.md) — implemented: chat in the terminal's scrollback, `ask`, background jobs, device-code sign-in. Native platform verification remains open. Self-contained: it replaces the [original 2026-11-26 plan](.ai/gendox-cli-2026-11-26.md), which is kept unchanged.

- [Releases and distribution of the desktop app and CLI — #614](.ai/app-releases-2026-12-06.md) — first step written, no release made yet: a version tag (stable on `main`, alpha and beta on any branch) drafts a GitHub release with the Mac app and CLI (Linux is next), signed in `desktop-build.yml` with credentials only in GitHub secrets. Windows, updates, install scripts and package managers remain. One version for everything; version tags protected by rulesets; GitHub Releases behind `dl.gendox.dev` redirects; install scripts with an optional attestation check, a Homebrew tap, winget and Scoop. Self-contained: it replaces the [original 2026-12-05 plan](.ai/app-releases-2026-12-05.md), which is kept unchanged.

- [Gendox as an agentic platform — roadmap](.ai/agentic-platform-roadmap-2026-11-10.md) — the workstreams, their order and status; each task gets its own plan before code is written. Implemented plans are removed and what remains of them lives here, including the desktop and mobile apps (CLIENT-2, CLIENT-3) and secrets at rest (SEC-1).

- [Web search tool for agents — #599](.ai/issue-599-web-search-2026-11-29.md) — implemented on branch `feature-599-web-search`, not committed. Perplexity and Brave behind one interface, a per-agent switch and provider (default on, Perplexity), offered per channel from one rule (widget off for now), keys like Firecrawl's connector, searches counted in the audit log.

- [Use your own AI subscription](.ai/ai-subscription-usage-2026-11-17.md) — planned, nothing implemented; comes after the agentic platform roadmap. A ChatGPT plan through OpenAI's sign-in in Gendox's own loop (workstream PLAN), then the Claude Code and Codex CLIs on the user's machine (workstream LOCAL). The plan as first written.

## Common Development Commands

### Backend (gendox-core-api)
```bash
cd gendox-core-api
mvn clean install
mvn spring-boot:run

# Run all tests
mvn test

# Run a single test class
mvn test -Dtest=MyServiceTest

# Run a single test method
mvn test -Dtest=MyServiceTest#myMethod

# Run integration tests
mvn integration-test

# Run database migrations manually
mvn flyway:migrate -Durl=jdbc:postgresql://localhost:5432/gendox -Duser=admin -Dpassword=admin123
```

### Frontend (gendox-frontend)
```bash
cd gendox-frontend
yarn install
yarn dev          # http://localhost:3000
yarn build
yarn lint
yarn lint:fix
```

### End-to-End Tests (gendox-e2e-tests)

A fast way to check that a change did not break the application. It is a tool you may use, not a required step: checking in a browser or with direct API calls is fine when that suits the task better. The tests run against this checkout's ephemeral environment (see Docker below). `gendox-e2e-tests/AGENTS.md` explains the suite and how to read its results.

```bash
cd gendox-e2e-tests
npm install && npx playwright install chromium   # first time in a checkout

npm run smoke                        # between turns, about 30 seconds; 60-second cap
npx playwright test documents        # the tests of what you are working on (file name, or -g "title")
npx playwright test --last-failed    # re-run what failed
npm test                             # whole suite, at the end of the work
npm run list                         # what tests exist
npm run report                       # the last run, in a browser
```

Results of every run, including the errors, traces and API log of failed ones, are kept in `gendox-e2e-tests/test-history/`. Start with `STATUS.md` there.

The same smoke suite verifies a deploy: `npm run smoke:dev` (cheap real models of every provider) or `E2E_CONFIRM_PROD=yes npm run smoke:prod`. On a deployed environment the tests remove what they made through the application's delete APIs and may change only what they created. `E2E_TARGET` (local, dev, prod) says where, `E2E_MODELS` (mock, small, large) with which models; see "Deployed environments" in `gendox-e2e-tests/AGENTS.md`. Never run against prod unless the user asks.

### Documentation (documentation)
```bash
cd documentation
yarn install
yarn start        # http://localhost:3001
yarn build
```

### Docker
```bash
# From gendox-compose-scripts/<environment>/
docker-compose up -d                      # All services
docker-compose up -d postgres keycloak    # Dependencies only
docker-compose logs -f gendox-api
```

Available compose environments in `gendox-compose-scripts/`:
- `build-ci-installation/` — CI build (`.env.local`)
- `dev-ci-installation/` — Development CI (`.env`)
- `ephemeral/` — **Use this one for agentic development and testing.** A full stack (DB, API, Keycloak, frontend), one per checkout or worktree, running beside anything else. It is plain Docker Compose; see its `README.md`.
  - Once per checkout: `./init-env.sh` writes `.env` with a name (`gendox-eph-<folder>`) and free ports. Then `docker compose up -d --wait` starts it, and applies new migrations on every later run.
  - After a backend change: `mvn -q package -DskipTests` in `gendox-core-api`, then `docker compose restart api`. After a frontend change: `yarn build` in `gendox-frontend-v2`, the frontend this stack serves.
  - Point agents at the `mock-gemini-2.0-flash` model to exercise completions with no API key and no cost.
  - **Always ask the user before deleting an environment** (`docker compose down`), a volume, or anything else, also when it is named `gendox-eph-*` and can be rebuilt. `docker compose stop` keeps the data and needs no question.

## Architecture Overview

### Project Structure
- **gendox-core-api/**: Spring Boot 4.1, Java 25, Spring AI 2.0, Jackson 3, QueryDSL, PostgreSQL + pgvector
- **gendox-frontend/**: the first frontend. Next.js 15, React 19, Material-UI 5, Redux Toolkit 2.5.0
- **gendox-frontend-v2/**: the redesigned frontend, the one the ephemeral stack serves. The Frontend Architecture section below describes `gendox-frontend`.
- **gendox-keycloak/**: Custom Keycloak 26.4 configuration for OAuth2/OIDC
- **database/**: about 130 Flyway migration files under `src/main/resources/db/migrations/gendox-core/`
- **gendox-e2e-tests/**: Playwright with Page Object Model
- **documentation/**: Docusaurus site, deployed to Cloudflare Pages
- **gendox-compose-scripts/**: Docker Compose configurations per environment

### Development Environment URLs
- **API**: http://localhost:8080/gendox/api/v1
- **Frontend**: http://localhost:3000
- **Keycloak**: https://localhost:8443
- **Database**: localhost:5432 (`gendox` / `admin` / `admin123`)

---

## Backend Architecture

### Package Structure (`dev.ctrlspace.gendox`)
- `gendoxcoreapi/controller/` — REST controllers
- `gendoxcoreapi/services/` — business logic
- `gendoxcoreapi/model/` — JPA entities
- `gendoxcoreapi/repositories/` — Spring Data JPA + QueryDSL
- `gendoxcoreapi/converters/` — entity ↔ DTO converters
- `gendoxcoreapi/ai/engine/` — AI provider adapter layer
- `gendoxcoreapi/messages/` — AWS SQS + Postgres queue producers
- `gendoxcoreapi/configuration/` — Spring beans, `GendoxCoreApiApplication.java`
- `gendoxcoreapi/discord/` — Discord bot (JDA)
- `gendoxcoreapi/observations/` — structured logging
- `spring.batch/` — Spring Batch jobs for async document processing
- `integrations/` — external service adapters
- `provenAi/` — ProvenAI integration

### Key Patterns
- **Layered**: Controllers → Services → Repositories. No business logic in controllers.
- **Multi-tenancy**: Every data access is organization-scoped. Spring Security `@PreAuthorize` annotations enforce organization/project membership.
- **Security annotation pattern**: `@PreAuthorize("@securityUtils.hasAuthority('OP_UPDATE_PROJECT', 'getRequestedProjectIdFromPathVariable')")` — custom SpEL with operation name + method to extract context ID.
- **RESTful URL structure**: `/gendox/api/v1/organizations/{orgId}/projects/{projectId}/...`
- **AI provider abstraction**: `AiModelApiAdapterService` dispatches to OpenAI, Anthropic, Cohere, Groq, Ollama, Azure, etc. Provider env vars: `OPENAI_KEY`, `COHERE_KEY`, `GROQ_KEY`, `GEMINI_KEY`, `ANTHROPIC_KEY`, `VOYAGE_KEY`, `MISTRAL_KEY`.
- **Document pipeline**: Upload → split into sections → embed → store in pgvector → semantic search via HNSW/IVFFlat indexes.
- **Async jobs**: Spring Batch processes long-running tasks; AWS SQS carries inter-service events; ShedLock prevents duplicate job execution in multi-instance deployments.
- **Rate limiting**: Bucket4j per-API-key rate limiting.
- **Caching**: Caffeine in-process cache.
- **File parsing**: PDFBox (PDF), docx4j (Word), Apache POI (Excel).
- **Git integration**: JGit for document source tracking.

### Spring Profiles
Application configs: `application.yml`, `application-dev.yml`, `application-local.yml`, `application-docker-local.yml`, `application-prod.yml`.

Swagger UI is available at `/api-documentation` when the server is running.

### Notable Backend Features
- **Virtual threads**: Enabled (Java 21+ structured concurrency).
- **Caching**: Caffeine with 5-min expiry / 1000-item limit; custom `GendoxKeyGenerator` formats keys as `ClassName:methodName:param1:param2`.
- **Jackson 3** (`tools.jackson`; annotations stay under `com.fasterxml.jackson.annotation`): Spring Boot's default mapper, dates as ISO strings, unknown properties ignored; a builder customizer keeps Hibernate lazy-load properties out. Hibernate JSON columns use the Jackson 3 format mapper.
- **HTTP client**: Spring 6 `RestClient` (not `RestTemplate`), configured in `RestClientConfiguration.java`.
- **Document upload**: Max 150 MB; supported extensions `.txt`, `.md`, `.rst`, `.pdf`, `.docx`, `.doc`, `.xls`, `.xlsx`; default split at 500 words / 768 tokens.
- **Flyway**: disabled inside the application; migrations run on their own (the ephemeral stack's `flyway` service, or `mvn flyway:migrate`).
- **Observability**: OpenTelemetry through Spring Boot's defaults, with the trace sampling set per profile; Spring Boot Actuator. See `gendox-core-api/OBSERVABILITY.md`.
- **S3 + Git integrations**: `services/integrations/` contains `GitIntegrationUpdateService`, `S3BucketIntegrationUpdateService`, `ApiIntegrationUpdateService`, orchestrated by `IntegrationManager`.

### Maintenance Jobs
Long-running maintenance work on the data (re-encryption, a backfill, a migration that SQL alone cannot do) is a Spring Batch job, not a script or a one-off endpoint. `secretsReencryptJob` (`spring/batch/jobs/secretsReencrypt/`) is the example to copy.

- A chunk-oriented step (reader, writer, a commit per chunk), safe to stop and to run again.
- The job's config class is added to the `@ComponentScan` of `SpringBatchConfiguration`.
- Two ways to start it. An endpoint for platform administrators calls `jobOperator.start(...)`, and the job runs in the background. Or from the command line, where the application starts, runs the one job and exits (code 0 when the job completed):

```bash
java -jar target/gendox-core-api-*.jar --spring.batch.job.name=secretsReencryptJob --server.port=0
mvn spring-boot:run -Dspring-boot.run.arguments="--spring.batch.job.name=secretsReencryptJob --server.port=0"
```

Arguments of the form `name=value` become job parameters. The run needs the same environment variables as a normal start; `--server.port=0` keeps it away from the port of a running instance. `SpringBatchConfiguration#run` is what reads `spring.batch.job.name`.

---

## Frontend Architecture

### Routing (Next.js Pages Router)
All protected pages live under `src/pages/gendox/` and are guarded by `OrganizationProjectGuard`. Public routes (`/logout`, `/accept-invitation`, `/silent-renew`) are outside `gendox/`.

**Page patterns:**
- Pages assign `PageComponent.getLayout = page => <LayoutWrapper>{page}</LayoutWrapper>` for layout composition.
- Pages expose a `pageConfig` object (e.g., `{ applyEffectiveOrgAndProjectIds: true }`) to control guard behavior.
- Client-only components (e.g., EO workspace) use `dynamic(() => import(...), { ssr: false })`.

**Guard behavior (`useOrganizationProjectGuard`):** validates in sequence — user has organizations → user belongs to org → user has projects → user belongs to project. Stores selected IDs in localStorage (`selectedOrganizationId`, `selectedProjectId`) and auto-corrects mismatched URL params.

**Next.js build:** static export mode (`output: "export"`), trailing slashes enabled, `reactStrictMode` disabled.

### Redux Store (`src/store/`)
Feature slices:
- `userData/userData.js` — authenticated user profile
- `activeOrganization/` — selected org context
- `activeProject/` — selected project context
- `activeDocument/` — selected document
- `activeProjectAgent/` — selected AI agent
- `activeTask/` + `activeTaskNode/` + `activeTaskEdge/` — task workflow editor
- `chat/gendoxChat.js` — messages and threads
- `chatAttachments/` — file upload queue
- `globalSearch/` — global search results
- `earthObservation/` — earth observation workspace

### API Service Layer (`src/gendox-sdk/`)
One service module per domain: `documentService.js`, `projectService.js`, `chatThreadService.js`, `taskService.js`, etc. All HTTP calls go through `src/configs/apiRequest.js`. Service methods accept an explicit `token` parameter and attach it as a Bearer header — never pull the token from a global singleton inside a service.

### Authentication
- OIDC via `oidc-client-ts` with Keycloak; tokens stored in localStorage.
- `src/authentication/context/AuthContext.js` exposes user/token state.
- `OrganizationProjectGuard` enforces org/project membership on the frontend.
- `IFrameMessageManagerContext` handles cross-origin messaging for embedded chat.

### Theme System (`src/@core/theme/`)
- `GendoxThemeOptions.js` — palette, spacing, typography
- `src/@core/theme/overrides/` — 31 MUI component overrides
- Always use theme tokens; avoid hardcoded colors or spacing values.

### Consistency Rules
- Mirror existing naming, folder structure, and import order.
- Use Redux Toolkit async thunks for all API calls from components.
- Integrate loading and error states for every async operation.
- Use MUI components and theme tokens; no inline styles with raw values.

### Environment Variables (Frontend)
Key variables in `gendox-frontend/.env.local`:
- `NEXT_PUBLIC_OIDC_AUTHORITY` — Keycloak realm URL
- `NEXT_PUBLIC_CLIENT_ID` — OIDC client ID
- `NEXT_PUBLIC_GENDOX_URL` — API base URL
- `NEXT_PUBLIC_GEE_CLIENT_ID` — Google Earth Engine OAuth client ID
- `NEXT_PUBLIC_MAPS_API_KEY` — Google Maps API key (used in Earth Observation map panel)
- `NEXT_PUBLIC_PROVEN_AI_URL` — ProvenAI service endpoint
- `NEXT_PUBLIC_PROVEN_AI_ENABLED` — Feature flag for ProvenAI integration

---

## Earth Observation (seaScope) Feature

A geospatial analysis workspace integrated with Google Earth Engine (GEE). Route: `/gendox/tasks/earth-observation/workspace`.

### Layout & Components
`EarthObservationLayout.js` bypasses the standard navigation sidebar. The workspace is a resizable three-panel grid managed by `WorkspaceGrid`:
- **MapPanel** — interactive Leaflet map rendering GEE map tiles
- **EditorPanel** — Monaco editor with GEE-specific syntax (via `monacoGeeProvider`)
- **ChatPanel** — AI chat embedded as an iframe (`IFrameMessageManagerContext` for cross-origin messaging)

`GeeAuthGuard` wraps the workspace and ensures a valid GEE OAuth token exists (persisted in localStorage) before rendering.

### Redux Store (`src/store/earthObservation/`)
Five layout modes: `DEFAULT`, `MAP_MAX`, `CHAT_MAX`, `EDITOR_MAX`, `MAP_MIN`. Tracks split ratios, EO scripts (with optimistic create), GEE readiness, map layers, and map center.

### EOScript Entities
Backend: `EOScript.java` → `EOScriptRepository` → `EOScriptService`. Scripts are owned by a Task and accessed via `taskService.js` (`createEOScript`, `getEOScripts`, `getLatestEOScript`). The frontend applies optimistic updates — the UI inserts a script with `id: 'optimistic'` immediately while the POST request is in flight.

### Cross-Origin IFrame Communication
`IFrameMessageManagerContext` (used by ChatPanel) coordinates parent-child frame messaging. The iframe initiates with a `gendox.events.initialization.request` event; the origin URL is passed as a `?origin=` query parameter and stored in localStorage. Use `messageManager.addHandler(eventName, handler)` to register listeners.

### ProvenAI Integration
Feature-flagged (`PROVEN_AI_ENABLED`). Main classes under `provenAi/utils/`: `ProvenAiService`, `ProvenAiAgentAuthenticationAdapter`, `ProvenAiQueryAdapter`, `UniqueIdentifierCodeService` (ISCC generation). Webhook endpoint: `ProvenAiWebHookController`. Source tracked via git repo configured in `PROVEN_AI_GIT_REPOSITORY`.

---

## Database

### Flyway Migrations
- **Location**: `database/src/main/resources/db/migrations/gendox-core/`
- **Naming**: `V[YYYYMMDD]_[HHMMSS]__Description.sql`
- **Repeatable**: `R__Description.sql` for functions/triggers
- **Demo/test data**: separate subdirectories (`demo-data/`, `test-data/`)
- Migrations are forward-only. Plan schema changes carefully before writing a migration.
- Migrations run separately from the backend (see Flyway under Notable Backend Features).

### Core Table Groups
- **Tenancy**: `organizations`, `organization_users`, `projects`, `project_users`
- **Users**: `users`, `user_types` (linked to Keycloak)
- **Documents**: `documents`, `document_instances` (with `embedding` vector column), `document_sections`
- **AI**: `ai_models`, `project_agents`, `completion_agents`
- **Chat**: `chat_threads`, `message_sections`
- **Tasks**: `tasks`, `task_nodes`
- **Subscriptions**: `subscription_plans`, `subscription_usage`
- **Integrations**: `integrations`, `organization_web_sites`, `api_keys`
- **Ops**: `audit_logs`, `spring_batch_*` tables

### Vector Search
pgvector extension; embeddings stored in `document_instances.embedding`; HNSW and IVFFlat indexes for similarity search.
