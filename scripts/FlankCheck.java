import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Replay visible contacts and available units on the live map terrain. */
final class FlankCheck {
    private static final int T=32;
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }

    static void check(AllyHost h,Game sim) {
        var home=h.scenario.getUnits().stream()
                .filter(u->u.getUnitId()==SPECIAL_START_LOCATION && u.getOwner()==h.center)
                .findFirst().orElseThrow();
        int x=home.getX(), y=home.getY(), foe=(h.center+3)%6;
        for (String test:List.of("Dropship","Shuttle","overlord","other owner","parallel","gap","small reserve")) {
            var plan=new AllyFlank();
            for (int step=0;step<5;step++) {
                plan.begin(step*24);
                plan.base(x,y);
                int type=switch (test) {
                    case "Shuttle" -> PROTOSS_SHUTTLE;
                    case "overlord" -> ZERG_OVERLORD;
                    default -> TERRAN_DROPSHIP;
                };
                int owner=test.equals("other owner") && step==1 ? foe+1 : foe;
                boolean parallel=test.equals("parallel");
                if (step!=4 && (!test.equals("gap") || step!=1))
                    plan.see(owner,type,42,x+T*(parallel?32:42-3*step),y+(parallel?3*step*T:0));
                plan.finish(sim,h.center);
                int total=test.equals("small reserve") ? 7 : 8;
                for (int i=0;i<total;i++) plan.available(i,PROTOSS_ZEALOT,x,y);
                plan.available(10,PROTOSS_DRAGOON,x+5*T,y);
                plan.available(11,PROTOSS_DRAGOON,x+6*T,y);
                var post=plan.plan(false,0,0);
                boolean expect=(test.equals("Dropship") || test.equals("Shuttle")) && (step==2 || step==3);
                check((post!=null)==expect,"drop approach "+test+" step "+step+" "+post);
                if (post!=null)
                    check(post.guards().equals(Set.of(10,11)) && post.y()==y && post.x()>x && post.x()<=x+10*T &&
                            (step==2 ? post.message().contains("possible") : post.message()==null),"guard assignment "+post);
            }
        }
        System.out.println("PASS "+h.name+" drop approaches, parallel flight, fog, reserve and uncertain cargo");

        x+=20*T;
        for (String test:List.of("flank","split","lone","mobile","late","AA","distant","no fight")) {
            var plan=new AllyFlank();
            for (int step=0;step<6;step++) {
                plan.begin(24*step);
                int type=test.equals("mobile") ? TERRAN_SIEGE_TANK_TANK_MODE : TERRAN_SIEGE_TANK_SIEGE_MODE;
                plan.see(foe,type,20,x,y);
                if (!test.equals("lone") && step<5 && (!test.equals("late") || step>=2))
                    plan.see(test.equals("split") ? foe+1 : foe,type,21,x+2*T,y);
                // One unsafe route should make the Scouts try the other side.
                plan.see(foe,TERRAN_MISSILE_TURRET,22,x,y-14*T);
                if (test.equals("AA")) plan.see(foe,TERRAN_GOLIATH,23,x,y+14*T);
                plan.finish(sim,h.center);
                for (int i=0;i<8;i++) plan.available(i,PROTOSS_DRAGOON,x-10*T,y);
                for (int i=10;i<12;i++)
                    plan.available(i,PROTOSS_SCOUT,step<4 ? x-14*T : x,step<4 ? y : y+9*T);
                var order=plan.plan(!test.equals("no fight"),test.equals("distant") ? x+24*T : x,y);
                check((order!=null)==(test.equals("flank") && (step==3 || step==4)),
                        "battery "+test+" step "+step+" "+order);
                if (order!=null)
                    check(order.guards().equals(Set.of(10,11)) && order.x()==x &&
                            (step==3 ? order.y()==y+9*T && order.message()!=null : order.y()==y && order.message()==null),
                            "unsafe or stale leg "+order);
            }
        }
        System.out.println("PASS "+h.name+" two-leg siege flank, anti-air, separate owners and loss of sight");
    }

    // Replay controlled sightings, then check both Scouts' actual engine orders.
    static void orders(AllyHost h,LiveGame live,ReplayRuntime rt) throws Exception {
        var sim=rt.getGame();
        var ai=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        int me=h.center, foe=live.findSlot(3);
        var base=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
        int x=base.getX(), y=base.getY();
        var a=sim.getTriggerUnitActions();
        var scope=sim.getExecutionScope();
        Unit[] scouts=new Unit[2], tanks=new Unit[2];
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<8;i++) a.createUnit(PROTOSS_ZEALOT,x-3*T,y+(4+i)*T,me,100000);
            for (int i=0;i<2;i++) {
                scouts[i]=Objects.requireNonNull(a.createUnit(PROTOSS_SCOUT,x-6*T,y+i*T,me,100000));
                tanks[i]=Objects.requireNonNull(a.createUnit(TERRAN_SIEGE_TANK_SIEGE_MODE,x+21*T,y+i*96,foe,100000));
            }
        } finally { scope.endFramePhase(); }
        boolean[] turned=new boolean[2],engaged=new boolean[2];
        boolean announced=false;
        for (int f=0;f<=300;f++) {
            for (Unit tank:tanks) if (tank.getSpriteOrNull()!=null) tank.getSpriteOrNull().setVisibilityFlags(1<<me);
            ai.tick(live,sim);
            String note=ai.counterReport(f,"auto");
            if (note!=null) {
                check(!announced && f>=72 && note.contains("Flanking"),"unexpected flank "+note);
                announced=true;
            }
            for (int i=0;i<scouts.length;i++) {
                var u=scouts[i];
                if (announced && u.getPrimaryOrder()==ScrOrderIds.ATTACK_MOVE && Math.abs(u.getOrderTargetY()-y)>=5*T)
                    turned[i]=true;
                if (turned[i] && u.getPrimaryOrder()==ScrOrderIds.ATTACK_UNIT) engaged[i]=true;
            }
            live.exchangeTurn(sim.getCurrentFrame());
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
        }
        check(engaged[0] && engaged[1],"missing Scout detour or engagement "+h.name);
        System.out.println("PASS "+h.name+" both Scouts turned and engaged the siege line");
    }
}
