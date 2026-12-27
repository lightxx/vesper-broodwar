#!/usr/bin/env python3
"""Build a self-contained, windowless match report alongside benchmark results."""
import csv
import re
import sys
from pathlib import Path
from statistics import median

MAPS = {"crown": "The Sunken Crown", "road": "The Glass Road"}
LABELS = {"terran": "Terran", "protoss": "Protoss", "zerg": "Zerg", "team": "Top vs Bottom", "pt": "Protoss + Terran", "pz": "Protoss + Zerg", "tz": "Terran + Zerg"}
METRICS = [("core", "Cybernetics Core"), ("dragoon", "First Dragoon"), ("nexus2", "Second Nexus"),
           ("mining2", "Mineral return"), ("range", "Dragoon range")]
TECH = [("robotics", "Robotics Facility"), ("observatory", "Observatory"), ("observer", "Observer"),
        ("citadel", "Citadel of Adun"), ("archives", "Templar Archives"), ("templar", "High Templar"),
        ("stormResearch", "Storm research"), ("stormCast", "Storm cast"), ("stargate", "Stargate"), ("scout", "Scout")]
UPGRADES = [("groundWeapons", "Ground weapons"), ("groundArmor", "Ground armor"),
            ("airWeapons", "Air weapons"), ("airArmor", "Air armor"), ("shields", "Plasma shields"),
            ("legs", "Zealot speed"), ("sensorArray", "Observer sight"), ("boosters", "Observer speed"),
            ("amulet", "Templar energy"), ("apialSensors", "Scout sight"), ("thrusters", "Scout speed")]


def clock(frames):
    if not int(frames):
        return "—"
    m, s = divmod(int(frames) * 42 // 1000, 60)
    return f"{m}:{s:02}"


def read(path):
    with path.open(newline="") as stream:
        return list(csv.DictReader(stream))


def chart(history):
    times = [int(h["frame"]) for h in history]
    army = [sum(int(h.get(k, 0)) for k in ("zealots", "dragoons", "templars", "scouts")) for h in history]
    workers = [int(h["probes"]) for h in history]
    limit = max(40, 10*((max(army+workers)+9)//10))
    width = 660
    x = lambda f: 33+width*f/times[-1]
    y = lambda n: 132-120*n/limit
    items = ['<svg role="img" aria-label="Completed Probes and fighting units during the match" viewBox="0 0 720 164">']
    for n in (0,limit//2,limit):
        items.append(f'<path d="M33 {y(n)}h660" stroke="#30414c"/><text x="0" y="{y(n)+4}">{n}</text>')
    for f in (0,times[-1]//4,times[-1]//2,3*times[-1]//4,times[-1]):
        items.append(f'<text x="{x(f)}" y="156" text-anchor="middle">{clock(f) if f else "0:00"}</text>')
    for counts, color in [(workers, "#67d6d3"), (army,"#eeb75b")]:
        coords = " ".join(f"{x(t):.1f},{y(n):.1f}" for t,n in zip(times,counts))
        items.append(f'<polyline stroke="{color}" stroke-width="2.6" stroke-linejoin="round" fill="none" points="{coords}"/>')
    return "".join(items) + "</svg>"


def detail(root, row):
    stem = f'{row["map"]}-{row["race"]}-{row["seed"]}'
    history = read(root / (stem + ".csv"))
    assert (root / (stem + ".rep")).stat().st_size and history[-1]["frame"] == row["frames"]
    def stats(pairs):
        return '<dl>' + ''.join(f'<div><dt>{label}</dt><dd>{value}</dd></div>' for label,value in pairs) + '</dl>'
    tech = stats([(label,clock(row[key])) for key,label in METRICS])
    plan = ""
    if "plan" in row:
        plan = " · " + row["plan"]
        reached = TECH + [(key,label) for key,label in UPGRADES if int(row[key])>0]
        counts = [(label, clock(row[key]) + (f' ×{row[key+"Total"]}' if int(row[key+"Total"])>1 else ""))
                  for key,label in sorted(reached,key=lambda m: int(row[m[0]]) or sys.maxsize)]
        tech += '<p>First completion · × shows repeats or the final upgrade level</p>' + stats(counts)
        tech += f'''<p>Observer movement orders <b>{row["observerMoves"]}</b> · Storm orders <b>{row["stormsOrdered"]}</b>
            · Confirmed Storm casts <b>{row["stormCastTotal"]}</b> · <a href="{stem}-tech.csv">Technology log</a></p>'''
    end = stats([("Peak Probes",row["peakProbes"]),("Peak army",row["peakArmy"]),("Gateways",row["peakGates"]),
                 ("Kills / losses",row["kills"]+" / "+row["losses"]),("Buildings razed",row["razed"])])
    last_force = max((int(h["frame"]) for h in history
                      if any(int(h.get(k, 0)) for k in ("zealots", "dragoons", "templars", "scouts"))), default=0)
    if last_force and int(row["frames"]) - last_force > 1440:
        end += f'<p class="timeout">Last sample with combat troops at {clock(last_force)}. The match continued until {row["fastest"]}.</p>'
    return f'''<details><summary><span class="{row['result']}">{row['result'].upper()}</span>
        <b>{LABELS[row['race']]}</b><span>Seat {row['home']} vs {row['away']}</span><span>{row['fastest']}</span>
        <small>Seed {row['seed']}{plan}</small></summary><section>{tech}
        <p><strong style="color:#67d6d3">Probes</strong>　<strong style="color:#eeb75b">Combat units</strong></p>
        {chart(history)}{end}
        <p><a download href="{stem}.rep">Save replay</a>　<a href="{stem}.csv">Timeline CSV</a>　
        {int(row['frames']):,} frames · Replay {row['replay']}</p></section></details>'''


def tally(games):
    return " · ".join(f"{count} {label}" for key,label in [('win','W'),('loss','L'),('draw','D'),('timeout','timeouts'),('dropped','drops')]
                      if (count:=sum(r['result']==key for r in games)))


def compare(root, games):
    baseline = root / "previous.csv"
    if not baseline.exists():
        return ""
    def key(r):
        return r["map"], r["race"], r["seed"], r["home"], r["away"]
    prior = {key(r): r for r in read(baseline)}
    def outcome(r):
        assert r["result"] in {"win", "loss", "timeout", "draw", "dropped"}
        return f'<span class="{r["result"]}">{r["result"].upper()}</span> {clock(r["frames"])}'
    rows = []
    for r in sorted(games, key=key):
        previous = prior[key(r)]
        assert r["replay"] == previous["replay"] == "verified"
        rows.append(f'''<tr><th scope="row">{MAPS[r["map"]]} <small>#{r["seed"]}</small></th>
            <td>{r["plan"].title()}</td><td>{outcome(previous)}</td><td>{outcome(r)}</td>
            <td>{r["observerTotal"]}</td><td>{r["templarTotal"]}</td><td>{r["scoutTotal"]}</td>
            <td>{r["stormCastTotal"]}</td><td>{r["kills"]} / {r["losses"]}</td></tr>''')
    return f'''<h2>Same starts, different priorities</h2>
        <p>Each row pairs the previous defensive build with the new one on the same map and seed.
        Counts include replacements. Storms count actual casts. The team result depends on all six players.</p>
        <div class="table"><table><thead><tr><th>Match</th><th>Focus</th><th>Previous</th>
        <th>With tech</th><th>Observers</th><th>Templars</th><th>Scouts</th><th>Storms</th><th>Kills / losses</th></tr></thead>
        <tbody>{"".join(rows)}</tbody></table></div><p><a href="previous.csv">Previous defense results</a></p>'''


def main(root):
    style = (root / "style.txt").read_text().strip() if (root / "style.txt").exists() else "FULL"
    style_name = {"DEFENSE": "Defense", "FULL": "Full strength"}[style]
    games = read(root / "results.csv")
    if not games:
        raise ValueError("No completed results")
    for row in games:
        assert row["map"] in MAPS and row["race"] in LABELS
        assert all(re.fullmatch(r"[a-z0-9+:]+", value) for value in row.values())
    games.sort(key=lambda r: (list(LABELS).index(r["race"]), r["away"]))
    singles = [r for r in games if r["race"] in ("protoss","terran","zerg")]
    pairs = [r for r in games if r["race"] in ("pt","pz","tz")]
    teams = [r for r in games if r["race"] == "team"]
    rows = []
    for key, title in MAPS.items():
        local = [r for r in games if r['map']==key]
        if not local:
            continue
        rows.append(f"<article><h2>{title}</h2>")
        for race,label in LABELS.items():
            group = [r for r in local if r["race"]==race]
            if group:
                rows.append(f'<h3>{label} <span>{tally(group)}</span></h3>')
                rows.extend(detail(root,r) for r in group)
        rows.append("</article>")
    heading = "　".join(f"{mode} &nbsp; {tally(group)}" for mode,group in [("1v1",singles),("3v3",teams),("1v2",pairs)] if group)
    cards = []
    for key, label in METRICS + TECH:
        values = [int(r[key]) for r in games if int(r.get(key,0))>0]
        if values:
            cards.append(f"<div><dt>{label}</dt><dd>{clock(median(values))}</dd><small>{len(values)} of {len(games)} games</small></div>")
    team_note = (" In 3v3, two standard Computers played alongside the bot against three others." if teams else "")
    if pairs:
        team_note += " In 1v2, Vesper plays alone against two allied Computers."
    if any("plan" in row for row in games):
        team_note += " Each seed lists the opening priority. Auto uses the default build. Storm casts count unique Vesper projectiles, independently checked in the replay."
    css = '''
    *{box-sizing:border-box}body{max-width:1410px;margin:auto;padding:3vw;background:#0e161c;color:#f1f5f4;font:16px/1.5 system-ui,sans-serif}
    header{border-top:3px solid #67d6d3;padding:24px 0}h1{font-size:clamp(28px,4vw,48px);letter-spacing:-.03em;margin:8px 0}
    p,small,dt,footer{color:#acc0cb}small,dt{font-size:13px}a,.win{color:#67d6d3}.loss{color:#ff998b}.timeout,.draw,.dropped{color:#eeb75b}
    h2{margin-bottom:10px}h3{display:flex;justify-content:space-between;font-size:15px;letter-spacing:.04em;margin:25px 0 8px;color:#acc0cb}
    main,dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,520px),1fr));gap:3vw}
    dl{grid-template-columns:repeat(auto-fit,minmax(90px,1fr));gap:12px}dd{margin:0;font:600 17px/1.5 system-ui;font-variant-numeric:tabular-nums}
    header dd{font-size:25px}details{border-top:1px solid #334650}summary{cursor:pointer;display:grid;grid-template-columns:1.05fr 1.4fr 2fr 1fr 1.4fr 12px;gap:6px;align-items:center;padding:11px 4px;font-size:14px;font-variant-numeric:tabular-nums}
    summary::-webkit-details-marker{display:none}summary:after{content:"+"}details[open] summary:after{content:"−"}
    summary:hover,details[open]{background:#18272f}summary span:first-child{font-weight:bold;font-size:12px}section{padding:1px 14px 5px}section p{font-size:13px}
    svg{width:100%;fill:#acc0cb;font:13px system-ui}footer{margin-top:32px;font-size:14px}
    .table{overflow-x:auto}table{width:100%;border-collapse:collapse;white-space:nowrap;font-size:14px;font-variant-numeric:tabular-nums}
    td,th{padding:12px 10px;text-align:right;border-bottom:1px solid #334650}thead{color:#acc0cb}
    td:nth-child(-n+4),th:nth-child(-n+4){text-align:left}tbody tr:hover{background:#18272f}
    @media(max-width:600px){summary{font-size:12px;grid-template-columns:1fr 1.2fr 1.8fr 1fr 12px}summary small{display:none}}
    '''
    output = f'''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Vesper · Protoss match report</title><style>{css}</style><header><small>SC4J 0.3.0　 /　 HEADLESS MATCHES　 /　 VESPER · PROTOSS　 /　 {style_name}</small>
    <h1>{heading}</h1><p>Median completion times at Fastest, across games reaching each milestone.</p>
    <dl>{"".join(cards)}</dl></header>{compare(root,games)}<p>Open any match to see its build timing, army, economy and replay.
    Seats use the map guide numbers.{team_note}</p><main>{"".join(rows)}</main>
    <footer><a href="results.csv">All results (CSV)</a>{' · <a href="rescue.csv">Help calls (CSV)</a>' if (root/"rescue.csv").exists() else ''} · Local SC4J simulation using installed StarCraft data.
    Times use 42 ms per frame. Curves sample every 240 frames. Mineral return records a loaded Probe headed to the second Nexus.
    Army counts include Zealots, Dragoons, High Templars and Scouts. Unit losses include workers. A timeout is unresolved.</footer></html>'''
    (root/"index.html").write_text(output,encoding="utf-8")


if __name__=="__main__":
    main(Path(sys.argv[1]))
