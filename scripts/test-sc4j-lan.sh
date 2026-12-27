#!/bin/sh
# Usage: scripts/test-sc4j-lan.sh 'LocalName' '(2)Bottleneck.scm'
# Host a Top vs Bottom LAN game on the same Mac, then start this guest.
set -eu
if [ "$#" -ne 2 ]; then
    echo "Usage: $0 'lobby-name' 'installed-map-filename'" >&2
    exit 2
fi
cd "$(dirname "$0")/../build/sc4j"
root=SC4J-0.3.0
classpath="$root/runtime/lib/*:$root/mods/scr.jar"
mkdir -p test-classes
javac --release 25 -proc:none -cp "$classpath" -d test-classes ../../scripts/LocalLanGuest.java
exec "$root/java/bin/java" -cp "test-classes:$classpath" LocalLanGuest "$1" "$2"
