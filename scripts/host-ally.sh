#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../build/sc4j"
root=SC4J-0.3.0
cp_lib="$root/runtime/lib/*:$root/mods/scr.jar"
mkdir -p host-classes
javac -J-XX:ActiveProcessorCount=2 --release 25 -proc:none -cp "$cp_lib" -d host-classes ../../scripts/{LocalLanGuest,AllyStarts,AllyStyle,AllyEconomy,AllyBuild,AllyIntel,AllyRecon,AllyWatch,AllyPings,AllyLocations,AllyPosts,AllyMarch,AllyRoutes,AllyOperation,AllyEscape,AllyWithdrawal,AllyRetreat,AllyCounter,AllyFlank,AllyMines,AllyExpansion,AllyAdvisor,AllyTactics,AllyHost,AllyRadio,AllyMind,AllyChat}.java
log="host-$(date +%Y%m%d-%H%M%S).log"
status=0
/usr/bin/caffeinate -i "$root/java/bin/java" -Djava.awt.headless=true "-Dvesper.maps=$PWD/../../maps" -XX:ActiveProcessorCount=3 -Xms384m -Xmx768m -XX:CICompilerCount=2 \
    "-Xlog:gc,safepoint:file=${log%.log}.jvm.log:time,uptime,level" -cp "host-classes:$cp_lib" AllyHost "$@" | tee "$log" || status=$?
# The host emits its own saved replay path on exit, including interrupted games. Analyze it after leaving LAN.
replay=$(sed -n 's/^[0-9:]* MATCH_REPLAY //p' "$log" | tail -n 1)
if [[ -n "$replay" && "$replay" == "$PWD/matches/Vesper-"*.rep && -f "$replay" ]]; then
    echo "Preparing replay review"
    ../../scripts/review-match.sh "$replay"
fi
exit "$status"
