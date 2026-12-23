# Desktop and CLI builds

`.github/workflows/build-desktop.yml` runs in three ways:

- **By hand, for a branch:** unsigned test builds of the desktop app and the CLI for every platform in
  `targets.json`, kept for five days. Actions > Desktop and CLI builds > Run workflow, or
  `gh workflow run build-desktop.yml --ref <branch>`.
- **By a version tag** the workflow builds the platforms marked `release` in `targets.json` into one draft.
  macOS gets a signed and notarized universal app and two CLIs. Linux gets an AppImage, deb, rpm and
  static CLI for each of x86_64 and ARM64. Windows remains disabled pending signing (#587).
- **On `main`:** the same platforms, unsigned, when the desktop code changes and every Monday and Thursday. It tests
  `main` and saves the caches that make a release faster. A tag reads the caches of `main` but not those of another tag,
  so a release saves none. GitHub deletes a cache that nothing read for 7 days.

## Releasing

The platform, the desktop app and the CLI share one version, `X.Y.Z` in the files. The tag adds the channel: the files
say `1.1.0` for `v1.1.0-alpha.1`, `v1.1.0-beta.1` and `v1.1.0`, and the build writes the full version into the app. A
stable tag must be on `main`; alpha and beta tags may be on any branch, before it is merged.

1. Only when `X.Y.Z` changes: `node ci/version.mjs 1.2.0` sets it in every file. Commit it.
2. Use an annotated tag. The first line becomes the draft title and the remaining Markdown becomes
   the release notes. A lightweight tag gives only the version and empty notes.

   ```sh
   git tag -a v1.1.0-alpha.4 -m "v1.1.0-alpha.4 — Linux desktop and CLI" \
     -m "- Fix Linux desktop startup
   - Add Linux desktop and CLI distribution
   - Support signed AppImage updates"
   git push origin v1.1.0-alpha.4
   ```

3. When the workflow ends, open the draft under Releases, test the files, review the notes and publish.
   Reruns preserve edits to the draft title and notes.
   `-alpha.N` and `-beta.N` become prereleases.

A failed run can be run again; it replaces the files of the draft. Published files are never replaced: release a new
version.

### Secrets

A tag from any branch gets signed, so a tag ruleset for `v*` must let only repository
admins create, move or delete one. Correct a wrong tag only while its release is a draft, and cancel its run first;
after publishing, release a new version. The secrets are in a GitHub environment named `release`, limited to tags `v*`:

| Secret | What it is |
|---|---|
| `APPLE_CERTIFICATE` | the Developer ID Application certificate with its private key, a `.p12` in base64 |
| `APPLE_CERTIFICATE_PASSWORD` | the password of the `.p12` |
| `APPLE_API_ISSUER` | the issuer ID of the App Store Connect API keys |
| `APPLE_API_KEY` | the key's ID |
| `APPLE_API_KEY_P8` | the contents of the key's `.p8` file |

### Desktop update signing

Before the first updater release, generate one Tauri signing key pair with
`npm run tauri signer generate -- -w ~/.tauri/gendox.key` from the desktop directory.
Keep an encrypted backup of the private key and password outside GitHub. Reuse this key across releases.
In the GitHub `release` environment configure the following values.

- Variable `TAURI_SIGNING_PUBLIC_KEY` holds the contents of the public .pub file.
- Secret `TAURI_SIGNING_PRIVATE_KEY` holds the contents of the private key file.
- Secret `TAURI_SIGNING_PRIVATE_KEY_PASSWORD` holds its password.

For local desktop releases export the same three values. Tagged builds require signing and publish
the updater package, its version-bound signature and the merged `latest.json` in the draft.
Unsigned manual builds omit the updater. The first alpha needs a manual replacement.
Test the upgrade between two signed versions before broader distribution.

### Testing alpha 2 → alpha 4

1. Publish alpha 2 as a prerelease. Install the Mac app from the DMG in Applications. Check that
   Profile → Desktop shows alpha. Install the CLI using the [version-specific instructions](../../documentation/docs/01-user-manual/terminal-chat.md#install-a-specific-version).
2. Tag the Linux startup fix as alpha 4. Check all three build jobs. In the draft, confirm
   `latest.json` contains `darwin-aarch64`, `darwin-x86_64`, `linux-aarch64` and `linux-x86_64`.
   Both Darwin entries share the universal app. Each Linux entry points to its own signed AppImage.
3. While alpha 4 is a draft, both clients should stay on alpha 2. Publish alpha 4 as a prerelease.
   Use **Check for Updates** on the Mac and run `gendox update --check` followed by `gendox update`.
   Verify the installed versions and retained settings. Linux starts with alpha 4, so its first
   live upgrade needs a later release.

### Verifying a Linux download

The tag workflow uses `actions/attest` on every release file, including the Linux CLI archives,
AppImages, debs, rpms and `SHA256SUMS`. To verify the file against the repository, workflow
and tag before installing, substitute the downloaded filename and its release tag below.

```sh
gh attestation verify gendox-desktop-1.1.0-alpha.4-linux-x64.AppImage \
  --repo ctrl-space-labs/gendox-core \
  --signer-workflow ctrl-space-labs/gendox-core/.github/workflows/build-desktop.yml \
  --source-ref refs/tags/v1.1.0-alpha.4
```

The installer checks SHA-256 for file integrity. Checking build provenance with GitHub CLI is separate.
The AppImage updater verifies a version-bound Tauri signature with the same public key as the Mac app.
Deb and rpm files have GitHub attestations. They have no distribution signing key or package repository yet.

### From a Mac

`ci/release-from-mac.sh` builds the last commit in a copy of its own (`~/Library/Caches/gendox-release`), so changes not
committed yet and the frontend's `.env.local` stay out of it. It needs the same App Store Connect API key:

```bash
export APPLE_API_KEY=<key ID> APPLE_API_ISSUER=<issuer ID> APPLE_API_KEY_PATH=<path to the .p8>
ci/release-from-mac.sh desktop 1.1.0-alpha.1    # signed and notarized Mac app and CLI; prints how to add them to a release
ci/release-from-mac.sh testflight               # signs the iPhone and iPad app and uploads it to TestFlight
```

`desktop` also needs the Developer ID Application certificate in the login keychain. `testflight` needs
`DEVELOPMENT_TEAM` in `Signing.local.xcconfig` (see [the main README](../README.md)), an app record for
`dev.gendox.app` in App Store Connect, and an API key with the Admin role, which lets Xcode create the distribution
certificate.

## What each build checks

The Linux desktop builds use Ubuntu 22.04 to keep the glibc baseline low; the Linux CLI is one static program (musl)
for every distribution.

Each job builds the bundled v2 frontend, runs the Rust tests on its native architecture, starts the
packaged CLI, and launches the desktop app against a loopback fixture. The fixture serves only the server's public
client configuration. The check passes when the app has read that configuration and its diagnostics
log shows the server check passing and then the bundled UI loading. Sign-in opens the system
browser after a click, so the check stops at the sign-in page: it uses no accounts, issues no
tokens and contacts no hosted server.

Linux and Windows also use `tauri-driver` to read the "Sign in with your browser" page with the
fixture server's name, load the bundled `/server/` route, verify runtime configuration, and reload
the route. macOS has no `tauri-driver` WKWebView backend, so it relies on the diagnostics log.

`smoke.mjs` runs only with `CI=true`, creates fixture server settings with an exclusive write,
and refuses to replace any existing settings. Its own app and driver processes are stopped
and its settings file removed when the check ends. Run it on fresh CI machines. Downloaded
installers retain their production preset configuration; the fixture is a runtime setting.

The fixture and settings safeguards can also be checked without launching the app:

```bash
node --test ci/*.test.mjs
```

Native prerequisites and runner choices follow the
[Tauri WebDriver setup](https://v2.tauri.app/develop/tests/webdriver/manual-setup/),
[Tauri CI guide](https://v2.tauri.app/develop/tests/webdriver/ci/), and
[GitHub runner reference](https://docs.github.com/en/actions/reference/runners/github-hosted-runners).

## Linux: the glib advisory

The Linux builds include glib 0.18.5 through GTK 0.18 and WebKitGTK 2.0, which are what Tauri 2's
Linux backend uses; macOS and Windows builds do not include glib. glib 0.18.5 is affected by
[RUSTSEC-2024-0429](https://rustsec.org/advisories/RUSTSEC-2024-0429.html), fixed in glib 0.20,
in its `VariantStrIter` iterator (reached through `Variant::array_iter_str`).

Reviewed on 2026-11-20 and again on 2026-12-22, for both architectures: nothing in Gendox or its resolved Linux dependencies calls those APIs, so
no affected code is reachable. No compatible patched glib exists for GTK 0.18; the real fix is
Tauri's move to GTK 4 and WebKitGTK 6
([tauri#14684](https://github.com/tauri-apps/tauri/pull/14684), open at both reviews). Nothing was
forked, upgraded out of line or ignored.

**Accepted on 2026-12-22 for the Linux releases**, since the affected code is not reachable. Repeat the
review when the Linux dependencies change, until Tauri ships the patched backend. To repeat it:

```sh
cargo tree --locked --manifest-path src-tauri/Cargo.toml --target x86_64-unknown-linux-gnu -i glib
```

then search the sources of every resolved Linux package (`cargo metadata --locked
--filter-platform x86_64-unknown-linux-gnu`) for `VariantStrIter` and `array_iter_str`, and repeat
for `aarch64-unknown-linux-gnu`. Keep the generated metadata local: it contains machine paths.
