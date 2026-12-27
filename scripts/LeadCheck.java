import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;

/** Synthetic offline games. No chat transcript, live network or hidden target coordinates. */
final class LeadCheck {
    public static void main(String[] args) throws Exception {
        try (var work=WorkService.create(WorkSettings.createDefault());
             var data=GameData.loadFrom(LocalLanGuest.INSTALL,work.getRoot().getCompute())) {
            for (String key:List.of("road","crown")) {
                SupportCheck.quietGame(new AllyHost(key,2),data,LeadCheck::interrupt);
                for (int type:List.of(PROTOSS_SCOUT,PROTOSS_DRAGOON))
                    SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->exercise(h,live,rt,type));
            }
        }
    }

    // A go three seconds before the original expiry leaves time to cross the map.
    private static void lateGo(AllyIntel.Threat target,AllyRoutes route) {
        var lead=new AllyLead(1,1,0,target,route);
        int original=lead.expires;
        int frame=original-3*AllyLead.SECOND;
        lead.order(frame,false);
        CheckAlly.check(lead.expires==original,"hold extended the deadline");
        lead.order(frame,true);
        int renewed=frame+3*AllyIntel.MINUTE;
        CheckAlly.check(lead.expires==renewed,"fresh go expired before launch");
        for (int i=0;i<18;i++) lead.observe(i,route.rallyX(),route.rallyY(),true,6);
        CheckAlly.check(lead.update(frame)==null && lead.needsTiming(),"late countdown missing");
        lead.timingSent(true);
        lead.order(frame+24,true);
        CheckAlly.check(lead.expires==renewed,"repeat go extended a committed operation");
        frame+=4*AllyLead.SECOND;
        for (int i=0;i<18;i++) lead.observe(i,route.rallyX(),route.rallyY(),true,6);
        CheckAlly.check(frame>original && frame<lead.expires && lead.update(frame)==null && lead.moving(),
                "late go failed to depart after the old deadline");
    }

    // Sample a threatened countdown, a clear base, a lost radio message and
    // finally an empty target tile. No elapsed timer may take the place of sight.
    private static void interrupt(AllyHost h,LiveGame live,ReplayRuntime rt) {
        var sim=rt.getGame();
        int center=h.center, enemy=(center+3)%6;
        var marker=h.scenario.getUnits().stream().filter(u->u.getUnitId()==SPECIAL_START_LOCATION
                && u.getOwner()==enemy).findFirst().orElseThrow();
        var p=new AllyIntel.Threat(-1,"unknown",marker.getX(),marker.getY(),"ally mark",0);
        var t=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        t.enableDiscussion();
        t.leadOrder(sim,1,"go",p,0);
        CheckAlly.check(t.needsScout() && !t.preparing(),"blind attack on map mark");
        t.expirePlan(2*AllyIntel.MINUTE);
        CheckAlly.check(t.leadVersion()==0 && t.takePushCall()!=null,"unbounded scout request");
        var target=new AllyIntel.Threat(enemy,"Protoss",p.x(),p.y(),"fixture",2);
        var pool=sim.getUnitSystem().getUnitPool();
        var home=pool.getUnit(AllyBenchmark.initialNexus(sim,center)).getSpriteOrNull();
        var route=new AllyRoutes(center);
        CheckAlly.check(route.plan(sim,home.getX(),home.getY(),p.x(),p.y()),"fixture route");
        lateGo(target,route);
        int tile=p.x()/32+p.y()/32*sim.getMap().getWidth();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            var actions=sim.getTriggerUnitActions();
            for (int i=0;i<18;i++) Objects.requireNonNull(actions.createUnit(PROTOSS_SCOUT,
                    route.rallyX()+48*(i%6-3),route.rallyY()+48*(i/6-1),center,100000));
            sim.getMap().setTileFlags(tile,sim.getMap().getTileFlags(tile)|(1<<center));
            t.leadOrder(sim,1,"go",target,0);
            t.tick(live,sim);
            int before=t.leadVersion();
            CheckAlly.check(t.leadStatus().contains("lead=departing") && t.takePushCall().contains("ETA"),t.leadStatus());
            t.timingSent(0,true);
            var attacker=Objects.requireNonNull(actions.createUnit(PROTOSS_SCOUT,home.getX()+128,home.getY(),enemy,100000));
            var sprite=attacker.getSpriteOrNull();
            sprite.setVisibilityFlags(1<<center);
            sim.setCurrentFrame(24);
            t.tick(live,sim);
            CheckAlly.check(t.leadStatus().contains("lead=paused") && t.takePushCall().contains("hold")
                    && t.leadVersion()!=before && t.takeOperationPing()==null,"interrupted launch");
            int paused=t.leadVersion();
            sprite.setVisibilityFlags(0);
            sim.setCurrentFrame(216);
            t.tick(live,sim);
            CheckAlly.check(t.leadVersion()==paused && t.takePushCall()==null,"too soon to resume");
            sim.setCurrentFrame(264);
            t.tick(live,sim);
            CheckAlly.check(t.leadTarget()==target && t.leadStatus().contains("permission=waiting")
                    && t.leadIdentity()==before && t.leadVersion()>paused && t.leadEpoch()==t.leadVersion()
                    && t.takePushCall().contains("fresh go"),"resumed without reconfirmation");
            t.leadOrder(sim,1,"go",null,264);
            sim.setCurrentFrame(288);
            t.tick(live,sim);
            CheckAlly.check(t.takePushCall().contains("ETA"),"fresh launch ignored");
            t.timingSent(288,false);
            sim.setCurrentFrame(408);
            t.tick(live,sim);
            CheckAlly.check(t.leadStatus().contains("permission=waiting") && t.takePushCall().contains("failed"),
                    "silent launch after radio failure");
            t.leadOrder(sim,1,"go",null,408);
            t.leadOrder(sim,2,"wait",null,408);
            sim.setCurrentFrame(432);
            t.tick(live,sim);
            CheckAlly.check(t.leadStatus().contains("permission=waiting"),"hold ignored");
            sim.getMap().setTileFlags(tile,sim.getMap().getTileFlags(tile)&~(1<<center));
            sim.setCurrentFrame(456);
            t.tick(live,sim);
            CheckAlly.check(t.leadVersion()==0 && t.takePushCall().contains("Target gone"),"target invalidation");
        } finally { scope.endFramePhase(); }
        System.out.println("PASS "+h.name+" late go, blind mark, scout expiry, interruption, failed timing, hold, target invalidation");
    }

    private static void exercise(AllyHost h,LiveGame live,ReplayRuntime rt,int type) throws Exception {
        var sim=rt.getGame();
        var pool=sim.getUnitSystem().getUnitPool();
        var home=pool.getUnit(AllyBenchmark.initialNexus(sim,h.center)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        var fighters=new ArrayList<Unit>();
        var tactics=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        tactics.enableDiscussion();
        tactics.enableContainment();
        tactics.leadOrder(sim,1,"scout",null,0);
        CheckAlly.check(tactics.needsScout() && tactics.leadTarget().owner()<0,"unknown start requires reconnaissance");
        int request=tactics.leadVersion();
        scope.beginFramePhase(0);
        try {
            var actions=sim.getTriggerUnitActions();
            for (int i=0;i<18;i++)
                fighters.add(Objects.requireNonNull(actions.createUnit(type,home.getX()+56*(i%6-3),
                        home.getY()+64+56*(i/6),h.center,100000)));
            Objects.requireNonNull(actions.createUnit(PROTOSS_OBSERVER,home.getX()+96,home.getY(),h.center,100000));
        } finally { scope.endFramePhase(); }

        boolean recon=false,ready=false,warned=false,sent=false,arrived=false;
        int departed=-1, strength=0;
        for (int i=0;i<6500;i++) {
            int frame=sim.getCurrentFrame();
            tactics.tick(live,sim);
            String message=tactics.takePushCall();
            if (message!=null) {
                System.out.printf("LEAD frame=%d %s%n",frame,message);
                tactics.timingSent(frame,true);
            }
            var ping=tactics.takeOperationPing();
            if (frame%24==0) {
                var target=tactics.leadTarget();
                String state=tactics.leadStatus();
                CheckAlly.check(target!=null,"unexpected cancellation at "+frame+" "+message);
                CheckAlly.check(tactics.reserved() && tactics.raid()==null,"unrelated raid");
                if (target.owner()<0) {
                    CheckAlly.check(state.contains("scout only") && !tactics.preparing(),"attacking an unverified mark");
                    recon|=tactics.observerMoves()>0;
                } else {
                    CheckAlly.check(recon && request!=tactics.leadVersion(),"scout did not discover a fresh objective");
                    if (state.contains("lead=ready") && !ready) {
                        ready=true;
                        CheckAlly.check(state.contains("permission=waiting") && state.contains("assigned=10"),state);
                        tactics.leadOrder(sim,1,"go",null,frame);
                    }
                    if (state.contains("lead=departing") && !warned) {
                        CheckAlly.check(ready && message!=null && message.contains("ETA") && ping!=null,"missing timing or ping");
                        warned=true;
                        strength=Integer.parseInt(message.split(" ")[1]);
                        departed=frame+4*24;
                    }
                    if (state.contains("lead=moving")) {
                        CheckAlly.check(warned && frame>=departed,"premature move");
                        sent=true;
                    }
                    if (state.contains("lead=arrived")) {
                        long nearby=fighters.stream().map(Unit::getSpriteOrNull).filter(Objects::nonNull)
                                .filter(s->Math.hypot(s.getX()-target.x(),s.getY()-target.y())<=12*32).count();
                        CheckAlly.check(sent && nearby>strength/2 && strength<=10,"false arrival or missing reserve "+nearby);
                        tactics.direct("regroup");
                        CheckAlly.check(tactics.leadVersion()==0 && tactics.reserved(),"regroup did not recall survivors");
                        arrived=true;
                        break;
                    }
                }
            }
            live.exchangeTurn(frame);
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
        }
        CheckAlly.check(arrived,"timeout "+tactics.leadStatus());
        System.out.println("PASS "+h.name+" live Observer recon, rally, countdown with "+strength+
                (type==PROTOSS_SCOUT ? " Scouts" : " Dragoons")+", arrival, reserve and regroup");
    }
}
