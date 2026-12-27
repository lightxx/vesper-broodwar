#!/bin/bash
# Manage only Vesper's opt-in history. Original replays and reviews are independent.
set -euo pipefail
cd "$(dirname "$0")/.."
classes=$(mktemp -d "${TMPDIR:-/tmp}/vesper-history.XXXXXX")
trap 'rm -rf "$classes"' EXIT
javac -J-XX:ActiveProcessorCount=2 --release 25 -proc:none -d "$classes" scripts/{AllyHistory,HistoryReport}.java
if [[ $# == 1 && "$1" == report ]]; then
    build/sc4j/SC4J-0.3.0/java/bin/java -cp "$classes" HistoryReport
    exit
fi
build/sc4j/SC4J-0.3.0/java/bin/java -cp "$classes" AllyHistory "$@"
