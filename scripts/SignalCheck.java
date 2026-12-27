import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Use the synthetic Vesper replay as a source of player slots, map geometry and match metadata. */
final class SignalCheck {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Path fixture=Path.of(args[0]);
        var file=ReplayFile.parse(Files.readAllBytes(fixture));
        var map=ChkFile.parseTolerant(file.getMapData());
        int center=AllyStarts.center(map), nw=(center+5)%6;
        var h=file.getHeader();
        int guest=h.getPlayers().get(nw).getId();
        var main=map.getUnits().stream().filter(u->u.getUnitId()==SPECIAL_START_LOCATION && u.getOwner()==nw)
                .findFirst().orElseThrow();
        int x=main.getX(), y=main.getY();
        var ping=ReplayCommandCodecs.encode(ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(x,y));
        var selection=ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE,Integer.BYTES,new long[]{1,2});
        var ids=ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121,selection);
        var order=ReplayTargetCommand.createTargetedOrder(x,y,0,Integer.BYTES,NONE,ScrOrderIds.ATTACK_MOVE,0);
        var attack=ReplayCommandCodecs.encode(ReplayCommandCodecs.TARGETED_ORDER_121,order);
        var commands=new ArrayList<>(List.of(
                new ReplayCommand(10,guest,ReplayCommandIds.MINIMAP_PING,ping),
                new ReplayCommand(11,-1,ReplayCommandIds.MINIMAP_PING,ping),
                new ReplayCommand(12,guest,ReplayCommandIds.MINIMAP_PING,new byte[]{1,2}),
                new ReplayCommand(13,guest,ReplayCommandIds.MINIMAP_PING,new byte[]{0,32,1,1}),
                new ReplayCommand(14,0,ReplayCommandIds.TARGETED_ORDER_121,attack),
                new ReplayCommand(h.getFrames()+1,guest,ReplayCommandIds.MINIMAP_PING,ping)));
        for (int frame:new int[]{50,74,800}) {
            commands.add(new ReplayCommand(frame,0,ReplayCommandIds.SELECT_121,ids));
            commands.add(new ReplayCommand(frame,0,ReplayCommandIds.TARGETED_ORDER_121,attack));
        }

        Path tmp=Files.createTempDirectory("signals-").toRealPath();
        try {
            var dir=Files.createDirectories(tmp.resolve("build/sc4j/matches"));
            var replay=Files.copy(fixture,dir.resolve("Vesper-1-2.rep"));
            var log=dir.getParent().resolve("host-20000101-000000.log");
            var turns=DebriefSignals.read(replay,file,map,center,commands);
            var events=turns.events();
            check(!turns.matched() && events.size()==3 && events.getFirst().kind().equals("ping")
                    && events.getFirst().x()==x/32 && events.getFirst().y()==y/32
                    && events.get(1).kind().equals("order") && events.get(1).frame()==50
                    && events.getLast().frame()==800,"turn filtering and order burst");
            String start="00:00 Selected neighboring starts for "+h.getMap()+" (seed "+h.getRandomSeed()+")\n"
                    +"00:00:01 GAME: map byte match, local player=0 frame ms=42\n";
            String finish="00:08 MATCH_REPLAY "+replay+"\n";
            String body="""
                    00:01:01 VESPER_WARNING frame=100 ping=true 4 Marines closing on NW main from SE!
                    00:01:02 VESPER_HELP frame=110 Help at my main! I see 8 units from 2 opponents.
                    00:01:03 VESPER_PUSH frame=120 Get ready! 14/18 fighters. Planning a push toward southwest.
                    00:01:04 VESPER_PUSH frame=130 Moving out! Pushing southwest with 14.
                    00:01:05 VESPER_PUSH frame=140 Hit 220,204. SW +6s, NW +5s, me +4s. Meet in ~40s.
                    ESCORT_START frame=150 slot=1 site=83,45 guards=4 eye=true fog=false
                    COVER_START frame=160 slot=2 requested=true post=28,39 guards=3 column=4
                    00:01:06 Guard priority at frame 170: first
                    00:01:07 VESPER_WARNING frame=180 ping=true 4 Marines spotted near NW main! unrelated
                    00:01:08 VESPER_IN 8 private unrelated VESPER_PUSH frame=190 Moving out! Pushing west with 5.
                    00:01:09 VESPER_PUSH frame=200 Moving out! Pushing unrelated with 4.
                    COVER_START frame=220 slot=1 requested=true post=256,40 guards=4 column=4
                    00:01:10 VESPER_HELP frame=999999999 Help at my expansion! I see 6 units from 2 opponents.
                    """;
            for (String invalid:List.of(start+body,start+body+finish.replace("Vesper-1","Vesper-3"),
                    start.replace("seed ","seed 9")+body+finish,
                    start+body+"00:08 END frame=247 syncMismatches=0 elapsedSeconds=10.4\n"+finish)) {
                Files.writeString(log,invalid);
                check(DebriefSignals.read(replay,file,map,center,commands).equals(turns),"invalid host trace accepted");
            }
            Files.writeString(log,start+body+finish);
            var result=DebriefSignals.read(replay,file,map,center,commands);
            check(result.matched() && result.events().size()==11,"log selection");
            check(result.events().stream().filter(e->e.kind().equals("warning")).count()==2
                    && result.events().stream().noneMatch(e->e.text().contains("unrelated"))
                    && result.events().stream().anyMatch(e->e.frame()==100 && e.x()==x/32 && e.y()==y/32)
                    && result.events().stream().anyMatch(e->e.frame()==150 && e.x()==83 && e.y()==45)
                    && result.events().stream().anyMatch(e->e.frame()==130 && e.x()==-1 && e.y()==-1),
                    "warning, order and identity boundaries");
            Files.copy(log,dir.getParent().resolve("host-20000101-000001.log"));
            check(DebriefSignals.read(replay,file,map,center,commands).equals(turns),"ambiguous host logs");
            System.out.println("PASS debrief warnings, group orders, recorded pings, strict log matching and privacy");
        } finally {
            try (var files=Files.walk(tmp)) {
                for (var path:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
