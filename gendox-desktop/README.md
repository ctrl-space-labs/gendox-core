# Gendox Desktop

The Gendox app for macOS, Windows and Linux: [Tauri 2](https://tauri.app) around the static export of
`gendox-frontend-v2`. What remains to do is in the CLIENT workstream of [the roadmap](../.ai/agentic-platform-roadmap-2026-12-23.md).

The [Gendox CLI](cli/README.md) uses the same chat API and local shell runner.

## Build and run

Needs Node, Yarn and Rust (`rustup`); on macOS the Xcode Command Line Tools.
The macOS app requires macOS 11.3 or later for native downloads.

```bash
npm install
npm run tauri build      # builds gendox-frontend-v2 with no environment baked in, then the app
npm test                 # Rust tests
```

On macOS the `.app` and `.dmg` land in `src-tauri/target/release/bundle/`, unsigned.
Signed releases and TestFlight uploads: [ci/README.md](ci/README.md).

## Install on Linux

Choose a [published release](https://github.com/ctrl-space-labs/gendox-core/releases) with Linux files.
Use `linux-x64` for x86_64 or `linux-arm64` for aarch64. [Verify the download](ci/README.md#verifying-a-linux-download)
before running it.

- **AppImage** supports signed in-app updates. Save the file in a writable location, make it executable
  with `chmod +x <file>.AppImage` and launch it. Some distributions require FUSE 2.
- **Debian or Ubuntu** users can install or upgrade with `sudo apt install ./<file>.deb`.
- **Fedora** users can install or upgrade with `sudo dnf install ./<file>.rpm`.

For deb and rpm installations, download the next package from GitHub and install it the same way.
Local commands require the distribution's Bubblewrap package at `/usr/bin/bwrap`. For the terminal
client, see [Install a published CLI](../documentation/docs/01-user-manual/terminal-chat.md#install-a-published-cli).

## Mobile apps (iOS and Android)

The same project builds the iOS and Android apps (`dev.gendox.app`); desktop-only code is behind
`cfg(desktop)`; the remaining mobile work is in the same CLIENT workstream. No terminal and no allowed
folders on mobile. Until the platform sign-in session lands, sign-in happens inside the app window.

Once per computer:

- **iOS:** Xcode from the App Store, opened once to install the iOS platform and a simulator, then
  `sudo xcode-select -s /Applications/Xcode.app` and `brew install cocoapods`.
- **Android:** Android Studio; in its SDK Manager the API 37 SDK Platform, Platform-Tools, Build-Tools,
  Command-line Tools and NDK (Side by side); a virtual device in the Device Manager. Then, in the
  shell profile:

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export NDK_HOME="$ANDROID_HOME/ndk/$(ls -1 "$ANDROID_HOME/ndk" | sort -V | tail -1)"
```

  Gradle runs on the JDK bundled with Android Studio. Set it for the Android commands only, so the
  backend keeps its own Java:
  `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" npm run tauri android dev`.

- **Rust targets:**

```bash
rustup target add aarch64-apple-ios aarch64-apple-ios-sim aarch64-linux-android x86_64-linux-android
```

Generate the native project with `npm run tauri ios init` or `npm run tauri android init` if it is
missing. The apps carry a copy of the frontend, so these commands build it first. Run them again
after changing the frontend:

```bash
npm run tauri ios dev -- --no-dev-server --features tauri/custom-protocol
npm run tauri android dev -- --no-dev-server --features tauri/custom-protocol
```

To build and run from Xcode, start Tauri from this checkout's `gendox-desktop` directory.

```bash
npm run tauri ios dev -- --open --no-dev-server --no-watch --features tauri/custom-protocol
```

Keep the terminal running while you select the iPhone and click Run in Xcode. After a frontend change,
run `npm run build:frontend` before you click Run again. The Tauri CLI provides
the Rust build options to Xcode. For a physical iPhone, sign in under Xcode → Settings → Apple Accounts
and set your Apple Developer team ID in the ignored `src-tauri/gen/apple/Signing.local.xcconfig`.

```xcconfig
DEVELOPMENT_TEAM = YOUR_TEAM_ID
```

For direct iOS Password AutoFill suggestions on the hosted sign-in page, enable Associated Domains
for the `dev.gendox.app` App ID and use a provisioning profile that supports the capability. Add
this to `Signing.local.xcconfig`:

```xcconfig
GENDOX_IOS_ENTITLEMENTS = PasswordAutoFill.entitlements
```

The auth host must serve `https://auth.gendox.dev/.well-known/apple-app-site-association` as
JSON over HTTPS without a redirect. Use the full `application-identifier` from the signed app
in place of `APP_ID_PREFIX.dev.gendox.app`:

```json
{"webcredentials":{"apps":["APP_ID_PREFIX.dev.gendox.app"]}}
```

For a self-hosted identity provider, use an entitlement file that lists its sign-in host and
serve the matching association file from that host. Builds signed with a Personal Team can use
the keyboard's Passwords picker.

The mobile launcher assets use the Gendox mark from `gendox-frontend-v2/public/images/logo.svg`.
The iOS icon and Android adaptive foreground have separate margins for their launcher masks.

To build a local Android APK for an ARM64 emulator or device, run
`npm run tauri android build -- --apk --debug --target aarch64`. The APK is in
`src-tauri/gen/android/app/build/outputs/apk/universal/debug/`.

A debug APK is for your own emulator or phone only: it is debuggable and allows plain http. To give
others an APK, build a release one. The `Mobile test builds` workflow (started by hand) makes one, signed
with a key it creates and then deletes. Locally, `src-tauri/gen/android/keystore.properties` (ignored by
git) names a key of your own with `storeFile`, `keyAlias` and `password`, then
`npm run tauri android build -- --apk --target aarch64`; the APK is in `.../apk/universal/release/`.
A fresh install opens the first server in `presets.json`. Android release builds require HTTPS for
the server, API and sign-in addresses. To change servers before signing in, touch and hold the
Gendox app icon and select **Server**. After signing in, use **Profile → Server**. On desktop, the **Server…** menu item is available before sign-in. Workflow APKs use a new signing key per run, so uninstall the
old test build before installing a newer one.

For a local test server, run this worktree's ephemeral stack. The iOS simulator reaches it on
`localhost`. On the Android emulator, reverse both the API and Keycloak ports with
`adb reverse tcp:<port> tcp:<port>` so the addresses advertised by the stack stay reachable.
Choose the API address in Gendox's server picker; the app moves to that server at once.

## Server

The app opens `app.gendox.dev`. Before the UI loads it sets `window.__GENDOX_ENV__`, which
`gendox-frontend-v2/src/configs/common.config.js` reads. Public settings also reach bundled
frames through `/env-config.js`; the Server page and native integration belong to the main frame.

Sign-in uses the system browser and returns to Gendox through a one-time loopback address.
The `gendox-pkce-public-client-desktop` Keycloak client uses authorization code with PKCE and requests the
`offline_access` scope. Keycloak users need the `offline_access` realm role to receive an offline
refresh token. The app uses that token to renew your session when it reopens after access-token
expiry. Signing out revokes the token and ends the browser session.

Mobile currently uses the same public OIDC client ID advertised as `desktopClientId` in
`/gendox/api/v1/public/client-config`. Configure `GENDOX_CLIENT_DESKTOP_CLIENT_ID` if the realm uses a
different ID. Enable Standard flow and PKCE S256 with Client authentication off. Add these entries:

| Keycloak setting | iOS | Android |
| --- | --- | --- |
| Valid redirect URI | `tauri://localhost/oidc-callback/` | `http://tauri.localhost/oidc-callback/` |
| Silent renewal redirect URI | `tauri://localhost/silent-renew` | `http://tauri.localhost/silent-renew` |
| Valid post logout redirect URI | `tauri://localhost/login` | `http://tauri.localhost/login` |
| Web origin | `tauri://localhost` | `http://tauri.localhost` |

Add both callback and silent renewal URIs under Valid redirect URIs. Keep
`http://127.0.0.1/callback` under both redirect lists for desktop. Include `web-origins` as a default
client scope and `offline_access` as an optional client scope.

## Downloads and diagnostics

Downloads use a native save dialog; Cancel prevents the download. The filename comes from the
web view's suggested name. Download links backed by blob URLs stay in the app until saved.

The app keeps two bounded diagnostic logs in the `logs` directory of its application data folder.
Help → Copy diagnostics copies the app version, operating system, architecture and recent events.
The events contain fixed names and timestamps: no tokens, page addresses, document names or local
paths. Nothing is sent automatically.

## Client terminal tool

`run_command` is a system tool, like the tools that run in Gendox, but the app runs it. Nothing is
added to the agent and there is no setting: every message sent from the app lists the client tools the
app runs (`clientTools` in its `GENDOX_DESKTOP` context), and the server offers the model those tools,
for that message and its resumed turn. A browser, a widget or a channel lists none, so its agents never
see `run_command`; neither does the app in Plan mode or where local commands are unavailable. An agent
tool named `run_command` is never offered. The server defines the schema (`ClientTools` in the API);
its parameters are below. In Ask mode, every command opens a frontend approval card showing the command
and its description. Decline returns `{ "declined": true }` to the agent.

```json
{
  "type": "object",
  "properties": {
    "command": { "type": "string", "description": "Shell command to run" },
    "description": { "type": "string", "description": "Why this command is needed" },
    "cwd": { "type": "string", "description": "Optional absolute working folder; requires permission" },
    "timeout_seconds": { "type": "integer", "minimum": 1, "maximum": 7200, "description": "Optional; 600 when omitted" }
  },
  "required": ["command", "description"],
  "additionalProperties": false
}
```

The app uses a login shell on macOS/Linux and PowerShell on Windows, in the user's
`Gendox` folder by default. Profile → Desktop selects the working folder, additional writable folders
and the default approval mode: Ask (default), Auto-approve inside permitted folders, Full access
(Windows only: no asking, no write boundary) or Plan (no local commands). Each agent can override the
mode, and its completion model, from the chat beside Send; both are saved per agent in this device's
preferences (`agents`), and the model goes with each chat request as `completionModelName`.
Commands run one at a time, with a
10-minute timeout unless the call sets `timeout_seconds` (at most two hours). The chat shows the output as
it arrives, the time it has run, and Stop. The result has `exit_code`, `stdout`, `stderr` and `duration_ms`;
each output stream keeps its last 64 KiB as valid UTF-8. A timed-out command (exit code 124) or a stopped one
(130) has its process tree ended. A call that waited while the app was closed is answered with `app_closed`
and never started afterwards. Command text and output are not diagnostic events.

The native runner applies a filesystem write boundary to the shell and its descendants. It allows
the chosen folders and a private command temporary directory (on macOS also the user's temporary folder,
which native tools use whatever `TMPDIR` says), while protecting the app's own state and `~/.gendox`.
The allowed folders are in `~/.gendox/folders.json`, shared with the CLI.
When a command requests an unapproved working folder, a native dialog shows its full path and asks
whether to add it to Allowed write folders. Confirming retries the command once. A permissions error
from a running command is returned to the agent. Reads and network access are governed separately.
macOS uses Seatbelt and Linux needs `/usr/bin/bwrap`.

**It guards against accidents, not against a command written to get around it.** A mistaken or
careless command cannot change files outside the allowed folders; a deliberately crafted one may still
reach the rest of the system. Approving a command (or choosing Auto) is trusting it with everything
your user account can read and reach.
Windows has no write boundary yet: Ask runs each approved command unrestricted, Full access runs
them without asking (the native runner runs them without a boundary, as for Ask), and Auto is unavailable. Linux without `bwrap` fails closed. Windows/Linux native verification remains deferred.

The main page uses the existing client-tool request/result protocol, including readiness,
acknowledgment and duplicate handling. Bundled child frames and remote pages do not receive
the native tool host.

## Agent guidance

The API ships a `gendox-desktop` system skill through its existing skill catalog. The main desktop
chat sends capability context for the current message, so the agent can discover the skill with
`read_skill`; browser widgets do not send that context. Tool-result resumption uses the saved
message context. The skill explains approval modes, folder permissions and tool-managed local
notes. It does not configure `run_command` automatically or read and attach saved notes.

## Local native tool check

The streaming fixture can return a fixed harmless `run_command` call while reading profile
and project data from an existing local ephemeral stack. It never proxies writes or calls a
model. Build the frontend first, then run from `gendox-e2e-tests`:

```bash
E2E_STREAMING_PORT=<free-loopback-port> \
E2E_DESKTOP_API_UPSTREAM=<loopback-api-url-ending-in-gendox/api/v1> \
E2E_DESKTOP_OIDC_AUTHORITY=<loopback-keycloak-realm-url> \
node fixtures/v2/chat-streaming-server.cjs
```

Both upstream URLs must be loopback addresses. Add the fixture's HTTP loopback address through
Server in the app, sign into the local test realm if needed, and send a chat message. Choose
Allow and check the resumed answer. Inspect `/__state` to verify the initial request has
`clientToolResults: true` and the next request has `role: "tool"` with the printed output.
Reset via `/__reset?mode=desktop`, start a new thread, and repeat with Don’t allow to verify
`{ "declined": true }`. Restore the original server afterward. The fixture keeps test messages
and tool results only in memory; do not use it with sensitive inputs.

The `streaming-contract` Playwright project also checks the top-level host with a fake native
runner for both outcomes, live output, and Stop.

## Notifications and OS integration

Notification preferences and event detection live in the v2 frontend and also work in the browser.
Profile → Notifications enables them on this device; they are off by default. Only an answer
completed or an approval requested outside the visible chat produces a notification. Text is generic;
message contents and command arguments are not included. Notification clicks reopen the conversation
where supported by the OS. The native adapter also supplies a badge and a menu-bar/tray menu with
Open, Stop command and Quit. Launch at login is opt-in in Profile → Desktop.

Conversation links use `gendox://chat/<threadId>?organizationId=<orgId>&projectId=<projectId>`.
The frontend validates and routes them through the normal authentication and membership guards.
Links cannot change server. No notification is delivered after the application has exited; that
would need a separate push-delivery design.

## Desktop updates

Signed releases check GitHub at startup and every six hours. **Check for Updates** in the application
menu works even without a connection to the selected Gendox server. Profile → Desktop lets you
choose stable, beta or alpha and turn automatic downloads on or off.

By default, Gendox verifies the download and offers **Restart to update**. Choose Later to
apply it when quitting. With automatic downloads off, click the download icon beside the sidebar
account menu to download, verify, install and restart. Unsigned development builds and Linux
system packages omit the updater. See [release setup](ci/README.md).

## Agent-managed local notes

Skills and system prompts can instruct the agent to keep notes or scratchpads in a hidden folder
inside the allowed workspace using `run_command`. The client provides the general tool and enforces
write permissions; it does not prescribe a memory layout, create note files, inject memory
instructions or automatically read/upload saved notes. A read requested through the tool follows
the normal command-result flow.
