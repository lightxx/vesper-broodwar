#!/bin/bash
# Offline Melee or Top vs Bottom using the built-in Computer. See docs/testing.md.
set -euo pipefail
cd "$(dirname "$0")/.."
root=build/sc4j/SC4J-0.3.0
cp_lib="$root/runtime/lib/*:$root/mods/scr.jar"
mkdir -p build/sc4j/arena
out=$(mktemp -d "build/sc4j/arena/$(date +%Y%m%d-%H%M%S).XXXXXX")
echo "Results and replays in $out"
mkdir "$out/classes"
nice -n 10 javac -J-XX:ActiveProcessorCount=2 --release 25 -proc:none -cp "$cp_lib" -d "$out/classes" \
    scripts/{LocalLanGuest,AllyHost,AllyRadio,AllyMind,AllyBanter,AllyChat,AllyMatches,AllyStarts,AllyStyle,AllyEconomy,AllyBuild,AllyIntel,AllyContainment,AllyRaid,AllyProgress,AllyRecon,AllyWatch,AllyPings,AllyTargets,AllyCoordination,AllyLead,AllyLocations,AllyPosts,AllyMarch,AllyRoutes,AllyOperation,AllyEscape,AllyWithdrawal,AllyRetreat,AllyCounter,AllyFlank,AllyMines,AllyExpansion,AllyAdvisor,AllyHistory,AllyLearning,AllyTactics,AllyBenchmark}.java
nice -n 10 "$root/java/bin/java" -Djava.awt.headless=true -XX:ActiveProcessorCount=2 -Xmx768m \
    -cp "$out/classes:$cp_lib" AllyBenchmark "$out" "$@" 2>&1 | tee "$out/log.txt"
python3 -B scripts/ally-report.py "$out"
echo "Report saved to $out/index.html"
