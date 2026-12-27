import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** A scouting notebook, not a view of the simulation. All inputs have passed sight checks. */
final class AllyIntel {
    static final int MINUTE = 1429; // at Fastest
    interface Visible { boolean at(int x,int y); }
    private record Site(int owner,int type,int x,int y,int frame) {
        boolean near(Site b) { return (x-b.x)*(x-b.x)+(y-b.y)*(y-b.y) < 14*14*1024; }
        boolean depot() {
            return switch (type) {
                case PROTOSS_NEXUS, TERRAN_COMMAND_CENTER, ZERG_HATCHERY, ZERG_LAIR, ZERG_HIVE -> true;
                default -> false;
            };
        }
        String race() {
            return switch (type) {
                case PROTOSS_NEXUS, PROTOSS_GATEWAY, PROTOSS_ROBOTICS_FACILITY, PROTOSS_STARGATE -> "Protoss";
                case TERRAN_COMMAND_CENTER, TERRAN_BARRACKS, TERRAN_FACTORY, TERRAN_STARPORT -> "Terran";
                default -> "Zerg";
            };
        }
    }

    record Threat(int owner,String race,int x,int y,String evidence,int score) {
        String tile() { return x/32+","+y/32; }
    }

    private final Map<Integer,Site> structures = new LinkedHashMap<>();
    private final List<Site> workers = new ArrayList<>();
    private record MineralLine(int count,int frame) {}
    private final Map<Integer,MineralLine> busy = new HashMap<>();
    private final int[] visible = new int[6], strongSince = new int[6], peak = new int[6], seenAt = new int[6];
    private final int[] lastOffer = new int[6];
    private int nextOffer;
    private static final int FORMATION = 16;
    private static final int BUSY_LINE = 14;

    void sighting(int owner,int type,int handle,int x,int y,int frame) {
        if (owner<0 || owner>=6) return;
        switch (type) {
            case PROTOSS_PROBE, TERRAN_SCV, ZERG_DRONE -> workers.add(new Site(owner,type,x,y,frame));
            case PROTOSS_NEXUS, TERRAN_COMMAND_CENTER, ZERG_HATCHERY, ZERG_LAIR, ZERG_HIVE,
                 PROTOSS_GATEWAY, PROTOSS_ROBOTICS_FACILITY, PROTOSS_STARGATE,
                 TERRAN_BARRACKS, TERRAN_FACTORY, TERRAN_STARPORT ->
                structures.put(handle,new Site(owner,type,x,y,frame));
        }
    }

    void fighter(int owner,int type) {
        if (owner>=0 && owner<6 && type!=PROTOSS_INTERCEPTOR && type!=ZERG_BROODLING) visible[owner]++;
    }

    void finish(int frame,Visible sight) {
        // Forget stale reports and sites revisited without the old building.
        structures.values().removeIf(s -> s.frame!=frame && (frame-s.frame>7*MINUTE || sight.at(s.x,s.y)));
        busy.entrySet().removeIf(e -> !structures.containsKey(e.getKey()) || frame-e.getValue().frame>MINUTE);
        structures.forEach((id,site) -> {
            if (!site.depot() || site.frame!=frame) return;
            int nearby=0;
            for (Site w:workers) if (site.owner==w.owner &&
                    (w.x-site.x)*(w.x-site.x)+(w.y-site.y)*(w.y-site.y)<=10*10*1024) nearby++;
            if (nearby>=BUSY_LINE) busy.put(id,new MineralLine(nearby,frame));
        });
        workers.clear();
        for (int p=0;p<6;p++) {
            if (frame-seenAt[p]>MINUTE) peak[p]=0;
            if (visible[p]<FORMATION) strongSince[p]=0;
            else if (strongSince[p]==0) strongSince[p]=frame;
            else if (frame-strongSince[p]>=48 && visible[p]>=peak[p]) {
                peak[p]=visible[p];
                seenAt[p]=frame;
            }
        }
        Arrays.fill(visible,0);
    }

    boolean stillKnown(Threat plan) {
        for (var s:structures.values())
            if (s.owner==plan.owner && s.x==plan.x && s.y==plan.y && s.depot()) return true;
        return false;
    }

    void announced(Threat plan,int frame) {
        lastOffer[plan.owner]=frame;
        nextOffer=frame+5*MINUTE;
    }

    boolean mayOffer(int owner,int frame) {
        return frame>=nextOffer && (lastOffer[owner]==0 || frame-lastOffer[owner]>=10*MINUTE);
    }

    Threat strongest(int frame,int homeX,int homeY) {
        if (frame<nextOffer) return null;
        Threat best=null;
        for (int p=0;p<6;p++) {
            if (!mayOffer(p,frame)) continue;
            List<Site> bases=new ArrayList<>();
            int factories=0, miners=0;
            Site target=null;
            long nearest=Long.MAX_VALUE;
            for (var entry:structures.entrySet()) {
                var s=entry.getValue();
                if (s.owner!=p) continue;
                if (!s.depot()) { factories++; continue; }
                // A cluster of Hatcheries at one mineral line is one base.
                if (bases.stream().noneMatch(s::near)) bases.add(s);
                if (frame-s.frame>4*MINUTE) continue;
                long distance=(long)(s.x-homeX)*(s.x-homeX)+(long)(s.y-homeY)*(s.y-homeY);
                if (distance<nearest) {
                    nearest=distance; target=s;
                    var line=busy.get(entry.getKey());
                    miners=line==null ? 0 : line.count;
                }
            }
            if (target==null) continue;
            int n=bases.size();
            String race=target.race(), evidence;
            if (n>=3) evidence=n+" "+race+" bases";
            else if (n>=2 && miners>=BUSY_LINE) evidence="2 "+race+" bases, "+miners+" workers here";
            else if (factories>=5 || n>=2 && factories>=4) evidence=factories+" "+race+" production buildings";
            else if (peak[p]>=FORMATION) evidence=peak[p]+" "+race+" fighters";
            else continue;
            int score=n*6+Math.min(factories,8)*2+Math.min(peak[p],36)/2;
            if (best==null || score>best.score)
                best=new Threat(p,race,target.x,target.y,evidence,score);
        }
        return best;
    }
}
