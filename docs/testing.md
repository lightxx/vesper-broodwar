# Testing and match review

[Back to Vesper](../README.md) · [Maps](maps.md) · [Roadmap](roadmap.md)

Run these commands from the repository root after installing the runtime. Headless checks use local game data. They do not advertise a lobby, open a game window or require model access unless you explicitly add `--model-chat`.

## Leading a squad

Run the first command for local checks. The second also exercises the signed-in conversation worker with a synthetic English and German exchange.

```sh
./scripts/check-ally.sh --coordination-only
./scripts/check-ally.sh --coordination-only --model-chat
```

| Check | What it verifies |
| --- | --- |
| [ConversationCheck](../scripts/ConversationCheck.py) | Separate audiences, confirmed replies, bounded history, valid site references and a launch tied to the latest message. |
| [TargetCheck](../scripts/TargetCheck.java) | Visibility, detection, network colors, stale reports, owner conflicts and repeated marks on both maps. |
| [CoordinationCheck](../scripts/CoordinationCheck.java) | A delayed worker, a second player's ping, private hold, cancellation, stale orders and the exact message returned to the worker. |
| [LeadCheck](../scripts/LeadCheck.java) | Scout dispatch, attack authorization, countdown delivery, defense, interrupted movement, late orders, target loss, arrival and regroup. |

In four offline runs, an Observer scouted a real depot and a synthetic force of 18 Scouts or Dragoons rallied against idle opponents. All four columns reached the target with at least eight fighters held back. Observed times below run from the move-out call to the majority arrival report. They can vary with traffic and the units selected.

| Map | Squad | Estimated | Observed |
| --- | --- | ---: | ---: |
| The Glass Road | Scouts | 43 s | 42 s |
| The Glass Road | Dragoons | 67 s | 96 s |
| The Sunken Crown | Scouts | 55 s | 54 s |
| The Sunken Crown | Dragoons | 60 s | 62 s |

The Dragoons on The Glass Road reported a delay before arrival. The tests exercise SC4J movement and order handling. They do not measure win rate, human reaction time or how the native client displays a ping. The optional model check may vary across runs. All published dialogue fixtures are synthetic.

## Economic containment

The paired test uses two starts per map at Fastest. Vesper plays center Protoss with Terran and Zerg computer allies against one computer opponent of each race. Each control uses the previous defensive policy. Each treatment uses the same resolved seed, map, races and seat assignments with containment enabled. No human requests or simulated agreements were injected. Each game stops on Vesper’s result or at 100,000 frames (70 minutes). A game that reaches the limit without a result stays unresolved.

| Map and seed | Previous defense | With containment | Arrivals / launches | Checkpoint | Enemy minerals Δ |
| --- | --- | --- | ---: | ---: | ---: |
| Glass Road 1046 | Win 38:15 | Win 47:27 | 0 / 0 | 38:08 | +11,236 |
| Glass Road 2114 | Win 46:13 | Loss 56:46 | 0 / 1 | 46:12 | +28,796 |
| Sunken Crown 1123 | Unresolved 70:00 | Win 58:39 | 1 / 4 | 58:37 | -16 |
| Sunken Crown 2021 | Unresolved 70:00 | Unresolved 70:00 | 0 / 2 | 69:53 | +24 |

Vesper reached the objective on 1 of 7 raids. Across all launches, 34 of 36 assigned fighters made it back to the home rally. The same unit can participate in more than one mission. The other missions ended early because of home pressure or newly observed defenses. This is a conservative first pass. The four games show a longer pace, but they do not establish reliable economic denial on The Glass Road.

**Who got the workers?** On Crown 1123, four Scouts reached tile 169,60 at 17:57. The target lost 14 SCVs during the mission. A separate replay inspection found all 14 deaths within twelve tiles of the mine. The Terran ally was the last attacker on ten. Vesper was the last attacker on four, and her Scouts gained four kills on those exact frames. All four Scouts made it home by 18:41. The opposing team gathered 5,300 minerals in the next two-minute window versus 5,732 in the control. Other battles contributed to that difference.

**What changed during tuning?** Early scouting sometimes triggered repeated allied support. One preliminary Crown win took just 19:04 with zero worker raids. The revised build with tighter support rules won that start at 58:39. Before the third-base reserve adjustment and long ground crossing limit, Road 1046 was a win at 62:02 with only two Zealots and no Dragoons left. Road 2114 reached the 70-minute cap without a result or surviving fighters. With those adjustments Vesper lost fewer units on 1046 and was defeated outright on 2114. The reserve change trades a larger army now for fewer minerals available later.

**Match awareness.** The rolling trend assessment was added after the paired runs. Separate deterministic tests cover income changes, net losses, pausing new raids, releasing the pause and expiring stale evidence. A live model test using synthetic numbers chose a protective posture after the fighter count fell from 37 to 20, then balanced support with an air focus after a recovery from 21 to 32. The paired results cannot measure the effect of this extra check or the optional adviser.

Two subsequent 24,000-frame team runs with simulated discussion verified both replays. In the Glass Road proposal at frame 14,304, the context showed 18 to 23 fighters and 1,408 minerals gathered versus 1,432 in the preceding minute. The worker receives this summary when enabled. No human took part in these tests.

The mineral difference is the change in all three opponents’ cumulative minerals at the last shared 240-frame checkpoint. Negative values mean the opponents gathered less with containment. Each replay was checked against the live unit and resource checksums every frame, the final random state and technology events. Four pairs cannot establish a win rate or isolate the effect of worker attacks. Scouting, Scout production, support commitments and computer decisions can all diverge. These starts also informed tuning, so treat this as a regression check.

**What counts as a raid.** A launch assigns a fixed squad. Arrival requires at least two of those fighters within ten tiles of the objective. A recall is an order. A return requires a survivor to reach within ten tiles of the home rally. The benchmark separately records the target player’s worker and depot losses anywhere on the map from launch to recall, or game end. Those losses have no killer attribution and never enter Vesper’s decisions.

**Controlled checks.** Synthetic sightings cover the twelve starting locations and 26 expansion sites across these two maps. Additional cases check depleted mineral lines, clustered Hatcheries, fog, overlapping enemy defenses, reinforcement sightings and target expiry. On both maps, separate SC4J scenarios exercise a six-Dragoon attack on workers, four-Scout recalls under home pressure and on a regroup order, a travel deadline and a critical sighting immediately after a quiet planning scan. The last case must produce one proposal with rally instructions and no launch while teammates stay silent.

### Reproduce the comparison

```sh
./scripts/check-ally.sh --containment-only
for seed in 1001 2001; do
    ./scripts/benchmark-ally.sh all team "$seed" 100000 --defense --no-containment
    ./scripts/benchmark-ally.sh all team "$seed" 100000 --defense
done
```

Use the four output directories printed by those commands. Pass the two controls to `--before` and the two containment runs to `--after`.

```sh
python3 scripts/containment-report.py build/paired \
    --before "$control1" "$control2" --after "$run1" "$run2"
```

Open `build/paired/index.html` for the income curves, scouting record and replay links. Keep the original result directories in place. The report also writes `comparison.csv` and `raids.csv`. The latter includes a two-minute income comparison after each arrival when both recordings cover that window.

## Quick verification

```sh
./scripts/check-ally.sh
./scripts/benchmark-ally.sh all team 1001 18000 --defense
```

The first command exercises both real openings and controlled game states. The second runs two capped 3v3 matches with computer players filling all other seats. Open the `index.html` path printed at the end for the timelines, technology events and replays.

The initial public snapshot passed the local suite on Apple Silicon with SC4J 0.3.0. The suite reported 42 passes, including the following checks.

| Check | What it establishes |
| --- | --- |
| Lobby resolution | 200 trials per map and guest count for 800 trials total, including random and fixed race choices. |
| Opening | A Zealot reaches the requested flank. The bot trains a mixed army, mines from a second Nexus and completes Dragoon range. |
| Replay | The two 10,500-frame openings reproduced unit and resource checksums and the final random state. |
| Warnings | Simulated approaches trigger a team warning and native minimap ping. Passing groups, retreat, loss of sight and repeated warnings have separate checks. |
| Assignments | Two simulated allies mark different bridges. The Observer and ground guards reach the correct sites on both maps. Tests include ambiguous, expired and replaced pings, private reports, cancellation and emergency recall. |
| Joint attacks | Tests cover proposing, staging, vetoing an operation, a stale launch and an unanswered offer. |

The capped matches both reached 18,000 frames with verified replays. The solver chose seed 1123 on The Sunken Crown and 1046 on The Glass Road. Both results were recorded as `timeout`. The time limit ended the tests while play was still in progress.

**What the checks mean.** Sensor and assignment fixtures can place test units directly into isolated scenarios. Ordinary matches and benchmark games use the production controller and game orders. The offline scorekeeper can inspect all players for measurement. Its opponent statistics are separate from the controller’s tactical inputs.

The opening test uses a fixed initial seed of 2001 so its timing assertions are repeatable. This is a specific scenario. In alternate Crown openings, a raid diverted the first defender before the waypoint check (initial seed 314159), and both idle allies were eliminated before Dragoon range completed (1001). To investigate an alternate opening, set `JAVA_TOOL_OPTIONS=-Dvesper.fixtureSeed=314159` for the check command. A timing assertion can fail under that pressure.

## Situational banter

Run the first command for local tests on both maps. The second also sends synthetic messages and a simulated game event to the configured model. It uses account quota. Neither command opens a lobby.

```sh
./scripts/check-ally.sh --banter-only
./scripts/check-ally.sh --banter-only --model-chat
```

| Situation | Expected result |
| --- | --- |
| A quip is ready at frame 23. Four visible Mutalisks threaten the northwest ally at frame 24. | The host holds the quip until the scan, sends the warning to both allies and submits the native ping at the threatened depot on frame 24. The quip never appears. |
| A reply arrives after the warning. | It stays canceled even after the attackers leave. A separate test checks expiration in a quiet game. |
| A help request, launch decision or new danger coincides with a social reply. | The tactical message wins. A quiet request takes effect even when the acknowledgment is suppressed. |
| An English whisper follows German team chat. | A Dragoon milestone still uses German and the team’s tone. The event request includes no chat, names or coordinates. |
| A completed allied Command Center is destroyed. | The host requires shared vision, a missing previously visible depot and an increased death count. A loss becomes eligible after roughly 30 quiet seconds and expires at 75 seconds. Enemies near the lost site, a fresh raid, missing evidence or a request for quiet suppress the joke. |
| Players independently ask for quiet. | A late response or the other player’s request to resume cannot override an outstanding preference. |
| A player jokes while requesting detection. | The priority changes before the next scan. A calm team gets the confirmation and punchline. A same-scan raid gets the warning and ping first, then a short confirmation. Quiet mode and stale replies also lose the punchline. A purely social decision carrying tactical changes is rejected. |

The opt-in model checks exercise German self-deprecation, private quiet and resume requests, an English detection request and a team remark after a simulated base loss. Exact phrasing varies. The test chat transport verifies recipients and packets. Delivery and timing on two native clients still need a LAN playtest.

## Learning and patrols

```sh
./scripts/check-ally.sh --history-only
./scripts/check-ally.sh --history-only --model-chat
./scripts/check-ally.sh --history-replays
```

Tests use disposable history directories. Only the second command sends synthetic dialogue to the configured model and uses account quota. The last command simulates a separate game and plays its saved replays through the actual review program.

- **Replay eligibility.** A Crown game with two idle human seats ended in defeat at frame 18,106. The 2,400-frame partial recording was rejected. The complete recording added two measurements, and saving the same commands with a different timestamp added none. The southwest raid appeared at 7:27 and two Vesper fighters were observed nearby at 7:38. These times measure different events. A separate single-guest Road match ended at frame 11,317 and was excluded from ten-minute comparisons.
- **History and privacy.** The checks reload the ledger, change maps and seats, add one severe loss, reject a mismatched patrol record, compare later games, age out old sightings, pause and resume suggestions, remove a profile and reset the history. Another sender cannot accept a private offer. A late reply cannot restart a canceled patrol.
- **Conversation.** A live model run distinguished a question from consent, identified a request for the supporting matches, accepted extra guards in English and canceled them in German. Java generated the evidence, including the timestamps.
- **Physical patrols.** The paired trials place six Dragoons at the start and another six at frame 48. A normal patrol keeps eight at home with two near each allied natural. An accepted offer leaves six at home, preserves both ordinary patrols and moves two more to the selected main. All twelve followed a later explicit guard order to the opposite flank.

The patrol checks use staged units and ordinary SC4J movement. They measure where the units went. Whether this adjustment improves survival in live games is still open.

With the public test seed, both extra guards arrived by frame 912 on Crown NW, 936 on Crown SW and 960 on both Road flanks. From dispatch at frame 48 this took about 36 to 38 seconds at Fastest. [Learning controls and interpretation](../README.md#learn-between-games)

## Expansion escorts and strategy

```sh
./scripts/check-ally.sh --expansion-only
./scripts/check-ally.sh --expansion-only --model-chat
```

The first command runs locally. The second uses the signed-in Codex account for synthetic English and German requests and a separate strategy review. The live checks exercise a named natural on The Sunken Crown and a pinged mine on The Glass Road, then ask for status and release the escort by whisper.

**Mine selection.** The checks cover 184 mineral patches at 26 expansion sites, six on Crown and twenty on Road. Both allied flanks have routes to each site. Tests also cover fog, occupancy, ambiguous or stale marks, sender checks, private reports and cancellation before the dispatch reply arrives.

**Construction.** Seven scenarios per map use staged forces at the northwest natural, a Terran worker and enough minerals for one Command Center. The simulated ally issues normal move and build orders. SC4J runs the movement, construction, combat and cancellation. The table shows frames at Fastest, about 42 ms each. Arrival means the SCV is within four build tiles. Completion means the Command Center is ready.

| Map | SCV arrival alone | With guards | Completion alone | With guards | Guards home after handoff |
| --- | ---: | ---: | ---: | ---: | ---: |
| The Sunken Crown | 371 | 370 | 2484 | 2484 | 3504 |
| The Glass Road | 375 | 380 | 2485 | 2484 | 3552 |

All 14 trials passed. On each map, a spare Observer reached scouting range at frame 312. The four guards beat two Zerglings and stayed for the handoff. Against twelve, Vesper warned the builder and withdrew. A canceled build refunded 300 minerals. A private release and a home raid each brought the escort back. The tests verify the return of the surviving guards and Observer by position. The real two-client LAN check and construction with a Probe or Drone remain open.

**Strategy.** Two runs use the same opening on The Glass Road. An allied Observer reveals nine staged Wraiths away from home. The control uses local decisions alone. The comparison allows one review, then lets it expire. The offline test supplies a recorded preference for Dragoons and a limit of four fighters for voluntary support. The live test lets Codex choose freely.

In a live model run, Codex picked the same plan while the simulation continued. By frame 14,400 Vesper had completed **14 Dragoons and 10 Zealots** with advice, compared with **11 Dragoons and 13 Zealots** in the control. Both had two bases, 30 Probes and Psionic Storm. This checks that advice changes production. Win rate, tactical success and LAN latency need separate measurements. Other model runs can make different choices.

The suite checks that human orders and emergencies override advice, and that stale replies and unsupported choices are discarded. Search host logs for `ESCORT_START`, `ESCORT_RECALL`, `ESCORT_END` and `VESPER_ADVISOR`.

## Adapting to opponents

Run the focused checks or include synthetic English and German conversations through the configured model. The latter uses the host’s Codex account.

```sh
./scripts/check-ally.sh --counter-only
./scripts/check-ally.sh --counter-only --model-chat
```

[Ten controlled openings](../scripts/CounterTrial.java) start from the normal economy on each map. Other players are idle. At frame 6,880 the fixture places a friendly Observer and either six Mutalisks, one Dark Templar, or a lone Mutalisk with an enemy Observer. The game supplies shared vision and detection. Vesper must mine, build and train everything herself. Only the handoff from sightings to production changes within each threat pair. Both runs recognize the threat. Counts are completed units at frame 15,600.

| Map and sighting | Milestone after placement, control → adaptive | Completed units, control → adaptive | Minerals gathered, control → adaptive | Gas gathered, control → adaptive |
| --- | --- | --- | ---: | ---: |
| The Glass Road, Mutalisks | 10th Dragoon in 166.7 → 166.7 s | 11 → 16 Dragoons | 11,626 → 11,610 | 3,272 → 3,280 |
| The Sunken Crown, Mutalisks | 10th Dragoon in 158.6 → 133.8 s | 13 → 20 Dragoons | 11,122 → 11,162 | 3,464 → 3,472 |
| The Glass Road, Dark Templar | First Observer in 140.2 → 117.1 s | 2 → 3 Observers | 11,682 → 11,658 | 3,304 → 3,296 |
| The Sunken Crown, Dark Templar | First Observer in 152.7 → 150.0 s | 2 → 3 Observers | 11,122 → 11,226 | 3,496 → 3,496 |

The controller recognized each threat 56 frames after placement, about 2.4 seconds at Fastest. The lone Mutalisk and unarmed Observer triggered neither response. All ten openings finished with 30 Probes, at least two Nexuses and a powered Photon Cannon near each occupied mineral line. There are tradeoffs. On The Sunken Crown the anti-air response delayed the first Observer by 15.8 seconds. On The Glass Road the detection response delayed the tenth Dragoon by 22.8 seconds. One seed per map cannot establish a typical outcome.

[Evidence and radio tests](../scripts/CounterCheck.java) cover separate opponents, sight gaps, repeated raids, expiration, mixed threats, human overrides, delayed replies and private requests. [Route tests](../scripts/FlankCheck.java) use controlled sightings of siege lines and approaching transports, including isolated tanks, a passing transport and visible anti-air. On both maps two Scouts turned and engaged the tanks through actual SC4J orders. The tests do not establish that the approach wins a fight. A real game with two native clients remains the next check.

For a separate 3v3 comparison against computer players, run the following command.

```sh
./scripts/benchmark-ally.sh all team 2001 88000 --defense
```

We ran that setup on the preceding revision (`3f30853`) and again with adaptive play. Both versions used the same starting positions, races and computer players. Vesper had two computer allies and received no chat instructions.

| Map | Resolved seed | Step 3 | Step 4 |
| --- | ---: | --- | --- |
| The Glass Road | 2114 | Lost at 51:23 | Won at 46:13 |
| The Sunken Crown | 2021 | Unresolved at 61:36 | Unresolved at 61:36 |

Both new runs responded to detected cloaked attackers and fielded a third Observer. The team results were mixed. On The Sunken Crown the previous version still had three Zealots, five Dragoons, two Scouts and two High Templars at the cap. The new version had none left. Neither had gathered additional minerals in the last 39 minutes. The time limit ended both games without a winner.

All four replays matched their recorded unit and resource checksums. These two scenarios show how play can change. They cannot establish a win rate or isolate the effect of one Observer. The controlled openings above isolate the production decision.

## Retreat cover

Eight headless pursuit trials used the same forces on each map. Eight allied Marines ran across a narrow bridge while ten enemy Zerglings pursued them. Vesper had six Dragoons nearby and ten Zealots at home. The control kept the defensive controller running with just the rearguard disabled. The fixture placed units and issued the initial Marine and Zergling orders. Vesper selected and commanded her own units through the ordinary SC4J turn buffer.

Each pair below shows **Marines reaching safety out of eight / Vesper fighters lost**. The second number counts losses across all 16 of Vesper’s fighters, including the trip home.

| Map | No cover | Automatic | Early request | Request delayed 3 s |
| --- | ---: | ---: | ---: | ---: |
| The Glass Road, north bridge | 0 / 0 | 7 / 2 | 7 / 2 | 7 / 2 |
| The Sunken Crown, northwest bridge | 2 / 0 | 4 / 1 | 8 / 2 | 7 / 2 |

The early request entered the controller on frame 24. The delayed request arrived on frame 96, about three seconds later at Fastest. Both used synthetic decisions to isolate response timing. The automatic response began on frame 120 on The Glass Road and frame 168 on The Sunken Crown. In the Crown fixture, calling early saved four more Marines than waiting for automatic detection.

All surviving Marines finished within seven tiles of shelter. The test also checked the surviving guards’ return to the home rally. Stopping at the all-clear would have missed casualties on the way back. Each trial ran for 1,920 frames, about 81 seconds at Fastest. These are repeatable scenarios, not a forecast of results against every army or a measurement of live chat latency.

The terrain checks cover all 36 directions across the 18 bridges, ramps, an open route and blocked terrain. Other checks cover an ordinary rally, parallel enemy movement, loss of vision, an unrelated loss, a raid at home, a teammate trying to cancel someone else’s cover, private replies and stale decisions. The live chat check uses synthetic English and German messages with the configured model.

Run the retreat suite from the checkout root.

```sh
./scripts/check-ally.sh --retreat-only
./scripts/check-ally.sh --retreat-only --model-chat
```

The second command can use the host’s Codex account quota. In a host log, compare `COVER_START`, `COVER_END` and `OP_RETURN` to distinguish dispatch, withdrawal and actual return. The next LAN check should test a real retreat on each map, including a split army and two players asking for help at once.

[Pursuit trials](../scripts/RetreatTrial.java) · [Terrain tests](../scripts/EscapeCheck.java) · [Sensor and radio tests](../scripts/RetreatCheck.java)

## Coordinated arrivals

The controlled test moves two groups of three units toward the same friendly start in SC4J. First they leave together. Then the faster group waits for the estimated difference in travel time, rounded up to the next tactical scan. The test measures when two of the three units actually enter an eight-tile radius. It samples every frame for the comparison and separately checks the controller’s 24-frame arrival sampling.

| Map | Groups | Simultaneous departure | Timed departure |
| --- | --- | ---: | ---: |
| The Glass Road | Dragoons and Scouts | 14.45 s | 0.34 s |
| The Sunken Crown | Dragoons and Scouts | 18.48 s | 0.34 s |
| The Glass Road | Carriers and Scouts | 13.57 s | 0.55 s |
| The Sunken Crown | Carriers and Scouts | 9.32 s | 0.76 s |

The times are **arrival gaps** at Fastest, using 42 ms per frame. Carriers appear only in the timing fixture. The comparison isolates movement on clear routes. It cannot establish how closely three armies will arrive in combat.

The operation checks cover independent readiness, a late ally, a retracted signal, a stale launch, silence, a disappearing target, a stalled march, a raid at home, a failed timing announcement, cancellation and both native ping coordinates. A one-guest fixture verifies missing sight, a late observed arrival and an independently tracked return. The optional model check sends English and German messages from different simulated players. It includes a go-ahead that must be refused.

For live review, look for `OP_TIMING`, `OP_ARRIVAL`, `OP_SPREAD`, `OP_END` and `OP_RETURN` in the host log. Seat 0 is Vesper, seats 1 and 2 are the flanks. Match the operation ID across events. An observed arrival requires a majority of the tracked column within eight tiles. Vesper counts her surviving strike force. The team spread is only available when every participating column has been seen arriving. An absent observation remains unknown.

Two capped 3v3 trials used computer teammates on The Glass Road (2114) and The Sunken Crown (2021). Each replay verified through 38,000 frames. The harness simulated agreement, individual readiness and the final go. Computer allies kept control of their own movements. Vesper called off the first attack on each map as the force thinned and regrouped. Neither trial established a full team arrival spread or a match winner.

Reproduce with `./scripts/check-ally.sh` and `./scripts/benchmark-ally.sh all team 2001 38000 --discuss`. Add `--model-chat` to the check command to exercise the external conversation worker. The next LAN test should confirm that two native clients see both pings, can each report a delay and can follow the timing call under real network conditions.

## More matchups

```sh
./scripts/benchmark-ally.sh road terran 1001 64000
./scripts/benchmark-ally.sh all all sweep 64000
./scripts/benchmark-ally.sh all pair 1001 64000
./scripts/benchmark-ally.sh all team 2001 100000 --defense
./scripts/benchmark-ally.sh road team 2001 100000 --discuss
./scripts/benchmark-ally.sh crown team 2001 100000 --plan=research
```

The arguments are map, opponent lineup, initial seed or `sweep`, and frame limit. The benchmark defaults to the aggressive build. Use `--defense` to exercise the default LAN style.

- `crown`, `road` or `all` selects the maps.
- `terran`, `protoss`, `zerg` or `all` selects 1v1 opponents. A sweep covers the five opposing starts for each selected race and map.
- `team` puts a Terran and a Zerg computer on Vesper’s flanks against one opponent of each race. `pair` tests Vesper alone against each two-race combination.
- The seed argument starts a search for a valid layout. The selected seed can be higher. The frame limit can be 4,800 through 1,000,000. At Fastest, 240 frames take about 10.08 seconds of game time.
- `--discuss` simulates agreement and a launch order. `--plan=air`, `--plan=antiair`, `--plan=research`, `--plan=detection` and `--plan=prepare` exercise specific priorities. These options enable defensive play.
- Each run creates a directory under `build/sc4j/arena/`. The report links to its CSV files and replays. A failed replay check warrants investigation before relying on a result.

## Earlier computer-only trials

These are development measurements from earlier builds, included for context. They are small, selected test sets. Changes to Vesper or SC4J can change the outcomes. No human matches are included.

| Experiment | Outcome | Data |
| --- | --- | --- |
| Aggressive 1v1 sweep | 28 wins in 30 games. Both losses came against Protoss. | [Full-strength trials](results/full-strength.csv) |
| Aggressive 3v3 | 2 wins in 2 games with computer teammates. | [Same table, team rows](results/full-strength.csv) |
| Solo against two opponents | 4 wins in 12 games. Across the eight losses, the median time from the first distress call to losing ten more Probes was about 25 seconds. | [Pressure trials](results/pressure.csv) |

In the first CSV, opening milestones are frame numbers. `mining2` requires a loaded Probe returning to the expansion. The pressure CSV uses `pt`, `pz` and `tz` for race pairs. Loss intervals start at the help call. A value of `-1` means the event was absent.

A later defensive series tested more of the tech tree in 3v3. Unit counts include replacements, and Storm counts measure actual casts.

| Map | Selected seed | Priority | Result | Fastest time | Observers | High Templars | Scouts | Storms |
| --- | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| The Glass Road | 1046 | Air | Win | 63:40 | 7 | 5 | 19 | 7 |
| The Glass Road | 2114 | Automatic | Loss | 51:23 | 7 | 7 | 9 | 10 |
| The Sunken Crown | 1123 | Automatic | Win | 22:57 | 2 | 2 | 5 | 0 |
| The Sunken Crown | 2021 | Research | Win | 41:45 | 4 | 3 | 4 | 0 |

All four completed Storm research. Both Crown games ended with zero casts. Having the technology and finding a safe opportunity to use it are separate outcomes.

## Live chat and LAN checks

`./scripts/check-ally.sh --model-chat` sends synthetic conversation tests and a strategy review through the host’s configured Codex CLI. It can use account quota and is sensitive to model availability and interpretation. See the [chat privacy notes](../README.md#what-leaves-the-machine) before running it.

The remaining native-client test needs two people on the LAN. Let each mark a different bridge, ask Vesper to identify the location and then request separate assignments. Check that the right player gets each private reply, that both clients see a team warning ping and that canceling one assignment leaves the other active. Repeat on the second map.

## Review a match

The host attempts to write a replay to `build/sc4j/matches/` and start the review after leaving the match. A force quit or crash may prevent a save. To review a local replay or re-evaluate a Top vs Bottom replay for warnings, use the commands below with your own file path.

```sh
./scripts/review-match.sh "path/to/match.rep"
./scripts/check-ally.sh --warnings "path/to/match.rep"
```

The Markdown review appears under `build/sc4j/reviews/`. Look for worker losses, supply blocks, idle resources and changes in army size. The selected loss windows identify moments to inspect. The numbers alone cannot explain a teammate’s intent.

Open the **interactive debrief** linked at the top of the Markdown report in a recent browser. The HTML works offline. Vesper generates it after playback of a supported Fastest Top vs Bottom recording on The Glass Road or The Sunken Crown, with Vesper in the middle home seat. Other supported replays still get a Markdown review.

1. Choose a numbered turning point. Use the timestamps beneath it to compare an order, a worker loss and the first observed backup. The review can pick up to three moments, with one suggested change to try at each. A short opening may have none.
2. Switch from **Vesper’s view** to **Full replay** without moving the clock. The map uses Vesper’s sight, including shared vision and detection. Full replay adds unseen units and opponent scores. The timeline, event log and explanations always include hindsight.
3. Drag the timeline or use the arrow keys to step five seconds. Press Space to play or pause. Hover over the map or click to pin local counts. Use the event filters and previous or next buttons to follow signals, fights or movement. The table and home economy chart follow the cursor.

The HTML uses starting sectors instead of player names and omits chat. Treat both files as private. The Markdown can contain names and the interactive map describes the entire match. No model calls, history imports or live game commands are needed to create or open a debrief.

### What the timestamps mean

SC4J plays through the recorded commands at 42 ms per frame. The report samples positions and scores at frame zero, every 24 frames (about one second) and at the end. Between samples the map holds the previous position. The replay clock on a signal can therefore be ahead of the displayed snapshot. A fighter can enter and leave an area between samples. Starting terrain, resource footprints and possible starts remain visible for orientation. The map omits cargo, subunits and interceptors.

- **Signals** include recorded allied pings and selected group attack-moves toward an allied main. A qualifying order requires a same-turn selection of 2–12 IDs. Repeated orders on a flank collapse into one entry until a 30-second gap. A unique local host log matching map, seed and replay path can add recognized warnings, help requests and plans. Missing, mismatched and ambiguous logs leave the replay measurements intact. An announcement cannot establish that an ally received the message.
- **Backup** requires two of Vesper’s Zealots, Dragoons or Scouts observed within 18 tiles of the starting point. The review does not track those units back to a selection. The map inspector uses a 12-tile radius and positions rounded to tiles. A battle marker gives a nearby contact for orientation. Losses, kills and buildings destroyed cover the whole map.
- **Turning points** favor sustained threats near allied bases, a coordinated push and heavy losses in roughly 30 seconds. The loss ranking weights lost workers and buildings twice. A second completed depot can also be a production Hatchery. The alternatives are rule-based hypotheses.
- **Incomplete** covers unresolved results, departures, interrupted playback, unknown commands and reports that reach the 48 MB sample limit. The timeline excludes casualty bars and coaching after the first departure to avoid interpreting cleanup as combat. Replaying a recording locally cannot establish whether the original clients stayed in sync.

### Debrief checks

```sh
./scripts/check-ally.sh --debrief-only
```

This separate test needs a recent Node.js release (22 or later) for the JavaScript assertions. Normal reviews need no Node installation. The check creates a disposable Crown match, a partial recording and a second save of the complete game. It runs the review and history checks in isolation. Synthetic command streams and host logs exercise pings, warnings, group orders, private text, ambiguous matches and malformed input. Additional cases check a gradually growing attack and a push with allied units present at the wrong base.

In the complete fixture, both simulated guests stay idle. Vesper stops issuing orders after they are defeated, and the simulation continues until the computer team wins. This tests the review pipeline. It cannot measure team strength.

| Replay frame | Fastest | Evidence at the southwest base |
| --- | --- | --- |
| 10,633 | 7:26 | A group attack-move targeted the area. |
| 10,656 | 7:27 | Three of five enemy fighters nearby were visible to Vesper. |
| 10,896 | 7:37 | The first worker loss appeared in the southwest player’s score. |
| 10,920 | 7:38 | The first sample with at least two Vesper fighters nearby followed the loss. |

The 2,400-frame partial save has no winner and no selected turning point. A duplicate save contributes no extra history rows. The public fixtures are generated locally from the game installation. No recorded player sessions are needed.

## Troubleshooting

- **Compilation fails.** Check `javac -version` and the installer output. The bundled Java runs the controller. An external JDK compiles it.
- **No lobby appears.** Wait for the warm-up to finish. Check local network permissions, client isolation and UDP 6118. Make sure another host is not using the port.
- **The game pauses while waiting for Vesper.** Compare `SLOW` entries in `build/sc4j/host-*.log` against the matching JVM log. A long pause and a synchronization mismatch are different issues.
- **No reply.** Check that live chat is enabled, the CLI is signed in, the model is available and the message mentions Vesper or is a whisper. Slow requests can expire. Local defense continues.
- **Unexpected starting positions or map error.** Verify the [scenario checksums](maps.md#release-checksums). The host validates the six start markers, and the controller relies on the original terrain and resources.
