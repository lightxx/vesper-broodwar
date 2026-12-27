import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;

/** Offline games with scripted deployments and real SC4J movement, vision and combat. */
final class RaidCheck {
    private enum Trial { MINE, ALARM, TIMEOUT, REGROUP }

    static void run(GameData data) throws Exception {
        for (String key:List.of("road","crown")) {
            for (Trial trial:Trial.values())
                SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->play(h,live,rt,trial));
            SupportCheck.quietGame(new AllyHost(key,2),data,RaidCheck::critical);
        }
    }

    private static Unit add(Game sim,int type,int x,int y,int owner) {
        return Objects.requireNonNull(sim.getTriggerUnitActions().createUnit(type,x,y,owner,100000));
    }

    private static void advance(LiveGame live,ReplayRuntime rt) throws Exception {
        live.exchangeTurn(rt.getGame().getCurrentFrame());
        rt.step(GameSpeed.FASTEST_DURATION);
        if (rt.getFailure()!=null) throw rt.getFailure();
    }

    private static void step(LiveGame live,ReplayRuntime rt,AllyTactics t) throws Exception {
        t.tick(live,rt.getGame());
        advance(live,rt);
    }

    private static void critical(AllyHost h,LiveGame live,ReplayRuntime rt) throws Exception {
        var sim=rt.getGame();
        int me=h.center, foe=(me+2)%6;
        var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
        var main=h.scenario.getUnits().stream().filter(u -> u.getUnitId()==SPECIAL_START_LOCATION
                && u.getOwner()==foe).findFirst().orElseThrow();
        var sites=new AllyMines(h.scenario);
        var scope=sim.getExecutionScope();
        var t=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        t.enableContainment();
        t.simulateDiscussion();
        sim.setCurrentFrame(12*AllyIntel.MINUTE);
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<24;i++) add(sim,PROTOSS_DRAGOON,
                    home.getX()+160+i%4*64,home.getY()+(i/4-3)*64,me);
        } finally { scope.endFramePhase(); }
        var messages=new ArrayList<String>();
        for (int i=0;i<600;i++) {
            // First let a quiet scan check for a proposal. A new critical sighting must
            // still get a chance to start a discussion during the normal scan cooldown.
            if (i==48) {
                scope.beginFramePhase(0);
                try {
                    add(sim,PROTOSS_SHUTTLE,main.getX(),main.getY(),me);
                    for (int p=0;p<3;p++) {
                        var mine=sites.resolve((foe+p)%6,"natural",null);
                        add(sim,TERRAN_COMMAND_CENTER,mine.x(),mine.y(),foe);
                        for (int j=0;j<6;j++) add(sim,TERRAN_SCV,mine.x()+(j-3)*32,mine.y()-96,foe);
                        add(sim,PROTOSS_SHUTTLE,mine.x(),mine.y(),me);
                    }
                } finally { scope.endFramePhase(); }
            }
            int now=sim.getCurrentFrame();
            t.tick(live,sim);
            if (t.propose(sim,now,messages::add)) {
                var threat=t.containment().threat();
                CheckAlly.check(threat!=null && threat.critical() && t.containment().target()!=null
                        && messages.size()==2 && messages.getFirst().contains(threat.evidence())
                        && messages.getFirst().contains(threat.x()/32+","+threat.y()/32)
                        && messages.getLast().contains("Rally"),"missing joint plan "+messages);
            }
            t.takePushCall();
            CheckAlly.check(t.raid()==null && !t.preparing() && t.launchTicket()==0,
                    "unilateral strike before allies agreed "+messages);
            advance(live,rt);
        }
        CheckAlly.check(t.proposalId()!=0 && messages.size()==2 && t.situation().contains("counterplan=offered"),
                "expected one unanswered counterplan "+messages);
        System.out.printf("PASS %s critical economy, one joint proposal and no launch%n",h.name);
    }

    private static double distance(Unit u,int x,int y) {
        var s=u.getSpriteOrNull();
        // Even idle SCVs can kill a Dragoon when they fight back.
        return s==null ? Double.POSITIVE_INFINITY : Math.hypot(s.getX()-x,s.getY()-y)/32;
    }

    private static void play(AllyHost h,LiveGame live,ReplayRuntime rt,Trial trial) throws Exception {
        var sim=rt.getGame();
        int me=h.center, foe=(me+2)%6;
        var pool=sim.getUnitSystem().getUnitPool();
        var home=pool.getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
        var main=h.scenario.getUnits().stream().filter(u -> u.getUnitId()==SPECIAL_START_LOCATION
                && u.getOwner()==foe).findFirst().orElseThrow();
        var mine=new AllyMines(h.scenario).resolve(foe,me==0 ? "wgas" : "natural",null);
        var scope=sim.getExecutionScope();
        var units=new HashMap<Integer,Unit>();
        var t=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        t.enableContainment();
        sim.setCurrentFrame(12*AllyIntel.MINUTE);
        scope.beginFramePhase(0);
        try {
            add(sim,TERRAN_COMMAND_CENTER,mine.x(),mine.y(),foe);
            for (int i=0;i<12;i++)
                add(sim,TERRAN_SCV,mine.x()+(i%6-3)*32,mine.y()-(3+i/6)*32,foe);
            // Stationary Shuttles provide normal vision of both mineral lines.
            add(sim,PROTOSS_SHUTTLE,mine.x(),mine.y(),me);
            add(sim,PROTOSS_SHUTTLE,main.getX(),main.getY(),me);
        } finally { scope.endFramePhase(); }

        // Scouts avoid ground detours so the deadline trial can isolate a timeout from a stall.
        int type=trial==Trial.MINE ? PROTOSS_DRAGOON : PROTOSS_SCOUT;
        for (int wave=0;wave<2;wave++) {
            scope.beginFramePhase(0);
            try {
                for (int i=12*wave;i<12*(wave+1);i++) {
                    var u=add(sim,i>=20 ? type : PROTOSS_DRAGOON,
                            home.getX()+160+i%4*64,home.getY()+(i/4-3)*64,me);
                    units.put(pool.getHandle(u.getIndex()),u);
                }
            } finally { scope.endFramePhase(); }
            for (int i=0;i<120 && t.raid()==null;i++) step(live,rt,t);
            if (wave==0) {
                CheckAlly.check(t.containment().target()!=null && t.raid()==null,
                        "need a visible opportunity but no raid with only twelve guards");
                t.takeRaidCall(); // Drain the economic warning before checking for a launch call.
            }
        }
        CheckAlly.check(t.raid()!=null && t.takeRaidCall()!=null,"missing raid or call");
        CheckAlly.check(t.situation().contains("limited worker raid at ") && t.situation().contains("en route"),
                "missing chat context for the active raid");
        int launch=sim.getCurrentFrame();
        var handles=Set.copyOf(t.raid().squad());
        var squad=handles.stream().map(units::get).toList();
        CheckAlly.check(squad.size()==(type==PROTOSS_SCOUT ? 4 : 6)
                && squad.stream().allMatch(u->u.getUnitId()==type),"wrong raid composition");
        int abort=-1,arrived=-1,recalled=-1;
        String reason=null;
        for (int i=0;i<7200 && t.raid()!=null;i++) {
            var raid=t.raid();
            int now=sim.getCurrentFrame();
            CheckAlly.check(raid.squad().equals(handles) && raid.target().x()==mine.x()
                    && raid.target().y()==mine.y(),"changed squad or chased another objective");
            // Sample just before a tactical scan, after the column has made measurable progress.
            if (i%AllyMarch.SECOND==AllyMarch.SECOND-3) {
                for (var entry:units.entrySet()) {
                    var u=entry.getValue();
                    CheckAlly.check(distance(u,main.getX(),main.getY())>16,"pursuit into main");
                    if (!handles.contains(entry.getKey()))
                        CheckAlly.check(distance(u,mine.x(),mine.y())>20,"reserve joined raid");
                }
                if (trial!=Trial.MINE && abort<0 && squad.stream().allMatch(
                        u->distance(u,home.getX(),home.getY())>60)) {
                    if (trial==Trial.ALARM) {
                        scope.beginFramePhase(0);
                        try {
                            for (int j=0;j<4;j++) add(sim,ZERG_MUTALISK,
                                    home.getX()+128+j*32,home.getY()+160,foe);
                        } finally { scope.endFramePhase(); }
                    } else if (trial==Trial.REGROUP) {
                        t.direct("regroup");
                    } else {
                        // Advance the clock before the next scan while the column is still moving.
                        sim.setCurrentFrame(launch+3024);
                    }
                    abort=sim.getCurrentFrame();
                }
            }
            if (raid.arrived() && arrived<0) {
                arrived=now;
                CheckAlly.check(squad.stream().filter(u->distance(u,mine.x(),mine.y())<=11).count()>=2,
                        "reported arrival without physical arrival");
            }
            if (raid.returning() && recalled<0) {
                recalled=now;
                reason=raid.reason();
            }
            step(live,rt,t);
        }
        CheckAlly.check(t.raid()==null && recalled>0,"raid failed to stand down");
        if (trial==Trial.REGROUP)
            CheckAlly.check(t.situation().contains("order=regroup") && t.situation().contains("no active economic raid"),
                    "lost hold order or stale raid after recall");
        long back=squad.stream().filter(u->distance(u,home.getX(),home.getY())<42).count();
        long survivors=squad.stream().filter(u->u.getSpriteOrNull()!=null).count();
        CheckAlly.check(back==survivors && back>=squad.size()/2,"incomplete physical withdrawal");
        int losses=sim.getPlayerTable().getUnitAccounting().getScores().getDeaths(foe,TERRAN_SCV);
        if (trial==Trial.MINE)
            CheckAlly.check(arrived>launch && losses>0 && recalled>=arrived && recalled-arrived<=504,
                    "raid missed workers or overstayed at mine");
        else
            CheckAlly.check(abort>0 && recalled>=abort && recalled-abort<=48 && arrived<0 && losses==0
                    && (trial==Trial.ALARM ? "pressure" : trial==Trial.REGROUP ? "orders" : "distance").equals(reason),
                    "recall failed "+trial+" reason "+reason);
        for (int i=0;i<240;i++) {
            step(live,rt,t);
            CheckAlly.check(t.raid()==null,"immediate repeat raid");
        }
        System.out.printf("PASS %s raid %s, %d sent, %d back, %d enemy workers lost%n",
                h.name,trial,squad.size(),back,losses);
    }
}
