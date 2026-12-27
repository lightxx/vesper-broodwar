# Vesper development plan

[Back to Vesper](../README.md) · [Headless tests](testing.md)

The current build hosts LAN games, plays Protoss, supports natural-language requests, warns the team about raids, proposes counterattacks and generates an interactive replay review. All ten steps have headless checks. The remaining items cover end-to-end play with human teammates.

## 1. Understand minimap pings

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Record confirmed allied markers by sender and frame. Reject enemy, self, invalid and expired pings.
- [x] Connect recent pings to a player’s request. Resolve nearby landmarks and reject ambiguous or superseded assignments.
- [x] Dispatch a spare Observer or small guard. Report arrival, shortages and recall. Keep assignments independent.
- [ ] Verify on two native clients that each player can request a different bridge, receive the right reply, and see an outgoing warning ping.

## 2. Coordinate an operation

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Agree on a scouted target, rally and roles. Track readiness separately for each human.
- [x] Stage a strike force, leave a reserve and announce staggered departures only after a fresh go-ahead.
- [x] Check [arrival gaps](testing.md#coordinated-arrivals), blocked routes, lost targets, vetoes and interruptions at home.
- [ ] Verify timing and both map pings with two native clients in a LAN game.

## 3. Cover a retreat

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Recognize a withdrawal using recent losses, movement toward safety and visible pursuit. Accept an early request through [live chat](../README.md#cover-a-retreat).
- [x] Hold a position beside the escape lane with a limited force. Recall the guards after passage or if another raid threatens home.
- [x] Compare [allied survivors and Vesper’s losses](testing.md#retreat-cover) and test ordinary rallies, stale messages and cancellation.
- [ ] Try a split army and two simultaneous requests on native LAN clients.

## 4. Adapt to enemy strategies

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Track recent sightings separately for each opponent. Discard old evidence and ignore lone scouts.
- [x] Favor Dragoons against Mutalisks and Observers against detected cloaked attackers. Try a Scout flank or guard a transport approach when there are spare units.
- [x] [Explain production changes](../README.md#counter-enemy-strategies) and respect human priorities. [Measure timing, income and defenses](testing.md#adapting-to-opponents) alongside control runs.
- [ ] Check the timing of the notices on two clients and test a change of priority during a raid.

## 5. Protect an expansion

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Resolve a [request for expansion cover](../README.md#protect-an-expansion) from the speaker’s description or minimap ping. Report danger and incomplete vision.
- [x] Scout the route, escort the worker and leave the building footprint clear. Hand over to friendly defenses or recall the guards.
- [x] [Compare construction with and without guards](testing.md#expansion-escorts-and-strategy) and test small and large attacks, cancellation, release and a home emergency.
- [ ] Check the worker’s route, warnings and handoff from both human clients.

[Optional Codex strategy advice](../README.md#codex-strategy-advice) can now influence production and support for an allied push during the current match. Reviews have no cross-match memory.

## 6. Learn between games

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] [Keep optional local history](../README.md#learn-between-games) of completed games. Skip duplicate saves and incomplete recordings.
- [x] Offer an extra early patrol by whisper after repeated raids. Let the player inspect evidence, accept, decline or pause offers.
- [x] [Compare ordinary patrols with extra assignments](testing.md#learning-and-patrols) and track physical presence separately. Support individual removal and full reset.
- [ ] Verify private offers with two native clients, then compare actual games over time.

## 7. Debrief the match

**Implemented and tested headlessly.**

- [x] [Build an interactive timeline](testing.md#review-a-match) with a map, recorded orders and pings, verified host signals, observed backup and economy changes.
- [x] Compare Vesper’s sight with replay evidence. Select up to three turning points, link their evidence and label tactical alternatives as hypotheses.
- [x] [Test incomplete saves and a headless defeat](testing.md#debrief-checks). Keep arrival times separate from calls for help and orders to move.
- [ ] Compare the next two-client LAN game with the report to check warning delivery and timing from each seat.

## 8. Add situational banter

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] [Enable optional English and German banter](../README.md#optional-banter) with a dry sense of humor, friendly teasing and per-player quiet requests.
- [x] Use a separate worker for spontaneous remarks and check the game again before delivery.
- [x] [Test an incoming raid](testing.md#situational-banter), a fresh attack after a base loss, stale jokes, launch calls and private conversations.
- [ ] Play with two native clients. Verify private replies, urgent warning delivery and the tone and frequency of spontaneous remarks.

## 9. Contain enemy expansion

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Estimate mining activity from team vision, including worker sightings, depleted fields, new production and reinforcements.
- [x] [Raid a single exposed expansion](../README.md#economic-containment) with a fixed squad. Defend the team first and count actual returns.
- [x] Track losses, income and pressure over time. Pause new raids during a setback and give the strategy adviser the current trend.
- [x] Give critical threats priority for a joint proposal. Wait for the team to accept and coordinate the operation.
- [x] [Compare both maps](testing.md#economic-containment) against the earlier defensive build on identical starts.
- [ ] Verify the heads-up, recall request and return to normal play with two native clients. Check whether the time gained leaves both humans room to expand.

## 10. Let Vesper lead

**Implemented and tested headlessly. Native-client playtest pending.**

- [x] Interpret free-form requests, short follow-ups and changes of target in team chat and whispers. Keep channels separate and feed actual replies back to the conversation worker.
- [x] Resolve a target against scouted depots and buildings, race, color, direction and a recent mark from the same ally.
- [x] [Lead a squad](../README.md#ask-vesper-to-lead) through scouting, rally, countdown and travel. Keep a reserve, pause for threats and require renewed permission after an interruption.
- [x] [Test both maps](testing.md#leading-a-squad) with synthetic chat, delayed replies, repeated pings and actual unit movement.
- [ ] With two native clients, check the timing of team messages and pings. Confirm that a human can find the rally and join the same fight.
