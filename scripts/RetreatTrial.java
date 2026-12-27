import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Same simulated pursuit on both sides of each comparison. Only the rearguard
 * policy changes. All combat, collision, vision and casualties come from SC4J. */
final class RetreatTrial {
    private static final int ALLIES=8, PURSUERS=10, SCREEN=6, RESERVE=10, TILE=32;
    private enum Mode { CONTROL, REQUEST, DELAYED, AUTO }
    private record Trial(int survivors,int safe,int losses,int started,int ended,int returned) {}

    static void run(GameData data) throws Exception {
        for (String key:List.of("crown","road")) {
            var host=new AllyHost(key,2);
            var baseline=trial(host,data,Mode.CONTROL);
            var covered=trial(host,data,Mode.REQUEST);
            var delayed=trial(host,data,Mode.DELAYED);
            var auto=trial(host,data,Mode.AUTO);
            String result=host.name+" retreat control="+baseline+" requested="+covered+" delayed="+delayed+" automatic="+auto;
            CheckAlly.check(baseline.started<0 && covered.started==24 && auto.started>24,result);
            CheckAlly.check(delayed.started==96 && delayed.ended>delayed.started && delayed.safe==delayed.survivors,result);
            for (var trial:List.of(covered,auto)) {
                CheckAlly.check(trial.ended>trial.started && trial.safe>baseline.safe &&
                        trial.safe==trial.survivors && trial.losses<SCREEN,result);
            }
            System.out.println("PASS "+result);
        }
    }

    // Only the two synthetic participants receive fixture orders. Vesper must
    // assemble and dispatch her own force through her normal turn buffer.
    private static int[] spawn(Game sim,int type,int owner,int count,int x,int y,int order,int tx,int ty) {
        int[] handles=new int[count];
        var scope=sim.getExecutionScope();
        var pool=sim.getUnitSystem().getUnitPool();
        scope.beginFramePhase(0);
        try {
            var actions=sim.getTriggerUnitActions();
            for (int i=0;i<count;i++) {
                int dx=(i%3-1)*40,dy=(i/3-1)*40;
                Unit u=Objects.requireNonNull(actions.createUnit(type,x+dx,y+dy,owner,100000),"fixture placement");
                if (order>=0) actions.issueUnitOrder(u,order,tx,ty,100000);
                handles[i]=pool.getHandle(u.getIndex());
            }
        } finally { scope.endFramePhase(); }
        return handles;
    }

    // Pool handles remain generation-safe if a fallen fighter's slot is reused.
    private static int alive(Game sim,int[] handles,int x,int y,int radius) {
        int n=0;
        var pool=sim.getUnitSystem().getUnitPool();
        for (int handle:handles) {
            var u=pool.resolveHandle(handle);
            if (u==null || u.getHitPoints()<=0 || u.getPrimaryOrder()==ScrOrderIds.DIE) continue;
            var sp=u.getSpriteOrNull();
            if (sp!=null && (radius<0 || Math.hypot(sp.getX()-x,sp.getY()-y)<=radius)) n++;
        }
        return n;
    }

    private static Trial trial(AllyHost host,GameData data,Mode mode) throws Exception {
        var table=CheckAlly.seats(host,false);
        table.type[3]=MeleeGameSetup.TYPE_HUMAN;
        table.playerId[3]=3;
        table.name[3]="Pursuer";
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
            var home=pool.getUnit(AllyBenchmark.initialNexus(sim,host.center)).getSpriteOrNull();
            var ai=new AllyTactics(host.scenario,AllyStyle.DEFENSE,mode!=Mode.CONTROL);
            int ally=live.findSlot(1),foe=live.findSlot(3);
            CheckAlly.check(ally==(host.center+5)%6 && foe>=0,"unexpected trial seats");
            // Cross towards the first human's northwest main. The bridges have
            // opposite diagonals. Both groups receive one order to the same exit.
            boolean crown=host.center==1;
            int dir=crown?1:-1;
            int bx=(crown?47:102)*TILE,by=(crown?76:80)*TILE;
            int destX=bx+dir*(crown?18:20)*TILE,destY=by-(crown?10:4)*TILE;
            int beginX=bx-dir*11*TILE,beginY=by+6*TILE;
            int[] allies=spawn(sim,TERRAN_MARINE,ally,ALLIES,beginX,beginY,ScrOrderIds.MOVE,destX,destY);
            spawn(sim,ZERG_ZERGLING,foe,PURSUERS,beginX-dir*2*TILE,beginY+6*TILE,ScrOrderIds.ATTACK_MOVE,destX,destY);
            int[] reserve=spawn(sim,PROTOSS_ZEALOT,host.center,RESERVE,home.getX()+190,home.getY()+64,-1,0,0);
            int[] group=spawn(sim,PROTOSS_DRAGOON,host.center,SCREEN,bx+dir*13*TILE,by-13*TILE,-1,0,0);
            int started=-1,ended=-1,returned=-1;
            int rallyX=(crown?32:130)*TILE,rallyY=(crown?121:38)*TILE;
            boolean crossed=false,released=false;
            // Keep measuring through the full return trip. A shorter 30-second
            // window missed several losses after the all-clear.
            for (int f=0;f<1920;f++) {
                ai.tick(live,sim);
                // Inject the same request at the first scan, or 72 frames later
                // to model about three seconds of conversation latency.
                if (mode==Mode.REQUEST && f==24 || mode==Mode.DELAYED && f==96) {
                    var reply=ai.requestCover(ally,f);
                    CheckAlly.check(ai.covering() && reply.contains("bridge"),"missing bridge screen: "+reply);
                }
                if (ai.covering()) {
                    if (started<0) started=f;
                    CheckAlly.check(ended<0,"duplicate assignment");
                } else if (started>=0 && ended<0) ended=f;
                if (ended>=0 && returned<0 && !ai.reserved()) {
                    int survivors=alive(sim,group,0,0,-1);
                    CheckAlly.check(survivors>0 && alive(sim,group,rallyX,rallyY,8*TILE)==survivors,
                            "detachment released before returning to home rally");
                    returned=f;
                }
                for (var note=ai.coverNotice();note!=null;note=ai.coverNotice()) {
                    CheckAlly.check(note.net()==1 && !note.whisper(),"wrong column notified");
                    if (note.line().contains(" through.")) released=true;
                }
                if (f%12==0 && alive(sim,allies,bx,by,4*TILE)>=3) crossed=true;
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
            }
            CheckAlly.check(crossed,"retreat did not use the narrow bridge");
            CheckAlly.check(released==(mode!=Mode.CONTROL),"missing or spurious all-clear");
            CheckAlly.check(mode==Mode.CONTROL || returned>ended,"missing rearguard return");
            int losses=RESERVE+SCREEN-alive(sim,reserve,0,0,-1)-alive(sim,group,0,0,-1);
            return new Trial(alive(sim,allies,0,0,-1),alive(sim,allies,destX,destY,7*TILE),losses,started,ended,returned);
        }
    }
}
