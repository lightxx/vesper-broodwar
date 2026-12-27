# Vesper · A Protoss teammate for Brood War

Vesper hosts a **Top vs Bottom** game on your LAN. Join from one or two regular StarCraft clients, pick a race, and play alongside her against three computer opponents. She takes the middle base, builds her own economy and watches both flanks.

With optional live chat, you can ping a crossing and ask **“Vesper, can you keep an eye on that bridge?”** If she can spare an Observer, she sends it and reports when it arrives. If the team gets hit at home, she can recall it and tell you why.

[Host a game](#host-a-game) · [Talk to Vesper](#talk-to-vesper) · [How it works](#how-it-works) · [Maps](docs/maps.md) · [Tests and results](docs/testing.md) · [Roadmap](docs/roadmap.md)

![Adjacent starting positions on both maps. Vesper plays north on The Glass Road and west on The Sunken Crown, with one human on either side.](docs/starts.svg)

## What she does in a match

- **Builds and expands.** She trains Probes, takes gas, establishes a second mineral line and fields Zealots and Dragoons. Her defensive build develops Observers, High Templars with Psionic Storm and Scouts. A raid can interrupt research spending.
- **Looks out for the team.** When a visible group closes on a friendly base, she can alert allies and ping the threatened location. She calls for help when units from multiple opponents converge on her economy.
- **[Disrupts enemy mining](#economic-containment).** She can raid one exposed expansion, recall the same squad and discuss a joint response to a stronger opponent.
- **[Learns between games](#learn-between-games).** After several early raids on the same flank, she can privately offer an extra patrol and point to the games that led to the suggestion.
- **[Covers a new mine](#protect-an-expansion).** Ask her to scout ahead, escort your builder and stay until your defenses are ready.
- **[Takes strategic advice](#codex-strategy-advice).** An optional Codex worker can adjust production and how many fighters join your push.
- **[Adapts to opponents](#counter-enemy-strategies).** She reacts to repeated Mutalisk sightings and detected cloaked attackers, tries to flank siege tanks and guards likely drop routes.
- **[Covers a retreat](#cover-a-retreat).** She can spot a withdrawal or respond to a request. She positions a small ranged force beside the escape lane and recalls the survivors.
- **[Leads a squad](#ask-vesper-to-lead).** Ask her to pick an enemy, point out a base or change the plan in conversation. She calls a rally, keeps defenders home and reports when her column arrives.
- **Discusses a counterattack.** In defensive play with live chat, she can propose hitting a growing opponent based on scouted bases and forces. She pings the rally and checks each flank’s readiness. After a separate go-ahead she marks the target and calls timed departures.
- **[Reviews the game](docs/testing.md#review-a-match).** The host saves a replay when possible. Jump to a turning point on the battle map, compare what Vesper saw with the full replay and check whether help arrived before the first worker fell.

The core runs headlessly through [SC4J](https://github.com/fogofwarlabs/sc4j) and [its SCR module](https://github.com/fogofwarlabs/sc4j-scr). Vesper occupies her own player slot. She needs no game window, screen capture, cursor control or model calls to play.

## Set up the host

The supported setup is **Apple Silicon macOS** with a local StarCraft installation at `/Applications/StarCraft`. You also need Git, a JDK whose `javac` supports `--release 25` (tested with JDK 27), and Python 3 for benchmark reports, optional chat and strategy reviews. The installer uses the macOS command-line tools `curl`, `shasum` and `unzip`.

Clone this repository using GitHub’s **Code** menu, open the checkout in Terminal and run these commands.

```sh
javac -version
./scripts/setup-sc4j.sh
./scripts/check-ally.sh
```

The installer fetches the [SC4J 0.3.0 macOS ARM64 runtime](https://github.com/fogofwarlabs/sc4j/releases/tag/v0.3.0) and [SCR 0.3.0 module](https://github.com/fogofwarlabs/sc4j-scr/releases/tag/v0.3.0), verifies both SHA-256 digests and installs them under `build/sc4j/`. To install from an existing download, pass the directory containing `SC4J-0.3.0-macos-arm64.zip` and `scr.jar` as the script’s only argument.

The checks run simulated games locally, without advertising a lobby or contacting a model. The two maps in [maps/](maps/) are ready to use. Map generation is optional.

## Host a game

```sh
./scripts/host-ally.sh road 2
```

1. Leave Terminal running while Vesper plays a short offline warm-up. Wait for **Hosting Vesper** before looking for the game.
2. On each human client, open **Multiplayer → Brood War → Local Area Network** and join **Vesper**. The host listens on UDP 6118. Use a trusted LAN where the clients can discover one another.
3. Choose a race. When the expected guests have the map and their selections are stable for five seconds, Vesper starts the countdown.
4. Play at **Fastest**. The host window shows status and events. Use Control+C to stop the host. Stopping during a match disconnects Vesper.

| Command | Game |
| --- | --- |
| `./scripts/host-ally.sh road 2` | The Glass Road, two humans and Vesper vs three computers |
| `./scripts/host-ally.sh crown 1` | The Sunken Crown, one human and Vesper vs three computers |
| `./scripts/host-ally.sh crown 2 --live-chat` | Defensive play with optional model conversation |
| `./scripts/host-ally.sh road 2 --live-chat --banter` | Live conversation with occasional jokes and friendly teasing |
| `./scripts/host-ally.sh road 2 --live-chat --advisor` | Defensive play with conversation and strategic reviews |
| `./scripts/host-ally.sh road 2 --live-chat --learn` | Conversation and optional local match history |
| `./scripts/host-ally.sh road 2 --no-containment` | Previous defense without economic raids |
| `./scripts/host-ally.sh road 2 --full` | Aggressive build that launches its own attacks |

The [Finder launcher](scripts/Host%20Allied%20LAN.command) prompts for map, guest count, live chat, optional banter, strategic reviews and local learning. These optional features are off by default. With one human, the second allied flank stays vacant. The number of opponents remains three.

**Defense** is the default. Vesper works toward 30 workers, three Gateways and a 24-fighter force, increasing replacement capacity as casualties mount. She can support an allied push, respond to a direct order or try to break a late stalemate. **Full** uses a faster attacking build with up to six Gateways and a fixed production plan. Both modes use the ordinary victory conditions. Neither guarantees a match length.

## Talk to Vesper

Live conversation is opt-in. The host needs a signed-in Codex CLI compatible with the [conversation worker](scripts/vesper-chat.py). It looks for `codex` on PATH and then checks the macOS app bundle. The default model is `gpt-6-luna`. Set `VESPER_MODEL` to an available model that supports structured responses if needed. CLI versions and model access vary.

```sh
./scripts/host-ally.sh road 2 --live-chat
```

In a match on Mac, press **Control+Return** and check for **To Allies**. Mention Vesper anywhere in your message or whisper to her directly. English and German requests are supported. These examples show what the model can interpret. Use your own phrasing.

| Try saying | What can happen |
| --- | --- |
| “Vesper, something invisible is tearing up my mineral line!” | She prioritizes detection and sends help toward your flank. |
| “Could you get us some air support, Vesper?” | She moves Stargate production forward. |
| “Vesper, what did you see near their expansion?” | She answers from the available scouting context. |
| “Vesper, get ready, but wait for us.” | She prepares a force and reports readiness. |
| “Vesper, let’s go now.” | She checks readiness and declines an early launch. |

In the lobby, mention her before choosing a race to allow time for a reply. Lobby conversations are public and cannot issue match orders. In a match, Vesper sends replies to allied humans or privately to the whispering player. Your own message still goes to the channel you selected.

### Optional banter

Vesper is quietly convinced she runs the best logistics department in the sector. Her Probes agree. Her Dragoons are still trying to find the meeting.

To let her joke with the team, enable live conversation and banter in the Finder launcher, or run

```sh
./scripts/host-ally.sh road 2 --live-chat --banter
```

Banter is off by default. It works with either map and play style. Mention Vesper in allied chat or whisper to her directly. Use your own words in English or German.

- “Vesper, how are those Dragoons doing with stairs?” invites a comeback.
- “Vesper, ich muss mich konzentrieren. Bitte nur noch das Spiel.” asks her to drop the jokes.
- “You can crack jokes again, Vesper.” releases your request for quiet. If both allies asked for quiet, both have to lift it. Preferences last for this match. The tactical calls continue.

She can comment on a new unit, a second Nexus, eight Pylons or completed Storm research. She can even tease an ally about a recently lost base once the fight dies down. A lost-base joke gets at most one spontaneous attempt per match. When you ask for detection with a joke, she can answer with one. The order takes effect as soon as the host accepts it. The host checks for danger before it appends the punchline to the confirmation.

A separate worker handles spontaneous remarks. The host allows at most four extra model calls per match, roughly three minutes apart. It starts no earlier than 90 seconds into the game. Addressed conversation uses the regular chat worker. The two workers share no transcript. Only addressed allied chat sets the language and tone of spontaneous lines. English is the starting language. A whisper stays private.

Vesper checks again after each tactical scan. Warnings, help requests, launch calls, combat and newer messages can cancel a pending joke. A quip expires after about ten seconds. If the model is unavailable or the moment has passed, she skips the line. The chat limit is 78 bytes, so German uses ae, oe, ue and ss.

[How the banter checks work](docs/testing.md#situational-banter)

### Learn between games

Vesper can look for **repeated early raids on an ally’s main** and offer one change for the next game. Learning is off by default. To enable it with conversation on The Glass Road, run

```sh
./scripts/host-ally.sh road 2 --live-chat --learn
```

Add `--advisor` for independent strategic reviews. With `--learn` alone, the host records eligible games locally and makes no offers. Learning requires Defense mode. Tell guests before enabling it.

**What counts.** Every 24 frames during the first ten minutes at Fastest, the replay review looks for at least three enemy fighters within 18 tiles of the starting base, visible to Vesper through her own or shared sight. Two successive sightings count as a raid. A single game contributes at most one hit per player. Pressure at expansions, undetected attackers and smaller skirmishes can escape this measure.

Vesper checks up to the last five qualifying games for the **same player alias, map and physical flank**. Different races can contribute. A seat swap or map change keeps the histories separate. She needs a raid in at least three distinct games. At most one player gets a private offer each game. If both qualify, she picks the higher recent raid fraction, breaking ties in favor of the first flank.

> **Vesper** · Early raids at NW in 3/4 games. Try up to 2 more guards until 10 min?

Reply by whisper in your own words. Only the recipient can accept. An unanswered offer expires three minutes into the game.

| What you could say | What happens |
| --- | --- |
| “Which games made you think of that?” | She gives up to three short match IDs and the time of each raid. Match the prefixes against the local report. |
| “Let’s try the extra guards this time.” | Up to two spare fighters patrol your main until minute ten, keeping six at home and preserving both normal patrols. |
| “Actually, skip the extra patrol today.” | She drops the adjustment for this game, even after accepting. |
| “Please stop suggesting this patrol in future games.” | She stops offering it for this profile. The host can resume it later. |

Player directions take priority. Emergencies and other assignments can suspend the patrol. A direct guard order cancels it. The next match requires a fresh decision.

**Inspect and control the history.** Run these from the project root. The HTML report opens from the local path printed by the command. Regenerate it after changes. `PROFILE` means the complete key shown next to a flank.

```sh
./scripts/history.sh show
./scripts/history.sh report
./scripts/history.sh resume PROFILE
./scripts/history.sh forget PROFILE
./scripts/history.sh reset
```

Use `forget` to erase one profile’s observations or `reset` to clear the whole learning history. Both keep the original replay and Markdown review files. Chat can pause suggestions but cannot erase files. The host takes a snapshot before the lobby, so manage stored history between games.

The loader accepts completed Vesper-hosted Top vs Bottom replays on the two supplied maps with one or two human allies and three computers. Enable learning when hosting to include later games automatically. To review an older eligible replay, run `./scripts/review-match.sh '/path/to/match.rep' --learn`. Import in play order because the ledger uses insertion order. It retains up to 120 matches. An older replay imported without a record of the patrol decision goes into the usual group. Incomplete recordings, departures and duplicates are skipped. Games shorter than ten minutes are listed separately from comparisons.

**Read the comparison carefully.** The extra patrol group requires actual time assigned. An accepted but unavailable patrol stays out of both groups. Backup records when at least two of Vesper’s fighters were seen near the main, regardless of orders. Arrival can precede a raid or come too late. Worker and building losses cover the player’s entire economy during the opening. The report shows observed differences across games. It cannot establish that the patrol caused a change.

### Protect an expansion

With **Defense** and **live chat** enabled, ask Vesper to scout a mine and cover your builder. Keep control of your worker and place the base yourself.

- **Name the site.** “Vesper, I’m expanding to my natural. Could you protect my SCV on the way?”
- **Point it out.** On Mac, hold Option and click the minerals on the minimap. Within 20 seconds, ask “Vesper, can you guard my builder while I take this mine?” She matches your own recent ping. If a direction fits several mines or the ping conflicts with your description, she asks you to clarify.
- **Check in or cancel.** Ask how the escort is doing or say “Never mind, I’m pulling my worker back.” For a private assignment, whisper again. Only the player who requested it can release it through chat.

Wait for the report. Vesper checks the ground route, warns about visible enemies and flags gaps in vision. She needs sight of a worker and three or four spare Zealots or Dragoons, with at least eight fighters left in reserve. A spare Observer scouts ahead if its flight path looks safe. “No enemies seen” is limited to current vision.

One escort can be out at a time. The guards follow alongside the worker and take a position clear of the base footprint. Once the base finishes, Vesper checks twice for a quiet site with at least three of your nearby fighters, a completed Photon Cannon or a Sunken Colony. She can return earlier if the build disappears, the worker stops progressing, the guards are badly outnumbered or the team needs them elsewhere. A time limit also brings them back if she cannot confirm a handoff.

### Codex strategy advice

Enable **optional strategic reviews** independently of live chat. To use both on The Glass Road, run

```sh
./scripts/host-ally.sh road 2 --live-chat --advisor
```

The host starts a separate Codex CLI worker for strategy. It uses the signed-in account’s default model at medium reasoning effort. Set `VESPER_ADVISOR_MODEL` to select a compatible model. Reviews use account quota and are off by default. They require Defense mode and cannot be combined with `--full`.

Starting around minute six at Fastest, Vesper can request a review at most once every two game minutes during quiet periods. The adviser weighs her economy, technology, losses, visible allies and recent enemy sightings. It can favor Dragoons, Observers, Scouts, research or a mixed army. It can also cap voluntary support for an allied push at four, eight or twelve fighters. Vesper can explain the change in team chat. The adviser cannot start an attack, move a unit or choose coordinates.

Human orders, urgent defense, local counters and existing assignments take precedence. The simulation keeps running while the worker thinks. Vesper drops stale replies after about 20 seconds. Guidance expires about 144 seconds after the request, or earlier when priorities change.

An operator actively supervising the running host can type `status` and give a temporary suggestion such as `guide research protect` in the **host terminal**, even with the automatic adviser off. The first choice is `auto`, `research`, `air`, `detection` or `antiair`. The second is `protect`, `balanced` or `support`. These controls stay on the host. Players can keep using ordinary language in game. Automatic reviews run independently of any open Codex conversation.

### Economic containment

Vesper watches enemy mining while she protects the team. A small raid can buy you time to expand or finish upgrades. The default defensive host enables this behavior on both maps. Add `--no-containment` to restore the previous policy. The aggressive `--full` build is unchanged.

| What Vesper estimates | How she responds |
| --- | --- |
| Balanced | Keep defending. Lack of recent sightings leaves the opponent’s strength unknown. |
| Growing | Watch additional productive sites or a busy expansion. When other needs allow, prepare up to four Scouts. |
| Superior | Look for a recently scouted, exposed expansion. A busy second mine can be enough. |
| Critical | Four productive sites, or three with a large visible force or rapid reinforcements, get priority for a joint proposal when live chat and a safe route are available. |

Vesper estimates each opponent separately from team vision. She groups nearby Hatcheries into one mineral line and looks for a completed depot and at least three workers. She also tracks production buildings, visible deaths followed by new fighters in the same fight, and the remaining minerals she can see. Scouting reports expire. The labels describe the risk of continued production. She cannot read an opponent’s bank or supply, and a new fighter could have come from somewhere else.

**One mine per raid.** After minute twelve at Fastest, Vesper needs at least 18 available fighters. She sends four Scouts or six ground troops, leaving at least twelve for defense. She needs a sighting from the last minute of at least six workers at a qualifying expansion. Starting bases are excluded. She checks known defenses for weapons that can hit that squad and attacks only visible workers within eight tiles of that depot. The team gets a heads-up when the channel is clear.

The squad gets about twenty seconds at the mine. A warning at home, new defenses, lost contact, heavy losses, a stalled approach or an overriding order can bring it back earlier. Vesper explicitly moves survivors home and waits at least three more minutes before another raid. She can still reinforce an allied attack separately. For unsolicited support she now looks for six allies within twelve tiles of a visible building, keeps twelve defenders and normally sends at most four until she sees a stronger economy.

**Ask how the game is going.** With live chat, try “Vesper, can we afford to attack?” or “Have we recovered from that last wave?” Every tactical scan updates a rolling comparison of Vesper’s mineral income, completed fighters, combat deaths, bases, pressure near allied bases and allies currently in view. She can compare two consecutive minutes once both have elapsed. A drop in visible allies can simply mean lost vision. The optional strategy adviser gets the same information and can change production and the size of voluntary support.

Even without a model, Vesper pauses new economic raids when she loses a base, loses at least eight fighters while her force shrinks by at least six, or mines under 100 minerals with fewer than 600 left in the bank. She checks the last minute of play and lifts the pause when those conditions clear. This leaves team defense and explicit requests available. When a recently scouted rival looks strong, three completed Nexuses and at least 1,500 uncommitted minerals allow Vesper to build toward 48 fighters before suffering heavy losses. She leaves expansions more than 170 tiles from her home rally to Scouts.

**In live chat**, try “Vesper, why that mine?” or “Vesper, please bring those raiders home and hold.” Ask her to resume normal play when ready. These are examples of ordinary conversation. A joint operation still needs agreement, individual readiness and an explicit launch. Silence leaves the proposal waiting until it expires. Vesper’s separate late-game response to heavy losses or a stalemate still gives advance warning.

[See the paired games and replay checks](docs/testing.md#economic-containment)

### Counter enemy strategies

In **Defense** mode, Vesper tracks sightings from her own units and shared vision. She can change production and explain why even with live chat off. She evaluates each opponent separately. Two Mutalisks from one player and two from another won’t count as a single flock.

| What Vesper sees | What she tries |
| --- | --- |
| Four or more Mutalisks grouped together for three scans, or a smaller pack returning to raid | Favor Dragoons over Zealots. If the army is already at its target and short of anti-air, allow up to three more fighters for this response. |
| A detected cloaked attacker or burrowed Lurker in two successive scans | Build the Robotics Facility and Observatory sooner when affordable, aim for a third Observer and send a free detector to cover a threatened base. |
| A pair of siege tanks holding a position near a fight | Approach from the side with two available Scouts if the route avoids visible anti-air. |
| A Dropship or Shuttle closing on a depot over three sightings | Move two nearby Dragoons or Scouts to guard the approach. A transport might be empty. |

After the last confirmed sighting, Vesper favors anti-air for about 90 seconds and detection for about two minutes. Both can run together. An undetected enemy is invisible to her, too. Tell her if something is hitting you and she has no way to see it.

With **live chat** on, a production request takes precedence until you change it. If a threat conflicts with that choice, Vesper flags it in allied chat without naming the speaker or repeating a whisper. You can ask why and tell her when to resume adapting. Use your own phrasing.

> “Vesper, can you focus on research for a while?”
>
> “Mutalisk pack. Orders stand. Suggest Dragoons.”
>
> “Vesper, go ahead and adjust production to what you see.”

Asking for aircraft favors Scouts. Asking for anti-air favors Dragoons. The existing base defense, retreat cover and coordinated attack orders take precedence over a new detour. A tactical alert describes an attempt. A route can close or a target can disappear.

[Compare the production trials](docs/testing.md#adapting-to-opponents)

### Cover a retreat

In **Defense** mode, Vesper can spot a human teammate pulling back even with live chat off. She looks for recent losses near a fight, at least two ground fighters moving toward a friendly depot and at least two visible enemies following them. A quiet rally or a single scout heading home should leave the reserve in place.

With **live chat** on, ask for help early. Mention Vesper in allied chat or whisper directly. No ping or special wording is required.

> “Vesper, my Marines are falling back across the bridge. Can you buy us some time?”
>
> “Sending 6 to cover your retreat at N bridge.”
>
> “We're through, Vesper. Bring them home.”

An explicit request can get help moving before anyone dies. Keep moving your own units toward safety. Vesper looks for a reachable spot beside the escape lane, usually on the friendly bank of a bridge or at a ramp. She sends three to six nearby Dragoons or Scouts to hold there and sets aside at least eight fighters for defense. She may call off a push to do it. If you mean your base needs protection, a simple “Vesper, cover me” still asks for flank defense.

Vesper handles one retreat at a time. She reports when her guards are in place and recalls them after the visible column passes, if she loses sight of it or if the position gets too dangerous. A raid on her own base also brings them home. Only the covered player can call off the screen through chat. Continue a whispered request by whisper. Other teammates can still see the units.

Vesper estimates which group you mean from shared sight and recent movement. Split armies, fog and crowded crossings can cause mistakes. A clear route is never guaranteed.

[Compare the eight pursuit trials](docs/testing.md#retreat-cover)

### Ask Vesper to lead

In Defense mode with live chat, address Vesper in allied chat or whisper directly. You can shorten her name to `v:` at the start of an allied message. Use your own words. For example, this is one way to organize a push.

> **Ally** “Vesper, find a good base to hit. I'll follow your Dragoons.”
>
> **Vesper** “I'll lead on Terran at 88,126. Rally 41,127. Waiting for your go.”
>
> **Ally** “Vesper, my tanks are here. Take us in.”

If she can assemble the squad, Vesper announces the countdown and pings the target. You move your own units. To change the plan, describe the opponent by color, race and location, or mark a base and ask her to take the lead there. You can ask her to wait, report progress or call everyone home. An information question leaves orders unchanged.

- **Choosing a target.** The model sees up to eight sites from recent team sight, including race, color when known, direction and whether the site is a depot. The host checks the selection against the same list the model saw. Reports expire after roughly seven minutes or when the site is seen empty. If she has no target she can send an Observer, then ask for a fresh go when she finds a base.
- **Using a mark.** A ping alone issues no order. A teammate can mark a spot and refer to it in the next message. Repeating the mark over the same base while a reply is pending can confirm that choice. Moving it to a different target requires clarification. A mark outside known enemy sites calls for reconnaissance first.
- **Leaving the rally.** Vesper keeps eight fighters in reserve and selects up to 24 more. At least five and two thirds of the selected group must reach the rally. A go-ahead lasts about 45 seconds. Once ready, she announces a four-second countdown and travel estimate. She reports delays and checks where the actual fighters are before calling arrival.
- **Making room for defense.** If the team needs cover, Vesper can keep the target while withdrawing permission to launch. When the danger passes she calls for a fresh go. A stalled column, losses, a lost target or an expired plan can end the operation. Scouting gets about two minutes and a new attack plan gets four. A fresh go before commitment leaves at least three minutes for the mission.

The lead squad lets either ally follow voluntarily. Vesper's formal team proposal below still requires each human to check in. A model interprets messages in the background. The game controller owns targeting, timing and unit orders. Wording can be misunderstood, so check the target and wait for the movement call.

### Coordinate a counterattack

In **To Allies**, mention Vesper in each message. A whisper works without her name. Use your own phrasing in English or German. The model interprets what you mean. Combat, timing and checks on who actually spoke run locally.

1. **Agree on the target.** Vesper describes the threat and suggests a meeting point and roles. “Why there, Vesper?” asks about the evidence. “Sounds good to me, Vesper” starts staging. The first ping marks the rally.
2. **Get into position.** Gather your own troops near the rally. NW is the first guest, NE the second guest on The Glass Road and SW the second guest on The Sunken Crown. Vesper suggests the first player lead and the second flank. She controls only her troops.
3. **Check in individually.** Each participating human should say something like “Vesper, my troops are in position.” One person cannot mark both players ready. “My tanks are still coming, Vesper” withdraws your readiness. Check back in once they arrive. A question about readiness does not change it.
4. **Give a separate go-ahead.** Once Vesper has gathered her force, sees mobile fighters for each participating flank and has heard from everyone, either teammate can ask her to launch. An early go is discarded. Give a fresh one once the team is ready.
5. **Follow the timing call.** The next ping marks the target. For example, “Hit 88,126. NE +4s, NW +36s, me +28s. Meet in ~54s.” means the northeast player moves four seconds after the call, Vesper leaves about 28 seconds after it and the northwest player leaves about 36 seconds after it. The numbers are estimates. Move your own units.

“Vesper, call it off” cancels the operation. She can also withdraw if the target vanishes, a base comes under attack, the force gets stuck or her reserves run low. An unanswered proposal expires after about two minutes. Staging allows about three minutes. A failed timing announcement cancels the launch.

Vesper sets aside eight home defenders and stages up to 24 fighters. She needs at least ten at the rendezvous and at least three quarters of her selected force there. She estimates the trip from movement speeds and visible positions. Ground estimates follow the walkable regions of the map. Flyers use direct distances. She cannot tell exactly which units you intend to send. Traffic, combat and human reaction time can shift the result.

[Timing comparisons and limitations](docs/testing.md#coordinated-arrivals)

### Point to a location

1. Hold **Option** on Mac or **Alt** on PC and left-click the minimap.
2. Within about 20 seconds, ask Vesper to identify the location, watch it, guard it or [lead a push there](#ask-vesper-to-lead). A ping alone issues no orders.
3. She can detach a spare Observer or three to four ground troops, keeping a detector and at least eight fighters in reserve for the respective tasks. Expect an arrival report or an explanation if she cannot help.
4. Ask her to bring the detachment back when you are done. Assignments allow roughly 90 seconds to arrive and two minutes on station. A home emergency can end them earlier.

Each player has a separate marker and assignment. If you ping two different locations within four seconds, mark the intended one again and repeat the request. A nearby repeat can confirm the same objective. A conflicting or expired marker invalidates a delayed order. A whispered request keeps replies private. Teammates can still see the ping and units.

**Without a model**, warnings, distress calls and gameplay still run. A small offline fallback accepts direct allied messages such as `Vesper, cover me`, `Vesper, regroup` and `Vesper, auto`. Natural conversation, interpreting requests about pings and discussing a proposed attack require live chat.

### What leaves the machine

- LAN hosting advertises the lobby to the local network. Other players see the lobby name, map and player aliases.
- Enabling live chat uses the host’s Codex account and may consume its usage allowance. Tell participants first. Requests can include addressed messages, whispers, aliases, flank, game status, recent ping context, scouted sites, up to six exchanges within three minutes and up to four older tactical exchanges with confirmed replies. The worker remembers what the controller actually sent. Lobby, allied and individual whisper histories are kept separate in memory.
- With banter enabled, each extra request sends an event category, language and tone. The host can add an ally’s public game alias locally to a team joke.
- Strategy reviews send only a match summary to Codex. It includes game time, Vesper’s resources, unit counts, technology, changes in income and combat losses, the visible allied fighter count, recent air and ground peaks per opponent and the previous recommendation. The strategy worker receives no chat, player names or replay files.
- The local ledger under `build/sc4j/history/` stores match fingerprints, player keys derived from lowercased aliases, map and seat, race, result, timing, sightings, losses and patrol duration. It contains no raw names or conversation. Anyone who knows an alias may be able to match its key. Keep it private. The chat worker receives the offer state for a relevant whisper. The host supplies the evidence locally. The strategy worker receives no history.
- Logs, replays and reviews can contain identifying information. They stay under the ignored `build/` directory in the standard workflow. Review them before sharing a bug report.

## How it works

The latency-sensitive work runs locally in Java. Independent Python workers handle optional conversation, spontaneous banter and strategy. A slow or unavailable model can delay or drop a reply while the local controller keeps playing.

| Layer | Where to start | Responsibility |
| --- | --- | --- |
| LAN and starts | [AllyHost](scripts/AllyHost.java), [AllyStarts](scripts/AllyStarts.java), [LocalLanGuest](scripts/LocalLanGuest.java) | Host and synchronize the game. Search normal lobby seeds for neighboring starts. |
| Production | [AllyEconomy](scripts/AllyEconomy.java), [AllyBuild](scripts/AllyBuild.java) | Spend resources, place buildings, train units and schedule research. |
| Defense and scouting | [AllyTactics](scripts/AllyTactics.java), [AllyWatch](scripts/AllyWatch.java), [AllyRecon](scripts/AllyRecon.java), [AllyIntel](scripts/AllyIntel.java) | Track visible threats, remember sightings and decide how to split forces. |
| Learning | [MatchEvidence](scripts/MatchEvidence.java), [AllyHistory](scripts/AllyHistory.java), [AllyLearning](scripts/AllyLearning.java), [HistoryReport](scripts/HistoryReport.java) | Measure openings, match recent games to a flank, ask before changing patrols and compare outcomes. |
| Expansion cover | [AllyMines](scripts/AllyMines.java), [AllyExpansion](scripts/AllyExpansion.java) | Resolve mine sites, check routes, follow workers and hand over to defenses. |
| Strategy | [AllyAdvisor](scripts/AllyAdvisor.java) | Summarize recent sight, validate advice and expire temporary production and support changes. |
| Economic containment | [AllyContainment](scripts/AllyContainment.java), [AllyRaid](scripts/AllyRaid.java), [AllyProgress](scripts/AllyProgress.java), [Comparison report](scripts/containment-report.py) | Estimate mining activity, allocate a fixed squad and track its return. |
| Enemy strategies | [AllyCounter](scripts/AllyCounter.java), [AllyFlank](scripts/AllyFlank.java) | Weigh visible evidence for each opponent, adjust production and divert spare fighters. |
| Retreat cover | [AllyWithdrawal](scripts/AllyWithdrawal.java), [AllyEscape](scripts/AllyEscape.java), [AllyRetreat](scripts/AllyRetreat.java) | Recognize pursuit, find a clear route and track the guards and the withdrawing column. |
| Leading a squad | [AllyTargets](scripts/AllyTargets.java), [AllyCoordination](scripts/AllyCoordination.java), [AllyLead](scripts/AllyLead.java) | Resolve references, validate the original objective and track the squad from rally to arrival. |
| Joint operations | [AllyOperation](scripts/AllyOperation.java), [AllyRoutes](scripts/AllyRoutes.java), [AllyMarch](scripts/AllyMarch.java) | Track readiness, estimate travel, stage the force and measure arrivals. |
| Minimap | [AllyPings](scripts/AllyPings.java), [AllyLocations](scripts/AllyLocations.java), [AllyPosts](scripts/AllyPosts.java) | Match confirmed pings to senders, choose reachable posts and track detachments. |
| Banter | [AllyBanter](scripts/AllyBanter.java), [BanterCheck](scripts/BanterCheck.java), [VoiceCheck](scripts/VoiceCheck.java) | React to verified events, respect quiet requests and discard stale jokes. |
| Conversation | [AllyRadio](scripts/AllyRadio.java), [AllyMind](scripts/AllyMind.java), [Python worker](scripts/vesper-chat.py) | Route messages, constrain model output to supported decisions and recheck requests before acting. |
| Debrief | [MatchDebrief](scripts/MatchDebrief.java), [DebriefTrace](scripts/DebriefTrace.java), [DebriefSignals](scripts/DebriefSignals.java), [Analysis](scripts/debrief.mjs), [Viewer](scripts/debrief.html) | Combine sampled positions, sightings, orders and losses in a self-contained HTML report. |
| Evaluation | [AllyBenchmark](scripts/AllyBenchmark.java), [ReviewMatch](scripts/ReviewMatch.java), [AuditProduction](scripts/AuditProduction.java) | Run offline matchups, verify replays and inspect production and losses. |

Vesper knows the terrain of these two maps. Her threat estimates use sightings and can go stale under fog of war. The model cannot select arbitrary coordinates or send game packets. Java resolves the target from a known site or confirmed ping, checks the sender and available units, and issues the orders. Model interpretation can still be wrong.

## What has been tested

The local suite checks both maps, 800 lobby placements, two opening replays, incoming and outgoing pings, guard arrival, emergency recall, coordinated attacks, retreat cover, adaptive production, expansion escorts, economic raids, strategy reviews and learned patrols. A [separate replay check](docs/testing.md#debrief-checks) covers debriefs and incomplete recordings. The [test notes](docs/testing.md) include reproducible commands, historical computer-only results and failure cases. The latest team interactions still need an end-to-end check on two native clients.

This is an experimental LAN project for two specific maps and a Protoss teammate. It has no Battle.net matchmaking support. StarCraft and Brood War are Blizzard titles. This independent project includes its own code and custom scenarios. You supply the game installation. SC4J and the map tools are separate upstream projects.

[Map design and rebuild instructions](docs/maps.md) · [Replay review and troubleshooting](docs/testing.md#review-a-match) · [Ten-step development plan](docs/roadmap.md)
