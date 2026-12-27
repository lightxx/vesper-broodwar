import java.nio.file.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.Player;
import org.fogofwarlabs.sc4j.scr.game.replay.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Generate ordinary replays in an empty scratch directory. No network or player data. */
final class HistoryReplayCheck {
    public static void main(String[] args) throws Exception {
        if (args.length<1 || args.length>4)
            throw new IllegalArgumentException("Expected scratch-directory [crown|road] [initial-seed] [1|2]");
        Path out=Files.createDirectories(Path.of(args[0]));
        var h=new AllyHost(args.length>1 ? args[1] : "crown",args.length>3 ? Integer.parseInt(args[3]) : 2);
        var table=CheckAlly.seats(h,false);
        table.name[0]="Vesper";
        var opts=LobbyTable.createResolutionOptions(AllyHost.TVB);
        int seed=AllyStarts.choose(table,opts,h.center,args.length>2 ? Integer.parseInt(args[2]) : 2001);
        var mpq=MpqArchive.open(h.map);
        var setup=MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY),"Vesper",table,opts,
                AllyHost.TVB.createTemplate(),GameSpeed.FASTEST,true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Offline",24);
        var live=new LiveGame(setup,seed,0);
        try (var work=WorkService.create(WorkSettings.createDefault());
             var data=GameData.loadFrom(LocalLanGuest.INSTALL,work.getRoot().getCompute())) {
            var rt=ReplayRuntime.createLiveGame(live.getReplay(),h.scenario,data,live.getLocalPlayer(),
                    live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000);
            rt.setSourceFile(GameSourceFile.read(h.map));
            try (var sim=rt.getGame()) {
                live.startSession(sim,rt.getFrameTiming());
                rt.start(0);
                if (rt.getFailure()!=null) throw rt.getFailure();
                live.attachReplaySession(rt.getSession());
                // Let the ordinary host play until its simulated idle guests are
                // defeated. Keep simulating after control stops so a winner is recorded.
                boolean playing=true;
                for (int f=0;f<48000;f++) {
                    if (playing) playing=h.tick(live,sim);
                    live.exchangeTurn(f);
                    rt.step(GameSpeed.FASTEST_DURATION);
                    if (rt.getFailure()!=null) throw rt.getFailure();
                    int frame=sim.getCurrentFrame();
                    CheckAlly.check(frame==f+1,"replay stalled at "+frame);
                    if (frame==2400) Files.write(out.resolve("partial.rep"),live.writeReplay(frame,0),StandardOpenOption.CREATE_NEW);
                    boolean won=false;
                    for (int i=0;i<6;i++) {
                        var p=sim.getPlayerTable().getPlayer(i);
                        if (p!=null && p.getVictoryState()==Player.VICTORY_STATE_VICTORY) won=true;
                    }
                    if (!won) continue;
                    CheckAlly.check(frame>2400,"fixture ended before partial save");
                    // Identical game with a different save timestamp. Comparing file
                    // bytes alone would count this twice.
                    Files.write(out.resolve("complete.rep"),live.writeReplay(frame,0),StandardOpenOption.CREATE_NEW);
                    Files.write(out.resolve("resaved.rep"),live.writeReplay(frame,60),StandardOpenOption.CREATE_NEW);
                    CheckAlly.check(Files.mismatch(out.resolve("complete.rep"),out.resolve("resaved.rep"))>=0,
                            "timestamps did not change replay");
                    System.out.println("Replay fixtures for "+h.name+" seed="+seed+" frames="+frame);
                    return;
                }
            }
        }
        throw new AssertionError("no winner before frame cap");
    }
}
