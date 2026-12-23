---
sidebar_position: 10
title: Gendox terminal chat
description: Chat with your Gendox agents from a terminal, send one message, or run a chat in the background and follow it.
---

# Gendox terminal chat

The Gendox CLI opens the same agents and conversations as the web and desktop apps, from a terminal. A chat writes into the terminal like any other command, so scrolling, search and copy work as usual. It can also send one message and exit, or run a chat in the background while you do something else.

## Get started

The CLI can run on macOS, Linux and Windows. Until a [release](https://github.com/ctrl-space-labs/gendox-core/releases) includes a CLI archive for your computer and the site serves the installers, build from source.

### Build from source

Install Rust, then build the CLI from the repository root.

```sh
cargo build --locked --manifest-path gendox-desktop/cli/Cargo.toml
```

The program is `gendox-desktop/cli/target/debug/gendox` (`gendox.exe` on Windows). The examples below use `gendox` on your PATH.

### Install a published CLI

The installer chooses ARM64 or x86-64, verifies the archive against the release's SHA-256 checksums and installs for the current user. Only run an installer from a site you trust. For a separate provenance check, download the archive from GitHub and run `gh attestation verify <archive> --repo ctrl-space-labs/gendox-core` before extracting it.

On macOS or Linux, run the following command and add `~/.local/bin` to your PATH if prompted.

```sh
curl -fsSL https://app.gendox.dev/install.sh | sh
```

On Windows, run this in PowerShell, then open a new terminal.

```powershell
irm https://app.gendox.dev/install.ps1 | iex
```

Both installers default to stable. To try an alpha on macOS or Linux, use `curl -fsSL https://app.gendox.dev/install.sh | sh -s -- --channel alpha`. On Windows, set `$env:GENDOX_CHANNEL = 'alpha'` before running the installer. Replace `alpha` with `beta` for beta releases. On macOS and Linux, these two channels need `jq`.

### Install a specific version

Set `GENDOX_VERSION` for one run of the installer. Choose a published version with an archive for
your computer. Drafts are unavailable. Use a separate directory to try an older version because the
installer keeps a newer copy already in place.

For example, to test the Mac CLI from alpha 2 while a later release is available, run the following
from the repository root.

```sh
GENDOX_VERSION=1.1.0-alpha.2 GENDOX_CHANNEL=alpha \
  GENDOX_INSTALL_DIR="$HOME/.local/gendox-alpha-test" \
  sh gendox-frontend-v2/public/install.sh
"$HOME/.local/gendox-alpha-test/gendox" --version
"$HOME/.local/gendox-alpha-test/gendox" update --check
```

Only the channel persists for future updates. The example uses `jq` for the update check.
On Linux, choose a release with a Linux archive. The first two 1.1.0 alphas only include Mac builds.
Separate installations still share sign-in, preferences and jobs by default.

### Check and update

```sh
gendox update --check
gendox update --check --channel beta
gendox update --channel alpha
gendox update
```

Rerunning the installer in the same directory works like `gendox update`. Both read the installed version and channel from `.gendox-install` beside the executable. They download a binary only when a newer version is available. A check leaves the installation unchanged.

Stable follows stable releases, beta includes stable, and alpha includes both. Switching back to stable keeps your installed version until stable catches up. For package manager installations, use the package manager's upgrade command. For source builds, rebuild from the desired revision.

### Uninstall the CLI

Each installation has its own program and `.gendox-install` file with the version and release channel. Installations using the same settings folder share the sign-in, preferences and background jobs.

| Command | What it removes |
|---|---|
| `gendox uninstall` | Only this copy of the CLI and its installation record. Saved credentials and job logs remain available to another copy or a reinstall. |
| `gendox logout` | The shared CLI sign-in. The program, preferences and logs stay in place. |
| `gendox uninstall --purge` | This copy and its record, plus the shared CLI sign-in, last server, project selections, model choices, chat modes and job logs, including stored prompts and answers. |

Both uninstall commands require a matching installation record. If you installed with a package manager, use it to uninstall. Before purging, check `gendox status`. Let active jobs finish or stop them with `gendox stop <job>`.

`logout` and `uninstall --purge` try to revoke the session and remove the local `cli-credentials.json` file. If you are offline, the session may remain valid on the server. If you supplied `GENDOX_TOKEN` separately, unset it and revoke it at its source.

All three commands preserve the desktop app, shared folder permissions, project files and conversations on the server.

### Start chatting

```sh
gendox --server https://app.gendox.dev login
gendox
```

The first time, `gendox` asks which organization and agent to chat with. After that it opens a new chat with the agent you used last.

## Sign in

`gendox login` opens your browser on this computer. When you sign in over SSH, or on a computer with no display, it shows a short code instead:

```text
To sign in, open https://auth.gendox.dev/…/device on any device and enter the code WDJB-MJHT
```

Open that address on your phone or laptop, enter the code and sign in; the CLI continues on its own. Use `gendox login --device` to get a code anywhere, or `gendox login --browser` to use the browser.

Use the server origin when your deployment serves the API under `/gendox/api/v1/`, and the full API base URL otherwise. `GENDOX_SERVER` sets the server for a shell or script; `--server` takes precedence. The CLI keeps one sign-in at a time and remembers the last server, so later commands need no `--server`. Scripts can instead set `GENDOX_TOKEN` to a Gendox access token.

`gendox logout` signs out: it ends the CLI's session on the server and removes the saved sign-in from this computer. Your browser stays signed in, and your folders and jobs are kept.

On a self-hosted server, the sign-in uses the OIDC issuer and the desktop client ID the server publishes at `/public/client-config`. Configure that client for PKCE with the loopback redirect `http://127.0.0.1/callback`, and turn on **OAuth 2.0 Device Authorization Grant** for codes. Without it, sign in over SSH by forwarding a port: `ssh -L 8765:127.0.0.1:8765 your-server`, then `gendox login --no-browser --callback-port 8765` there, and open the printed address on your own computer.

## Chat

`gendox` starts a new chat. Type a message and press Enter; the answer appears as it is written. Type a command instead of a message to change what you chat in:

| Command | What it does |
| --- | --- |
| `/new` | Start a new chat with the same agent. |
| `/threads` | Open one of this agent's chats, with its history. The list has the order of the sidebar in the other apps: pinned chats first, settled ones last. |
| `/pin`, `/settle`, `/reopen` | Pin this chat, settle it, or undo either. The other apps show the change too. |
| `/compact` | Replace the earlier messages with a summary when a chat gets long, so the agent has room to continue. |
| `/project` | Switch to another agent in this organization. |
| `/org` | Switch organization, then agent. |
| `/mode ask`, `/mode auto`, `/mode plan` | Choose how commands on your computer are approved. On Windows, `/mode full` takes the place of `/mode auto`. |
| `/model`, `/model NAME` | Choose the model this agent answers with, from a list or by name. `/model default` goes back to the agent's own. |
| `/allow PATH` | Allow writing in a folder. |
| `/help` | List the commands. |
| `/quit` | Exit. Ctrl+D also exits. |

Edit a message with the arrow keys, Home and End. Enter sends it. For a new line in the message, press Shift+Enter, or Alt+Enter (Option+Enter on a Mac), or type `\` and then Enter; Shift+Enter works only in terminals that report it (kitty, WezTerm, Ghostty, recent iTerm2), the other two everywhere. Pasted text keeps its lines. Up and Down bring back your earlier messages.

A list such as `/threads` is numbered: type a number to choose, part of a name to narrow the list, or press Enter to cancel. Ctrl+C while an answer is written stops following it; the answer still completes on the server and shows when you reopen the chat.

The model you choose with `/model` is kept for that agent on this computer. To use another model for a single run, add `--model NAME` to `gendox`'s `chat` or `ask`; your choice for the agent stays as it was. You can choose only models your organization's plan allows.

To open a particular conversation or agent directly, use `gendox chat --thread <thread-uuid>` or `gendox chat --project <project-uuid>`.

If the connection drops during an answer, the CLI follows the saved conversation, as the browser and desktop do. It checks every five seconds and retries temporary connection errors. After five minutes spent trying to recover, it stops following and tells you the task may still be running on the server. It does not cancel that task. Reopen the conversation to see its saved result. Normal streaming, running local commands and waiting for your approval are outside this recovery limit.

## Send one message

`gendox ask` sends one message, shows the answer as it is written, and exits when it is done:

```sh
gendox ask "Summarize the open tasks"
gendox ask --project <project-uuid> "Summarize the open tasks"
gendox ask --thread <thread-uuid> "And the closed ones?"
```

Without `--project` or `--thread`, it starts a new chat with the agent you used last. It ends by printing how to continue the same chat.

## Run in the background

Add `--detach` and `gendox ask` returns at once, while the chat runs in the background:

```sh
gendox ask --detach "Run the tests and fix what fails"
```

```text
Job 7f3a2c91 started in thread 616010c2-….
  gendox watch 7f3a2c91    follow it and answer its approvals
  gendox status        list jobs
```

| Command | What it does |
| --- | --- |
| `gendox status` | List the jobs: running, waiting for an approval, done, failed or stopped. |
| `gendox watch <job>` | Follow a job as it runs, from its start, and answer its approvals. Ctrl+C stops watching; the job keeps running. |
| `gendox approve <job>` | Approve the command or tool a job waits to run. Add `--decline` to decline it. |
| `gendox stop <job>` | Stop a job, including a running command. |

A job that reaches the five-minute recovery limit shows as `disconnected`, rather than `failed`: the server task may still be running. Reopen its conversation to see the saved result.

Each job has a UUID; the terminal shows its first eight characters. Commands accept the full UUID or an unambiguous prefix. In Ask mode a job pauses at each command until you approve it; in Auto mode it runs commands in your allowed folders without asking. A job cannot ask for a new folder, so allow the folders it needs first. Finished jobs are removed after a week. The conversation itself is saved like any other, so you can also open it in the web app or with `gendox chat --thread`.

## Run a local command

Commands run on the computer where the CLI runs. macOS uses its system sandbox, and Linux requires Bubblewrap at `/usr/bin/bwrap`. Windows has no write protection yet: commands there ask first, or run unrestricted in Full access mode.

```sh
mkdir -p gendox-cli-demo
gendox folders allow ./gendox-cli-demo
gendox folders use ./gendox-cli-demo
gendox
```

Ask the agent, "Use the local terminal to print the current working directory." You see the command and its folder, and answer `y` to run it. Its output appears as it runs; Ctrl+C stops the command. Use `gendox folders list` to see your folders, and `--cwd` to start a chat in another one.

If a command needs a folder you have not allowed, the CLI names that exact folder and asks whether to allow writing in it. Answer `y` to add it to your allowed folders on this computer and run the command.

Your allowed folders are shared with the desktop app, in `.gendox/folders.json` in your home folder. Commands can also write temporary files: in a folder of their own, and on macOS in your user's temporary folder.

The mode is remembered per conversation on this computer:

| Mode | Local commands |
| --- | --- |
| **Ask** | Asks before each command. This is the default. |
| **Auto** | Runs commands within your allowed folders, and still asks for tools that require approval. |
| **Full** | Windows only, in place of Auto. Runs commands without asking, and they can write anywhere you can. |
| **Plan** | No local commands in that conversation. |

## Approve the agent's tools

An agent's tools can be set to ask before they run. The CLI then shows the tool and everything it would be called with, and you answer `y` to allow it. This happens in every mode, because the mode is only about commands on your computer. With nobody to answer, as in a script without `--json`, the tool does not run.

## Web searches and artifacts

When web search is on for the agent, each search shows as a numbered list of page titles and links. A terminal cannot show widgets, so the agent does not offer them here. When the agent writes an artifact, the CLI prints its title and a link that opens it in the Gendox web app.

## Scripts and JSON Lines

`--json` prints one JSON event per line, for scripts:

```sh
gendox ask --project <project-uuid> --json "Summarize this project"
```

An `approval` event includes the tool call ID, with `command` and `cwd` for a command on your computer, or `name` and `arguments` for a tool of the agent. To approve it, write a line such as `{"toolCallId":"call-id-from-event","approved":true}` to standard input; `false` declines. Closing standard input declines pending approvals.

## Use Herdr

Run `gendox` inside a Herdr pane with `gendox` on PATH. Herdr shows when the CLI works or waits for an approval, and reopens the same conversation after a Herdr restart (Herdr 0.9.2 or later).

`gendox watch <job>` in a Herdr pane does the same for a background job: the pane shows the job working, or blocked while it waits for your approval, and after a restart Herdr watches the same job again. A job started with `--detach` and not watched does not appear in Herdr.

## Test with mock models

The [local test environment guide](../05-maintenance/ephemeral-environments.md) explains how to start an isolated Gendox server. The CLI smoke test signs in, creates a test project with mock models, and checks approvals, folder limits, a folder grant, web search, an artifact link, a background job, and reopening a conversation.

Set `EPH_MOCK_CLI_COMMAND_ENABLED=true` when starting the ephemeral stack, build the CLI, and run this from the repository root with the API and Keycloak ports from the stack's `.env`. On Linux, install Bubblewrap first (`sudo apt install bubblewrap` on Debian or Ubuntu).

```sh
python3 gendox-desktop/cli/tests/ephemeral_smoke.py \
  gendox-desktop/cli/target/debug/gendox \
  --api http://127.0.0.1:8110/gendox/api/v1 \
  --keycloak http://127.0.0.1:8510/idp
```
