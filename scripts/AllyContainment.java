import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;

/** Match-local estimates. Inputs are public map geometry and filtered sightings, never player totals. */
final class AllyContainment {
    private static final int T=32, MINUTE=AllyIntel.MINUTE, MEMORY=3*MINUTE;
    enum Level { BALANCED, GROWING, SUPERIOR, CRITICAL }
    record Threat(int owner,Level level,String race,int x,int y,int sites,int workers,
                  int production,int fighters,boolean recovery) {
        boolean critical() { return level==Level.CRITICAL; }
        String evidence() {
            return sites+" "+race+(sites==1?" mine":" mines")+
                    (recovery?", rapid reinforcement":", "+workers+" workers");
        }
        String context() {
            return "Opponent "+(owner+1)+" economy estimate "+level+" from recent sightings: "+
                    evidence()+", "+production+" production buildings, "+fighters+" fighters in view";
        }
    }
    record Target(int owner,int x,int y,int workers,int defenders,String label,int frame,
                  Level level,boolean groundSafe,boolean airSafe) {}

    private record Point(int x,int y) {
        int distance2(Point p) { return (x-p.x)*(x-p.x)+(y-p.y)*(y-p.y); }
        boolean near(Point p,int tiles) { return distance2(p)<=tiles*tiles*T*T; }
    }
    private static final class Patch {
        final Point pos;
        int amount=-1, seen=-1;
        Patch(Point pos) { this.pos=pos; }
    }
    private record Mine(Point center,boolean main,List<Patch> fields) {
        // Unknown patches are never assumed exhausted. Ignore the last few trips.
        boolean spent() {
            int left=0;
            for (var field:fields) {
                if (field.amount<0) return false;
                left+=field.amount;
            }
            return left<300;
        }
    }
    static boolean depot(int type) {
        return switch (type) {
            case PROTOSS_NEXUS,TERRAN_COMMAND_CENTER,ZERG_HATCHERY,ZERG_LAIR,ZERG_HIVE -> true;
            default -> false;
        };
    }
    private record Unit(int owner,int type,Point pos,int frame) {
        String race() {
            return type==PROTOSS_NEXUS?"Protoss":type==TERRAN_COMMAND_CENTER?"Terran":"Zerg";
        }
        boolean producer() {
            return switch (type) {
                case PROTOSS_GATEWAY,PROTOSS_ROBOTICS_FACILITY,PROTOSS_STARGATE,
                     TERRAN_BARRACKS,TERRAN_FACTORY,TERRAN_STARPORT,ZERG_HATCHERY,ZERG_LAIR,ZERG_HIVE -> true;
                default -> false;
            };
        }
        boolean groundDefense() {
            return type==PROTOSS_PHOTON_CANNON || type==TERRAN_BUNKER || type==ZERG_SUNKEN_COLONY;
        }
        boolean airDefense() {
            return type==PROTOSS_PHOTON_CANNON || type==TERRAN_BUNKER ||
                    type==TERRAN_MISSILE_TURRET || type==ZERG_SPORE_COLONY;
        }
    }
    private record Line(int owner,Mine mine) {}
    private record Activity(Unit depot,int workers,int frame,boolean busy) {}
    private final Map<Point,Patch> patches=new LinkedHashMap<>();
    private final List<Mine> mines=new ArrayList<>();
    private final Map<Integer,Unit> buildings=new LinkedHashMap<>(), workers=new HashMap<>(), fighters=new HashMap<>();
    private final Map<Integer,Unit> recentDefenders=new HashMap<>();
    private final Map<Line,Activity> activity=new LinkedHashMap<>();
    private final List<Target> targets=new ArrayList<>();
    private final Army[] armies=new Army[6];
    private int frame;
    private Threat threat;
    private Target target;

    AllyContainment(ChkFile map) {
        Arrays.setAll(armies,i->new Army());
        var starts=new ArrayList<Point>();
        for (var marker:map.getUnits()) {
            int type=marker.getUnitId();
            var pos=new Point(marker.getX(),marker.getY());
            if (type==SPECIAL_START_LOCATION) starts.add(pos);
            if (type>=RESOURCE_MINERAL_FIELD && type<=RESOURCE_MINERAL_FIELD_TYPE_3)
                patches.put(pos,new Patch(pos));
        }
        // Connected mineral patches identify a single line even with several Hatcheries.
        var left=new ArrayList<>(patches.keySet());
        while (!left.isEmpty()) {
            var group=new ArrayList<Point>();
            group.add(left.removeLast());
            int x=0,y=0;
            for (int i=0;i<group.size();i++) {
                var point=group.get(i);
                x+=point.x; y+=point.y;
                for (var it=left.iterator();it.hasNext();) {
                    Point p=it.next();
                    if (p.near(point,4)) { group.add(p); it.remove(); }
                }
            }
            var center=new Point(x/group.size(),y/group.size());
            boolean main=starts.stream().anyMatch(s->s.near(center,14));
            mines.add(new Mine(center,main,group.stream().map(patches::get).toList()));
        }
    }

    void begin(int frame) {
        this.frame=frame;
        workers.clear();
        fighters.clear();
    }

    void see(int owner,int type,int handle,int x,int y) {
        if (owner<0 || owner>=armies.length) return;
        var unit=new Unit(owner,type,new Point(x,y),frame);
        if (type==TERRAN_SCV || type==PROTOSS_PROBE || type==ZERG_DRONE) workers.put(handle,unit);
        else if (depot(type) || unit.producer() || unit.groundDefense() || unit.airDefense())
            buildings.put(handle,unit);
    }

    void fighter(int owner,int type,int handle,int x,int y) {
        if (owner>=0 && owner<armies.length) fighters.put(handle,new Unit(owner,type,new Point(x,y),frame));
    }

    void fallen(int owner,int handle) {
        if (owner>=0 && owner<armies.length) armies[owner].fallen(handle,frame);
        recentDefenders.remove(handle);
    }

    void mineral(int x,int y,int amount) {
        var patch=patches.get(new Point(x,y));
        if (patch!=null && amount>=0) { patch.amount=amount; patch.seen=frame; }
    }

    void finish(AllyIntel.Visible sight) {
        buildings.values().removeIf(u->u.frame!=frame && (frame-u.frame>MEMORY || sight.at(u.pos.x,u.pos.y)));
        // Fog at the edge of a flyby must not turn a guarded line into a clear one.
        recentDefenders.putAll(fighters);
        recentDefenders.values().removeIf(u->u.frame!=frame && (frame-u.frame>12*24 || sight.at(u.pos.x,u.pos.y)));
        patches.forEach((p,f)->{
            if (f.seen>=0 && f.seen!=frame && sight.at(p.x,p.y)) f.amount=0;
        });
        var depots=new LinkedHashMap<Line,Unit>();
        int[] production=new int[armies.length];
        for (var u:buildings.values()) {
            if (u.producer()) production[u.owner]++;
            if (!depot(u.type)) continue;
            Mine nearest=null;
            for (var m:mines) if (u.pos.near(m.center,11) &&
                    (nearest==null || u.pos.distance2(m.center)<u.pos.distance2(nearest.center))) nearest=m;
            if (nearest==null || nearest.spent()) continue;
            var line=new Line(u.owner,nearest);
            var prior=depots.get(line);
            if (prior==null || u.pos.distance2(nearest.center)<prior.pos.distance2(nearest.center))
                depots.put(line,u);
        }
        activity.entrySet().removeIf(e->{
            var old=e.getValue();
            var depot=depots.get(e.getKey());
            return depot==null || !depot.pos.equals(old.depot.pos) || frame-old.frame>MEMORY;
        });
        depots.forEach((line,depot)->{
            if (depot.frame!=frame) return;
            int count=0;
            for (var w:workers.values())
                if (w.owner==depot.owner && w.pos.near(depot.pos,10)) count++;
            var old=activity.get(line);
            // Keep the original timestamp. Partial views cannot perpetually refresh a high count.
            if (old!=null && count<old.workers && frame-old.frame<=20*24 &&
                    line.mine.fields.stream().anyMatch(p->!sight.at(p.pos.x,p.pos.y))) return;
            boolean busy=count>=10 && old!=null && old.workers>=10 && frame>old.frame && frame-old.frame<=36;
            activity.put(line,new Activity(depot,count,frame,busy));
        });
        threat=null;
        target=null;
        targets.clear();
        for (int owner=0;owner<armies.length;owner++) {
            var army=armies[owner];
            army.update(owner,frame,fighters,sight);
            evaluate(owner,production[owner],army);
        }
    }

    private void evaluate(int owner,int production,Army army) {
        int sites=0,workers=0,expansion=0;
        boolean busy=false;
        Unit focus=null;
        for (var e:activity.entrySet()) {
            var a=e.getValue();
            if (a.depot.owner!=owner || a.workers<3) continue;
            sites++;
            workers+=a.workers;
            if (focus==null) focus=a.depot;
            if (!e.getKey().mine.main) {
                if (a.busy && frame-a.frame<=MINUTE) busy=true;
                if (a.workers>expansion) { expansion=a.workers; focus=a.depot; }
            }
        }
        if (focus==null) return;
        boolean recovery=frame<army.recoveredUntil, strong=army.largeScans>=3;
        Level level=Level.BALANCED;
        if (sites>=2 || expansion>=6) level=Level.GROWING;
        // Twice seeing a busy non-start line is a warning in its own right.
        // Never add a guessed main to the reported number of productive sites.
        boolean backed=sites>=2 && expansion>=6 && (workers>=14 || production>=4 || strong || recovery);
        if (busy || backed || sites>=3 && expansion>=6 ||
                expansion>=10 && (sites>=2 || production>=3 || strong || recovery)) level=Level.SUPERIOR;
        if (sites>=4 || sites>=3 && (strong || recovery)) level=Level.CRITICAL;
        if (threat==null || level.compareTo(threat.level)>0 ||
                level==threat.level && workers>threat.workers)
            threat=new Threat(owner,level,focus.race(),focus.pos.x,focus.pos.y,sites,workers,
                    production,army.visible,recovery);
        for (var e:activity.entrySet()) {
            var a=e.getValue();
            if (a.depot.owner!=owner || e.getKey().mine.main) continue;
            var candidate=assess(a,level);
            targets.add(candidate);
            if (frame-a.frame>MINUTE || level.compareTo(Level.SUPERIOR)<0 || candidate.workers<6 ||
                    !(candidate.airSafe || candidate.groundSafe)) continue;
            if (target==null || score(candidate)>score(target)) target=candidate;
        }
    }

    private Target assess(Activity a,Level level) {
        var pos=a.depot.pos;
        int defenders=0,vsGround=0,vsAir=0;
        for (var f:recentDefenders.values()) if (f.pos.near(pos,12)) {
            defenders++;
            // Count only weapons that can hit this squad. Treat unknown threats conservatively.
            switch (f.type) {
                case TERRAN_VALKYRIE,PROTOSS_CORSAIR,ZERG_SCOURGE,ZERG_DEVOURER -> vsAir++;
                case TERRAN_VULTURE,TERRAN_VULTURE_SPIDER_MINE,TERRAN_FIREBAT,
                     TERRAN_SIEGE_TANK_TANK_MODE,TERRAN_SIEGE_TANK_SIEGE_MODE,
                     PROTOSS_ZEALOT,PROTOSS_DARK_TEMPLAR,PROTOSS_REAVER,PROTOSS_SCARAB,
                     ZERG_ZERGLING,ZERG_BROODLING,ZERG_ULTRALISK,ZERG_GUARDIAN,
                     ZERG_INFESTED_TERRAN,ZERG_LURKER -> vsGround++;
                default -> { vsGround++; vsAir++; }
            }
        }
        boolean ground=vsGround<4,air=vsAir<4;
        for (var b:buildings.values()) if (b.pos.near(pos,12)) {
            if (b.groundDefense()) ground=false;
            if (b.airDefense()) air=false;
        }
        String dir=(pos.y<100*T?"N":pos.y>156*T?"S":"")+(pos.x<100*T?"W":pos.x>156*T?"E":"");
        return new Target(a.depot.owner,pos.x,pos.y,a.workers,defenders,
                (dir.isEmpty()?"central":dir)+" mine",a.frame,level,ground,air);
    }

    private int score(Target t) {
        return (t.level==Level.CRITICAL?20:0)+Math.min(t.workers,20)-3*t.defenders-
                (frame-t.frame)/240-(t.airSafe && t.groundSafe?0:3);
    }

    Threat threat() { return threat; }
    Target target() { return target; }
    Target target(int owner,int x,int y) {
        for (var t:targets) if (t.owner==owner && t.x==x && t.y==y) return t;
        return null;
    }

    // Require observed deaths and previously unseen replacements at the same watched fight.
    // Troops leaving sight or returning from fog cannot establish a loss.
    private static final class Army {
        final Map<Integer,Unit> last=new HashMap<>();
        final Set<Integer> known=new HashSet<>();
        Point fight;
        int firstLoss,losses,visible,largeScans,recoveredUntil,previous=-100;
        void fallen(int handle,int frame) {
            var u=last.remove(handle);
            if (u==null || frame-u.frame>36) return;
            if (fight==null) { fight=u.pos; firstLoss=frame; losses=0; }
            if (fight.near(u.pos,12)) losses++;
        }
        void update(int owner,int frame,Map<Integer,Unit> units,AllyIntel.Visible sight) {
            if (frame-previous>36) largeScans=0;
            if (fight!=null && (frame-previous>36 || frame-firstLoss>MINUTE/2 || !sight.at(fight.x,fight.y)))
                fight=null;
            previous=frame;
            last.clear();
            int fresh=0,nearby=0;
            for (var e:units.entrySet()) {
                var u=e.getValue();
                if (u.owner!=owner || u.type==PROTOSS_INTERCEPTOR || u.type==ZERG_BROODLING) continue;
                last.put(e.getKey(),u);
                boolean unseen=known.add(e.getKey());
                if (fight!=null && fight.near(u.pos,12)) {
                    nearby++;
                    if (unseen) fresh++;
                }
            }
            visible=last.size();
            largeScans=visible>=16?largeScans+1:0;
            if (fight!=null && frame>firstLoss && losses>=3 && fresh>=3 && nearby>=6) {
                recoveredUntil=frame+MINUTE;
                fight=null;
            }
        }
    }
}
