---
name: gendox-cli
description: Ask a Gendox agent from the command line with the gendox CLI - one message with the answer streamed back, a background job you follow and approve, or JSON Lines for scripts. Use when a developer or agent wants to query their Gendox agents (projects) or knowledge from a terminal or a script, run a long agent task in the background, or check on one. Not for embedding the chat in a website - use gendox-widget-integration for that.
---

# Gendox from the command line

The `gendox` CLI chats with the user's Gendox agents (one agent per project) and can run commands
the agent asks for on this computer, inside folders the user allowed. Conversations are the same ones
the web and desktop apps show.

## Before you start

- `gendox --version` should work. If not, the user builds it: `cargo build --locked --manifest-path gendox-desktop/cli/Cargo.toml` in the Gendox repository; the program is `gendox-desktop/cli/target/debug/gendox`.
- The user must be signed in: `gendox --server <url> login`. Signing in is the user's step - do not try to complete it yourself. Over SSH it prints a code to enter on any device. Scripts may use `GENDOX_TOKEN` instead, with `--server` or `GENDOX_SERVER`.
- Without `--project` or `--thread`, a new chat goes to the agent the user chatted with last. When that is not the right agent, ask the user for the project id.

## One question, answer on stdout

```sh
gendox ask "What do our docs say about refunds?"
gendox ask --project <project-uuid> "…"
gendox ask --thread <thread-uuid> "A follow-up question"
```

The answer streams to stdout and the command exits when the turn ends. The last line says how to
continue the same conversation (`--thread`). Add `--mode plan` when no local commands should run, and
`--model <name>` to answer this run with another model the organization's plan allows.

## Scripts: JSON Lines

```sh
gendox ask --project <project-uuid> --json "…"
```

Each stdout line is `{"event": …, "data": …}`. Useful events: `start` (with `threadId`), `delta`
(answer text in `data.text`), `tool` and `tool_result` (with `name`; artifacts also carry `link`),
`approval` (a command waiting for approval, with `toolCallId`, `command`, `cwd`, or a tool of the agent,
with `toolCallId`, `name`, `arguments`), `done`, `error`.
Approve with one stdin line `{"toolCallId":"…","approved":true}`; closing stdin declines.

## Long tasks: background jobs

```sh
gendox ask --detach --project <project-uuid> "Run the test suite and summarize failures"
gendox status              # running / waiting / done / failed / stopped / disconnected
gendox watch <job>         # replay and follow; answers approvals at a terminal
gendox approve <job>       # approve the waiting command or tool (--decline to refuse)
gendox stop <job>
```

`--detach` prints the job id and returns immediately. Check `gendox status` rather than polling in a
tight loop. In the default Ask mode the job waits at each command for the user's approval: show the
user the command (`gendox status`, or the `approval` event) and let them decide - do not approve
commands on the user's behalf unless they asked you to. `--mode auto` runs commands without asking,
but only in allowed folders (`gendox folders list`); a job cannot ask for a new folder, so the user
allows it first with `gendox folders allow <path>`.

A disconnected stream is recovered by polling every five seconds, for up to five minutes of
recovery. A job that reaches that limit is `disconnected`: the server task may still be running.
Reopen its conversation to inspect the saved result; do not resend the task automatically.

## Rules

- The CLI's folders and approvals are the user's safety boundary: never change them (`folders allow`,
  `--mode auto`, `--mode full`, `approve`) without the user asking. Tools of the agent that need an
  approval ask in every mode.
- Artifacts the agent writes open in the browser through the printed link; the CLI does not show them.
- On Windows there is no write protection: local commands ask first, and `--mode full` (in place of
  `auto`) runs them without asking and without a write limit.
