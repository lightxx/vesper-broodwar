import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.engine.lockstep.PeerTurn;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.NetworkPeerUtils;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Offline shared-vision fixture. One simulated guest controls the SCV and pays
 * for its Command Center. Vesper must issue every escort order herself. */
final class ExpansionTrial {
    private static final int T=32, REQUEST=48, WALK=120, BUILD=648, EVENT=864;
    private enum Case {
        CONTROL(""), HANDOVER("Defenses in place"), SKIRMISH("Defenses in place"),
        CANCEL("Construction gone"), RELEASE("Calling my escort home"),
        AMBUSH("Outnumbered"), HOME("Raid at home");
        final String reason;
        Case(String reason) { this.reason=reason; }
        boolean handover() { return this==HANDOVER || this==SKIRMISH; }
    }

    private record Timing(int arrived,int started) {}

    static void run(GameData data) throws Exception {
        for (String key:List.of("crown","road")) {
            var host=new AllyHost(key,2);
            var baseline=trial(host,data,Case.CONTROL);
            for (Case test:Case.values()) if (test!=Case.CONTROL) {
                var response=trial(host,data,test);
                // Catch the case where the guards leave the building site open
                // but box the worker in on the way there.
                check(response.arrived<=baseline.arrived+24 && response.started<=baseline.started+24,
                        host.name+" worker delayed by escort "+baseline+" -> "+response);
            }
        }
    }

    private static void check(boolean ok,String why) { CheckAlly.check(ok,why); }

    // One allied turn. Use the same selection, build and cancel commands as a player.
    private static void order(Game sim,LiveGame live,Unit unit,int type,byte[] command) {
        int handle=sim.getUnitSystem().getUnitPool().getHandle(unit.getIndex());
        var select=ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE,Integer.BYTES,
                new long[]{Integer.toUnsignedLong(handle)});
        var turn=new java.io.ByteArrayOutputStream();
        turn.writeBytes(ReplayCommandCodecs.prefixType(ReplayCommandIds.SELECT_121,
                ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121,select)));
        turn.writeBytes(ReplayCommandCodecs.prefixType(type,command));
        live.recordTurnStep(List.of(new PeerTurn(NetworkPeerUtils.getPeer(1),turn.toByteArray())),sim.getCurrentFrame());
    }

    private static int[] spawn(Game sim,int type,int owner,int count,int x,int y) {
        var pool=sim.getUnitSystem().getUnitPool();
        int[] handles=new int[count];
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<count;i++) {
                var unit=Objects.requireNonNull(sim.getTriggerUnitActions().createUnit(
                        type,x+i%3*44,y+i/3*44,owner,100000),"fixture placement");
                handles[i]=pool.getHandle(unit.getIndex());
            }
            return handles;
        } finally { scope.endFramePhase(); }
    }

    private static int within(Game sim,int[] handles,int x,int y,int tiles) {
        int count=0;
        var pool=sim.getUnitSystem().getUnitPool();
        for (int id:handles) {
            var u=pool.resolveHandle(id);
            if (u==null || u.getPrimaryOrder()==ScrOrderIds.DIE || u.getHitPoints()<=0 || u.getSpriteOrNull()==null) continue;
            if (tiles<0 || AllyEconomy.distance(u,x,y)<=tiles*tiles*T*T) count++;
        }
        return count;
    }

    private static Unit construction(Game sim,int ally,int x,int y) {
        var pool=sim.getUnitSystem().getUnitPool();
        for (int i=pool.getFirstOwnerIndex(ally);i!=0;i=pool.getNextOwnerIndex(i)) {
            var u=pool.getUnit(i);
            if (u.getUnitId()==TERRAN_COMMAND_CENTER && u.getPrimaryOrder()!=ScrOrderIds.DIE &&
                    u.getSpriteOrNull()!=null && AllyEconomy.distance(u,x,y)==0) return u;
        }
        return null;
    }

    private static Timing trial(AllyHost host,GameData data,Case test) throws Exception {
        var table=CheckAlly.seats(host,false);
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
            var pool=sim.getUnitSystem().getUnitPool();
            int me=host.center, ally=live.findSlot(1), enemy=live.findSlot(3);
            var ai=new AllyTactics(host.scenario,AllyStyle.DEFENSE);
            ai.enableDiscussion();
            var site=Objects.requireNonNull(new AllyMines(host.scenario).resolve(ally,"natural",null));
            int x=site.x(),y=site.y();
            var home=pool.getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
            var player=sim.getPlayerTable().requirePlayer(ally);
            player.setMinerals(400);
            Unit worker=null;
            for (int i=pool.getFirstOwnerIndex(ally);i!=0;i=pool.getNextOwnerIndex(i))
                if (pool.getUnit(i).getUnitId()==TERRAN_SCV) worker=pool.getUnit(i);
            var start=Objects.requireNonNull(worker).getSpriteOrNull();
            spawn(sim,PROTOSS_ZEALOT,me,10,home.getX()+6*T,home.getY()+2*T);
            spawn(sim,PROTOSS_OBSERVER,me,1,home.getX(),home.getY());
            int[] eyes=spawn(sim,PROTOSS_OBSERVER,me,1,start.getX()+3*T,start.getY());
            int[] guards=spawn(sim,PROTOSS_DRAGOON,me,4,start.getX()+4*T,start.getY()+4*T);
            String trial=host.name+" expansion "+test;
            int arrived=-1,started=-1,completed=-1,ended=-1,covered=0,scouted=-1,defenses=-1;
            var reports=new ArrayList<String>();
            for (int f=0;f<8400;f++) {
                var cc=construction(sim,ally,x,y);
                if (cc!=null && started<0) started=f;
                if (cc!=null && completed<0 && (cc.getStatus()&UnitStatusFlags.COMPLETED)!=0) completed=f;
                if (arrived<0 && f<=EVENT && AllyEconomy.distance(worker,x,y)<=4*4*T*T) arrived=f;
                if (f==WALK) {
                    var move=ReplayTargetCommand.createRightClick(x-T,y+80,0,Integer.BYTES,NONE,0);
                    order(sim,live,worker,ReplayCommandIds.RIGHT_CLICK_121,
                            ReplayCommandCodecs.encode(ReplayCommandCodecs.RIGHT_CLICK_121,move));
                }
                if (f==BUILD) {
                    if (test!=Case.CONTROL) check(within(sim,guards,x,y,12)>=3 && within(sim,guards,x,y,3)==0,
                            trial+" missing guards or blocked footprint");
                    var build=new ReplayBuildCommand(ScrOrderIds.PLACE_BUILDING,x/T-2,y/T-1,TERRAN_COMMAND_CENTER);
                    order(sim,live,worker,ReplayCommandIds.BUILD,ReplayCommandCodecs.encode(ReplayCommandCodecs.BUILD,build));
                }
                if (f==EVENT) {
                    check(cc!=null && started>BUILD && player.getMinerals()==0,trial+" SCV could not build");
                    switch (test) {
                        case CANCEL -> order(sim,live,cc,ReplayCommandIds.CANCEL_BUILD,new byte[0]);
                        case RELEASE -> {
                            var reply=ai.expansionOrder(live,sim,ally,true,"natural",null,true);
                            reports.add(reply);
                            if (reply.contains(test.reason)) ended=f;
                        }
                        case AMBUSH,SKIRMISH -> spawn(sim,ZERG_ZERGLING,enemy,test==Case.AMBUSH?12:2,x-7*T,y+T);
                        case HOME -> spawn(sim,PROTOSS_ZEALOT,enemy,2,home.getX()-5*T,home.getY());
                        case HANDOVER, CONTROL -> { }
                    }
                }
                if (test.handover() && completed>=0 && f==completed+120) {
                    check(within(sim,guards,x,y,12)>=3,trial+" left the mine before handover");
                    defenses=f;
                    spawn(sim,TERRAN_MARINE,ally,4,x-5*T,y+T);
                }
                ai.tick(live,sim);
                if (f==REQUEST && test!=Case.CONTROL) {
                    var reply=ai.expansionOrder(live,sim,ally,true,"natural",null,false);
                    reports.add(reply);
                    check(ai.escorting() && reply.contains("fog"),trial+" "+reply);
                }
                for (var n=ai.expansionNotice();n!=null;n=ai.expansionNotice()) {
                    check(n.net()==1 && n.whisper() && AllyRadio.encode(n.line(),true).length<=81,trial+" wrong audience");
                    reports.add(n.line());
                    if (n.line().contains(test.reason)) ended=f;
                }
                // Count cover en route, excluding time already spent at the destination.
                if (test!=Case.CONTROL && f>=WALK && f<BUILD && f%24==0) {
                    var s=worker.getSpriteOrNull();
                    if (AllyEconomy.distance(worker,x,y)>10*10*T*T &&
                            within(sim,guards,s.getX(),s.getY(),10)>=3) covered++;
                    if (scouted<0 && within(sim,eyes,x,y,8)==1) scouted=f;
                }
                if (test==Case.CONTROL && completed>=0) {
                    check(arrived>WALK && started>BUILD && completed>started,trial+" missing control build");
                    System.out.println("PASS "+trial+" arrived="+arrived+" build="+started+" ready="+completed);
                    return new Timing(arrived,started);
                }
                if (f>REQUEST && !ai.escorting() && test!=Case.CONTROL) {
                    int survivors=within(sim,guards,0,0,-1);
                    int kills=Arrays.stream(guards).mapToObj(pool::resolveHandle).filter(Objects::nonNull)
                            .mapToInt(Unit::getKillCount).sum();
                    String result=trial+" arrived="+arrived+" kills="+kills+" scout="+scouted+
                            " build="+started+" ready="+completed+" recall="+ended+
                            " home="+f+" survivors="+survivors+" coverSamples="+covered+" "+reports;
                    check(ended>=EVENT && f>ended && survivors>0 && covered>=3 && scouted>0 && scouted<arrived,result);
                    check(reports.stream().anyMatch(t->t.contains("Guards in position")),result);
                    check(reports.getLast().contains("Escort back home") &&
                            within(sim,guards,home.getX(),home.getY(),9)==survivors,result);
                    check(within(sim,eyes,home.getX(),home.getY(),9)==1,result);
                    if (test.handover()) check(cc!=null && completed>started && defenses>completed && ended>defenses,result);
                    if (test==Case.SKIRMISH) check(kills==2 && reports.stream().anyMatch(t->t.contains("Enemy contact")),result);
                    if (test==Case.CANCEL) check(cc==null && player.getMinerals()==300,result);
                    System.out.println("PASS "+result);
                    return new Timing(arrived,started);
                }
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
            }
            throw new AssertionError(trial+" timeout "+reports);
        }
    }
}
