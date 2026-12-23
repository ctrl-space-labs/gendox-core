#!/bin/sh
# curl -fsSL https://app.gendox.dev/install.sh | sh -s -- [--channel beta|alpha]
# gendox update runs the same installer embedded in the binary.
install_gendox() (
  set -eu
  fail() { echo "Gendox: $*" >&2; exit 1; }
  download() { curl -q --proto '=https' -fsSL --retry 2 --connect-timeout 15 "$1"; }

  dir=${GENDOX_INSTALL_DIR:-$HOME/.local/bin}
  record=$dir/.gendox-install
  current=
  saved=stable
  for file in "$dir/gendox" "$record"; do
    if [ -L "$file" ] || { [ -e "$file" ] && [ ! -f "$file" ]; }; then
      fail "Expected a regular file at $file."
    fi
  done
  if [ -f "$dir/gendox" ]; then
    if [ -f "$record" ]; then
      awk 'NR != 1 || !/^[0-9]+\.[0-9]+\.[0-9]+(-(alpha|beta)\.[0-9]+)? (stable|beta|alpha)$/ {exit 1}' "$record" &&
        read -r current saved < "$record" || fail "Invalid installation record at $record."
    elif [ "${GENDOX_CHECK:-}" != 1 ]; then
      fail "Unmanaged installation at $dir/gendox. Update it with its original installer."
    fi
  fi
  channel=${GENDOX_CHANNEL:-$saved}
  if [ "$#" -eq 2 ] && [ "$1" = --channel ]; then channel=$2
  elif [ "$#" -ne 0 ]; then fail 'Use --channel stable|beta|alpha'; fi
  case $channel in stable|beta|alpha) ;; *) fail "Unknown channel: $channel" ;; esac

  arch=$(uname -m)
  case $(uname -s) in
    Darwin)
      os=apple-darwin
      # An Intel shell running under Rosetta reports x86_64.
      if [ "$(sysctl -n hw.optional.arm64 2>/dev/null || true)" = 1 ]; then arch=arm64; fi ;;
    Linux) os=unknown-linux-musl ;;
    *) fail 'Use install.sh on macOS or Linux, install.ps1 on Windows.' ;;
  esac
  case $arch in
    arm64|aarch64) arch=aarch64 ;;
    x86_64|amd64) arch=x86_64 ;;
    *) fail "Unsupported architecture: $arch" ;;
  esac
  suffix=$arch-$os.tar.gz
  repo=ctrl-space-labs/gendox-core
  releases=https://github.com/$repo/releases
  temp=$(mktemp -d)
  trap 'rm -rf "$temp"' EXIT
  trap 'exit 1' HUP INT TERM

  # Compare numeric components first, then alpha < beta < stable, then the prerelease number.
  newest() {
    awk -F '[.-]' '/^[0-9]+\.[0-9]+\.[0-9]+(-(alpha|beta)\.[0-9]+)?$/ {
      print $1, $2, $3, ($4 == "alpha" ? 1 : $4 == "beta" ? 2 : 3), $5+0, $0
    }' | sort -k1,1nr -k2,2nr -k3,3nr -k4,4nr -k5,5nr | awk 'NR == 1 {print $6}'
  }

  version=${GENDOX_VERSION:-}
  version=${version#v}
  if [ -z "$version" ] && [ "$channel" = stable ]; then
    # The latest stable checksum list also tells us the exact versioned archive name.
    download "$releases/latest/download/SHA256SUMS" > "$temp/sums" || fail 'Could not fetch checksums for the latest stable CLI.'
    version=$(awk '{print $2}' "$temp/sums" | sed -n "s/^gendox-cli-\([0-9.]*\)-$suffix\$/\1/p")
  elif [ -z "$version" ]; then
    command -v jq >/dev/null || fail 'Install jq for alpha and beta channels, or set GENDOX_VERSION.'
    page=1
    while :; do
      download "https://api.github.com/repos/$repo/releases?per_page=100&page=$page" > "$temp/page"
      jq -r --arg channel "$channel" --arg suffix "$suffix" '
        .[] | select(.draft == false) | .tag_name as $tag |
        select($tag | startswith("v")) | ($tag[1:]) as $v |
        select($channel == "alpha" or ($v | contains("-alpha.") | not)) |
        select(.prerelease == ($v | contains("-"))) |
        select(any(.assets[]; .name == "SHA256SUMS")) |
        select(any(.assets[]; .name == ("gendox-cli-" + $v + "-" + $suffix))) | $v
      ' "$temp/page" >> "$temp/versions"
      [ "$(jq length "$temp/page")" = 100 ] || break
      page=$((page+1))
    done
    version=$(newest < "$temp/versions")
  fi
  [ -n "$version" ] || fail "No $channel CLI published for $arch-$os."
  [ "$(printf '%s\n' "$version" | newest)" = "$version" ] || fail 'Invalid Gendox version.'
  echo "Gendox $channel: $version ($arch-$os)"
  [ "${GENDOX_CHECK:-}" != 1 ] || exit 0

  if [ -n "$current" ] && [ "$(printf '%s\n' "$current" "$version" | newest)" = "$current" ]; then
    echo "Keeping installed version $current."
    if [ "$channel" != "$saved" ]; then printf '%s %s\n' "$current" "$channel" > "$record"; fi
    exit 0
  fi
  base=$releases/download/v$version
  archive=gendox-cli-$version-$suffix
  if [ ! -f "$temp/sums" ]; then download "$base/SHA256SUMS" > "$temp/sums"; fi
  expected=$(awk -v file="$archive" '$2 == file {print $1}' "$temp/sums")
  [ -n "$expected" ] || fail "Missing checksum for $archive."
  download "$base/$archive" > "$temp/$archive"
  if command -v sha256sum >/dev/null; then actual=$(sha256sum < "$temp/$archive")
  else actual=$(shasum -a 256 < "$temp/$archive"); fi
  [ "${actual%% *}" = "$expected" ] || fail 'Checksum mismatch.'

  # Stage next to the executable so replacement is a single rename, even across filesystems.
  mkdir -p "$dir"
  stage=$(mktemp -d "$dir/.gendox.XXXXXX")
  trap 'rm -rf "$temp" "$stage"' EXIT
  tar -xzf "$temp/$archive" -C "$stage" gendox
  [ -f "$stage/gendox" ] && [ ! -L "$stage/gendox" ] || fail 'Missing CLI in archive.'
  chmod 755 "$stage/gendox"
  mv -f "$stage/gendox" "$dir/gendox"
  printf '%s %s\n' "$version" "$channel" > "$record"
  echo "Installed $dir/gendox"
  case ":$PATH:" in *":$dir:"*) ;; *) echo "Add $dir to your PATH to run gendox." ;; esac
)
install_gendox "$@"
