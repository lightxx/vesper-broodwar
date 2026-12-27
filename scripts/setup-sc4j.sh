#!/bin/bash
# Install the pinned macOS arm64 runtime into this checkout, without changing the game.
set -euo pipefail

fail() { printf '%s\n' "$*" >&2; exit 1; }
[[ $# -le 1 ]] || fail "Usage: $0 [directory containing the two release files]"
[[ "$(uname -sm)" == "Darwin arm64" ]] || fail "This installer targets Apple Silicon macOS."
root="$(cd "$(dirname "$0")/.." && pwd -P)"
dir="$root/build/sc4j"
target="$dir/SC4J-0.3.0"
zip=SC4J-0.3.0-macos-arm64.zip
zip_sha=d72fa2ea9264af5f44e8c6c450c7fc0d14d41d341fbec7d0342b3c00d28e844f
jar_sha=05cf026795e789a5a531bd995bb0862e9a7935288b3fb1697dc7732a73bf8d39
if [[ -x "$target/java/bin/java" && -d "$target/runtime/lib" && -f "$target/mods/scr.jar" ]]; then
    (cd "$target/mods" && echo "$jar_sha  scr.jar" | shasum -a 256 -c -)
    echo "SC4J already installed in build/sc4j."
    exit 0
fi
[[ ! -e "$target" ]] || fail "Incomplete installation. Move $target aside before retrying."
mkdir -p "$dir"
tmp="$(mktemp -d "$dir/setup.XXXXXXXX")"
trap 'rm -rf "$tmp"' EXIT
if [[ $# -eq 1 ]]; then
    cp "$1/$zip" "$1/scr.jar" "$tmp/"
else
    base=https://github.com/fogofwarlabs
    curl -fLSs --retry 3 "$base/sc4j/releases/download/v0.3.0/$zip" -o "$tmp/$zip"
    curl -fLSs --retry 3 "$base/sc4j-scr/releases/download/v0.3.0/scr.jar" -o "$tmp/scr.jar"
fi
cd "$tmp"
printf '%s  %s\n' "$zip_sha" "$zip" "$jar_sha" scr.jar | shasum -a 256 -c -
unzip -q "$zip"
[[ -x SC4J-0.3.0/java/bin/java && -d SC4J-0.3.0/runtime/lib ]] || fail "Unexpected runtime layout."
mkdir -p SC4J-0.3.0/mods
mv scr.jar SC4J-0.3.0/mods/
mv SC4J-0.3.0 "$target"
echo "Installed SC4J and the SCR module under build/sc4j."
