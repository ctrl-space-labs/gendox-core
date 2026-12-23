#!/usr/bin/env bash
# Unsigned development builds have no updater. Every release embeds the same public key.
set -euo pipefail
cd "$(dirname "$0")/.."
options=(--no-sign)
if [[ ${2:-} == release ]]; then
  : "${TAURI_SIGNING_PRIVATE_KEY:?Missing update signing key}"
  : "${TAURI_SIGNING_PUBLIC_KEY:?Missing update verification key}"
  config=$(jq -cn --arg key "$TAURI_SIGNING_PUBLIC_KEY" \
    '{bundle:{createUpdaterArtifacts:true},plugins:{updater:{pubkey:$key,requireSignedVersion:true}}}')
  options=(--config "$config")
fi
npm run tauri build -- --target "$1" "${options[@]}" -- --locked
