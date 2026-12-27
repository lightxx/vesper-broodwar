import java.io.*;
import java.nio.file.*;
import java.util.*;

import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayFile;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.Player;
import org.fogofwarlabs.sc4j.scr.game.session.setup.GameTemplate;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.SPECIAL_START_LOCATION;

/** One offline pass. The HTML carries only bounded measurements, public positions and typed signals. */
final class MatchDebrief {
    private final ReplayFile replay;
    private final ChkFile map;
    private final int center;
    private final DebriefTrace trace;
    private final StringJoiner snapshots=new StringJoiner(",", "[", "]");
    private final int[][] coords=new int[6][2];
    private final List<ReviewMatch.Seat> seats;
    private int bytes,last=-1;
    private boolean capped;

    static MatchDebrief start(ReplayFile replay,ChkFile map,Game sim,List<ReviewMatch.Seat> seats) {
        var header=replay.getHeader();
        if (header.getType()!=GameTemplate.TYPE_TOP_VS_BOTTOM || header.getSpeed()!=GameSpeed.FASTEST
                || replay.isSavedGameStart() || map.getWidth()!=256 || map.getHeight()!=256) return null;
        int center;
        try { center=AllyStarts.center(map); }
        catch (IllegalArgumentException unknown) { return null; }
        var players=header.getPlayers();
        if (!players.get(center).getName().equals("Vesper") || seats.size()<2) return null;
        for (var s:seats) {
            if (s.slot>=6) return null;
            boolean friendly=Math.floorMod(s.slot-center+1,6)<3;
            if (players.get(s.slot).getTeam()!=(friendly?1:2)) return null;
        }
        return new MatchDebrief(replay,map,sim,center,seats);
    }

    private MatchDebrief(ReplayFile replay,ChkFile map,Game sim,int center,List<ReviewMatch.Seat> seats) {
        this.replay=replay;
        this.map=map;
        this.center=center;
        this.seats=seats;
        for (var u:map.getUnits()) if (u.getUnitId()==SPECIAL_START_LOCATION)
            coords[u.getOwner()]=new int[]{u.getX()/32,u.getY()/32};
        trace=new DebriefTrace(sim,map,center);
        sample(sim,0);
    }

    void sample(Game sim,int frame) {
        if (capped) return;
        String units=trace.units(sim);
        var row=new StringBuilder().append('[').append(frame).append(",\"").append(units)
                .append("\",").append(Arrays.toString(trace.nearby()));
        for (var seat:seats) {
            var v=seat.last;
            // Keep this order in sync with the decoder in debrief.mjs.
            row.append(",[").append(v.workers()).append(',').append(v.bases()).append(',')
                    .append(v.minerals()).append(',').append(v.gas()).append(',').append(v.mined()).append(',')
                    .append(v.gatheredGas()).append(',').append(v.lost()).append(',').append(v.deadWorkers()).append(',')
                    .append(v.deadBuildings()).append(',').append(seat.kills).append(',').append(seat.razed).append(']');
        }
        // Leave headroom for the runtime, Markdown and history on exceptionally long replays.
        if (bytes+row.length()>48_000_000) { capped=true; return; }
        snapshots.add(row.append(']').toString());
        bytes+=row.length();
        last=frame;
    }

    // Defensive JSON string escaping, including the HTML script-data terminator.
    private static String quote(String text) {
        StringBuilder s=new StringBuilder("\"");
        for (char c:text.toCharArray()) {
            if (c=='"' || c=='\\') s.append('\\').append(c);
            else if (c<32 || c=='<' || c=='>' || c=='&' || c>126) s.append("\\u%04x".formatted((int)c));
            else s.append(c);
        }
        return s.append('"').toString();
    }

    private String result(boolean interrupted) {
        if (interrupted || capped || last!=replay.getHeader().getFrames() || replay.getUnknownTypeCount()!=0)
            return "Incomplete";
        int winner=0;
        for (var seat:seats) {
            if (seat.exit>=0 && seat.exit<=last) return "Incomplete";
            if (seat.last.state()==Player.VICTORY_STATE_VICTORY) {
                int team=replay.getHeader().getPlayers().get(seat.slot).getTeam();
                if (winner!=0 && winner!=team) return "Incomplete";
                winner=team;
            } else if (seat.last.state()!=Player.VICTORY_STATE_DEFEATED) return "Incomplete";
        }
        return winner==1?"Victory":winner==2?"Defeat":"Incomplete";
    }

    private String export(Path source,boolean interrupted) {
        var header=replay.getHeader();
        var players=new StringJoiner(",","[","]");
        for (var s:seats) players.add("{\"id\":"+s.slot+",\"race\":"+s.race+",\"team\":"+header.getPlayers().get(s.slot).getTeam()+
                ",\"start\":"+Arrays.toString(coords[s.slot])+",\"exit\":"+s.exit+",\"defeat\":"+s.defeated+"}");
        var events=new StringJoiner(",","[","]");
        boolean matched=false;
        try {
            var cues=DebriefSignals.read(source,replay,map,center);
            matched=cues.matched();
            for (var e:cues.events()) if (e.frame()>=0 && e.frame()<=last)
                events.add("["+e.frame()+","+quote(e.kind())+","+e.x()+","+e.y()+","+quote(e.text())+"]");
        } catch (Exception unavailable) {
            System.err.println("Could not verify match signals. Keeping the replay measurements.");
        }
        return "{\"center\":"+center+",\"length\":"+header.getFrames()+",\"last\":"+last+",\"capped\":"+capped+
                ",\"result\":"+quote(result(interrupted))+",\"players\":"+players+",\"matched\":"+matched+
                ",\"signals\":"+events+",\"terrain\":"+quote(trace.terrain())+",\"samples\":"+snapshots+"}";
    }

    void write(Path source,Path dest,boolean interrupted) throws IOException {
        Path scripts=Path.of(System.getProperty("vesper.templates","scripts"));
        String shell=Files.readString(scripts.resolve("debrief.html"));
        String model=Files.readString(scripts.resolve("debrief.mjs"));
        int split=shell.indexOf("<!--MATCH-->");
        if (split<0) throw new IOException("Missing review template");
        Path tmp=Files.createTempFile(dest.getParent(),".debrief-",".tmp");
        try {
            try (var out=Files.newBufferedWriter(tmp)) {
                out.write(shell,0,split);
                out.write("<script id=\"data\" type=\"application/json\">");
                out.write(export(source,interrupted));
                out.write("</script>\n<script>\n");
                out.write(model);
                out.write("\n</script>\n");
                out.write(shell.substring(split+"<!--MATCH-->".length()));
            }
            Files.move(tmp,dest);
        } finally { Files.deleteIfExists(tmp); }
    }
}
