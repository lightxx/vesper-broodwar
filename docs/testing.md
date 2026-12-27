# Testing and match review

[Back to Vesper](../README.md) · [Maps](maps.md) · [Roadmap](roadmap.md)

Run these commands from the repository root after installing the runtime. Headless checks use local game data. They do not advertise a lobby, open a game window or require model access unless you explicitly add `--model-chat`.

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
- `--discuss` simulates agreement and a launch order. `--plan=air`, `--plan=research`, `--plan=detection` and `--plan=prepare` exercise specific priorities. These options enable defensive play.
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

`./scripts/check-ally.sh --model-chat` sends synthetic conversation tests through the host’s configured Codex CLI. It can use account quota and is sensitive to model availability and interpretation. See the [chat privacy notes](../README.md#what-leaves-the-machine) before running it.

The remaining native-client test needs two people on the LAN. Let each mark a different bridge, ask Vesper to identify the location and then request separate assignments. Check that the right player gets each private reply, that both clients see a team warning ping and that canceling one assignment leaves the other active. Repeat on the second map.

## Review a match

The host attempts to write a replay to `build/sc4j/matches/` and start the review after leaving the match. A force quit or crash may prevent a save. To review a local replay or re-evaluate a Top vs Bottom replay for warnings, use the commands below with your own file path.

```sh
./scripts/review-match.sh "path/to/match.rep"
./scripts/check-ally.sh --warnings "path/to/match.rep"
```

The Markdown review appears under `build/sc4j/reviews/`. Look for worker losses, supply blocks, idle resources and changes in army size. The selected loss windows identify moments to inspect. The numbers alone cannot explain a teammate’s intent.

## Troubleshooting

- **Compilation fails.** Check `javac -version` and the installer output. The bundled Java runs the controller. An external JDK compiles it.
- **No lobby appears.** Wait for the warm-up to finish. Check local network permissions, client isolation and UDP 6118. Make sure another host is not using the port.
- **The game pauses while waiting for Vesper.** Compare `SLOW` entries in `build/sc4j/host-*.log` against the matching JVM log. A long pause and a synchronization mismatch are different issues.
- **No reply.** Check that live chat is enabled, the CLI is signed in, the model is available and the message mentions Vesper or is a whisper. Slow requests can expire. Local defense continues.
- **Unexpected starting positions or map error.** Verify the [scenario checksums](maps.md#release-checksums). The host validates the six start markers, and the controller relies on the original terrain and resources.
