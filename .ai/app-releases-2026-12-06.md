# Releases and distribution of the desktop app and the CLI — #614

Decided on 2026-12-05; revised on 2026-12-06 to add tag protection and a verified CLI install, and on 2026-12-22 for the
first release.

**Status (2026-12-22):** the first step is written, not run on GitHub yet. A version tag builds the Mac desktop app
and CLI, signs and notarizes them, and drafts the GitHub release with `SHA256SUMS` and
attestations. `gendox-desktop/ci/README.md` says how to release. The first version is `v1.1.0-alpha.1`. **Not built
yet:** Linux (written, switched on when the Mac release works), Windows (waits for signing), the updater and `latest.json`, `gendox update`, the install scripts,
`dl.gendox.dev` and the package managers. Testers of the first alpha install the next version by hand.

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
- **Signing in this repository.** The existing workflow `.github/workflows/desktop-build.yml` keeps its unsigned test
  builds when started by hand and, on a version tag, also builds the CLI, signs and uploads. Certificates, the update
  key and account details exist only as GitHub secrets; never in files, logs or this plan.
- **GitHub Releases of this repository hold the files.** `dl.gendox.dev` only redirects to them. No other storage, no
  Worker, no version file to maintain.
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

- **Stable:** GitHub's `releases/latest`, through `dl.gendox.dev/latest`. No API call, no rate limit.
- **Beta and alpha:** the GitHub releases API (`GET /repos/ctrl-space-labs/gendox-core/releases`), newest first; the
  first tag that matches the channel. Unauthenticated calls are limited per IP address per hour, which suits the few
  people on these channels; stable never calls it.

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

- `install.sh`, `install.ps1`: the CLI installers, with the release's version written in.
- `latest.json`: the Tauri update feed describing this release, with exact versioned URLs.
- `SHA256SUMS`: checksums of every file. Build provenance through GitHub artifact attestations
  (`gh attestation verify`), which needs no key of our own. Every file is attested, the install scripts included.

The desktop names use `macos`, `windows`, `linux` and `universal`, `x64`, `arm64`, for people. The CLI names use Rust
target names, which cargo-binstall, mise and similar tools recognise. Tauri's own names (`Gendox_1.1.0_x64-setup.exe`)
are renamed before upload; renaming does not affect the `.sig` files. The Linux CLI is built for musl: one static
binary for every distribution.

## dl.gendox.dev

A DNS record `dl` (AAAA `100::`, proxied: Cloudflare's placeholder for a name with no server) and four Single
Redirects, wildcard pattern, status 302, query string not kept:

| Request URL | Target |
|---|---|
| `https://dl.gendox.dev/latest` | `https://github.com/ctrl-space-labs/gendox-core/releases/latest` |
| `https://dl.gendox.dev/latest/*` | `https://github.com/ctrl-space-labs/gendox-core/releases/latest/download/${1}` |
| `https://dl.gendox.dev/install.*` | `https://github.com/ctrl-space-labs/gendox-core/releases/latest/download/install.${1}` |
| `https://dl.gendox.dev/v*/*` | `https://github.com/ctrl-space-labs/gendox-core/releases/download/v${1}/${2}` |

- Only `dl.gendox.dev` addresses are published: docs, install scripts, `latest.json`, package-manager manifests. To
  move the files elsewhere later, copy them under the same paths and replace the rules; no link changes.
- 302, never 301: a cached 301 would tie clients to GitHub for good.
- GitHub answers every download with its own redirect to a signed, short-lived address, so a proxy or a CNAME could
  not avoid a redirect; every installer and updater follows them.
- Paths starting with `v` are reserved for versions.
- `/latest/<file>` works only for the fixed names; versioned files are reached through `/v<version>/<file>`.

## Installing

- **CLI, macOS and Linux:** `curl -fsSL https://dl.gendox.dev/install.sh | sh`. The script detects the OS and
  architecture (an Intel shell under Rosetta still gets the Apple Silicon build), downloads the archive and
  `SHA256SUMS` from `dl.gendox.dev/v<version>/`, checks the checksum, installs `gendox` into `~/.local/bin` (or
  `GENDOX_INSTALL_DIR`) without sudo, and says how to add it to `PATH`. `--channel beta|alpha` or `GENDOX_VERSION`
  choose another release. The whole script is one function called on its last line, so a partly downloaded script
  runs nothing.
- **CLI, Windows:** `irm https://dl.gendox.dev/install.ps1 | iex`, the same steps, into the user's profile and `PATH`.
- **Verified install, optional:** these one-liners trust HTTPS and the release account; `SHA256SUMS` comes from the
  same place, so it catches a broken download, not a replaced one. Who wants more downloads the script or the archive
  from `dl.gendox.dev/v<version>/` and runs, before using it,
  `gh attestation verify <file> --repo ctrl-space-labs/gendox-core --signer-workflow ctrl-space-labs/gendox-core/.github/workflows/desktop-build.yml --source-ref refs/tags/v<version>`.
  The user manual shows this.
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

- **Desktop:** the modes stay as designed: automatic (default, installs on the next restart), propose (update now,
  later, skip), forced (the server's lowest accepted version, `minDesktopAppVersion` in `/public/client-config`, is
  above the app's, or the release is critical). The updater's address is set at run time from the channel: stable reads
  `dl.gendox.dev/latest/latest.json`; beta and alpha find their release through the API and read
  `dl.gendox.dev/v<version>/latest.json`. Leaving alpha or beta for stable waits until stable reaches that version; the
  updater does not install an older version. A self-hosted server uses the public feed.
- **CLI:** `gendox update [--channel …]` for copies installed by the script. A copy installed by a package manager
  (found from where the binary is: the Homebrew prefix, the WinGet or Scoop folders, `/usr/bin`) prints that manager's
  command instead. `/public/client-config` gains the lowest accepted CLI version; an older CLI says to update rather
  than failing on a changed API.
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

`.github/workflows/desktop-build.yml`:

- **Started by hand:** as today, unsigned builds for the five desktop targets kept as workflow artifacts; the CLI
  targets are added.
- **On a tag `v*`:** the jobs run in a `release` environment that only version tags may use, so its secrets are never
  given to branches or pull requests. A first job checks the tag's branch (see Release tags). Each job
  checks the tag against the version files, builds, signs (macOS and
  Windows), renames to the names above and uploads to a draft release for the tag. A last job writes `SHA256SUMS`,
  `latest.json`, the install scripts and the attestations, and sets the prerelease flag from the tag. A person writes
  the notes and publishes.
- **On a published release:** a second job updates the Homebrew tap, winget and Scoop, for stable releases only.

Secrets, by name only:

| Purpose | Secrets |
|---|---|
| macOS signing | `APPLE_CERTIFICATE`, `APPLE_CERTIFICATE_PASSWORD` |
| macOS notarization | an App Store Connect API key: `APPLE_API_KEY`, `APPLE_API_ISSUER`, `APPLE_API_KEY_P8` |
| Windows signing | the signing service's credentials (a new code-signing key cannot be exported, so no `.pfx` is stored) |
| Updater | `TAURI_SIGNING_PRIVATE_KEY`, `TAURI_SIGNING_PRIVATE_KEY_PASSWORD` |
| Package managers | a token with write access to the tap and the bucket; a token for winget pull requests |

The updater's public key is in `tauri.conf.json`, as Tauri expects.

## When this lands

- `desktop-build.yml` and `gendox-desktop/ci/README.md` stop saying that nothing is signed in this repository.
- The download page and the user manual describe installing and the channels.

## Open

- Whether the mobile store builds (CLIENT-3g) are signed in this workflow too. Until then `ci/from-mac.sh testflight`
  uploads from a Mac, for internal testers.
- The Windows signing service.

Decided: the glib advisory is accepted for the Linux releases (2026-12-22, `gendox-desktop/ci/README.md`).
