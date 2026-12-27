# Vesper development plan

[Back to Vesper](../README.md) · [Headless tests](testing.md)

The current build hosts LAN games, plays Protoss, supports natural-language requests, warns the team about raids, proposes counterattacks and generates a basic replay review. This plan tracks the next steps toward closer team coordination.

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

Recognize pursuit during a withdrawal or accept a direct request. Hold a safe crossing with a limited force, keep the escape lane open and withdraw when the team gets through.

**Measure** allied survivors, Vesper’s losses and delays to defenders at home. Include a harmless rally to check for false alarms.

## 4. Adapt to enemy strategies

Weigh recent sightings per opponent. Try more anti-air against repeated air raids and more detection against cloaked attackers. Respect explicit teammate priorities and explain changes.

**Measure** response time, economic cost and unnecessary switches when evidence is weak or old.

## 5. Protect an expansion

Scout a proposed site and escort the builder with a small force. Leave the building footprint and mining routes clear. Return when construction is secure, canceled or too risky.

**Test** an ambush, a canceled expansion, a successful build and an urgent recall.

## 6. Learn between games

Explore opt-in local summaries of repeated patterns with a way to inspect and reset them. Keep one-off observations tentative. The current conversation history is match-local.

**Test** changed seats, different maps, a single unusual loss and a full reset.

## 7. Debrief the match

Expand the Markdown replay review with a timeline of attacks, economy changes, warnings and decisions. Link each observation to a replay moment and label tactical interpretations as hypotheses.

**Test** a computer-only win and a loss. Check the underlying events and what was visible to each player at that point.

## 8. Add situational banter

Allow optional, infrequent comments during quiet stretches. Give tactical warnings priority and let the team silence banter.

**Test** an incoming raid during a conversation. The alert should go out immediately and stale remarks should be dropped.
