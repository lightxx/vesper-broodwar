#!/bin/bash
# Replay one local match offline, from any working directory.
set -euo pipefail
if [[ $# -lt 1 || $# -gt 3 || ( $# -gt 1 && ${2:-} != --learn ) || ! -f "$1" || ! -r "$1" ]]; then
    echo "Run $0 'path to a readable local .rep file' [--learn]" >&2
    exit 2
fi
input=$1
shift
[[ "$input" == /* ]] || input="$PWD/$input"
cd "$(dirname "$0")/.."
sc4j=build/sc4j/SC4J-0.3.0
libs="$sc4j/runtime/lib/*:$sc4j/mods/scr.jar"
classes=$(mktemp -d "${TMPDIR:-/tmp}/sc4j-review.XXXXXX")
trap 'rm -rf "$classes"' EXIT
nice -n 15 javac -J-XX:ActiveProcessorCount=2 --release 25 -proc:none -cp "$libs" -d "$classes" scripts/{ReviewMatch,MatchDebrief,DebriefTrace,DebriefSignals,MatchEvidence,AllyHistory,AllyStarts}.java
nice -n 15 "$sc4j/java/bin/java" -Djava.awt.headless=true -XX:ActiveProcessorCount=2 -Xmx768m \
    -cp "$classes:$libs" ReviewMatch "$input" "$@"
