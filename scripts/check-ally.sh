#!/bin/bash
set -euo pipefail
caller="$PWD"
cd "$(dirname "$0")/../build/sc4j"
root=SC4J-0.3.0
cp_lib="$root/runtime/lib/*:$root/mods/scr.jar"
mkdir -p check-classes
javac -J-XX:ActiveProcessorCount=2 --release 25 -proc:none -cp "$cp_lib" -d check-classes ../../scripts/{LocalLanGuest,AllyStarts,AllyStyle,AllyEconomy,AllyBuild,AllyIntel,AllyRecon,AllyWatch,AllyPings,AllyLocations,AllyPosts,AllyMarch,AllyRoutes,AllyOperation,AllyEscape,AllyWithdrawal,AllyRetreat,AllyCounter,AllyFlank,AllyMines,AllyExpansion,AllyAdvisor,AllyTactics,AllyHost,AllyRadio,AllyMind,AllyChat,AllyBenchmark,AllyMatches,CheckAlly,SupportCheck,AdvisorCheck,ExpansionCheck,ExpansionTrial,MineCheck,CounterCheck,CounterTrial,FlankCheck,RetreatCheck,RetreatTrial,EscapeCheck,ArrivalCheck,RouteCheck,CouncilCheck,WarningCheck,CheckWaves,PingInputCheck,PingMapCheck,PingCheck}.java
run_check() {
    "$root/java/bin/java" -Djava.awt.headless=true "-Dvesper.maps=$PWD/../../maps" -XX:ActiveProcessorCount=2 -Xmx768m -cp "check-classes:$cp_lib" "$@"
}
if [[ ${1:-} == --retreat-only || ${1:-} == --counter-only || ${1:-} == --expansion-only ]]; then
    run_check SupportCheck "$@"
    exit
fi
if [[ ${1:-} == --warnings ]]; then
    shift
    files=()
    for path in "$@"; do
        [[ "$path" = /* ]] || path="$caller/$path"
        files+=("$path")
    done
    if (( $# == 0 )); then echo 'Provide at least one Top vs Bottom replay.' >&2; exit 2; fi
    run_check CheckWaves "${files[@]}" 2>&1 | tee "warnings-$(date +%Y%m%d-%H%M%S).log"
    exit
fi
{ run_check CheckAlly "$@" && run_check SupportCheck "$@"; } 2>&1 | tee "check-$(date +%Y%m%d-%H%M%S).log"
