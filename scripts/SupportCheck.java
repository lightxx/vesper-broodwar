import java.util.List;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.content.ScrTechIds;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Synthetic tactical fixtures only. Each scenario gets its own offline game. */
final class SupportCheck {
    private enum Scenario { RAID, ALLY_IN_BLAST, EARLY_PUSH, MAJOR_PUSH, NEED_EYES, COUNCIL, RETREAT, RETREAT_MODEL, COUNTERS, FLANK, EXPANSION, EXPANSION_MODEL, ADVISOR }
    private static boolean model;

    @FunctionalInterface
    interface Fixture {
        void play(AllyHost h,LiveGame live,ReplayRuntime rt) throws Exception;
    }

    static void quietGame(AllyHost h,GameData data,Fixture test) throws Exception {
        withGame(h,data,Scenario.ADVISOR,test);
    }

    private static void withGame(AllyHost h,GameData data,Scenario scenario,Fixture test) throws Exception {
        var table = CheckAlly.seats(h,false);
        if (scenario==Scenario.FLANK) {
            table.type[3]=MeleeGameSetup.TYPE_HUMAN;
            table.playerId[3]=3;
            table.name[3]="Enemy";
        }
        if (scenario==Scenario.ADVISOR) for (int i=3;i<6;i++) {
            table.type[i]=MeleeGameSetup.TYPE_HUMAN;
            table.playerId[i]=i;
            table.name[i]="Enemy"+i;
        }
        var opts = LobbyTable.createResolutionOptions(AllyHost.TVB);
        int seed = AllyStarts.choose(table,opts,h.center,CheckAlly.FIXTURE_SEED);
        var mpq = MpqArchive.open(h.map);
        var setup = MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY),"Seat0",table,opts,
                AllyHost.TVB.createTemplate(),GameSpeed.FASTEST,true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Neighbors",24);
        var live = new LiveGame(setup,seed,0);
        var rt = ReplayRuntime.createLiveGame(live.getReplay(),h.scenario,data,live.getLocalPlayer(),
                live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000);
        rt.setSourceFile(GameSourceFile.read(h.map));
        try (var sim=rt.getGame()) {
            live.startSession(sim,rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            test.play(h,live,rt);
        }
    }

    private static void run(AllyHost h, GameData data, Scenario scenario, CouncilCheck.Test trial) throws Exception {
        withGame(h,data,scenario,(host,live,rt)->{
            var sim=rt.getGame();
            if (scenario==Scenario.EXPANSION || scenario==Scenario.EXPANSION_MODEL) {
                ExpansionCheck.run(h,live,rt,scenario==Scenario.EXPANSION_MODEL);
                return;
            }
            if (scenario==Scenario.RETREAT || scenario==Scenario.RETREAT_MODEL) {
                RetreatCheck.exercise(h,live,sim,scenario==Scenario.RETREAT_MODEL);
                return;
            }
            if (scenario==Scenario.FLANK) {
                FlankCheck.orders(h,live,rt);
                return;
            }
            if (scenario==Scenario.COUNTERS) {
                FlankCheck.check(h,sim);
                CounterCheck.check(h,live,sim,model && h.center==0);
                return;
            }
            if (scenario==Scenario.COUNCIL) {
                if (trial==CouncilCheck.Test.ORDER) RouteCheck.check(h,sim);
                CouncilCheck.exercise(h,live,sim,trial);
                return;
            }
            int me=h.center;
            var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
            int x=home.getX()+192, y=home.getY()+64;
            var actions=sim.getTriggerUnitActions();
            var scope=sim.getExecutionScope();
            var ai=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
            boolean friendly=scenario==Scenario.ALLY_IN_BLAST;
            Unit ht, observer, scout;
            if (scenario==Scenario.NEED_EYES) {
                int ally=(me+1)%6;
                var target=h.scenario.getUnits().stream()
                        .filter(marker -> marker.getUnitId()==SPECIAL_START_LOCATION && marker.getOwner()==ally)
                        .findFirst().orElseThrow();
                scope.beginFramePhase(0);
                try {
                    observer=actions.createUnit(PROTOSS_OBSERVER,x-240,y,me,100000);
                    var pool=sim.getUnitSystem().getUnitPool();
                    for (int i=pool.getFirstOwnerIndex(ally);i!=0;i=pool.getNextOwnerIndex(i)) {
                        var sprite=pool.getUnit(i).getSpriteOrNull();
                        if (sprite!=null) sprite.setVisibilityFlags(1<<me);
                    }
                    ai.guard(1);
                    ai.prioritizeDetection(true);
                    ai.tick(live,sim);
                    CheckAlly.check(!ai.underAttack() && ai.observerMoves()==1,"send eyes before sighting");
                } finally { scope.endFramePhase(); }
                for (int i=0;i<36;i++) {
                    live.exchangeTurn(sim.getCurrentFrame());
                    rt.step(GameSpeed.FASTEST_DURATION);
                    if (rt.getFailure()!=null) throw rt.getFailure();
                }
                CheckAlly.check(observer.getOrderTargetX()==target.getX() && observer.getOrderTargetY()==target.getY(),
                        "wrong Observer target "+observer.getOrderTargetX()+","+observer.getOrderTargetY());
                System.out.println("PASS "+h.name+" sent Observer to second ally without visible hostiles");
                return;
            }
            scope.beginFramePhase(0);
            try {
                if (scenario==Scenario.MAJOR_PUSH || scenario==Scenario.EARLY_PUSH) {
                    boolean early=scenario==Scenario.EARLY_PUSH;
                    int size=early ? 7 : 32;
                    for (int i=0;i<size;i++)
                        CheckAlly.check(actions.createUnit(PROTOSS_SCOUT,x+i%6*48,y+i/6*48,me,100000)!=null,"Scout placement");
                    ai.prepareOffensive();
                    ai.tick(live,sim);
                    String ready=ai.takePushCall();
                    CheckAlly.check(early ? ready==null : ready!=null && ready.contains("Ready"),"readiness");
                    sim.setCurrentFrame(20000);
                    ai.tick(live,sim);
                    CheckAlly.check(ai.situation().contains("staging") && ai.takePushCall()==null,"hold for allies");
                    ai.direct("attack");
                    sim.setCurrentFrame(20048);
                    ai.tick(live,sim);
                    String push=ai.takePushCall();
                    CheckAlly.check(push!=null && push.contains(early ? "with 4." : "with 24."),"reserve "+push);
                    for (String cancel:List.of("regroup","auto")) {
                        ai.prepareOffensive();
                        ai.direct(cancel);
                        sim.setCurrentFrame(sim.getCurrentFrame()+48);
                        ai.tick(live,sim);
                        CheckAlly.check(ai.situation().contains("order="+cancel),"cancel staging");
                    }
                    System.out.println("PASS "+h.name+" "+scenario+" "+push);
                    return;
                }
                var a=actions.createUnit(TERRAN_MARINE,x,y,(me+2)%6,100000);
                var b=actions.createUnit(TERRAN_MARINE,x,y+32,(me+2)%6,100000);
                var c=actions.createUnit(TERRAN_MARINE,x+32,y,(me+3)%6,100000);
                ht=actions.createUnit(PROTOSS_HIGH_TEMPLAR,x-152,y,me,100000);
                observer=actions.createUnit(PROTOSS_OBSERVER,x-240,y,me,100000);
                scout=actions.createUnit(PROTOSS_SCOUT,x-140,y-32,me,100000);
                if (friendly) {
                    var ally=actions.createUnit(TERRAN_MARINE,x+32,y+32,(me+1)%6,100000);
                    ally.getSpriteOrNull().setVisibilityFlags(1<<me);
                }
                for (var unit:List.of(a,b,c,ht,observer,scout)) unit.getSpriteOrNull().setVisibilityFlags(1<<me);
                ht.setEnergy(100*256);
                sim.getPlayerTable().requirePlayerTechnology().setResearched(me,ScrTechIds.PSIONIC_STORM,true);
                ai.tick(live,sim);
                CheckAlly.check(ai.underAttack(),"missed raid");
                CheckAlly.check(ai.observerMoves()>0,"no detection");
                CheckAlly.check(ai.stormsOrdered()==(friendly ? 0 : 1),"storm placement "+scenario);
            } finally { scope.endFramePhase(); }
            // Advance the actual command queue and verify the energy debit and movement.
            int startX=observer.getSpriteOrNull().getX();
            boolean cast=false, moved=false, engaged=false;
            for (int i=0;i<36;i++) {
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
                cast|=ht.getEnergy()<75*256;
                moved|=observer.getSpriteOrNull().getX()!=startX;
                engaged|=scout.getPrimaryOrder()==ScrOrderIds.ATTACK_MOVE || scout.getPrimaryOrder()==ScrOrderIds.ATTACK_UNIT;
            }
            CheckAlly.check(cast!=friendly && moved && engaged,"support orders "+scenario);
            System.out.println("PASS "+h.name+" "+scenario+" Storm cast="+cast+", Observer moved, Scout engaged");
        });
    }

    public static void main(String[] args) throws Exception {
        model=List.of(args).contains("--model-chat");
        CouncilCheck.intel();
        RetreatCheck.sensor();
        try (var work=WorkService.create(WorkSettings.createDefault());
             var data=GameData.loadFrom(LocalLanGuest.INSTALL,work.getRoot().getCompute())) {
            if (List.of(args).contains("--containment-only") || List.of(args).stream().noneMatch(a->a.endsWith("-only"))) {
                ContainmentCheck.run();
                RaidCheck.run(data);
                if (List.of(args).contains("--containment-only")) return;
            }
            if (java.util.Arrays.stream(args).noneMatch(a->a.endsWith("-only") && !a.equals("--banter-only"))) {
                BanterCheck.run(data);
                if (model) {
                    VoiceCheck.run(data);
                    BanterCheck.liveSetback(data);
                }
                if (List.of(args).contains("--banter-only")) return;
            }
            if (!List.of(args).contains("--retreat-only") && !List.of(args).contains("--counter-only")) {
                if (!List.of(args).contains("--expansion-only")) {
                    HistoryCheck.run(data,model);
                    PatrolCheck.run(data);
                    if (List.of(args).contains("--history-only")) return;
                }
                AdvisorCheck.rules();
                var pair=new AdvisorCheck();
                withGame(new AllyHost("road",2),data,Scenario.ADVISOR,pair::control);
                withGame(new AllyHost("road",2),data,Scenario.ADVISOR,(h,live,rt)->pair.guided(h,live,rt,model));
                for (String key:List.of("crown","road")) run(new AllyHost(key,2),data,Scenario.EXPANSION,null);
                if (model) for (String key:List.of("crown","road")) run(new AllyHost(key,2),data,Scenario.EXPANSION_MODEL,null);
                ExpansionTrial.run(data);
                if (List.of(args).contains("--expansion-only")) return;
            }
            if (!List.of(args).contains("--retreat-only")) {
                CounterCheck.evidence();
                for (String key:List.of("crown","road")) {
                    run(new AllyHost(key,2),data,Scenario.FLANK,null);
                    run(new AllyHost(key,2),data,Scenario.COUNTERS,null);
                }
                CounterTrial.run(data);
                if (List.of(args).contains("--counter-only")) {
                    WarningCheck.run(data,model);
                    return;
                }
            }
            for (String key:List.of("crown","road")) run(new AllyHost(key,2),data,Scenario.RETREAT,null);
            RetreatTrial.run(data);
            if (model) run(new AllyHost("road",2),data,Scenario.RETREAT_MODEL,null);
            if (List.of(args).contains("--retreat-only")) return;
            ArrivalCheck.run(data);
            WarningCheck.run(data,model);
            PingInputCheck.run(data);
            PingMapCheck.run(data);
            PingCheck.run(data,model);
            for (String key:List.of("crown","road")) {
                var host=new AllyHost(key,2);
                for (Scenario scenario:List.of(Scenario.RAID,Scenario.ALLY_IN_BLAST,Scenario.EARLY_PUSH,
                        Scenario.MAJOR_PUSH,Scenario.NEED_EYES)) run(host,data,scenario,null);
                for (var test:CouncilCheck.Test.values()) {
                    if (test==CouncilCheck.Test.MODEL && (!model || !key.equals("road"))) continue;
                    run(new AllyHost(key,2),data,Scenario.COUNCIL,test);
                }
            }
        }
    }
}
