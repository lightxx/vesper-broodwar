import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Once per tactical scan. Only friendly depots and currently visible mobile fighters enter here. */
final class AllyWatch {
    private static final int SECOND=24, TILE=32;
    private static final int CLOSE=15, APPROACH=22, AIR_APPROACH=30, GROUP=3, COLUMN=5;
    private record Base(int slot,int x,int y,boolean main) {}
    private record Fighter(int handle,int owner,int type,int x,int y,boolean air) {
        double distance(Base b) { return Math.hypot(x-b.x,y-b.y); }
        boolean near(Fighter f) { return Math.hypot(x-f.x,y-f.y)<=11*TILE; }
    }

    record Warning(int slot,int x,int y,boolean incoming,Set<Integer> handles,String text) {
        String addressed(String name) {
            if (name!=null && name.matches("[a-zA-Z0-9_\\[\\].-]{1,20}") && name.length()+2+text.length()<=78)
                return name+"! "+text;
            return text;
        }
    }

    private final int me;
    private final List<Base> bases=new ArrayList<>();
    private Map<Integer,Fighter> current=new LinkedHashMap<>(), previous=new LinkedHashMap<>();
    private int lastScan=-SECOND, nextCall;
    private static final class Alert {
        final Base base;
        final int sent;
        int lastSeen;
        final Set<Integer> group;
        Alert(Base b,int frame,Set<Integer> handles) {
            base=b; sent=lastSeen=frame; group=handles;
        }
        boolean sameSite(Base b) {
            return b.slot==base.slot && Math.hypot(b.x-base.x,b.y-base.y)<=14*TILE;
        }
    }
    private final List<Alert> alerts=new ArrayList<>();

    AllyWatch(int center) { me=center; }

    void base(int slot,int x,int y,boolean main) {
        bases.add(new Base(slot,x,y,main));
    }

    void fighter(int handle,int owner,int type,int x,int y,boolean air) {
        // Avoid counting ammunition, disposable spawns and air-only interceptors as a base raid.
        switch (type) {
            case PROTOSS_INTERCEPTOR, PROTOSS_SCARAB, ZERG_BROODLING, TERRAN_VULTURE_SPIDER_MINE,
                 PROTOSS_CORSAIR, ZERG_SCOURGE, ZERG_DEVOURER, TERRAN_VALKYRIE -> { return; }
        }
        current.put(handle,new Fighter(handle,owner,type,x,y,air));
    }

    // Test the heading from two actual sightings. Never read an opponent's move order.
    private boolean closing(Fighter f,Base base,double distance) {
        Fighter prev=previous.get(f.handle);
        if (prev==null || prev.owner!=f.owner || prev.type!=f.type) return false;
        double dx=f.x-prev.x, dy=f.y-prev.y, step=Math.hypot(dx,dy);
        if (step<1.4*TILE || step>12*TILE || prev.distance(base)-distance<0.70*step) return false;
        double miss=Math.abs((base.x-f.x)*dy-(base.y-f.y)*dx)/step;
        return miss<=10*TILE;
    }

    Warning finish(int frame,boolean distress) {
        if (frame-lastScan!=SECOND) previous.clear();
        lastScan=frame;
        try {
            return evaluate(frame,distress);
        } finally {
            bases.clear();
            var old=previous; previous=current; current=old;
            current.clear();
        }
    }

    private Warning evaluate(int frame,boolean distress) {
        // Silence repeats until the site has cleared and a new wave can reasonably have arrived.
        for (var a:alerts) {
            int nearby=0;
            for (var f:current.values()) {
                if (f.distance(a.base)<=20*TILE && ++nearby>=GROUP) { a.lastSeen=frame; break; }
            }
        }
        alerts.removeIf(a -> frame-a.sent>=40*SECOND && frame-a.lastSeen>=15*SECOND);
        if (frame<nextCall || current.size()<GROUP) return null;
        Base target=null;
        List<Fighter> wave=List.of();
        double best=Double.POSITIVE_INFINITY;
        boolean incoming=false;
        for (var b:bases) {
            if (alerts.stream().anyMatch(a -> a.sameSite(b))) continue;
            var near=new ArrayList<Fighter>();
            var approaching=new ArrayList<Fighter>();
            for (var f:current.values()) {
                double distance=f.distance(b);
                if (distance<=CLOSE*TILE) near.add(f);
                // Air groups can cross cliffs. For ground troops, exclude distant fighting
                // and lateral movement around the trade routes between bases.
                if (distance<=(f.air ? AIR_APPROACH : APPROACH)*TILE && closing(f,b,distance)) approaching.add(f);
            }
            // Compare compact groups. Unrelated scouts across the map cannot add up to a wave.
            for (var candidates:List.of(near,approaching)) {
                int threshold=candidates==approaching ? COLUMN : GROUP;
                if (candidates.size()<threshold) continue;
                for (var f:candidates) {
                    double score=f.distance(b);
                    if (score>=best) continue;
                    var group=new ArrayList<Fighter>();
                    for (var other:candidates)
                        if (f.near(other)) group.add(other);
                    if (group.size()<threshold || alreadyReported(group,frame)) continue;
                    wave=group; target=b; best=score; incoming=candidates==approaching;
                }
            }
        }
        if (target==null) return null;
        Set<Integer> handles=new HashSet<>();
        for (var f:wave) handles.add(f.handle);
        var warning=new Warning(target.slot,target.x,target.y,incoming,Set.copyOf(handles),describe(target,wave,incoming));
        alerts.add(new Alert(target,frame,warning.handles));
        if (distress && target.slot==me) return null; // Vesper already asked for help here.
        nextCall=frame+2*SECOND;
        return warning;
    }

    private boolean alreadyReported(List<Fighter> group,int frame) {
        for (var a:alerts) {
            if (frame-a.sent>=15*SECOND) continue; // Same troops can switch targets later.
            int same=0;
            for (var f:group) if (a.group.contains(f.handle) && ++same>=2) return true;
        }
        return false;
    }

    private static String kind(List<Fighter> wave) {
        int type=wave.getFirst().type;
        boolean air=false,ground=false;
        for (var f:wave) {
            if (f.air) air=true; else ground=true;
            if (f.type!=type) type=-1;
        }
        return switch (type) {
            case ZERG_ZERGLING -> "Zerglings";
            case ZERG_HYDRALISK -> "Hydralisks";
            case ZERG_MUTALISK -> "Mutalisks";
            case ZERG_ULTRALISK -> "Ultralisks";
            case ZERG_GUARDIAN -> "Guardians";
            case ZERG_LURKER -> "Lurkers";
            case PROTOSS_ZEALOT -> "Zealots";
            case PROTOSS_DRAGOON -> "Dragoons";
            case PROTOSS_SCOUT -> "Scouts";
            case PROTOSS_CARRIER -> "Carriers";
            case PROTOSS_DARK_TEMPLAR -> "Dark Templars";
            case TERRAN_MARINE -> "Marines";
            case TERRAN_VULTURE -> "Vultures";
            case TERRAN_WRAITH -> "Wraiths";
            case TERRAN_GOLIATH -> "Goliaths";
            case TERRAN_BATTLECRUISER -> "Battlecruisers";
            case TERRAN_SIEGE_TANK_TANK_MODE, TERRAN_SIEGE_TANK_SIEGE_MODE -> "Tanks";
            default -> air ? ground ? "air and ground units" : "air units" : "ground units";
        };
    }

    private String describe(Base b,List<Fighter> wave,boolean incoming) {
        String ns=b.y<100*TILE ? "N" : b.y>156*TILE ? "S" : "";
        String ew=b.x<100*TILE ? "W" : b.x>156*TILE ? "E" : "";
        String area=ns.isEmpty() && ew.isEmpty() ? "central" : ns+ew;
        String site=(b.slot==me ? "my " : "")+area+(b.main ? " main" : " expansion");
        long dx=0,dy=0;
        for (var f:wave) { dx+=f.x-b.x; dy+=f.y-b.y; }
        String bearing=switch ((int)Math.round(Math.atan2(dy,dx)*4/Math.PI)) {
            case 0 -> "east"; case 1 -> "SE"; case 2 -> "south"; case 3 -> "SW";
            case -1 -> "NE"; case -2 -> "north"; case -3 -> "NW"; default -> "west";
        };
        String count=wave.size()+" "+kind(wave);
        return incoming ? count+" closing on "+site+" from "+bearing+"!" : count+" spotted near "+site+"!";
    }
}
