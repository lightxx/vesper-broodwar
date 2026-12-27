#!/usr/bin/env python3
"""Compare verified 3v3 Vesper benchmarks. Use --help for the directory layout."""
import argparse
import csv
import os
import re
from dataclasses import dataclass, field
from html import escape
from pathlib import Path
from urllib.parse import quote

MAPS = {"road": "The Glass Road", "crown": "The Sunken Crown"}
OUTCOMES = {"win": "Win", "loss": "Loss", "draw": "Draw", "timeout": "Unresolved", "dropped": "Dropped"}
LEVELS = ("BALANCED", "GROWING", "SUPERIOR", "CRITICAL")
STEP = 240
WINDOW = 12 * STEP  # 120.96 s at Fastest


def clock(frame):
    if frame is None:
        return "—"
    minutes, seconds = divmod(frame * 42 // 1000, 60)
    return f"{minutes}:{seconds:02}"


def read(path):
    with path.open(newline="", encoding="utf-8") as file:
        return list(csv.DictReader(file))


def write(path, records, columns):
    with path.open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=columns)
        writer.writeheader()
        writer.writerows(records)


@dataclass
class Game:
    root: Path
    stem: str
    result: str
    frames: int
    seats: list
    history: dict
    raids: list = field(default_factory=list)
    signals: list = field(default_factory=list)

    def gain(self, start, end):
        return self.history[end]["enemyGathered"] - self.history[start]["enemyGathered"]

    def link(self, out, suffix):
        path = self.root / (self.stem + suffix)
        return escape(quote(os.path.relpath(path, out)), quote=True)


def events(game, lines):
    # Only export typed counters. Never copy full log lines or arbitrary text.
    for line in lines:
        tag, _, body = line.partition(" ")
        if tag not in {"CONTAINMENT", "RAID_START", "RAID_ARRIVE", "RAID_RECALL", "RAID_AUDIT", "RAID_END"}:
            continue
        data = dict(re.findall(r"(\w+)=([^\s]+)", body))
        frame = int(data["frame"])
        if not 0 <= frame <= game.frames:
            raise ValueError(f"{game.stem} has an event outside the match")
        if tag == "CONTAINMENT":
            level = data["level"]
            if level not in LEVELS:
                raise ValueError("Unexpected alert level")
            game.signals.append((frame, int(data["owner"]), level, int(data["sites"]), data["recovery"] == "true"))
        elif tag == "RAID_START":
            x, y = map(int, data["tile"].split(","))
            if not 0 <= x < 256 or not 0 <= y < 256 or data["kind"] not in {"ground", "air"}:
                raise ValueError("Unexpected raid destination or kind")
            game.raids.append(dict(startFrame=frame, seat=int(data["owner"])+1, tileX=x, tileY=y, kind=data["kind"],
                                   squad=int(data["squad"]), reserve=int(data["reserve"]),
                                   workersSeen=int(data["workers"])))
        elif tag == "RAID_ARRIVE":
            game.raids[-1].update(arrivalFrame=frame, near=int(data["near"]))
        elif tag == "RAID_RECALL":
            reason = data["reason"]
            if not re.fullmatch("[a-zA-Z][a-zA-Z0-9_-]*", reason):
                raise ValueError("Unexpected withdrawal reason")
            game.raids[-1].update(recallFrame=frame, reason=reason, aliveAtRecall=int(data["survivors"]))
        elif tag == "RAID_AUDIT":
            game.raids[-1].update(auditFrame=frame, targetWorkerLoss=int(data["workerLoss"]),
                                  targetDepotLoss=int(data["depotLoss"]))
        elif tag == "RAID_END":
            game.raids[-1].update(endFrame=frame, returned=int(data["returned"]), survivors=int(data["survivors"]))


def games(roots):
    runs = {}
    for root in roots:
        if (root / "style.txt").read_text().strip() != "DEFENSE":
            raise ValueError("Use paired --defense runs")
        logs = {}
        batch = []
        for line in (root / "log.txt").read_text().splitlines():
            if line.startswith("Starting "):
                batch = []
                logs[line[9:]] = batch
            elif line.startswith(("Seat ", "CONTAINMENT ", "RAID_")):
                batch.append(line)
        for row in read(root / "results.csv"):
            if row["race"] != "team" or row["map"] not in MAPS or row["result"] not in OUTCOMES:
                raise ValueError("Expected 3v3 Top vs Bottom results on one of the two supported maps")
            key = row["map"], int(row["seed"])
            stem = f"{key[0]}-team-{key[1]}"
            if key in runs:
                raise ValueError(f"Duplicate game {stem}")
            if row["replay"] != "verified" or not (root / f"{stem}.rep").stat().st_size:
                raise ValueError(f"Missing verified replay for {stem}")
            lines = logs[stem]
            seats = [line for line in lines if line.startswith("Seat ") and "team=" in line]
            if len(seats) != 6 or row["plan"] != "auto":
                raise ValueError(f"Expected six seats and the automatic plan for {stem}")
            metrics = ("ourGathered", "enemyGathered", "kills", "losses", "razed", "buildingsLost")
            history = {int(r["frame"]): {k: int(r[k]) for k in metrics}
                       for r in read(root / f"{stem}.csv")}
            game = Game(root, stem, row["result"], int(row["frames"]), seats, history)
            if max(history) != game.frames or not all(f in history for f in range(STEP, game.frames + 1, STEP)):
                raise ValueError(f"Incomplete timeline for {stem}")
            events(game, lines)
            runs[key] = game
    return runs


def compare(key, before, after):
    if before.seats != after.seats or before.signals or before.raids or not after.signals:
        raise ValueError(f"Check control, teams and race assignments for {after.stem}")
    end = min(before.frames, after.frames) // STEP * STEP
    if end <= WINDOW:
        raise ValueError(f"Need more than two common minutes in {after.stem}")
    row = dict(map=key[0], seed=key[1], commonFrame=end, commonTime=clock(end))
    for label, game in (("before", before), ("after", after)):
        last, sample = game.history[game.frames], game.history[end]
        row.update({label + "Result": game.result, label + "Frames": game.frames, label + "Time": clock(game.frames),
                    label + "Kills": last["kills"], label + "Losses": last["losses"],
                    label + "Razed": last["razed"], label + "BuildingsLost": last["buildingsLost"],
                    label + "VesperAtCommon": sample["ourGathered"], label + "EnemyAtCommon": sample["enemyGathered"],
                    label + "EnemyLast2min": game.gain(end - WINDOW, end)})
    # Late depletion can hide an earlier delay. Report both extremes to avoid
    # selecting only a checkpoint where a raid looks effective.
    differences = {f: after.history[f]["enemyGathered"] - before.history[f]["enemyGathered"]
                   for f in range(STEP, end + 1, STEP)}
    row["enemyDifference"] = differences[end]
    for label, fn in (("Low", min), ("High", max)):
        frame = fn(differences, key=differences.get)
        row["enemy" + label] = differences[frame]
        row["enemy" + label + "Frame"] = frame
    sightings = [s for s in after.signals if s[1] >= 0]
    peak = max(sightings, key=lambda s: LEVELS.index(s[2]), default=None)
    row["peakEstimate"] = peak[2] if peak else ""
    row["firstPeakFrame"] = peak[0] if peak else None
    row["maxSitesSeen"] = max(s[3] for s in after.signals)
    row["raids"] = len(after.raids)
    row["arrivals"] = sum("arrivalFrame" in r for r in after.raids)
    for raid in after.raids:
        if "arrivalFrame" in raid:
            start = (raid["arrivalFrame"] + STEP - 1) // STEP * STEP
            if start + WINDOW <= end:
                raid.update(windowStart=start, windowEnd=start + WINDOW,
                            beforeEnemyGain=before.gain(start, start + WINDOW),
                            afterEnemyGain=after.gain(start, start + WINDOW))
    return row


def chart(before, after, end):
    # Trailing per-minute rates computed over the same 12 intervals in both matches.
    frames = list(range(STEP + WINDOW, end + 1, STEP))
    rates = [[game.gain(f-WINDOW, f)*60000/(42*WINDOW) for f in frames] for game in (after, before)]
    ceiling = max(1000, int(max(map(max, rates)) // 1000 + 1) * 1000)
    x = lambda f: 46 + f / end * 558
    y = lambda n: 157 - n / ceiling * 137
    svg = ['<svg viewBox="0 0 624 190" role="img" aria-label="All three opponents combined, minerals per minute over time">']
    for value in (0, ceiling//2, ceiling):
        svg.append(f'<path d="M46 {y(value)}h558" stroke="#30414f"/>'
                   f'<text x="38" y="{y(value)+4}" text-anchor="end">{value:,}</text>')
    for i in range(5):
        f = end*i//4
        svg.append(f'<text x="{x(f)}" y="180" text-anchor="middle">{clock(f)}</text>')
    for series, color, dash in zip(rates, ("#5ee4c8", "#b6adff"), ("none", "5 4")):
        points = " ".join(f"{x(f):.1f},{y(v):.1f}" for f, v in zip(frames, series))
        svg.append(f'<polyline points="{points}" stroke="{color}" stroke-width="2.25" '
                   f'stroke-dasharray="{dash}" fill="none" stroke-linejoin="round"/>')
    for raid in after.raids:
        f = raid.get("arrivalFrame")
        if f is not None and f <= end:
            svg.append(f'<path stroke="#f8c56d" stroke-dasharray="3 4" d="M{x(f)} 18v139"/>'
                       f'<circle fill="#f8c56d" cx="{x(f)}" cy="12" r="3.5"><title>Raid arrival at {clock(f)}</title></circle>')
    return "".join(svg) + "</svg>"


def raid_rows(game):
    rows = []
    for r in game.raids:
        def show(key):
            return r.get(key, "—")
        gain = "—"
        if "windowStart" in r:
            gain = f'{r["beforeEnemyGain"]:,} → {r["afterEnemyGain"]:,}'
        reason = show("reason").replace("_", " ")
        rows.append(f"""<tr><td>{clock(r['startFrame'])}<small>{r['kind'].title()} · {r['squad']} sent</small></td>
<td>{r['tileX']}, {r['tileY']} · Seat {r['seat']}<small>{r['workersSeen']} workers seen</small></td>
<td>{clock(r.get('arrivalFrame'))}<small>{show('near')} nearby</small></td>
<td>{clock(r.get('recallFrame'))}<small>{reason}</small></td>
<td>{show('returned')} / {r['squad']}</td><td>{show('targetWorkerLoss')} / {show('targetDepotLoss')}</td>
<td>{gain}</td></tr>""")
    if not rows:
        return '<p class="note">No raid launched in this game.</p>'
    return """<div class="scroll"><table><thead><tr><th>Launch</th><th>Target tile</th><th>Arrival</th>
<th>Recall</th><th>Returned</th><th>Workers / depots lost*</th><th>Next 2 min · minerals*</th></tr></thead>
<tbody>""" + "".join(rows) + "</tbody></table></div>"


def game_card(out, row, before, after):
    end = row["commonFrame"]
    rows = []
    for label, name, game in (("before", "Defense", before), ("after", "Containment", after)):
        result, final = game.result, game.history[game.frames]
        rows.append(f"""<tr><th class="{label}">{name}</th>
<td><strong class="{result}">{OUTCOMES[result]}</strong> · {clock(game.frames)}</td>
<td>{final['kills']} / {final['losses']}</td><td>{final['razed']} / {final['buildingsLost']}</td>
<td><a href="{game.link(out, '.rep')}" download>Replay ↓</a> · <a href="{game.link(out, '.csv')}">Timeline</a></td></tr>""")
    difference = row["enemyDifference"]
    delta = "No difference" if not difference else f"{abs(difference):,} {'fewer' if difference < 0 else 'more'}"
    baseline, new = before.history[end], after.history[end]
    swings = [f"{row['enemy' + key]:+,} at {clock(row['enemy' + key + 'Frame'])}"
              for key in ("Low", "High") if row["enemy" + key] != 0]
    alert = "No fresh mining evidence"
    if row["peakEstimate"]:
        alert = f"Highest estimate · {row['peakEstimate'].title()} at {clock(row['firstPeakFrame'])}"
    signals = " · ".join(f"{clock(f)} " + ("no fresh mining evidence" if owner < 0 else
                         f"seat {owner+1} {level.lower()} ({sites} {'sites' if sites != 1 else 'site'}{' + recovery' if recovery else ''})")
                         for f, owner, level, sites, recovery in after.signals)
    return f"""<section id="{after.stem}">
<header><h2>{MAPS[row['map']]} <span>#{row['seed']}</span></h2><a href="#top">All games ↑</a></header>
<div class="scroll"><table><thead><tr><th>Play style</th><th>Result · Fastest</th><th>Units killed / lost</th>
<th>Buildings razed / lost</th><th>Files</th></tr></thead>
<tbody>{''.join(rows)}</tbody></table></div>
<div class="panel"><div><h3>Enemy minerals per minute</h3>
<div class="key"><b class="before">┄ Defense</b><b class="after">━ Containment</b><b class="amber">● Arrival</b></div>
{chart(before, after, end)}</div>
<div><h3>Shared checkpoint · {clock(end)}</h3>
<p>Enemy minerals gathered <strong>{baseline['enemyGathered']:,} → {new['enemyGathered']:,}</strong>
<span class="accent">{delta}</span></p>
<p>Enemy minerals in the last two minutes <strong>{row['beforeEnemyLast2min']:,} → {row['afterEnemyLast2min']:,}</strong></p>
<p>Vesper’s minerals gathered <strong>{baseline['ourGathered']:,} → {new['ourGathered']:,}</strong></p>
<p>Largest enemy mineral gaps across the run<br><span class="accent">{' · '.join(swings) or 'Identical at all checkpoints'}</span></p></div></div>
<h3>Raid record · Launched {row['raids']} · Arrived {row['arrivals']}</h3>
{raid_rows(after)}
<details><summary>{alert} · {len(after.signals)} scouting updates</summary><p>{signals}</p></details></section>"""


CSS = """
*{box-sizing:border-box}body{max-width:1120px;margin:auto;padding:28px 4vw 68px;color:#eff4fa;background:#0a1018;font:15px/1.5 system-ui,sans-serif;font-variant-numeric:tabular-nums}
header,.key{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.eyebrow,h3,th{font:600 12px/1.45 ui-monospace,monospace;letter-spacing:.045em}
.eyebrow,h3{text-transform:uppercase}.eyebrow,.after,.win,a{color:#5ee4c8}
.before{color:#b6adff}.loss{color:#ff9783}.amber,.timeout,.dropped,.draw{color:#f8c56d}
h1,h2,h3,p{margin:0}h1{font-size:clamp(29px,4vw,47px);letter-spacing:-.045em;line-height:1.15;margin:22px 0 10px}
h2{font-size:23px;letter-spacing:-.03em}h2 span{font:500 16px ui-monospace,monospace}
section{margin-top:24px;padding:24px;border:1px solid #293847;border-radius:16px;background:#111b28;scroll-margin:20px}
h2 span,small,p,th,summary{color:#a6bad1}a{text-decoration:none}a:hover{text-decoration:underline}
section header{margin-bottom:14px}a,summary,.key,small{font-size:13px}.key{justify-content:flex-start;margin:14px 0 6px}
.scroll{overflow:auto}table{width:100%;border-collapse:collapse;white-space:nowrap;margin-top:8px;text-align:left}
th,td{padding:10px 18px 10px 0;border-bottom:1px solid #293847}td{font-size:14px}small,strong{display:block}
td strong{display:inline}svg{display:block;width:100%;fill:#afc2d7;font:13px ui-monospace,monospace}
.panel{display:grid;grid-template-columns:1.85fr 1fr;gap:30px;margin:26px 0;padding-bottom:15px;border-bottom:1px solid #293847}
.panel p{margin:12px 0;font-size:13px}.panel strong{font-size:18px;color:#f1f5fb}
.accent{font-size:13px;color:#c5d6e7}.note,footer p,details p{font-size:14px;max-width:100ch;margin-top:9px}
summary{cursor:pointer;padding-top:16px}footer{margin-top:24px}footer h3{margin-top:18px}
@media(max-width:780px){section{padding:17px}.panel{grid-template-columns:1fr;gap:12px}body{padding:18px 3.5vw 46px}h2{font-size:20px}}
"""


def report(out, records, pairs):
    rows = []
    cards = []
    for row, (before, after) in zip(records, pairs):
        cells = "".join(f'<td><strong class="{game.result}">{OUTCOMES[game.result]}</strong> · {clock(game.frames)}</td>'
                        for game in (before, after))
        delta = f"{row['enemyDifference']:+,}" if row["enemyDifference"] else "0"
        rows.append(f"""<tr><td><a href="#{after.stem}">{MAPS[row['map']]} · {row['seed']}</a></td>{cells}
<td>{row['arrivals']} / {row['raids']}</td><td>{row['commonTime']}</td><td>{delta}</td></tr>""")
        cards.append(game_card(out, row, before, after))
    return f"""<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Vesper · Economic containment</title><style>{CSS}</style><body id="top">
<header><div class="eyebrow">Vesper · Field notes / 09</div>
<div><a href="comparison.csv">Comparison CSV</a>　<a href="raids.csv">Raids CSV</a></div></header>
<h1>Economic containment</h1>
<p>{len(pairs)*2} verified replays · Top vs Bottom · Fastest · Two computer allies against three computer opponents</p>
<div class="scroll"><table><thead><tr><th>Map · seed</th><th class="before">Defense</th><th class="after">Containment</th>
<th>Arrivals / launches</th><th>Compared at</th><th>Enemy minerals Δ</th></tr></thead><tbody>{''.join(rows)}</tbody></table></div>
<p class="note">A negative difference means the opposing team gathered fewer minerals with containment by the same game time.
Select a match for the income curve, raid record and both replays.</p>
<main>{''.join(cards)}</main>
<footer><h3>Reading the comparison</h3>
<p>Each pair uses the same map, starting seed, races and seats. Arrows run from defense to containment.
Unit and building counts are Vesper’s own totals across the full run, including workers. A time limit leaves the outcome unresolved.
Income comparisons stop at the last shared 240-frame checkpoint, within about ten seconds of the shorter run’s end.
Gathered totals include each player’s starting minerals. The largest gaps compare cumulative enemy minerals
at the same checkpoints, giving the first time each extreme occurred.</p>
<p>Curves show combined enemy minerals per minute over the previous 120.96 seconds, sampled every 10.08 seconds.
Gold marks indicate observed arrivals during the shared interval. The raid table covers the entire containment run.
Returned troops reached within ten tiles of the home rally. A dash indicates missing evidence or an incomplete window.</p>
<p>* Losses count the targeted player’s workers and depots across the map from launch to recall or game end.
The last column compares all three opponents’ mineral gains in the two minutes beginning at the first checkpoint at or after arrival.
Other battles and allied decisions also affect these numbers. They cannot establish who caused a loss or how much income a raid denied.</p>
</footer></body></html>"""


def main():
    parser = argparse.ArgumentParser(description="Compare paired --defense team benchmarks on the same starts.")
    parser.add_argument("out", type=Path, help="directory for the report and two CSV files")
    parser.add_argument("--before", nargs="+", required=True, type=Path, help="defense control directories (--no-containment)")
    parser.add_argument("--after", nargs="+", required=True, type=Path, help="containment directories")
    args = parser.parse_args()
    try:
        before, after = games(args.before), games(args.after)
        if not before or before.keys() != after.keys():
            parser.error("Provide the same set of maps and seeds on both sides")
        keys = sorted(before, key=lambda key: (list(MAPS).index(key[0]), key[1]))
        pairs = [(before[k], after[k]) for k in keys]
        records = [compare(k, *pair) for k, pair in zip(keys, pairs)]
    except (OSError, ValueError, KeyError, IndexError) as error:
        parser.error(f"Cannot compare these benchmark files ({error})")
    raids = [dict(map=key[0], seed=key[1], raid=i, **r) for key in keys for i, r in enumerate(after[key].raids, 1)]
    out = args.out
    out.mkdir(parents=True, exist_ok=True)
    write(out / "comparison.csv", records, records[0])
    write(out / "raids.csv", raids, ["map","seed","raid","startFrame","seat","tileX","tileY","kind","squad","reserve",
          "workersSeen","arrivalFrame","near","recallFrame","reason","aliveAtRecall","endFrame","returned",
          "survivors","auditFrame","targetWorkerLoss","targetDepotLoss","windowStart","windowEnd",
          "beforeEnemyGain","afterEnemyGain"])
    (out / "index.html").write_text(report(out, records, pairs), encoding="utf-8")
    print(f"Compared {len(records)} pairs and {len(raids)} raid launches in {out}")


if __name__ == "__main__":
    main()
