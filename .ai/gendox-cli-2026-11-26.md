# Gendox terminal client

The first release uses the existing Gendox server, projects, threads, and completion protocol.
It runs on macOS, Linux and Windows and executes local tools on the same machine as the CLI.
It opens new and existing chats and supports a plain prompt, a full-screen TUI, and JSON Lines
for scripts. The approval mode is local per chat and defaults to Ask. Auto still honors a tool
that requires approval. Plan omits the local command capability. Both interactive views expose
live output, cancellation, and explicit folder permissions.

Use the same Rust runner from the Tauri adapter and the CLI, including folder resolution,
write enforcement, temporary files, bounded output, and process cleanup. Desktop-style
non-interactive commands are the first execution mode. Future interactive processes belong
in the shared runner. A Windows executor needs filesystem enforcement as well as process
lifetime control.

Use the existing completion event stream, status and thread APIs. Display server tools,
advertise only supported client tools, and submit local results by tool call ID. Recover
a waiting turn after reconnect without repeating a command that may have run. Keep CLI settings and the browser sign-in session in the user’s local configuration directory.
Accept an environment-provided access token on headless machines.

The CLI identifies itself with its own local context, `GENDOX_CLI`, and the server treats it as
its own channel: the local-commands skill and web search as on the desktop, but no `show_widget`,
because a terminal cannot show one. Web search results read as titles and links. An artifact
reads as its title and a link to it in the web app; the server publishes that address as
`webAppUrl` in its public client config. A command that needs a folder the user has not
allowed asks for that exact folder, as the desktop does, with the same check shared in the runner.

Herdr integration reports working, blocked for user input, and idle. It gives Herdr a
resume command for the same thread and releases the pane on exit.

Exercise the CLI against the worktree's ephemeral Gendox stack with mock models. Verify an
approved and a declined command, live output, saved results, thread reopening, and the write
boundary. Verify each platform's process and filesystem behavior on that platform. Remote
execution through a paired device is a future use of the shared runner.

## Windows release requirement

The PowerShell launcher and process-tree controls already exist. Native Windows needs
a write policy that applies to PowerShell and every child, grants only the approved
workspaces and per-command scratch space, and leaves the application settings protected.
Verify writes inside and outside an approved folder, child processes, cancellation,
and cleanup on a native NTFS host before enabling the tool. Use the same backend in
Tauri and the console.
