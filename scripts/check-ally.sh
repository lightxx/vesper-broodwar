#!/bin/bash
set -euo pipefail
caller="$PWD"
cd "$(dirname "$0")/../build/sc4j"
root=SC4J-0.3.0
cp_lib="$root/runtime/lib/*:$root/mods/scr.jar"
mkdir -p check-classes
javac -J-XX:ActiveProcessorCount=2 --release 25 -proc:none -cp "$cp_lib" -d check-classes ../../scripts/{LocalLanGuest,AllyStarts,AllyStyle,AllyEconomy,AllyBuild,AllyIntel,AllyContainment,AllyRaid,AllyProgress,AllyRecon,AllyWatch,AllyPings,AllyTargets,AllyCoordination,AllyLead,AllyLocations,AllyPosts,AllyMarch,AllyRoutes,AllyOperation,AllyEscape,AllyWithdrawal,AllyRetreat,AllyCounter,AllyFlank,AllyMines,AllyExpansion,AllyAdvisor,AllyHistory,AllyLearning,AllyTactics,AllyHost,AllyRadio,AllyMind,AllyBanter,AllyChat,AllyBenchmark,AllyMatches,CheckAlly,BanterCheck,VoiceCheck,SupportCheck,ContainmentCheck,RaidCheck,PatrolCheck,HistoryCheck,HistoryReplayCheck,HistoryReport,ReviewMatch,MatchDebrief,DebriefTrace,DebriefSignals,SignalCheck,MatchEvidence,AdvisorCheck,ExpansionCheck,ExpansionTrial,MineCheck,CounterCheck,CounterTrial,FlankCheck,RetreatCheck,RetreatTrial,EscapeCheck,ArrivalCheck,RouteCheck,CouncilCheck,WarningCheck,CheckWaves,PingInputCheck,PingMapCheck,PingCheck,TargetCheck,LeadCheck,CoordinationCheck}.java
run_check() {
    "$root/java/bin/java" -Djava.awt.headless=true "-Dvesper.maps=$PWD/../../maps" -XX:ActiveProcessorCount=2 -Xmx768m -cp "check-classes:$cp_lib" "$@"
}
if [[ ${1:-} == --coordination-only || $# == 0 ]]; then
    python3 -B ../../scripts/ConversationCheck.py
    run_check TargetCheck
    run_check CoordinationCheck "$@"
    run_check LeadCheck
    if [[ ${1:-} == --coordination-only ]]; then exit 0; fi
fi
if [[ ${1:-} == --history-replays || ${1:-} == --debrief-only ]]; then
    # Exercise a separate, throwaway copy of the complete replay-to-ledger path.
    scratch=$(mktemp -d "$PWD/history-check.XXXXXX")
    trap 'rm -rf "$scratch"' EXIT
    run_check HistoryReplayCheck "$scratch"
    ln -s "$PWD/../../maps" "$scratch/maps"
    ln -s "$PWD/../../scripts" "$scratch/scripts"
    runtime="$PWD/$root/java/bin/java"
    libs="$PWD/check-classes:$PWD/$root/runtime/lib/*:$PWD/$root/mods/scr.jar"
    (
        cd "$scratch"
        for replay in partial complete resaved; do
            "$runtime" -Djava.awt.headless=true -XX:ActiveProcessorCount=2 -Xmx768m -cp "$libs" \
                ReviewMatch "$replay.rep" --learn | tee "$replay.txt"
        done
        grep -q '^History skipped. Incomplete' partial.txt
        grep -q '^History saved ' complete.txt
        grep -q '^History skipped duplicate' resaved.txt
        [[ $(wc -l <build/sc4j/history/matches.tsv) == 3 ]]
        echo "PASS one complete match, two guest rows, partial and duplicate ignored"
        if [[ ${1:-} == --debrief-only ]]; then
            "$runtime" -Djava.awt.headless=true -XX:ActiveProcessorCount=2 -Xmx768m -cp "$libs" SignalCheck complete.rep
            node scripts/debrief-check.mjs build/sc4j/reviews/complete-*.html build/sc4j/reviews/partial-*.html
        fi
    )
    exit
fi
if [[ ${1:-} == --containment-only || ${1:-} == --banter-only || ${1:-} == --history-only || ${1:-} == --retreat-only || ${1:-} == --counter-only || ${1:-} == --expansion-only ]]; then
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
