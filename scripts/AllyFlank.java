import java.awt.geom.Line2D;
import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrWeaponIds;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.*;

/** Two spare fighters at most. Only currently visible enemies can justify a detour. */
final class AllyFlank {
    record Order(int x,int y,Set<Integer> guards,String message) {}
    private static final int T=32, SECOND=24, TANK=TERRAN_SIEGE_TANK_SIEGE_MODE;
    private record Point(int x,int y) {
        double distance(Point p) { return Math.hypot(x-p.x,y-p.y); }
    }
    private record Track(int owner,int type,int since,Point old,Point prev,Point at) {}
    private record Unit(int handle,int type,Point at) {}
    private record Flank(int tank,Point turn,Set<Integer> scouts,int until) {}
    private final List<Point> homes=new ArrayList<>();
    private final List<Unit> hazards=new ArrayList<>(), free=new ArrayList<>();
    private Map<Integer,Track> previous=new LinkedHashMap<>(), current=new LinkedHashMap<>();
    private Game sim;
    private int frame,sight,nextFlank,nextReport,lastPlan=-SECOND;
    private Flank flank;
    private boolean closing;

    void begin(int now) {
        var old=previous; previous=current; current=old;
        current.clear();
        if (now-frame!=SECOND) previous.clear();
        if (now-lastPlan!=SECOND) flank=null;
        frame=now;
        homes.clear();
        hazards.clear();
        free.clear();
    }

    void see(int owner,int type,int handle,int x,int y) {
        Point at=new Point(x,y);
        if (type!=TANK && type!=TERRAN_DROPSHIP && type!=PROTOSS_SHUTTLE) {
            hazards.add(new Unit(handle,type,at));
            return;
        }
        Track last=previous.get(handle);
        if (last!=null && last.owner==owner && last.type==type && (type!=TANK || last.at.equals(at)))
            current.put(handle,new Track(owner,type,last.since,last.prev,last.at,at));
        else current.put(handle,new Track(owner,type,frame,null,null,at));
    }

    void base(int x,int y) { homes.add(new Point(x,y)); }

    void finish(Game game,int center) {
        sim=game;
        sight=1<<center;
        if (current.isEmpty()) return;
        // Turrets, hangars and garrisons can threaten a Scout even if the body
        // has no air weapon. Never inspect a bunker or a carrier's contents.
        var types=game.requireGameData().getUnitTypes();
        hazards.removeIf(u->u.type!=TERRAN_GOLIATH && u.type!=PROTOSS_CARRIER && u.type!=TERRAN_BUNKER &&
                types.getAirWeapon(u.type)==ScrWeaponIds.NONE);
    }

    void available(int handle,int type,int x,int y) { free.add(new Unit(handle,type,new Point(x,y))); }

    Order plan(boolean fighting,int x,int y) {
        lastPlan=frame;
        if (free.size()<10 || current.isEmpty()) {
            flank=null;
            return null;
        }
        if (!fighting) flank=null;
        return fighting ? battery(new Point(x,y)) : guard();
    }

    private Order order(Point p,Set<Integer> fighters,String report) {
        if (frame<nextReport) report=null;
        else nextReport=frame+60*SECOND;
        return new Order(p.x,p.y,fighters,report);
    }

    // Two consecutive approach vectors toward the same depot. No cargo data,
    // move orders or transport upgrades (in particular, no guessing at Overlords).
    private static boolean inbound(Point from,Point to,Point base) {
        double dx=to.x-from.x,dy=to.y-from.y,len=Math.hypot(dx,dy);
        return len>=T && len<=10*T && from.distance(base)-to.distance(base)>=0.8*len &&
                Math.abs((base.x-to.x)*dy-(base.y-to.y)*dx)<=8*T*len;
    }

    private Order guard() {
        for (var ship:current.values()) {
            if (ship.type==TANK || ship.old==null) continue;
            for (var base:homes) {
                double d=base.distance(ship.at);
                if (d<12*T || d>44*T || !inbound(ship.old,ship.prev,base) || !inbound(ship.prev,ship.at,base)) continue;
                for (int tiles:new int[]{10,8,6}) {
                    double part=tiles*T/d;
                    Point post=new Point(base.x+(int)((ship.at.x-base.x)*part),base.y+(int)((ship.at.y-base.y)*part));
                    if (!clearGround(post)) continue;
                    free.sort(Comparator.comparingDouble(u->u.at.distance(post)));
                    Set<Integer> pair=new HashSet<>();
                    for (var f:free) {
                        if (f.at.distance(post)>16*T) break;
                        if (f.type==PROTOSS_SCOUT ? clearAir(f.at,post)
                                : f.type==PROTOSS_DRAGOON && walkable(f.at,post)) pair.add(f.handle);
                        if (pair.size()==2) return order(post,Set.copyOf(pair),
                                "Transport inbound. Guarding "+post.x/T+","+post.y/T+" against a possible drop.");
                    }
                }
            }
        }
        return null;
    }

    private boolean clearGround(Point p) {
        if (p.x<0 || p.y<0 || p.x>=sim.getMap().getWidth()*T || p.y>=sim.getMap().getHeight()*T) return false;
        int flags=sim.getMap().getTileFlagsAtPosition(p.x,p.y);
        return (flags & (WALKABLE|PARTIALLY_WALKABLE|UNWALKABLE))==WALKABLE &&
                ((flags & sight)!=0 || (flags & OCCUPIED)==0);
    }

    private boolean walkable(Point from,Point to) {
        int count=(int)Math.ceil(from.distance(to)/16);
        for (int i=1;i<count;i++)
            if (!clearGround(new Point(from.x+(to.x-from.x)*i/count,from.y+(to.y-from.y)*i/count))) return false;
        return sim.getPathSystem().requireTerrainContours().getRegions().sharesComponent(from.x,from.y,to.x,to.y);
    }

    private boolean clearAir(Point from,Point to) {
        for (var h:hazards)
            if (Line2D.ptSegDist(from.x,from.y,to.x,to.y,h.at.x,h.at.y)<10*T) return false;
        return true;
    }

    private boolean entrenched(Track tank,Point fight) {
        if (tank==null || tank.type!=TANK || frame-tank.since<3*SECOND || tank.at.distance(fight)>10*T) return false;
        for (var other:current.values())
            if (other!=tank && other.type==TANK && other.owner==tank.owner && frame-other.since>=3*SECOND
                    && tank.at.distance(other.at)<=7*T) return true;
        return false;
    }

    // A lateral air approach avoids a second ground column in the splash zone.
    // Keep the same pair for both legs. Abort on lost sight, new AA or a stall.
    private Order battery(Point fight) {
        if (flank!=null) {
            Track tank=current.get(flank.tank);
            var pair=free.stream().filter(u->flank.scouts.contains(u.handle) && u.type==PROTOSS_SCOUT).toList();
            if (pair.size()==2 && frame<flank.until && entrenched(tank,fight)) {
                if (pair.stream().allMatch(s->s.at.distance(flank.turn)<=3*T)) closing=true;
                Point goal=closing ? tank.at : flank.turn;
                if (clearAir(goal,tank.at) && pair.stream().allMatch(s->clearAir(s.at,goal)))
                    return new Order(goal.x,goal.y,flank.scouts,null);
            }
            flank=null;
        }
        if (frame<nextFlank) return null;
        for (var entry:current.entrySet()) {
            var tank=entry.getValue();
            if (!entrenched(tank,fight)) continue;
            var pair=free.stream().filter(u->u.type==PROTOSS_SCOUT && u.at.distance(tank.at)>=8*T
                    && u.at.distance(tank.at)<=24*T).sorted(Comparator.comparingDouble(u->u.at.distance(tank.at)))
                    .limit(2).toList();
            if (pair.size()<2 || pair.getFirst().at.distance(pair.getLast().at)>8*T) continue;
            Point a=pair.getFirst().at,b=pair.getLast().at;
            double dx=(a.x+b.x)/2.0-tank.at.x,dy=(a.y+b.y)/2.0-tank.at.y;
            for (int side:new int[]{1,-1}) {
                double offset=side*9*T/Math.hypot(dx,dy);
                Point turn=new Point(tank.at.x-(int)(dy*offset),tank.at.y+(int)(dx*offset));
                if (turn.x<T || turn.y<T || turn.x>=(sim.getMap().getWidth()-1)*T || turn.y>=(sim.getMap().getHeight()-1)*T
                        || !clearAir(a,turn) || !clearAir(b,turn) || !clearAir(turn,tank.at)) continue;
                Set<Integer> scouts=Set.of(pair.getFirst().handle,pair.getLast().handle);
                flank=new Flank(entry.getKey(),turn,scouts,frame+15*SECOND);
                closing=false;
                nextFlank=frame+30*SECOND;
                return order(turn,scouts,"Siege line at "+tank.at.x/T+","+tank.at.y/T+". Flanking with two Scouts.");
            }
        }
        return null;
    }
}
