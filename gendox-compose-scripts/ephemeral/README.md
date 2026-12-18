# Ephemeral environments

A full Gendox stack (Postgres, Keycloak, API, frontend) for coding agents and local e2e
runs. Each checkout, the main one or a worktree, has its own. It is plain Docker Compose.

**The rule: environments named `gendox-eph-*` hold nothing important and can always be
rebuilt, but an agent always asks the user before deleting one.** Stopping one is fine.

## Use

All commands run from this folder.

```bash
./init-env.sh                  # once per checkout: writes .env with a name and free ports
docker compose up -d --wait    # start it, or apply this checkout's new migrations
```

| Purpose | Command |
|---|---|
| Start, or apply new migrations | `docker compose up -d --wait` |
| Stop, keeping all data | `docker compose stop` |
| Logs | `docker compose logs -f api` (`db`, `keycloak`, `flyway`, `frontend`) |
| Database shell | `docker compose exec db psql -h 127.0.0.1 -U gendox_user postgres` |
| All environments on this machine | `docker compose ls -a --filter name=gendox-eph` |
| Delete it and its data. **Ask the user first.** | `docker compose down -v` |

`init-env.sh` is the only script, because choosing free ports is the one thing Compose
cannot do. Writing `.env` by hand from `env.example` works as well. Without a `.env` nothing
starts, so a worktree cannot start on top of another checkout's environment.

## After changing code

| Changed | Run | Time |
|---|---|---|
| Backend | `mvn -q package -DskipTests` in `gendox-core-api`, then `docker compose restart api && docker compose up -d --wait` | about 25 s |
| Frontend | `yarn build` in `gendox-frontend-v2` (first `yarn install` in a new worktree) | about 35 s |
| Migrations | `docker compose up -d --wait` | a few seconds |
| Keycloak themes | `docker compose up -d --wait --build keycloak` | about a minute |

The API runs the jar in `gendox-core-api/target`, and nginx serves `gendox-frontend-v2/out`, both
mounted from this checkout. A new frontend build is live at once. The e2e tests warn when
either is older than its sources.

When working mostly on the UI, `yarn dev` on the host against this environment's API and
Keycloak URLs is faster than rebuilding.

## What's inside

- **URLs:** slot `NN` gives API `http://localhost:81NN/gendox/api/v1`, frontend
  `http://localhost:31NN`, Keycloak `http://localhost:85NN/idp`, database port `55NN`. They are
  bound to 127.0.0.1 only and are plain HTTP. This checkout's ports are in `.env`.
- **Users:** `testuser1@test.com` to `testuser4@test.com`, password `123456789`, hold the
  seeded organizations and projects. `model-test@test.com` has the same password and is in no
  organization. The realm is `gendox-idp-prod`.
- **A token without a browser** (client `gendox-dev-test-client` allows password login):

  ```bash
  curl -s -X POST "http://localhost:85NN/idp/realms/gendox-idp-prod/protocol/openid-connect/token" -d grant_type=password -d client_id=gendox-dev-test-client -d username=testuser1@test.com -d password=123456789 -d "scope=openid email"
  ```

- **Models:** point agents at `mock-gemini-2.0-flash` and `mock-gemini-embedding`: no key, no
  cost. For a real provider, fill in its key in `.env` and run `docker compose up -d --wait`.

## Testing Gmail and Drive locally

Use a dedicated Google test account and a private agent with only the intended readers.
Everyone who can chat with that agent can use its connected accounts.

1. For a single personal account, open [Google Cloud personal setup](https://console.cloud.google.com/auth/overview/personal?apis=ws%2Cwsmcp%2Ctasksmcp&clientType=web&isAgent=true)
   and create a project for local testing. This wizard enables the Workspace APIs and MCP services.
   For a managed or multi-user setup, follow [Google's manual setup](https://developers.google.com/workspace/guides/configure-mcp-servers)
   instead. Enable the Gmail and Drive APIs and their MCP services. Configure the consent screen,
   add test users if required and select only `https://www.googleapis.com/auth/gmail.readonly`
   and `https://www.googleapis.com/auth/drive.readonly`. In External testing mode, these
   [refresh tokens expire after seven days](https://developers.google.com/identity/protocols/oauth2#expiration).
2. Create a separate **Web application** client for Gendox. Select **Use this client for an AI-powered agent**.
   Leave the Earth Engine client unchanged. Under **Authorized redirect URIs**, enter
   `http://localhost:31NN/google-callback/` using the actual `EPH_FRONTEND_PORT` and the trailing slash.
3. Save the new client ID and secret when Google displays them. Set `GENDOX_GOOGLE_CLIENT_ID`
   and `GENDOX_GOOGLE_CLIENT_SECRET` in this directory's ignored `.env`. Keep `GENDOX_SECRETS_KEYS`
   stable across restarts. On first setup, use the `env:` prefix followed by a base64-encoded random
   32-byte key. Keep secrets out of the frontend and downloaded credentials outside the repository.
4. Run `docker compose up -d --wait --no-deps api` from this directory. Compose sets the callback
   URL from the frontend port.

Open Agent → Tools → Connect account for each service, or use Organization → Connected services
and grant access to specific agents. Add the morning-briefing skill and open Schedules to try it.
The mock model checks scheduling and chat delivery. A live briefing also needs a tool-capable
model authorized to process the test content. Verify an actual read from each service because tool
discovery alone can succeed without authorization. Managed accounts can require additional
[Google approval prompts](https://developers.google.com/workspace/guides/mcp-elicitation)
that this client cannot display yet. Disconnect locally after testing and revoke the
Google grant to remove the app's access there.

## Data and branches

A new environment starts from an empty Postgres. Flyway applies every migration, including
`test-data` and `demo-data`, and Keycloak imports `keycloak/gendox-idp-prod-realm.json`. The
database is in a named volume, so it survives restarts and code updates.

Flyway runs on every `up`, so the environment follows whatever branch is checked out:

| Situation | Result |
|---|---|
| The branch adds a migration | Applied |
| Switching to a branch without it | Accepted, the applied change stays |
| The branch has a migration older than the latest applied | Applied |
| An applied migration was edited | `up` fails; see `docker compose logs flyway` |

The last case, a migration that fails, or a change to the realm file (Keycloak imports it
only into an empty database) means the environment has to be rebuilt: ask the user, then
`docker compose down -v` and `docker compose up -d --wait`.

## Desktop sign-in and local Keycloak HTTPS

In the desktop app, choose **Server…**, add the local API address, then select
**Sign in with your browser**. Keycloak signs you in through the system browser and sends you
back to the app through a one-time loopback callback. Use one of the seeded test users above.

To exercise this flow with HTTPS, `docker-compose.https.yml` adds a local HTTPS port to Keycloak
and advertises it to the desktop app through `/public/client-config`. Use `localhost` for the
HTTPS Keycloak address and `127.0.0.1` for the HTTP API address so Keycloak's HSTS policy stays
on the Keycloak host.

Once per computer, yourself: it adds a certificate authority to the system's trusted ones.

```bash
brew install mkcert
mkcert -install
```

Then, from this folder:

```bash
mkcert -cert-file certs/localhost.pem -key-file certs/localhost-key.pem localhost 127.0.0.1 ::1
docker compose -f docker-compose.yml -f docker-compose.https.yml up -d --wait
```

`EPH_KEYCLOAK_HTTPS_PORT` comes from `init-env.sh`; a `.env` written before it existed needs the
line added by hand (`86` followed by the two digits of the other ports). In the desktop app,
"Server…" and the API address `http://127.0.0.1:<EPH_API_PORT>` switch to the stack. If the stack
was previously added under `localhost`, add it with the `127.0.0.1` address to fetch the updated
client configuration.

## Switching the web app to another stack

The web app normally talks to its own stack's API. **Profile > Server > Choose server** switches this
browser to another local stack, for example `http://127.0.0.1:8109`, and back. You then sign in to
that stack. A server allows this through `allowedServers` in its `/public/client-config`; here it is
`http://localhost:*,http://127.0.0.1:*`, from `GENDOX_CLIENT_ALLOWED_SERVERS`. Set `EPH_ALLOWED_SERVERS`
in `.env` to change it, or to an empty value to hide the section. A small badge in the top bar names
the server whenever its domain differs from the page's.

## Limits

- Memory: one stack uses about 1.1 GB after startup, and the API heap can grow to 1 GB
  (`EPH_API_HEAP` in `.env`), so check Docker's limit before running many.
- Disk: if builds or containers fail with "no space left on device", look at
  `docker system df`.
- The first start takes about 50 s, a later `up` about 4 s.
- Editing the realm: Keycloak requires the file name `gendox-idp-prod-realm.json`. The
  web redirect `http://localhost/*` and the desktop redirect `http://127.0.0.1/callback`
  match their respective loopback hosts on any port.
