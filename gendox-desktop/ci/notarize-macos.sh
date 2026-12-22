#!/usr/bin/env bash
# Signs the CLI programs, then has Apple notarize them and the disk image. Tauri has already signed
# the app and the image and notarized the app.
#   ci/notarize-macos.sh <version> <cli target>...
# Needs APPLE_SIGNING_IDENTITY, APPLE_API_KEY, APPLE_API_ISSUER and APPLE_API_KEY_PATH.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$1
shift
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# notarytool can end with success for a file Apple refused, so its answer is read.
notarize() {
  local answer id status
  local auth=(--key "$APPLE_API_KEY_PATH" --key-id "$APPLE_API_KEY" --issuer "$APPLE_API_ISSUER")
  answer=$(xcrun notarytool submit "$1" "${auth[@]}" --wait --timeout 30m --output-format json)
  status=$(jq -r .status <<<"$answer")
  id=$(jq -r .id <<<"$answer")
  echo "$(basename "$1"): $status ($id)"
  if [[ $status != Accepted ]]; then
    xcrun notarytool log "$id" "${auth[@]}" >&2 || true
    exit 1
  fi
}

for target in "$@"; do
  mkdir "$work/$target"
  codesign --force --options runtime --timestamp --identifier dev.gendox.cli \
    --sign "$APPLE_SIGNING_IDENTITY" "cli/target/$target/release/gendox"
  codesign --verify --strict "cli/target/$target/release/gendox"
  cp "cli/target/$target/release/gendox" "$work/$target/"
done
# A bare program cannot carry the ticket; macOS asks Apple for it when the program first runs.
ditto -c -k "$work" "$work.zip"
notarize "$work.zip"
rm "$work.zip"

dmg=(src-tauri/target/universal-apple-darwin/release/bundle/dmg/*"$version"*.dmg)
notarize "${dmg[0]}"
xcrun stapler staple "${dmg[0]}"
spctl --assess --type open --context context:primary-signature --verbose=2 "${dmg[0]}"
