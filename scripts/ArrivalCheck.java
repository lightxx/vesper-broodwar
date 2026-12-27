import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Paired SC4J trials. Carriers test speed differences, Dragoons test ground detours against the same Scouts. */
final class ArrivalCheck {
    private record Trial(int lead,int scouts,int delay) {
        int spread() { return Math.abs(lead-scouts); }
    }

    static void run(GameData data) throws Exception {
        for (String key:List.of("crown","road")) {
            var host=new AllyHost(key,2);
            for (int type:List.of(PROTOSS_CARRIER,PROTOSS_DRAGOON)) {
                String lead=type==PROTOSS_CARRIER ? "Carriers" : "Dragoons";
                Trial together=trial(host,data,type,false), timed=trial(host,data,type,true);
                CheckAlly.check(together.spread()>=48 && timed.spread()*2<together.spread(),
                        "arrival spread "+host.name+" "+lead+" "+together+" vs "+timed);
                System.out.printf("PASS %s arrival frames (%s/Scouts) %d/%d together, %d/%d timed, "
                        +"Scout delay %d, spread %d -> %d frames%n",host.name,lead,together.lead,together.scouts,
                        timed.lead,timed.scouts,timed.delay,together.spread(),timed.spread());
            }
        }
    }

    private static Trial trial(AllyHost host,GameData data,int type,boolean timed) throws Exception {
        var table=CheckAlly.seats(host,false);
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
            var target=host.scenario.getUnits().stream().filter(u -> u.getUnitId()==SPECIAL_START_LOCATION
                    && u.getOwner()==(host.center+5)%6).findFirst().orElseThrow();
            int x=target.getX(), y=target.getY();
            var routes=new AllyRoutes(host.center);
            CheckAlly.check(routes.plan(sim,home.getX(),home.getY(),x,y),"missing trial route");
            Unit[] lead=new Unit[3], scouts=new Unit[3];
            int leadY=home.getY()+(type==PROTOSS_DRAGOON ? 160 : -64);
            var scope=sim.getExecutionScope();
            scope.beginFramePhase(0);
            try {
                var actions=sim.getTriggerUnitActions();
                for (int i=0;i<3;i++) {
                    int px=home.getX()+96*(i-1);
                    lead[i]=Objects.requireNonNull(actions.createUnit(type,px,leadY,host.center,100000));
                    scouts[i]=Objects.requireNonNull(actions.createUnit(PROTOSS_SCOUT,px,home.getY()+64,host.center,100000));
                }
            } finally { scope.endFramePhase(); }
            int slow=estimate(sim,routes,lead[1]), fast=estimate(sim,routes,scouts[1]);
            CheckAlly.check(slow>fast && fast>0 && AllyMarch.delay(slow,slow)==0,"invalid ETA "+slow+"/"+fast);
            // Tactical decisions can only start a column on a scan. Measure the actual
            // arrival every frame so sub-second differences don't disappear in sampling.
            int delay=timed ? Math.ceilDiv(AllyMarch.delay(slow,fast),AllyMarch.SECOND)*AllyMarch.SECOND : 0;
            var slowLeg=new AllyMarch(0);
            var fastLeg=new AllyMarch(delay);
            int a=-1,b=-1;
            for (int f=0;f<2400;f++) {
                if (f==0) move(live,sim,lead,x,y);
                if (f==delay) move(live,sim,scouts,x,y);
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
                int now=sim.getCurrentFrame();
                boolean insideA=arrived(lead,x,y), insideB=arrived(scouts,x,y);
                if (a<0 && insideA) a=now;
                if (b<0 && insideB) b=now;
                if (now%AllyMarch.SECOND==0) {
                    slowLeg.sample(now,distance(routes,lead[1]),insideA);
                    fastLeg.sample(now,distance(routes,scouts[1]),insideB);
                    if (a>=0 && b>=0) break;
                }
            }
            CheckAlly.check(a>0 && b>delay,"arrival timeout "+a+"/"+b);
            CheckAlly.check(slowLeg.arrivedAt()>=a && slowLeg.arrivedAt()-a<AllyMarch.SECOND
                    && fastLeg.arrivedAt()>=b && fastLeg.arrivedAt()-b<AllyMarch.SECOND,"incorrect arrival recording");
            return new Trial(a,b,delay);
        }
    }

    private static int estimate(Game sim,AllyRoutes routes,Unit u) {
        return AllyMarch.eta(distance(routes,u),AllyRoutes.speed(sim,u));
    }

    private static int distance(AllyRoutes routes,Unit u) {
        var s=u.getSpriteOrNull();
        return routes.distance(s.getX(),s.getY(),(u.getStatus() & UnitStatusFlags.FLYING)!=0);
    }

    private static void move(LiveGame live,Game sim,Unit[] group,int x,int y) {
        var pool=sim.getUnitSystem().getUnitPool();
        long[] handles=Arrays.stream(group).mapToLong(u->Integer.toUnsignedLong(pool.getHandle(u.getIndex()))).toArray();
        var select=ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE,Integer.BYTES,handles);
        var move=ReplayTargetCommand.createTargetedOrder(x,y,0,Integer.BYTES,NONE,ScrOrderIds.MOVE,0);
        CheckAlly.check(live.submit(ReplayCommandIds.SELECT_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121,select))
                && live.submit(ReplayCommandIds.TARGETED_ORDER_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.TARGETED_ORDER_121,move)),
                "arrival trial command rejected");
    }

    // Measure a majority physically inside the objective radius, independent of the predicted ETA.
    private static boolean arrived(Unit[] group,int x,int y) {
        int n=0;
        for (Unit u:group) {
            var s=u.getSpriteOrNull();
            if (s!=null && Math.hypot(s.getX()-x,s.getY()-y)<=8*32) n++;
        }
        return n>group.length/2;
    }
}
