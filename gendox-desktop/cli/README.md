# Gendox CLI

Build from this directory with `cargo build --locked`. The executable is
`target/debug/gendox`. The Tauri app and CLI both use `../runner`. The user guide
is the "Gendox terminal chat" page of the documentation.

```sh
gendox --server https://app.gendox.dev login   # browser here, or a device code over SSH
gendox folders allow ./my-project
gendox folders use ./my-project
gendox                                         # a new chat with the agent used last
gendox chat --thread <thread-uuid> --mode ask
gendox ask "Summarize this project"            # one message, then exit
gendox ask --detach "Run the tests"            # a background job
gendox status | watch <job> | approve <job> | stop <job>
```

## How it is built

No full-screen view: a chat writes into the terminal's scrollback. At a terminal,
`editor.rs` edits the message in raw mode (on only while typing): cursor keys,
history, several lines (Shift+Enter with the kitty keyboard protocol, Alt+Enter,
Ctrl+J, `\` then Enter), bracketed paste. `ui.rs` shows
events as plain text (pipes), styled text (a terminal; never with `NO_COLOR`),
JSON Lines (`--json`) or a job's log; `markdown.rs` renders the streamed answer
line by line. Colors, the spinner and the numbered pickers use crossterm only.
`chat.rs` holds the chat loop and the slash commands; the last organization and
project per server are kept in `last-scope/` of the settings folder.

`--server` accepts the API URL. A server with the standard Gendox API prefix
also accepts its origin. Use the API URL or `GENDOX_SERVER` for local installations.

`login` uses the browser on this computer, returning to a loopback port. Over SSH
(`SSH_CONNECTION`) or on Linux without a display it uses the OAuth device
authorization grant instead, with PKCE: the user enters a code at the issuer's
own device page. The issuer's desktop client must allow that grant
(`oauth2.device.authorization.grant.enabled` in Keycloak). `--device`,
`--browser` and `--no-browser` choose explicitly; `--no-browser --callback-port`
with `ssh -L` still works where the grant is off. Scripts can provide an access
token in `GENDOX_TOKEN`.

The sign-in is `cli-credentials.json` in the settings folder; the last server is
also kept apart in `cli-server.json`. `logout` revokes the refresh token at the
issuer's revocation endpoint (RFC 7009), which ends the session there, and
deletes the sign-in, keeping the server.

`--mode ask|auto|full|plan` sets the mode for that chat on this device. Use `/mode`
to change it interactively. Ask is the default. Auto still honors tools that
explicitly require approval. Plan leaves local tools unavailable. Full is for Windows
only, where Auto is unavailable; a mode the computer cannot use becomes Ask.

`/model` keeps a model per agent on this device (`agent-models/` in the settings
folder); `--model` is for one run. The name goes with every request of the turn,
tool results included, or the turn would go on with the agent's own model.

The CLI sends `approvals: true`, so a tool Gendox runs that needs an approval (a
pending call with `execution: SERVER`) waits for the user here. The answer is only
the decision, `{"approved":true}` or a decline; the server runs the tool.

`folders list` shows the default working folder and the local write grants.
`folders allow`, `folders remove`, and `folders use` change them. The GUI and
CLI share `~/.gendox/folders.json` (copied once from the desktop app's settings folder
of earlier versions); with `GENDOX_CONFIG_DIR` it is in that folder instead. You can also use `/allow`
inside an interactive chat. `--cwd` sets the starting folder for the chat.
When a command needs a folder that is not allowed, an interactive chat names
that exact folder and asks to allow writing in it, as the desktop app does.
File writes and temporary files go through the native runner. Ctrl+C stops a
running command and returns its output to the thread.

Windows has no write boundary yet, so commands there ask first or run in Full access.
macOS uses Seatbelt, and Linux requires `/usr/bin/bwrap`. On macOS, commands can also
write to the user's temporary folder, as native tools ignore `TMPDIR`.

If the answer's stream disconnects, the CLI follows the saved turn through the status
API, as the browser and desktop do. It checks every 5 seconds, retries temporary
request failures, and loads the saved answer when the server reports the turn ended.
Recovery is limited to 5 minutes, including stalled requests. At that limit the CLI
stops following and says the server task may still be running; it does not cancel it.
The limit excludes normal streaming, local commands and waiting for your approval.

## Background jobs

`ask --detach` creates a job folder under `jobs/` in the settings folder and starts
the CLI again as `ask --job <id>`, in its own process group (detached on Windows),
with no terminal. That process runs one turn and writes every event to the job's
`events.jsonl`, keeping `job.json` current (state, thread, the approval it waits
for, a heartbeat every 5 seconds). `watch` replays and follows `events.jsonl`;
`approve` writes `answer.json`, which the job reads as a JSON Lines approval;
`stop` writes `stop`, which stops a running command and then the job. Only files,
so it works the same on every platform. A job whose heartbeat is older than 30
seconds shows as lost; finished jobs are removed after 7 days. A job cannot ask
for a new folder: it returns `permission_required` instead.

Each job has a UUID; terminal output shows its first eight characters. Commands accept
the full UUID or an unambiguous prefix. Jobs with the earlier six-character IDs still work.
A job that reaches the recovery limit shows as `disconnected`, rather than `failed`;
open its conversation with `gendox chat --thread <thread-id>` to see the saved result.

## JSON Lines

Pass one message as the last argument. Each stdout line has an `event` and `data`.
Events include `start`, `delta`, `tool`, `approval`, `command_output`,
`local_result`, and `done` or `error`. To answer an approval, write one line to
stdin with the ID from the event. An `approval` event has `command` and `cwd` for a
command on this computer, or `name` and `arguments` for a tool Gendox runs:

```json
{"toolCallId":"call-id-from-event","approved":true}
```

Closing stdin declines pending approvals. Prepare folder grants before scripting
commands. One-shot invocations exit after the assistant's turn ends.

## Channel, web search and artifacts

The CLI sends a `GENDOX_CLI` local context, and the desktop's `GENDOX_DESKTOP`
with the same value: a server that predates `GENDOX_CLI` offers `run_command`
only through the desktop's. A newer server prefers `GENDOX_CLI`, shows the model
only that one, and treats it as its own channel: local commands and web search as on the desktop,
but no `show_widget`, since a terminal cannot show one. Web search results
appear as numbered titles and links. An artifact appears as its title and a
link that opens it in the web app, from `webAppUrl` in `/public/client-config`.
In JSON Lines, `tool_result` carries the tool's `name` and `arguments`, plus
`link` for an artifact.

## Herdr

Put `gendox` on `PATH` and start `gendox` in a Herdr pane. Gendox reports activity and approval waits and supplies a command to
resume the same thread (`gendox --server … chat --thread …`; `--tui`, which
older reports carry, is still accepted and ignored). Herdr 0.9.2 or later can
restore reported commands. `watch` in a pane reports the job instead: working,
blocked with "Command approval" or "Tool approval" while it waits, idle when it ends, with the session
`job-<id>` and `gendox watch <id>` to restore; it releases the pane when it exits.

## Ephemeral smoke test

Run this test on macOS or Linux. For Linux, install Bubblewrap at `/usr/bin/bwrap`.
The script creates a project in the isolated stack with the built-in mock
completion and embedding models.

The first Linux run used a Debian ARM64 Docker container with Bubblewrap available
and both API and Keycloak forwarded from the ephemeral stack. On a native Linux
host, run the same smoke script directly against the stack's published ports.

From the repository root, build the CLI and API. Initialize the ephemeral stack
once per checkout with `./init-env.sh` in `gendox-compose-scripts/ephemeral`.

```sh
cargo build --locked --manifest-path gendox-desktop/cli/Cargo.toml
(cd gendox-core-api && mvn -q package -DskipTests)
(
  cd gendox-compose-scripts/ephemeral
  EPH_MOCK_CLI_COMMAND_ENABLED=true docker compose up -d --wait db keycloak flyway api
)
```

The test accepts the loopback API and Keycloak URLs. Use the ports from the
stack's `.env`. This example reads just the two port assignments.

```sh
ephemeral_env=gendox-compose-scripts/ephemeral/.env
api_port=$(sed -n 's/^EPH_API_PORT=//p' "$ephemeral_env")
keycloak_port=$(sed -n 's/^EPH_KEYCLOAK_PORT=//p' "$ephemeral_env")
python3 gendox-desktop/cli/tests/ephemeral_smoke.py \
  gendox-desktop/cli/target/debug/gendox \
  --api "http://127.0.0.1:${api_port}/gendox/api/v1" \
  --keycloak "http://127.0.0.1:${keycloak_port}/idp"
```
