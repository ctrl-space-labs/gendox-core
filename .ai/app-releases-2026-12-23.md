# Releases and distribution of the desktop app and the CLI — #614

The first Mac release, `v1.1.0-alpha.1`, is a signed and notarized GitHub draft. See
`gendox-desktop/ci/README.md` for the release procedure. Linux builds exist but release uploads
are disabled. Windows awaits signing.

**23 December 2026.** The v2 frontend serves both CLI installers. The CLI embeds the corresponding
script for `gendox update`. The first draft predates this command, so testers need to install a
newer build once by hand or with an installer. Deploy the site and publish a compatible release
before advertising the commands. Desktop updates and `latest.json` need signing setup and release testing. Redirect DNS, the minimum CLI
version check and package managers are still planned.

This replaces the [plan as first written](app-releases-2026-12-05.md), which is kept unchanged. Ticket: #614 (CLIENT-2j),
part of the desktop epic #583. Signing and testing per OS: #586 (macOS), #587 (Windows), #588 (Linux). The CLI: #606,
tested per OS in #607, #608, #609.

This plan replaces what the roadmap and the first desktop plan said about releases: the separate release pipeline, an
app version apart from the server's, and "a public download location".

## Decisions

- **One version for everything.** A tag `vX.Y.Z` releases the platform, the desktop app and the CLI. The version files
  (`pom.xml`, `gendox-desktop/package.json`, `gendox-desktop/src-tauri/tauri.conf.json` and `Cargo.toml`,
  `gendox-desktop/cli/Cargo.toml`, `gendox-desktop/runner/Cargo.toml`) carry `X.Y.Z` and are bumped together. The tag adds `-alpha.N` or
  `-beta.N`, which the build writes into the files (2026-12-22); the release refuses a tag with another `X.Y.Z`. A desktop or CLI fix alone is a platform patch release.
- **Signing in this repository.** The existing workflow `.github/workflows/build-desktop.yml` keeps its unsigned test
  builds when started by hand and, on a version tag, also builds the CLI, signs and uploads. Certificates, the update
  key and account details exist only as GitHub secrets; never in files, logs or this plan.
- **GitHub Releases hold the versioned binaries and checksums.** The frontend serves the two CLI
  installers as static files. They use GitHub directly and work on any frontend domain.
  `dl.gendox.dev` remains an option for desktop downloads.

- **One ticket for every OS** (#614); the per-OS tickets keep signing and testing.
- **The first alpha covers macOS only, for the desktop app and the CLI,** until the release itself works; Linux is next,
  and Windows joins when its signing is ready (changed on 2026-12-22). `gendox-desktop/ci/targets.json` says which are on. On Windows, local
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

How a client finds the newest release of its channel, with no file of our own:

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

Every release carries, with the version in the name:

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

and, with fixed names, all generated by the workflow:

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

- **Desktop:** the download page links `dl.gendox.dev/latest` (the release's page) or the files themselves. On Linux,
  `sudo apt install ./gendox-desktop-<version>-linux-x64.deb` (or `dnf`) until there are package repositories.
- **Package managers**, see below.

## Updates

Whoever installed it updates it.

| Installed with | Desktop | CLI |
|---|---|---|
| Download or install script | Tauri updater | `gendox update` |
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

Updated by the workflow after a stable release is published.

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

- **Started by hand:** as today, unsigned builds for the five desktop targets kept as workflow artifacts; the CLI
  targets are added.
- **On a tag `v*`:** the jobs run in a `release` environment that only version tags may use, so its secrets are never
  given to branches or pull requests. A first job checks the tag's branch (see Release tags). Each job
  checks the tag against the version files, builds, signs (macOS and
  Windows), renames to the names above and uploads to a draft release for the tag. A last job writes `SHA256SUMS`,
  `latest.json` and the attestations, and sets the prerelease flag from the tag. A person writes
  the notes and publishes.
- **On `main`:** the release platforms, unsigned, when the desktop code changes and twice a week. This tests `main` and
  fills the caches, because a tag can read those of `main` but not those of another tag.
- **On a published release:** a second job updates the Homebrew tap, winget and Scoop, for stable releases only.

Secrets, by name only:

| Purpose | Secrets |
|---|---|
| macOS signing | `APPLE_CERTIFICATE`, `APPLE_CERTIFICATE_PASSWORD` |
| macOS notarization | an App Store Connect API key: `APPLE_API_KEY`, `APPLE_API_ISSUER`, `APPLE_API_KEY_P8` |
| Windows signing | the signing service's credentials (a new code-signing key cannot be exported, so no `.pfx` is stored) |
| Updater | `TAURI_SIGNING_PRIVATE_KEY`, `TAURI_SIGNING_PRIVATE_KEY_PASSWORD` |
| Package managers | a token with write access to the tap and the bucket; a token for winget pull requests |

The release build embeds the public key from the `TAURI_SIGNING_PUBLIC_KEY` variable into Tauri's configuration.

## When this lands

- `build-desktop.yml` and `gendox-desktop/ci/README.md` stop saying that nothing is signed in this repository.
- The download page and the user manual describe installing and the channels.

## Open

- Whether the mobile store builds (CLIENT-3g) are signed in this workflow too. Until then `ci/release-from-mac.sh testflight`
  uploads from a Mac, for internal testers.
- The Windows signing service.

Decided: the glib advisory is accepted for the Linux releases (2026-12-22, `gendox-desktop/ci/README.md`).
