# Gendox terminal client

Revision of the [plan as first written](gendox-cli-2026-11-26.md), which is kept unchanged. This file
is self-contained: the full-screen view is gone, a chat starts straight away, one message and
background jobs have their own commands, and sign-in works without a browser on the machine.

The client uses the existing Gendox server, projects, threads, and completion protocol. It runs on
macOS, Linux and Windows and executes local tools on the same machine as the CLI.

## Release status on 23 December 2026

The Mac CLI is implemented (#606). Both 1.1.0 alphas are GitHub drafts. The
[alpha 2 build](https://github.com/ctrl-space-labs/gendox-core/actions/runs/51411899220)
signed and notarized the Apple Silicon and Intel binaries, ran the native tests and started
the packaged Apple Silicon executable. The macOS development smoke test and Herdr thread
restore passed earlier. Verify the downloaded binaries separately in #607. The next tag includes Linux x86_64
and ARM64 (#608). Both static binaries ran in local Docker checks, x86_64 under emulation.
Windows (#609) remains outside tagged builds.

## Installation and updates

The v2 frontend contains `install.sh` and `install.ps1`. Both default to stable, check the
archive against `SHA256SUMS` and record the installed version and channel in `.gendox-install`.
Confirm deployment and a published release for the target before advertising installation.
Alpha and beta discovery on macOS and Linux requires `jq`.

- To test an older published version, set `GENDOX_VERSION` for one run and use a separate
  `GENDOX_INSTALL_DIR`. Set `GENDOX_CHANNEL=alpha` to follow future alphas. Drafts are unavailable.
- Replace alpha 1 manually. For managed updates install into a fresh directory or move the
  previous unmanaged executable aside. A raw archive has no installer record.
- From alpha 2, `gendox update --check` reports the available version. `gendox update` runs the
  embedded installer. Use `--channel alpha`, `beta` or `stable` to change channel. A switch
  waits for a newer version and never downgrades. Package-managed copies show the owner's command.
- `gendox uninstall` removes the matching installation and keeps CLI data. `--purge` also signs out
  and clears shared CLI settings and job logs after jobs stop. Desktop settings and grants remain.
- The [release plan](app-releases-2026-12-23.md) tracks publication, package managers and
  the proposed minimum CLI version in client configuration (#614).

## A chat in the terminal's own scrollback

No full-screen (alternate screen) view: a chat writes into the terminal like any command, so
scrolling, search and copy keep working, also in IDE terminals. On a terminal, and unless
`NO_COLOR` is set, the answer is rendered as Markdown while it streams (a line is written once its
markers are closed), with colors for tool lines, approvals and errors and a spinner while the agent
works. Piped output stays plain text. Colors, the spinner and the pickers use crossterm only: no
further dependencies, to keep the exposure small.

`gendox` with no command opens a new chat with the agent (project) used last on that server; the
first run picks an organization, then an agent. In a chat, `/new`, `/threads` (recent chats with
age and a preview of the last message), `/project`, `/org`, `/model`, `/mode`, `/allow`, `/help` and `/quit`
change what the chat works in. Pickers are numbered lists; text narrows them. Ctrl+C while an
answer streams stops following it; the turn completes on the server. `gendox chat --thread` and
`--project` open a given chat or agent.

Use `/model` to remember the model for an agent on this computer. The `--model` option on
`chat` and `ask` overrides it for one run. The server checks organization eligibility.

## One message, scripts and background jobs

`gendox ask "…"` sends one message, streams the answer and exits, then prints how to continue the
thread; it uses `--project`, `--thread`, or the agent used last. `--json` prints JSON Lines for
scripts and reads approvals from stdin.

`gendox ask --detach` runs one turn as a background job. The CLI starts itself again as a process
of its own (its own process group; detached on Windows), not tied to the terminal, and that process
writes everything to a job folder in the settings directory: the events as JSON Lines and a record
of the state, thread, the approval it waits for, and a heartbeat. `gendox watch` replays and follows
a job and answers its approvals at the terminal; `gendox status` lists jobs; `gendox approve` and
`gendox stop` answer through files the job polls. Files only, so the mechanism is the same on every
platform, and no local port or socket is opened. A job's process is needed because local commands
run on this machine; the turn itself lives on the server. A job cannot ask for a new folder, and
finished jobs are removed after a week.

## Approvals and folders

The approval mode is local per chat and defaults to Ask. Auto still honors a tool that requires
approval. Plan omits the local command capability. A command that needs a folder the user has not
allowed asks for that exact folder, as the desktop does, with the same check shared in the runner;
only an interactive chat can ask.

Use the same Rust runner from the Tauri adapter and the CLI, including folder resolution, write
enforcement, temporary files, bounded output, and process cleanup. Desktop-style non-interactive
commands are the first execution mode. Future interactive processes belong in the shared runner.
Windows mode availability follows the desktop policy below.

## Server protocol

Use the existing completion event stream, status and thread APIs. Display server tools, advertise
only supported client tools, and submit local results by tool call ID. Recover a waiting turn after
reconnect without repeating a command that may have run.

The CLI identifies itself with its own local context, `GENDOX_CLI`, and sends the desktop's
`GENDOX_DESKTOP` with the same value as well, so a server that predates `GENDOX_CLI` still offers it
the local commands. A newer server prefers `GENDOX_CLI`, shows the model only that one, and treats it
as its own channel: the local-commands skill and web search as on the desktop, but no `show_widget`,
because a terminal cannot show one. Web search results read as titles and links. An artifact reads
as its title and a link to it in the web app; the server publishes that address as `webAppUrl` in
its public client config.

## Sign-in

Keep CLI settings and the sign-in session in the user's local configuration directory. `gendox
login` uses the browser on this machine with a loopback redirect and PKCE. Over SSH, or on Linux
without a display, it uses the OAuth device authorization grant (RFC 8628) with PKCE instead: the
user enters a short code on the issuer's own device page from any device, and the CLI polls for the
tokens. The verification page must belong to the configured issuer. The issuer's desktop client must
allow the device grant; the local realm files turn it on, and each deployed realm needs the same
setting. Port forwarding with `--no-browser --callback-port` remains for issuers without it. Accept
an environment-provided access token for scripts. `gendox logout` revokes the refresh token at the
issuer (RFC 7009), ending the session there, and removes the saved sign-in; the last server is kept
apart from the sign-in, so later commands still know it.

## Herdr

Herdr integration reports working, blocked for user input, and idle. It gives Herdr a resume
command for the same thread and releases the pane on exit. `gendox watch` in a pane reports the
watched job the same way, with `gendox watch` of that job as its resume command; a background job
reaches Herdr only through a watch. The resume command no longer carries
`--tui`; the flag is still accepted, and ignored, for panes saved before.

## Documentation

The user manual's "Gendox terminal chat" page covers sign-in, chatting, one message, background
jobs, local commands and scripts. A `gendox-cli` Agent Skill on the documentation site tells AI
coding assistants how to ask agents, read JSON Lines and run background jobs, leaving folders and
approvals to the user.

## Verification

Exercise the CLI against the worktree's ephemeral Gendox stack with mock models. Verify an approved
and a declined command, live output, saved results, thread reopening, the write boundary, a folder
grant, web search results, an artifact link, a background job with an approval, `watch` and `stop`,
the interactive approval with Herdr, and the device sign-in. Verify each platform's process and
filesystem behavior on that platform. Remote execution through a paired device is a future use of
the shared runner.

For each enabled target, also exercise a fresh install, a check that leaves the installed version
unchanged, an upgrade, a channel switch and uninstall in an isolated profile. Record the OS,
architecture and build. Test purge only with disposable CLI data.

## Windows release requirement

The shared runner supports Ask, Full access and Plan on Windows (#613). Ask requests approval
for each command. Full access runs without prompting. Both use the user's permissions. Plan
offers no commands. Keep Auto unavailable until a write policy covers PowerShell and child
processes. Verify process cleanup and cancellation on native Windows. Before enabling Auto,
test allowed and denied writes, per-command scratch space and protection of application settings
on NTFS through both clients.
