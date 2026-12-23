#!/usr/bin/env bash
# Copies the finished desktop installers and CLI programs into dist/ under their release names.
#   ci/package.sh <version> <platform> <desktop target> <cli target>...
set -euo pipefail
shopt -s nullglob
cd "$(dirname "$0")/.."

version=$1 platform=$2 target=$3
shift 3
bundle="src-tauri/target/$target/release/bundle"
rm -rf dist
mkdir dist

# installer <folder> <extension> [name suffix]: exactly one file of this version must be there.
installer() {
  local found=("$bundle/$1/"*"$version"*."$2")
  if [[ ${#found[@]} != 1 ]]; then
    echo "Expected one .$2 of $version in $bundle/$1, found ${#found[@]}" >&2
    exit 1
  fi
  source_file="${found[0]}"
  cp "${found[0]}" "dist/gendox-desktop-$version-$platform${3:-}.$2"
}

case $platform in
  macos-*) installer dmg dmg; source_file="$bundle/macos/Gendox.app.tar.gz" ;;
  linux-*) installer deb deb; installer rpm rpm; installer appimage AppImage ;;
  windows-*) installer nsis exe -setup ;;
  *) echo "Unknown platform $platform" >&2; exit 1 ;;
esac

if [[ ${PACKAGE_UPDATES:-false} == true ]]; then
  node ci/updates.mjs "$version" "$platform" "$source_file"
fi

for cli in "$@"; do
  folder="cli/target/$cli/release" name="gendox-cli-$version-$cli"
  cp ../LICENSE "$folder/LICENSE"
  case $platform in
    windows-*) (cd "$folder" && 7z a -bso0 "$OLDPWD/dist/$name.zip" gendox.exe LICENSE) ;;
    *) tar -czf "dist/$name.tar.gz" -C "$folder" gendox LICENSE ;;
  esac
done
ls -l dist
