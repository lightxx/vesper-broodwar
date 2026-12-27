import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Controlled scouting trials. Vesper must mine, expand, build and train from scratch.
 * Only the production handoff changes within each pair. Both runs recognize threats.
 * Timings are frames after placement, with -1 for no recognition. */
final class CounterTrial {
    private static final int PLACED=6880, END=15600;
    private enum Sight { SCOUTS, AIR, CLOAK }
    private record Result(int recognized,int firstObserver,int tenthDragoon,int dragoons,int zealots,
                          int observers,int probes,int minerals,int gas,int cannons) {}

    static void run(GameData data) throws Exception {
        for (String key:List.of("crown","road")) {
            var host=new AllyHost(key,2);
            var quiet=trial(host,data,Sight.SCOUTS,true);
            CheckAlly.check(quiet.recognized<0,"switched on scouts "+quiet);
            System.out.println("PASS "+host.name+" scouts "+quiet);
            for (var sight:List.of(Sight.AIR,Sight.CLOAK)) {
                var control=trial(host,data,sight,false);
                var response=trial(host,data,sight,true);
                String report=host.name+" "+sight+" control="+control+" adaptive="+response;
                CheckAlly.check(response.recognized>0 && response.recognized<=144 && response.recognized==control.recognized,report);
                CheckAlly.check(response.minerals*100>=control.minerals*95 && response.gas*100>=control.gas*95,report);
                if (sight==Sight.AIR) CheckAlly.check(response.dragoons>control.dragoons &&
                        response.tenthDragoon<=control.tenthDragoon,report);
                else CheckAlly.check(response.observers>control.observers && response.firstObserver<control.firstObserver,report);
                System.out.println("PASS "+report);
            }
        }
    }

    // Away from either economy, a teammate's Observer provides ordinary shared sight.
    // The negative control includes a lone Mutalisk and a cloaked, unarmed enemy scout.
    private static List<Unit> place(Game sim,LiveGame live,Sight sight,int me) {
        int x=(me==1?47:113)*32, y=(me==1?76:86)*32;
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            var a=sim.getTriggerUnitActions();
            Objects.requireNonNull(a.createUnit(PROTOSS_OBSERVER,x,y,live.findSlot(1),100000));
            var enemies=new ArrayList<Unit>();
            int flock=switch (sight) { case SCOUTS -> 1; case AIR -> 6; case CLOAK -> 0; };
            for (int i=0;i<flock;i++)
                enemies.add(Objects.requireNonNull(a.createUnit(ZERG_MUTALISK,x+64+(i%3)*48,y+(i/3)*48,live.findSlot(3),100000)));
            if (sight!=Sight.AIR) {
                int type=sight==Sight.CLOAK?PROTOSS_DARK_TEMPLAR:PROTOSS_OBSERVER;
                enemies.add(Objects.requireNonNull(a.createUnit(type,x,y,live.findSlot(4),100000)));
            }
            return enemies;
        } finally { scope.endFramePhase(); }
    }

    private static Result trial(AllyHost host,GameData data,Sight sight,boolean adapt) throws Exception {
        var table=CheckAlly.seats(host,false);
        // Keep the remaining players idle to isolate production from incidental raids.
        for (int id=3;id<6;id++) {
            table.type[id]=MeleeGameSetup.TYPE_HUMAN;
            table.playerId[id]=id;
            table.name[id]="Enemy"+id;
        }
        var opts=LobbyTable.createResolutionOptions(AllyHost.TVB);
        int seed=AllyStarts.choose(table,opts,host.center,2001);
        var mpq=MpqArchive.open(host.map);
        var setup=MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY),"Seat0",table,opts,
                AllyHost.TVB.createTemplate(),GameSpeed.FASTEST,true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Neighbors",24);
        var live=new LiveGame(setup,seed,0);
        try (var rt=ReplayRuntime.createLiveGame(live.getReplay(),host.scenario,data,live.getLocalPlayer(),
                live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000)) {
            rt.setSourceFile(GameSourceFile.read(host.map));
            var sim=rt.getGame();
            live.startSession(sim,rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            var tactics=new AllyTactics(host.scenario,AllyStyle.DEFENSE);
            var economy=new AllyEconomy(AllyStyle.DEFENSE);
            int recognized=-1, first=-1, tenth=-1, me=host.center;
            var count=sim.getPlayerTable().getUnitAccounting();
            List<Unit> enemies=List.of();
            for (int f=0;f<END;f++) {
                if (f==PLACED) enemies=place(sim,live,sight,me);
                economy.pressure(tactics.underAttack());
                economy.tick(live,sim);
                tactics.tick(live,sim);
                if (adapt) economy.adapt(tactics);
                boolean air=tactics.counters.antiAir(), cloak=tactics.counters.detection();
                if (air || cloak) {
                    CheckAlly.check(f>PLACED && air==(sight==Sight.AIR) && cloak==(sight==Sight.CLOAK),"wrong counter");
                    if (recognized<0) recognized=f-PLACED;
                }
                if (f==PLACED+96) for (Unit u:enemies) {
                    int bit=1<<me;
                    CheckAlly.check((u.getSpriteOrNull().getVisibilityFlags() & bit)!=0,"missing shared sight");
                    if (u.getUnitId()!=ZERG_MUTALISK)
                        CheckAlly.check((u.getStatus() & UnitStatusFlags.REQUIRES_DETECTOR)!=0
                                && (u.getDetectionFlags() & bit)!=0,"missing shared detection");
                }
                if (first<0 && count.getCompletedTypeCount(PROTOSS_OBSERVER,me)>0) first=f-PLACED;
                if (tenth<0 && count.getCompletedTypeCount(PROTOSS_DRAGOON,me)>=10) tenth=f-PLACED;
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
            }
            var p=sim.getPlayerTable().requirePlayer(me);
            var result=new Result(recognized,first,tenth,count.getCompletedTypeCount(PROTOSS_DRAGOON,me),
                    count.getCompletedTypeCount(PROTOSS_ZEALOT,me),count.getCompletedTypeCount(PROTOSS_OBSERVER,me),
                    count.getCompletedTypeCount(PROTOSS_PROBE,me),p.getGatheredMinerals(),p.getGatheredGas(),
                    count.getCompletedTypeCount(PROTOSS_PHOTON_CANNON,me));
            CheckAlly.check(result.probes==30 && count.getCompletedTypeCount(PROTOSS_NEXUS,me)>=2 &&
                    result.cannons>=2 && result.zealots+result.dragoons>=20 && first>0 && tenth>0,
                    "opening lost core defenses "+host.name+" "+sight+" "+result);
            for (Unit nexus:economy.bases)
                CheckAlly.check(economy.defenses.stream().anyMatch(u->u.getUnitId()==PROTOSS_PHOTON_CANNON &&
                        (u.getStatus() & (UnitStatusFlags.COMPLETED | UnitStatusFlags.DISABLED))==UnitStatusFlags.COMPLETED &&
                        AllyEconomy.distance(u,nexus)<=8*8*1024),"missing powered cannon "+result);
            return result;
        }
    }
}
