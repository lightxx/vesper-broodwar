import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;

/** Identical idle openings with ordinary patrols, then each ally's accepted adjustment. */
final class PatrolCheck {
    // Sample after ordinary patrols have crossed the ramps and before the
    // center reserve changes rally points at frame 5300.
    private static final int REVIEW=5160, REDIRECT=REVIEW+120;
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }

    static void run(GameData data) throws Exception {
        for (String key:List.of("crown","road")) for (int side:new int[]{0,-1,1})
            SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->trial(h,live,rt,side));
    }

    private record Spot(int x,int y) {
        int near(List<Unit> fighters,int tiles) {
            return (int)fighters.stream().filter(u->AllyEconomy.distance(u,x,y)<=tiles*tiles*1024).count();
        }
    }

    private static void trial(AllyHost h,LiveGame live,ReplayRuntime rt,int side) throws Exception {
        var sim=rt.getGame();
        var ai=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        ai.learnedPatrol(side);
        var mines=new AllyMines(h.scenario);
        var starts=new Spot[6];
        for (var marker:h.scenario.getUnits()) if (marker.getUnitId()==SPECIAL_START_LOCATION)
            starts[marker.getOwner()]=new Spot(marker.getX(),marker.getY());
        int first=live.findSlot(1),second=live.findSlot(2);
        var a=mines.resolve(first,"natural",null);
        var b=mines.resolve(second,"natural",null);
        var home=starts[h.center];
        var fighters=new ArrayList<Unit>();
        String name=h.name+" patrol side="+side;
        var scope=sim.getExecutionScope();
        int arrival=-1;
        for (int f=0;f<=REDIRECT+3840;f++) {
            // Reserve exactly six fighters until reinforcements are available.
            if (f==0 || f==48) {
                scope.beginFramePhase(f);
                try {
                    var actions=sim.getTriggerUnitActions();
                    if (f==0) {
                        Objects.requireNonNull(actions.createUnit(TERRAN_COMMAND_CENTER,a.x(),a.y(),first,100000));
                        Objects.requireNonNull(actions.createUnit(ZERG_HATCHERY,b.x(),b.y(),second,100000));
                    }
                    for (int i=0;i<6;i++) fighters.add(Objects.requireNonNull(actions.createUnit(PROTOSS_DRAGOON,
                            home.x+192+i%3*56,home.y+64+i/3*56+f*3,h.center,100000)));
                } finally { scope.endFramePhase(); }
            }
            if (f==REVIEW+24) ai.direct("regroup");
            if (f==REVIEW+48) ai.direct("auto");
            if (f==REDIRECT) ai.guard(-side);
            ai.tick(live,sim);
            if (f%24==0) {
                boolean expected=side!=0 && f>=48 && f<REDIRECT && f!=REVIEW+24;
                check(ai.extraPatrol()==expected,name+" unexpected allocation at "+f);
                if (side!=0 && arrival<0 && starts[side<0 ? first : second].near(fighters,18)>=2) arrival=f;
            }
            if (f==REVIEW) {
                int left=starts[first].near(fighters,18),right=starts[second].near(fighters,18);
                int leftBase=new Spot(a.x(),a.y()).near(fighters,14),rightBase=new Spot(b.x(),b.y()).near(fighters,14);
                int reserve=home.near(fighters,24);
                String result=name+" arrival="+arrival+" mains="+left+"/"+right+" naturals="+leftBase+"/"+rightBase+" home="+reserve;
                // Choosing the nearest fighters afresh around each bend can leave
                // them oscillating near home for several minutes.
                check(side==0 || arrival>=48 && arrival-48<=AllyIntel.MINUTE,result);
                check(left==(side<0 ? 2 : 0) && right==(side>0 ? 2 : 0) && leftBase==2 && rightBase==2
                        && reserve==(side==0 ? 8 : 6),result);
                System.out.println("PASS "+result);
                if (side==0) return;
            }
            live.exchangeTurn(sim.getCurrentFrame());
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
        }
        int shifted=starts[side<0 ? second : first].near(fighters,24);
        check(shifted>=10,name+" manual guard override reached by "+shifted);
        System.out.println("PASS "+name+" manual override arrived="+shifted);
    }
}
