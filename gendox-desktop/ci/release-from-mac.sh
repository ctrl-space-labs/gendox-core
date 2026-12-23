#!/usr/bin/env bash
# Builds for release on this Mac instead of on GitHub.
#   ci/release-from-mac.sh desktop [version]    signed and notarized Mac app and CLI, for a GitHub release
#   ci/release-from-mac.sh testflight           signed iPhone and iPad app, uploaded to TestFlight
# The version, such as 1.1.0-alpha.1, is the one of the files unless given.
# Needs an App Store Connect API key in APPLE_API_KEY (its ID), APPLE_API_ISSUER and
# APPLE_API_KEY_PATH (the .p8 file).
#
# It builds the last commit in a copy of its own: changes not committed yet and the frontend's
# .env.local never get into a release, and the frontend a local stack serves stays as it is.
set -euo pipefail

what=${1:-}
if [[ $what != desktop && $what != testflight ]]; then
  echo "Usage: ci/release-from-mac.sh desktop [version] | testflight" >&2
  exit 1
fi
for name in APPLE_API_KEY APPLE_API_ISSUER APPLE_API_KEY_PATH; do
  [[ -n ${!name:-} ]] || { echo "Set $name first (see ci/README.md)" >&2; exit 1; }
done
[[ -f $APPLE_API_KEY_PATH ]] || { echo "No file at APPLE_API_KEY_PATH" >&2; exit 1; }

source=$(cd "$(dirname "$0")/.." && pwd)
team="$source/src-tauri/gen/apple/Signing.local.xcconfig"
if [[ $what == desktop ]]; then
  APPLE_SIGNING_IDENTITY=$(security find-identity -v -p codesigning |
    sed -n 's/.*"\(Developer ID Application: [^"]*\)".*/\1/p' | head -n 1)
  [[ -n $APPLE_SIGNING_IDENTITY ]] || { echo "This Mac has no Developer ID Application certificate" >&2; exit 1; }
  export APPLE_SIGNING_IDENTITY
else
  # Tauri needs the team for export even when Xcode reads it from the xcconfig.
  APPLE_DEVELOPMENT_TEAM=
  if [[ -f $team ]]; then
    APPLE_DEVELOPMENT_TEAM=$(sed -n 's/^DEVELOPMENT_TEAM *= *//p' "$team")
  fi
  if [[ ! $APPLE_DEVELOPMENT_TEAM =~ ^[A-Z0-9]{10}$ ]]; then
    echo "Set DEVELOPMENT_TEAM in $team first (see README.md)" >&2
    exit 1
  fi
  export APPLE_DEVELOPMENT_TEAM
fi

repository=$(git -C "$source" rev-parse --show-toplevel)
copy=${GENDOX_RELEASE_DIR:-$HOME/Library/Caches/gendox-release}
[[ -d $copy/.git ]] || git clone --quiet --no-checkout "$repository" "$copy"
git -C "$copy" fetch --quiet "$repository" HEAD
git -C "$copy" checkout --quiet --force --detach FETCH_HEAD
echo "Building $(git -C "$copy" log -1 --format='%h %s') in $copy"

cd "$copy/gendox-desktop"
export CI=true
version=$(node ci/version.mjs ${2:+"$2"})
npm ci

if [[ $what == desktop ]]; then
  clis=(aarch64-apple-darwin x86_64-apple-darwin)
  rustup target add "${clis[@]}"
  ci/build-desktop.sh universal-apple-darwin release
  for target in "${clis[@]}"; do
    cargo build --locked --release --manifest-path cli/Cargo.toml --target "$target"
  done
  ci/notarize-macos.sh "$version" "${clis[@]}"
  PACKAGE_UPDATES=true ci/package.sh "$version" macos-universal universal-apple-darwin "${clis[@]}"
  mv dist/latest-macos-universal.json dist/latest.json
  echo "Ready in $PWD/dist. To add them to the draft release of v$version:"
  echo "  gh release upload v$version $PWD/dist/*"
else
  rustup target add aarch64-apple-ios
  cp "$team" src-tauri/gen/apple/
  rm -rf src-tauri/gen/apple/build/arm64
  # Apple wants a higher build number for every upload.
  build=$(date -u +%y%m%d%H%M)
  npm run tauri ios build -- --export-method app-store-connect \
    --config "{\"bundle\":{\"iOS\":{\"bundleVersion\":\"$build\"}}}"
  xcrun altool --upload-package src-tauri/gen/apple/build/arm64/*.ipa \
    --api-key "$APPLE_API_KEY" --api-issuer "$APPLE_API_ISSUER" --p8-file-path "$APPLE_API_KEY_PATH"
  echo "Uploaded $version, build $build. App Store Connect > TestFlight shows it once Apple has processed it."
fi
