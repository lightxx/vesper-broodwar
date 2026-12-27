# Two maps for adjacent starts

[Back to Vesper](../README.md) · [Test instructions](testing.md)

Both scenarios are original six-player Brood War maps at 256 × 256 tiles. The host reads them directly from this checkout. For regular play without Vesper, open the scenarios in a compatible installation using Melee or Free For All. The adjacent-start selection belongs to Vesper’s LAN host.

![Team positions on the two maps](starts.svg)

| Map | Vesper | First guest | Second guest | Bridges | Mineral fields | Geysers |
| --- | --- | --- | --- | ---: | ---: | ---: |
| [The Glass Road](../maps/%286%29The%20Glass%20Road.scx) | North | Northwest | Northeast | 10 | 202 | 28 |
| [The Sunken Crown](../maps/%286%29The%20Sunken%20Crown.scx) | West | Northwest | Southwest | 8 | 96 | 12 |

### The Glass Road

Six high desert holds overlook a trade route between abandoned refineries. The two double-gas exchanges reward control of the middle, while bridges across the tar offer alternate approaches. The northern home position gives Vesper a potential third mining site as her main runs down.

The [terrain generator](../scripts/desert/road.mjs) places the starts, ramps, crossings, resources and scenery. The [builder](../scripts/desert/make.py) checks the result, including [access to expansion sites](../scripts/desert/access.py).

### The Sunken Crown

Six raised jungle strongholds surround a flooded temple. Each main has a single ramp, nine mineral patches and a nearby expansion with seven patches. Players can cross an inlet by bridge or take a longer route through the old city. The map has less spare room for expansion than The Glass Road.

See the [terrain generator](../scripts/crown.mjs), [builder](../scripts/make.py) and [inspection routines](../scripts/inspect.mjs).

## How placement works

[AllyStarts](../scripts/AllyStarts.java) reads each scenario’s start markers and identifies the home position. Once the lobby settles, it asks SC4J’s ordinary lobby resolver to try up to 4,096 seeds. A valid layout puts Vesper between the two human seats with all opponents on the other side. With one guest, the second allied start is left empty. Seat order determines the flanks even when a reconnect changes player IDs.

The map files have no scenario triggers that force positions or grant units. Starting a match with another host can produce a different layout. Changing a map requires revisiting building placement, scouting routes and landmark checks as well as start coordinates.

## Rebuild locally

For the optional generator workflow, use Node.js 26, Python 3 and installed game data. [scripts/scm](../scripts/scm) downloads the pinned `@scm-js/cli` 0.21.0 package on first use and checks its SHA-256 digest. The generator scripts read the installation at `/Applications/StarCraft`. For map tools only, `SCMJS_STARCRAFT` can point to another game directory.

```sh
python3 -B scripts/desert/make.py
python3 -B scripts/make.py
cmp 'maps/(6)The Glass Road.scx' build/desert/road.scx
cmp 'maps/(6)The Sunken Crown.scx' build/crown.scx
```

Generated files go to `build/`. The builders check resources, terrain, crossings and routes among all 15 pairs of starts. They also test modified copies with crossings or ramps removed. A clean rebuild of both maps matched the checked-in scenarios byte for byte on the tested setup.

For the optional movement tests and interactive field guides, run the full builds. [scripts/simulate](../scripts/simulate) fetches additional pinned runner files from scmjs.dev. Full renders use local game data and may take considerably longer.

```sh
python3 -B scripts/desert/make.py --full --simulate
python3 -B scripts/make.py --full --simulate
open build/desert/atlas.html
open build/atlas.html
```

The [Jungle survey](../scripts/references.py) and [Desert survey](../scripts/desert/study.py) measure maps that are already installed locally. These optional studies are independent of the host.

## Release checksums

Verify the distributed scenarios with `shasum -a 256 maps/*.scx`.

```text
270cc7305f01febbdc74bcb31cac3bd890b68c3047797d6c126c20baac904c84  maps/(6)The Glass Road.scx
d88438912fd72f75acbbcb7577efd881f7566d9b9a5c884186236fab32bfc3ec  maps/(6)The Sunken Crown.scx
```
