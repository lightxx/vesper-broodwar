#!/bin/sh
# Run the local guest alongside Blizzard's host on this Mac.
set -eu
cd "$(dirname "$0")/../build/sc4j/SC4J-0.3.0"
export SC4J_RUNTIME_OPTS="-Dsc4j.lanJoinPort=6118"
exec ./runtime/bin/sc4j-runtime --install "$PWD" --mod "$PWD/mods/scr.jar" \
  --language en --no-port-mapping -- --window 1024x640 --no-grab
