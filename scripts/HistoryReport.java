import java.io.IOException;
import java.util.*;

/** A local, self-contained view of the same validated rows the host uses. */
final class HistoryReport {
    private static final String TOP="""
        <!doctype html><html lang="en"><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
        <title>Vesper · Opening patrols</title>
        <style>
        :root{color-scheme:dark;--ink:#eeedf6;--mute:#a8aec7;--mint:#66dec0;--gold:#ffbf7f;--line:#313748}
        *{box-sizing:border-box}body{margin:0 auto;padding:44px 5% 64px;max-width:1180px;background:#0d1019;
        color:var(--ink);font:16px/1.48 -apple-system,BlinkMacSystemFont,system-ui,sans-serif}
        header{display:flex;align-items:center;justify-content:space-between;color:var(--mint);letter-spacing:.13em;
        text-transform:uppercase;font:bold 13px ui-monospace,monospace}h1{font-size:clamp(34px,5vw,56px);
        font-weight:600;letter-spacing:-.05em;line-height:1.04;margin:30px 0 16px}
        p{max-width:78ch;margin:.4em 0;color:var(--mute)}
        section{margin-top:22px;border-radius:16px;border:1px solid var(--line);background:#161b28;padding:26px}
        h2{margin:0 0 3px;font-size:23px;letter-spacing:-.02em}h2 span,b{color:var(--mint)}
        small,code{font:13px ui-monospace,monospace;color:var(--mute)}
        article{display:flex;align-items:center;gap:22px;flex-wrap:wrap;margin:23px 0 16px}
        i{display:inline-block;width:25px;height:13px;margin:0 3px;border-radius:4px;
        border:1px dashed #59617b}i.raid{background:var(--gold);border:none}i.calm{background:#5e6b8f;border:none}
        details{margin-top:16px}summary{cursor:pointer;color:var(--mint);font-weight:550}
        .scroll{overflow-x:auto}table{width:100%;border-collapse:collapse;white-space:nowrap;margin-top:12px;
        font-size:14px;font-variant-numeric:tabular-nums}th,td{text-align:right;border-top:1px solid var(--line);
        padding:11px 9px}th{font-size:12px;color:var(--mute);font-weight:500}th:first-child,td:first-child{text-align:left;padding-left:0}
        .warn{color:var(--gold)}footer{margin-top:26px;font-size:14px} @media(max-width:600px){section{padding:16px}body{padding:24px 12px}}
        </style>
        <header>Vesper / Opening patrols <span>Local history</span></header>
        <h1>Where could we use backup?</h1>
        <p>Vesper offers two spare guards after early raids in at least three of the last five qualifying games
        on the same flank. Each block represents one game, newest first. Amber marks a raid, blue means none
        was seen and an outline means no game yet.</p>
        """;

    private static String time(int frame) { return frame<0 ? "—" : AllyHistory.clock(frame); }

    private static void group(StringBuilder out,String name,List<AllyHistory.Row> rows) {
        out.append("<tr><td>").append(name).append("</td><td>").append(rows.size()).append("</td>");
        if (rows.isEmpty()) { out.append("<td colspan=5>Waiting for games</td></tr>"); return; }
        out.append(String.format(Locale.ROOT,"<td>%d</td><td>%d</td><td>%.1f</td><td>%.1f</td><td>%d</td></tr>",
                rows.stream().filter(r->r.guest().raid()>=0).count(),rows.stream().filter(r->r.guest().backup()>=0).count(),
                rows.stream().mapToInt(r->r.guest().workerLosses()).average().orElseThrow(),
                rows.stream().mapToInt(r->r.guest().buildingLosses()).average().orElseThrow(),
                rows.stream().filter(r->r.match().won()).count()));
    }

    static String render(AllyHistory data) {
        var out=new StringBuilder(TOP);
        var all=data.entries();
        if (all.isEmpty()) out.append("<section>No recorded games. Enable --learn when hosting.</section>");
        for (var p:all.stream().map(AllyHistory.Row::profile).distinct().toList()) {
            var rows=all.reversed().stream().filter(r->r.profile().equals(p)).toList();
            var eligible=rows.stream().filter(AllyHistory.Row::completeWindow).toList();
            var recent=eligible.stream().limit(5).toList();
            long raids=recent.stream().filter(r->r.guest().raid()>=0).count();
            out.append("<section><h2>").append(p.map().equals("road")?"The Glass Road":"The Sunken Crown")
                    .append(" <span>· ").append(p.label()).append("</span></h2><code>").append(p.key()).append("</code><article><div>");
            for (int i=0;i<5;i++) out.append(i>=recent.size()?"<i></i>":recent.get(i).guest().raid()>=0?"<i class=raid></i>":"<i class=calm></i>");
            out.append("</div><span>").append(raids).append(" of ").append(recent.size()).append(" with early raids</span><b>")
                    .append(data.paused(p)?"Offers paused":data.suggest(p)==null?"Usual patrol":"Offer extra cover").append("</b></article>");
            out.append("<div class=scroll><table><tr><th>Patrol</th><th>Games</th><th>Raids</th><th>Backup</th><th>Avg workers lost</th><th>Avg buildings lost</th><th>Wins</th></tr>");
            group(out,"Usual",eligible.stream().filter(r->r.extraFrames()==0).toList());
            group(out,"Extra",eligible.stream().filter(r->r.extraFrames()>0).toList());
            out.append("</table></div><details open><summary>Match evidence</summary><div class=scroll><table><tr><th>Match</th><th>Result</th><th>Length</th><th>Race</th><th>Second base</th><th>First raid</th><th>Backup</th><th>Workers lost</th><th>Buildings lost</th><th>Extra patrol</th></tr>");
            for (var row:rows) {
                var s=row.guest();
                out.append(("<tr><td><code>%s</code></td><td>%s</td><td>%s</td><td>%s</td><td>%s</td>"
                        +"<td class=warn>%s</td><td>%s</td><td>%d</td><td>%d</td><td>%s</td></tr>").formatted(
                        row.ref(),row.match().won()?"Win":"Loss",time(row.match().frames())+(row.completeWindow()?"":" (short)"),
                        List.of("Zerg","Terran","Protoss").get(s.race()),time(s.secondBase()),time(s.raid()),time(s.backup()),
                        s.workerLosses(),s.buildingLosses(),row.extraFrames()==0?"Usual":row.extraFrames()<0?"Unavailable":time(row.extraFrames())));
            }
            out.append("</table></div></details></section>");
        }
        return out+"""
            <footer><p>Raid, backup and losses cover the first ten minutes at Fastest. Three visible attackers near the main
            for two consecutive samples count as a raid. Backup means two of Vesper’s fighters were seen nearby.
            These times need not overlap. A dash means the event was unobserved.</p>
            <p>Extra patrol measures time assigned. Short games and accepted patrols that never deployed
            are excluded from the comparison. Differences between groups can reflect other changes too.</p></footer></html>
            """;
    }
    public static void main(String[] args) throws IOException {
        System.out.println(AllyHistory.writeReport(HistoryReport::render));
    }
}
