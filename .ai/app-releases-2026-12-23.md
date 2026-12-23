# Gendox releases — macOS, Linux, CLI and iOS

## Release status on 23 December 2026

| Candidate | Evidence | Distribution |
| --- | --- | --- |
| Mac desktop and CLI `v1.1.0-alpha.1` | `f4085fac` · [successful build](https://github.com/ctrl-space-labs/gendox-core/actions/runs/51112226756) | GitHub draft. Signed and notarized universal DMG, both CLI archives and checksums. Replace this desktop app manually. Its CLI predates `gendox update`. |
| Mac desktop and CLI `v1.1.0-alpha.2` | `662ad37e` · [successful build](https://github.com/ctrl-space-labs/gendox-core/actions/runs/51411899220) | GitHub draft. Adds the signed app archive, detached signature and `latest.json`. Both Darwin entries point to the universal archive. The CLI includes the installer from `dd470e23`. |
| iOS and iPadOS 1.1.0 (2612231917) | TestFlight availability confirmed. The matching IPA from the `662ad37e` checkout targets iPhone and iPad on iOS 16+. | Available to TestFlight testers. App Store submission and public distribution remain open. |

The alpha 2 workflow ran the Rust and integration tests, launched the app against the local configuration
fixture and started the packaged Apple Silicon CLI with `--version`. It completed signing, notarization,
checksums and build attestations. The smoke check stops before interactive sign-in. Neither draft is
visible to normal installer or updater discovery.

Two other changes on `feature-agent-platform-roadmap` follow these builds. `9f80eaae` adds unsigned cache
builds on main and parallel Mac notarization. `ef050f1b` reuses a matching attachment already in
the composer. An isolated check of the attachment handler reproduced two cases for follow-up. Selecting two identical files together queues two uploads. Reselecting a failed
upload inserts another reference without retrying. Cover both cases alongside reuse of a successful upload.

## Alpha 4 candidate

[Alpha 3](https://github.com/ctrl-space-labs/gendox-core/actions/runs/51448483517) failed the Linux
launch check on both architectures. Tauri built the menu before registering the environment used to
detect an AppImage. The Mac job was cancelled. The empty draft was removed and the tag retained.

Tag the Linux startup fix as `v1.1.0-alpha.4`. Keep the project files at `1.1.0`. Publish alpha 2 as
a prerelease and use its installed Mac app and CLI as the baseline. Verify that alpha 2 stays current
until alpha 4 is published, then exercise the upgrade. Linux needs a later build to test an upgrade.

Each Linux job builds a static musl CLI, AppImage, deb and rpm. The workflow attests every release
file and merges the two signed AppImage entries with both Mac entries in `latest.json`. The deb
and rpm use `1.1.0~alpha.4` internally so package managers rank stable above the prerelease.
Only the AppImage updates in place. See [verification](../gendox-desktop/ci/README.md#verifying-a-linux-download).

Local Docker checks built and started both CLI architectures, with x86_64 under emulation.
An ARM64 packaging check used a test signing key and a minimal frontend fixture. The three
desktop formats passed the package checks. A Debian ARM64 launch reproduced the alpha 3 crash.
With the fix, WebDriver verified the bundled sign-in page, server route and reload using a local
fixture and test key. Before publication, run the complete workflow with
the bundled frontend and release key, check both desktop architectures and exercise local commands
on native hosts with Bubblewrap (#588, #608).

## Next release checks

1. **Downloaded Mac files (#586, #607).** Open the DMG through Gatekeeper, install and launch on
   Apple Silicon and Intel or Rosetta. Check browser sign-in, renewal, server switching, chat,
   local command approvals and folder limits. Run the packaged CLI checks on both architectures.
   Record the build, machine and result in the corresponding ticket.
2. **Distribution (#614).** After review, write release notes and publish the chosen prerelease.
   Confirm that the deployed frontend serves the installer scripts. Test an explicit alpha install
   on macOS with `jq`. Keep stable instructions for a stable release with CLI assets.
3. **Upgrades (#614).** Install alpha 2 manually as the first desktop with the updater. Test against a
   newer published signed version using the same update key. Exercise automatic download, restart,
   install on quit and manual download. Check channel filtering, failure recovery and preservation of
   sign-in and folder grants. For the CLI, start with an installer-managed copy and test `update --check`,
   upgrade, downgrade prevention and removal. A raw archive lacks the install record.
4. **TestFlight (#595, #596).** Install on iPhone and iPad. Check a fresh launch, cancellation, retry,
   renewal, sign-out and recovery via the app icon's Server action. Switch servers from Profile, reopen
   a conversation, attach a file or photo and check menus and keyboard placement in both orientations.

See the [build procedure](../gendox-desktop/ci/README.md), [CLI plan](gendox-cli-2026-12-23.md)
and [CLIENT roadmap](agentic-platform-roadmap-2026-12-23.md). This revision supersedes the
[original release plan](app-releases-2026-12-05.md). #614 belongs to #583. OS checks are in
#586–#588 for desktop and #607–#609 for the CLI (#606).

## iOS distribution

From `gendox-desktop`, `ci/release-from-mac.sh testflight` builds the last committed revision in a
separate checkout. It uses the project version, a UTC build number and local Apple signing configuration,
then uploads the IPA to App Store Connect. Record the commit and build number together on each upload.
The package includes the file timestamp privacy manifest and exempt encryption declaration (`b78fdd1b`).
The Android tester workflow is separate.

Mobile sign-in still uses the in-app window and `desktopClientId`. The simplified sign-in page and
anchored menus (`dfa5a979`) leave platform authentication sessions, a dedicated mobile PKCE client
and hosted recovery checks in #596. Track store readiness separately from the TestFlight build.

## Desktop and CLI decisions

- **One base version.** The platform, desktop and CLI share `X.Y.Z`. A tag builds a desktop and CLI draft. Server deployment is separate. The version files
  (`pom.xml`, `gendox-desktop/package.json`, `gendox-desktop/src-tauri/tauri.conf.json` and `Cargo.toml`,
  `gendox-desktop/cli/Cargo.toml`, `gendox-desktop/runner/Cargo.toml`) carry `X.Y.Z` and are bumped together. The tag adds `-alpha.N` or
  `-beta.N`, which the build writes into the files (2026-12-22); the release refuses a tag with another `X.Y.Z`. A desktop or CLI fix alone is a platform patch release.
- **Signing in this repository.** The existing workflow `.github/workflows/build-desktop.yml` keeps its unsigned test
  builds when started by hand and, on a version tag, also builds the CLI, signs and uploads. The release environment supplies signing credentials to tagged builds. Keep a separate encrypted backup of the updater key.
- **GitHub Releases hold the versioned binaries and checksums.** The frontend serves the two CLI
  installers as static files. They use GitHub directly and work on any frontend domain.
  `dl.gendox.dev` remains an option for desktop downloads.

- **#614 tracks shared distribution.** Each platform ticket covers its own signing and testing.
- **macOS and Linux are enabled for tagged builds.** Windows joins when its signing is ready. `gendox-desktop/ci/targets.json` says which are on. On Windows, local
  commands run in Ask, Full access and Plan; Auto, which limits writes to the allowed folders, waits for a Windows
  write policy (#613).
- **Alpha and beta are GitHub prereleases**, named by the tag (see below).
- **The tag decides what is signed.** A stable tag is on `main`; beta and alpha tags may be on any branch, so a build can
  be tried before it is merged (2026-12-22: no `alpha` and `beta` branches). Only repository admins can create, move or
  delete a version tag.

## Versions and channels

The tag says the channel; versions only go up:

| Tag | Channel | GitHub release |
|---|---|---|
| `v1.1.0-alpha.1` | alpha | prerelease |
| `v1.1.0-beta.1` | beta | prerelease |
| `v1.1.0` | stable | marked Latest |

A channel takes the newest release at its level or more stable: alpha gets the newest release of any kind, beta the
newest beta or stable, stable only stable. Semver orders them correctly (`1.1.0-beta.1 < 1.1.0`), so the Tauri updater
and package managers compare them without extra rules. The workflow sets the prerelease flag from the tag; nobody marks
a release by hand.

The CLI installer defaults to stable. The desktop starts on the channel of the installed build and scans published releases for signed packages. The CLI resolves versions as follows.

- **Stable** reads the checksum list from the GitHub release marked Latest. Its archive name pins
  the exact version for the download. Publishing must keep Latest on the highest stable release.
- **Beta and alpha** scan the paginated GitHub releases API. Select the greatest eligible semantic
  version with a matching CLI archive, ignoring drafts and unsupported tags. Check the release's
  SHA256SUMS before replacement. Unauthenticated API rate limits apply.

Package managers carry stable only.

## Release tags

- `vX.Y.Z` must be on a commit of `main`. `vX.Y.Z-beta.N` and `vX.Y.Z-alpha.N` may be on any branch.
- **A tag ruleset** for `v*` restricts creating, updating and deleting tags to repository admins (2026-12-22). They
  correct a tag only while its release is a draft; a published version is replaced by a new one.
- **The workflow checks the branch** before anything is built or signed: a stable tag's commit must be an ancestor of
  `main` (`git merge-base --is-ancestor`), or the release stops.
- The `release` environment admits only `v*` tags. It is not limited to a branch: a run started by a tag carries the
  tag's ref, so a branch rule would refuse every release. The rulesets and the check above make the tag trustworthy.

## Release files

The target inventory below uses a stable version for illustration. Tagged builds include only enabled platforms. Alpha 2 contains the Mac files and the two fixed names below.

```
gendox-desktop-1.1.0-macos-universal.dmg
gendox-desktop-1.1.0-macos-universal.app.tar.gz        + .sig   (update package)
gendox-desktop-1.1.0-windows-x64-setup.exe             + .sig
gendox-desktop-1.1.0-windows-arm64-setup.exe           + .sig
gendox-desktop-1.1.0-linux-x64.AppImage                + .sig
gendox-desktop-1.1.0-linux-arm64.AppImage              + .sig
gendox-desktop-1.1.0-linux-x64.deb
gendox-desktop-1.1.0-linux-arm64.deb
gendox-desktop-1.1.0-linux-x64.rpm
gendox-desktop-1.1.0-linux-arm64.rpm
gendox-cli-1.1.0-aarch64-apple-darwin.tar.gz
gendox-cli-1.1.0-x86_64-apple-darwin.tar.gz
gendox-cli-1.1.0-aarch64-unknown-linux-musl.tar.gz
gendox-cli-1.1.0-x86_64-unknown-linux-musl.tar.gz
gendox-cli-1.1.0-aarch64-pc-windows-msvc.zip
gendox-cli-1.1.0-x86_64-pc-windows-msvc.zip
```

The workflow also generates two files with fixed names.

- `latest.json`: the Tauri update feed describing this release, with exact versioned URLs.
- `SHA256SUMS`: checksums of every file. Build provenance through GitHub artifact attestations
  (`gh attestation verify`), which needs no key of our own. The frontend installers are deployed with the site and are outside the release attestation.

The desktop names use `macos`, `windows`, `linux` and `universal`, `x64`, `arm64`, for people. The CLI names use Rust
target names, which cargo-binstall, mise and similar tools recognise. Tauri's own names (`Gendox_1.1.0_x64-setup.exe`)
are renamed before upload; renaming does not affect the `.sig` files. The Linux CLI is built for musl: one static
binary for every distribution.

## Optional desktop redirects at dl.gendox.dev

A DNS record `dl` (AAAA `100::`, proxied: Cloudflare's placeholder for a name with no server) and three Single
Redirects, wildcard pattern, status 302, query string not kept:

| Request URL | Target |
|---|---|
| `https://dl.gendox.dev/latest` | `https://github.com/ctrl-space-labs/gendox-core/releases/latest` |
| `https://dl.gendox.dev/latest/*` | `https://github.com/ctrl-space-labs/gendox-core/releases/latest/download/${1}` |
| `https://dl.gendox.dev/v*/*` | `https://github.com/ctrl-space-labs/gendox-core/releases/download/v${1}/${2}` |

- Desktop downloads, `latest.json` and package-manager manifests can use `dl.gendox.dev`. To
  move the files elsewhere later, copy them under the same paths and replace the rules; no link changes.
- 302, never 301: a cached 301 would tie clients to GitHub for good.
- GitHub answers every download with its own redirect to a signed, short-lived address, so a proxy or a CNAME could
  not avoid a redirect; every installer and updater follows them.
- Paths starting with `v` are reserved for versions.
- `/latest/<file>` works only for the fixed names; versioned files are reached through `/v<version>/<file>`.

## Installing

- **macOS and Linux** use `curl -fsSL https://app.gendox.dev/install.sh | sh`. Detect x86-64 or ARM64,
  including Rosetta, and install to `~/.local/bin`. Use `sh -s -- --channel alpha` for an alpha.
  Beta and alpha discovery require `jq`.
- **Windows** uses `irm https://app.gendox.dev/install.ps1 | iex` and adds the per-user bin folder
  to PATH. Each script supports `GENDOX_CHANNEL`, `GENDOX_VERSION` and `GENDOX_INSTALL_DIR`.
- **Verification.** Both scripts trust the distribution site and GitHub release. The checksum detects
  accidental corruption. For an independent provenance check, download the archive and run
  `gh attestation verify <file> --repo ctrl-space-labs/gendox-core --signer-workflow ctrl-space-labs/gendox-core/.github/workflows/build-desktop.yml --source-ref refs/tags/v<version>`
  before extracting it.

- **Desktop.** Link to the published GitHub release or its files. The redirect domain is optional. On Linux,
  `sudo apt install ./gendox-desktop-<version>-linux-x64.deb` (or `dnf`) until there are package repositories.
- **Package managers**, see below.

## Updates

The first row applies to direct installations. The remaining rows describe planned distribution channels.

| Installed with | Desktop | CLI |
|---|---|---|
| Desktop download or CLI installer script | Tauri updater | `gendox update` |
| Homebrew | the app's own updater (the cask says `auto_updates true`) | `brew upgrade` |
| winget | the app's own updater | `winget upgrade` |
| Scoop | — | `scoop update` |
| `.deb`, `.rpm` | a notice with a link (later `apt`, `dnf`) | — |
| AppImage | Tauri updater | — |

- **Desktop** checks GitHub Releases on launch, every six hours and from the application menu.
  It selects the highest eligible version with signed assets for this platform and reads the tag's
  `latest.json`. Tauri verifies the package and signed version. Automatic mode downloads in the
  background and offers Restart to update or applies on quit. In manual mode the sidebar download
  button starts download, installation and restart. Profile → Desktop controls the channel and mode.
  The server's existing minimum-version check remains separate. Critical-release enforcement is pending.
- **CLI** runs the embedded installer for `gendox update [--channel …]`. It remembers the channel
  and version in `.gendox-install` next to the executable, skips downgrades and supports a read-only `--check`. Managed installations
  print the package manager's upgrade command. A further step adds the lowest accepted CLI version
  to `/public/client-config` so clients can explain when an update is required.
- **Removal** with `gendox uninstall` deletes just that executable and its installation record.
  `gendox logout` clears the shared CLI sign-in. `gendox uninstall --purge` also signs out and removes
  shared CLI preferences and job logs once background jobs have stopped. Desktop settings and folder grants stay intact.

- **Update key:** every update package carries a signature from the Gendox update key, checked by the app. GitHub
  cannot show a secret again, so the key is also kept outside GitHub; losing it means no installed app can update.

## Package managers

Planned for stable releases. The current workflow stops at the draft.

1. **First:** a Homebrew tap `ctrl-space-labs/homebrew-tap` with the cask (desktop, `.dmg`, `auto_updates true`) and the
   formula (CLI, installed into Homebrew's own folder); winget (`Gendox.Desktop`, `Gendox.CLI`, one pull request to
   `microsoft/winget-pkgs` per release); a Scoop bucket for the CLI.
2. **Then:** an apt and dnf repository (signed with GPG), AUR packages (`gendox-bin`, `gendox-desktop-bin`),
   cargo-binstall.
3. **Later, if asked for:** npm or PyPI wrappers for the CLI, nixpkgs, Chocolatey, the Microsoft Store, homebrew-core.
   Flathub and Snap only after a look at their sandboxes: `run_command` needs the host's shell. The Mac App Store stays
   out: its sandbox does not allow a terminal.

A cask installs a ready-made `.app` and leaves updates to it; a formula installs a command-line tool and Homebrew updates
it. Both live in the one tap.

## The workflow

`.github/workflows/build-desktop.yml`:

- **Manual runs** build unsigned desktop and CLI artifacts for all five platform entries.
- **Pushed version tags** select release targets after the version, branch and signing checks.
  The Mac job signs and notarizes the app, DMG and CLI binaries. The final job merges update
  manifests, writes checksums, attests the files and uploads them to a draft. A person reviews
  the files, writes the notes and publishes.
- **After `9f80eaae` lands on main**, selected changes and Monday and Thursday runs build the
  release platforms unsigned. Tags reuse caches from main. Verify those runs after integration.
- **Planned** Windows signing and stable publication jobs for Homebrew, winget and Scoop.

Secrets, by name only:

| Purpose | Secrets |
|---|---|
| macOS signing | `APPLE_CERTIFICATE`, `APPLE_CERTIFICATE_PASSWORD` |
| macOS notarization | an App Store Connect API key: `APPLE_API_KEY`, `APPLE_API_ISSUER`, `APPLE_API_KEY_P8` |
| Windows signing | the signing service's credentials (a new code-signing key cannot be exported, so no `.pfx` is stored) |
| Updater | `TAURI_SIGNING_PRIVATE_KEY`, `TAURI_SIGNING_PRIVATE_KEY_PASSWORD` |
| Package managers | a token with write access to the tap and the bucket; a token for winget pull requests |

The release build embeds the public key from the `TAURI_SIGNING_PUBLIC_KEY` variable into Tauri's configuration.

## Remaining distribution work

- Publish the download page and verify its links and manual instructions against released files.
  Decide whether to use the optional desktop redirects.
- Add the minimum CLI version to client configuration and define critical desktop update behavior.
- Verify the first tagged Linux packages on both architectures. The release decision on the Linux glib advisory was recorded on
  22 December in the [build procedure](../gendox-desktop/ci/README.md). Recheck on dependency changes.
- Select a Windows signing service and validate both architectures before enabling Windows releases.
- Decide whether to automate mobile store builds in CI. TestFlight currently runs from a Mac.
