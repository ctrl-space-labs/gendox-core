# Remove ProvenAI from Gendox

Status: planned, nothing implemented.

## Goal

Gendox has no trace of ProvenAI: no code, dependency, setting, permission, table or column. That includes what
exists only because of it: organization DIDs, wallet keys, verifiable credentials and presentations (VC, VP),
and ISCC content codes.

Not a goal: changing how search, chat, documents or organizations behave for users.

## What runs today with ProvenAI disabled

`PROVEN_AI_ENABLED=false` turns off one thing: the extra search in `EmbeddingService.findClosestSectionsByQuery`.
Everything else runs regardless.

| Data | Written with the flag off? | Where |
|---|---|---|
| `wallet_keys` | **Yes**, one row per new organization | `OrganizationService.createOrganization` |
| `organization_dids` | **Yes**, one row per new organization | the same method |
| `document_instance.document_iscc_code` | **Yes**, a random UUID, not an ISCC code | `DocumentUtils.getIsccCode`, `IntegrationConfiguration` |
| `document_instance_sections.section_iscc_code` | **Yes**, a random UUID | `DocumentSectionService` |
| `project_agent.agent_vc_jwt`, `organization_did` | No. Only the ProvenAI web hook filled them, and it is no longer served. The API still accepts both in an agent's JSON | `ProvenAiMessageService`, `ProjectAgentConverter` |
| `project_agent_history`, the same two columns | Copied from the agent on every change, so empty too | trigger `log_project_agent_history` |

Checked on an ephemeral database that has always run with the flag off: 189 wallet keys and 162 DIDs, the newest
from the same day. All 568 sections and 650 of 664 documents have a UUID in the ISCC column, none a real code. No
agent has a VC or a DID.

Nothing in Gendox reads these values when the flag is off.

## Bugs this removal fixes

1. **Chat sources fail where ProvenAI is not installed.** `GET threads/{threadId}/message-metadata/{messageId}`
   joins `proven_ai.acl_policies` and `proven_ai.policy_types` whatever the flag says. No Gendox migration creates
   that schema, so without ProvenAI in the same database the endpoint returns 500. Two standing e2e failures come
   from it: `chat.api.spec.js` "ALWAYS mode records tool results…" and the v2 "Sources opens the retrieved
   document", tagged `@blocked`.
2. **Creating an organization fails now and then.** `POST /organizations` returned a
   `ConcurrentModificationException` 12 times in 30 hours on the ephemeral stack. The key is saved and the DID is
   not, which explains the 27 missing DIDs. Most likely cause: every `new DidIssuer()` initialises the SDK's shared
   registry again, and two requests collide. The stack trace is not logged, so this is inferred.
3. **An organization without a DID cannot be deleted.** `deactivateOrganization` asks for the DID after it has
   removed the members and agents, gets a 404 and never saves the organization as deactivated.
4. **The repository does not build on its own.** `provenai-sdk` is a snapshot that must first be built from the
   ProvenAI repository.

## Decisions

| # | Decision |
|---|---|
| D1 | Remove ISCC too. It comes from the ProvenAI SDK, holds random UUIDs and no client reads it. |
| D2 | Two releases: the code first, then the database. The running API selects the columns by name, so dropping them first breaks it. |
| D3 | One new forward migration. Applied migrations are never edited, so ProvenAI's name stays in old migration files. This is the one accepted exception to the goal. |
| D4 | The `proven_ai` schema belongs to the ProvenAI application. Gendox's migration does not touch it; whoever retires ProvenAI drops it. |
| D5 | JSON fields are removed, not deprecated. Unknown properties are ignored on input, so an old client that still sends them keeps working. |

**Open, needed before release 1:** is the ProvenAI application itself retired? It depends on Gendox for its
permissions (its controllers check `OP_*_PROVEN_AI_*`, which come from the user's Gendox profile), for its
Keycloak clients and for its place in the database. If it still has users, it stops working for them.

## Release 1 — code

Three steps, each builds and passes the tests on its own.

### Step 1. Stop using it

- `MessageMetadataDTO`: remove both `proven_ai` joins, the `pt.name` condition, `isccCode`, `policyTypeName` and
  `policyValue`, from the query, the result mapping (its column order must match the constructor) and the
  constructor. `GROUP BY` was only there for the policies: use `SELECT DISTINCT`. The `chat_thread` join goes with
  it. Keep the `project_documents` join, which decides which documents are listed.
  Do not keep `policyValue` as null: the constructor calls `Arrays.asList` on it, which throws.
- `OrganizationService`: remove the key and DID from `createOrganization` and `deactivateOrganization`, the two
  services from the constructor, and the two `walt-id.default-key` values.
- `EmbeddingService`: remove the `provenAiEnabled` block, `findProvenAiClosestSections`, the flag, and the
  `ProvenAiService` and `SearchResultConverter` constructor parameters. Reranking stays as it is.
- `EmbeddingsController`: remove the unused `provenAiEnabled`.
- `CompletionService` and `CompletionMessageDTO`: remove `provenAiMetadata`, which is always an empty list.
- `ProjectController`: remove `POST projects/{projectId}/agents-vp-offer/{agentId}`.
- `ProjectAgentController`: remove `POST /create-vp`.
- `ProjectAgentService`: remove `createVerifiablePresentation`, `createVerifiablePresentationOrg` and the
  `setOrganizationDid` line in the update.
- `ProjectAgent`, `ProjectAgentDTO`, `ProjectAgentConverter`: remove `agentVcJwt` and `organizationDid`, also from
  `equals` and `hashCode`.
- `TypeService.getKeyTypeByName` and `CryptographyUtils.generateNonce`: no callers left, remove.

ISCC:

- `DocumentUtils`: remove `getIsccCode`, `getISCCCodeForApiIntegrationFile`, the flag and the whole constructor.
- `DocumentSectionService`: remove `generateDocumentSectionIsccCode`, its uses in `createSection`,
  `createNewSection` and `updateSection`, two constructor parameters and the flag. `updateSections` and
  `updateExistingSection` have no callers: remove them.
- `UploadService`, `IntegrationConfiguration`: remove `.documentIsccCode(...)`.
- `DocumentService`: remove the ISCC copy in the update.
- `DocumentInstance`, `DocumentInstanceSection`, `DocumentInstanceDTO`, `DocumentInstanceSectionDTO`: remove the
  field, also from `equals` and `hashCode`. In the section DTO also remove `ownerName` and
  `signedPermissionOfUseVc`, which only ProvenAI search results filled.
- `DocumentInstanceConverter`, `DocumentOnlyConverter`, `DocumentInstanceSectionWithDocumentConverter`: remove the
  mapping and the ProvenAI comment.

Leftovers: the `UniqueIdentifierCodeService` import and entry in `GendoxCoreApiApplication`, the two DID imports in
`OrganizationPlanPredicates`, and the ProvenAI comment in `AdvancedSearchTool` (keep its null check).

### Step 2. Delete the files

38 files, about 2,000 lines, under `dev/ctrlspace/gendox/`:

| Package | Files |
|---|---|
| `provenAi/utils/` | the whole package, 7 files |
| `configuration` | `ISCCConfig` |
| `controller` | `ProvenAiWebHookController`, `OrganizationDidController`, `WalletKeyController` (already not served) |
| `services` | `ProvenAiMessageService`, `OrganizationDidService`, `WalletKeyService` |
| `model` | `OrganizationDid`, `WalletKey` |
| `model/dtos` | `ProvenAiMessageHook`, `ProvenAiMetadata`, `EventPayloadDTO`, `WebHookEventResponse`, `OrganizationDidDTO`, `WalletKeyDTO`, `KeyImportDTO`, `ProjectAgentVPCredential`, `SearchResult` |
| `model/dtos/criteria` | `OrganizationDidCriteria`, `WalletKeyCriteria` |
| `model/dtos/request` | `ProjectAgentVPOfferRequest`, `VerifiableCredentialRequest` |
| `converters` | `OrganizationDidConverter`, `WalletKeyConverter`, `IsccCodeResponseConverter`, `SearchResultConverter` |
| `repositories` | `OrganizationDidRepository`, `WalletKeyRepository` |
| `repositories/specifications` | `OrganizationDidPredicates`, `WalletKeyPredicates` |
| `utils/constants` | `WalletKeyConstants` |

`secretsReencryptJob` finds its columns from the entities, so it stops covering `wallet_keys` by itself.

**`pom.xml`:** remove `provenai-sdk`, `kotlinx-serialization-json-jvm`, `kotlin-stdlib-jdk8` and the four `id.walt`
entries in `dependencyManagement`. Resolved on a copy of the pom: 101 fewer libraries (walt.id, web3j, Cardano,
ktor, Tink, extra Bouncy Castle builds) and no version of a remaining library changes. Keep the OkHttp and Okio
pins, which OpenTelemetry and JDA still need.

**Tests to change:**

| Test | Change |
|---|---|
| `OrganizationServiceDeactivationTest` | remove the two mocks |
| `CustomAiModelServiceTest` | `EmbeddingService` is built from positional nulls: two fewer |
| `EmbeddingsControllerStreamingTest` | remove `provenAiMetadata` |
| `AuthorizationRegressionTest` | remove the `proven-ai.enabled` property |
| `ManagementSecurityTest` | remove the `walt-id` property |
| `OkHttpCompatibilityTest` | uses `HttpLoggingInterceptor`, which only the SDK brought in: remove the interceptor and keep the single-copy checks |

### Step 3. Settings, frontends, documentation

- `application.yml`: remove `proven-ai`, `walt-id` and `iscc`. Remove `proven-ai` and `iscc` from the `dev`, `prod`,
  `local` and `docker-local` profiles.
- Root, `build-ci-installation` and `dev-ci-installation` compose files: remove `PROVEN_AI_ENABLED` and
  `NEXT_PUBLIC_PROVEN_AI_URL` (build argument and environment). In the first two also remove the API's build
  `args:`, which its Dockerfile does not use. In `ephemeral`, remove `PROVEN_AI_ENABLED`.
- `dev-ci-installation/env.local.example`: remove the ProvenAI ports, flags, Keycloak client, URL, git, backend and
  frontend blocks, the ISCC block, and the wallet, issuer and verifier ports.
- `gendox-keycloak/conf/gendox-local-init.sh`: remove the `PROVEN_*` variables, both clients and the role line.
- Both frontends: `common.config.js` (two keys) and `Dockerfile` (`ARG` and `ENV`).
- `gendox-frontend`: the "Go to Proven-Ai" button and its config line in `InformationGeneralOrganizationSettings`,
  `AiAgentProjectSettings` and `GeneralProjectSettings`. In `_app.js`, the keywords, and the description, which
  promises that agents prove their origin.
- `gendox-frontend-v2` has no ProvenAI screens.
- E2E: remove `provenAiMetadata` from both `chat-streaming-server.cjs` fixtures. Remove `@blocked` from the v2
  Sources test and the paragraph about it in `gendox-e2e-tests/AGENTS.md`.
- `documentation/docs/02-api/01-gendox-api.md`: remove "Create verifiable presentation offers".
- `AGENTS.md`: the package line, the two frontend variables and the "ProvenAI Integration" section.
- `src/test/resources/firecrawl/*.json`: recorded pages of the documentation site with ProvenAI in their keywords
  (34 places). Replace the keyword; no test reads it.

### Database part of release 1

In `R__Repeatable_migration_functions_and_triggers.sql`, remove `agent_vc_jwt` and `organization_did` from
`log_project_agent_history` (column list and values). It must ship before the columns are dropped: otherwise every
agent update between the drop and the new function fails. It is safe with the old API too.

No other schema change is needed: all six columns are nullable.

## Release 2 — database

After release 1 runs everywhere and will not be rolled back. A new
`V<date>__Remove_ProvenAI_DID_and_ISCC.sql`:

```sql
DROP TABLE IF EXISTS gendox_core.organization_dids;
DROP TABLE IF EXISTS gendox_core.wallet_keys;

ALTER TABLE gendox_core.project_agent
    DROP COLUMN IF EXISTS agent_vc_jwt,
    DROP COLUMN IF EXISTS organization_did;
ALTER TABLE gendox_historic_data.project_agent_history
    DROP COLUMN IF EXISTS agent_vc_jwt,
    DROP COLUMN IF EXISTS organization_did;
ALTER TABLE gendox_core.document_instance
    DROP COLUMN IF EXISTS document_iscc_code;
ALTER TABLE gendox_core.document_instance_sections
    DROP COLUMN IF EXISTS section_iscc_code;

-- 10 permissions, 9 of them linked to the admin and owner roles
DELETE FROM gendox_core.role_permission
WHERE permission_id IN (SELECT id FROM gendox_core.types
                        WHERE type_category = 'ORGANIZATION_ROLE_PERMISSION_TYPE'
                          AND name LIKE 'OP\_%PROVEN\_AI\_%');
DELETE FROM gendox_core.types
WHERE type_category = 'ORGANIZATION_ROLE_PERMISSION_TYPE'
  AND name LIKE 'OP\_%PROVEN\_AI\_%';

-- only wallet_keys used these
DELETE FROM gendox_core.types WHERE type_category = 'KEY_TYPE';
```

No foreign key points at the two tables, and no view or index uses the columns. No `CASCADE`: if a database has
something unexpected, the migration should fail.

**Before running it, on each database:**

1. Count what would be lost. All of these should be 0; if not, ProvenAI was really used there and the owner decides:

```sql
SELECT count(*) FROM gendox_core.project_agent
WHERE agent_vc_jwt IS NOT NULL OR organization_did IS NOT NULL;
SELECT count(*) FROM gendox_core.document_instance WHERE document_iscc_code LIKE 'ISCC%';
SELECT count(*) FROM gendox_core.document_instance_sections WHERE section_iscc_code LIKE 'ISCC%';
```

2. Take a backup. The private keys behind the DIDs cannot be recreated.

## Outside this repository

- Deployment pipeline: stop cloning and building the ProvenAI SDK, and remove its variables. Do this **after**
  release 1 is on every deployed branch, because older branches still need the SDK to build.
- Live Keycloak realms: remove the two ProvenAI clients. Editing the init script does not remove them.
- The `proven_ai` schema, servers, domains and images, when ProvenAI is retired. Release 1 must be live before the
  schema is dropped, or chat sources break (bug 1).

## Risks

| Risk | Answer |
|---|---|
| Rolling back release 1 | Organizations created on it have no DID, so the old code cannot delete them (bug 3). Nothing else is affected. |
| Rolling back after release 2 | Needs the backup. |
| An API client reads a removed field | `provenAiMetadata`, `isccCode`, `policyTypeName`, `policyValue`, `documentIsccCode`, `documentSectionIsccCode`, `ownerName`, `signedPermissionOfUseVc`, `agentVcJwt`, `organizationDid`. No frontend, SDK or widget in this repository reads them. List them in the release notes. |
| Other branches on the same ephemeral database | After release 2, an API built from an older branch fails on the missing columns. Use a separate environment. |

## Done when

- The API builds with an empty local Maven repository, without the ProvenAI repository.
- `mvn test` passes.
- The two e2e tests in bug 1 pass, and so do the organization, agent settings, document and search tests.
- Creating 20 organizations in parallel gives no error, and each can be deleted.
- After release 2 on a fresh and on an existing database, updating an agent still adds its history row.
- This finds only old migrations and this plan:

```bash
git grep -niE 'proven[-_ ]?ai|walt[-.]?id|iscc|organization_?did|wallet_?key|verifiable' -- . ':!gendox-keycloak/lib' ':!gendox-keycloak/themes'
```
