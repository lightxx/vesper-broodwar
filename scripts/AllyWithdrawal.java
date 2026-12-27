import java.util.*;
import java.util.function.BiPredicate;

/** Two consecutive shared-sight samples plus short-lived, local evidence of losses.
 * A missing sprite alone is not proof of death. Never inspect a hidden unit. */
final class AllyWithdrawal {
    private static final int TILE=32, SECOND=AllyMarch.SECOND;
    record Position(int x,int y) {
        double distance(Position p) { return Math.hypot(x-p.x,y-p.y); }
        boolean near(Position p,int tiles) { return distance(p)<=tiles*TILE; }
    }
    record Group(int slot,Position from,Position home,Set<Integer> handles) {}
    private record Track(int slot,Position pos) {}
    private record Loss(int frame,Track unit) {}
    private Map<Integer,Track> allies=new LinkedHashMap<>(), oldAllies=new LinkedHashMap<>();
    private Map<Integer,Position> foes=new HashMap<>(), oldFoes=new HashMap<>();
    private final Map<Integer,List<Position>> bases=new HashMap<>();
    private final Set<Integer> dying=new HashSet<>(), unavailable=new HashSet<>();
    private final ArrayDeque<Loss> losses=new ArrayDeque<>();
    private int last=-1000;

    void begin(int frame) {
        var friends=oldAllies;
        oldAllies=allies;
        allies=friends;
        allies.clear();
        var enemies=oldFoes;
        oldFoes=foes;
        foes=enemies;
        foes.clear();
        bases.clear();
        dying.clear();
        unavailable.clear();
        if (frame-last!=SECOND) {
            oldAllies.clear();
            oldFoes.clear();
            losses.clear();
        }
        last=frame;
        while (!losses.isEmpty() && frame-losses.getFirst().frame>8*SECOND) losses.removeFirst();
    }

    void base(int slot,int x,int y) {
        bases.computeIfAbsent(slot,k->new ArrayList<>()).add(new Position(x,y));
    }
    void ally(int slot,int handle,int x,int y) { allies.put(handle,new Track(slot,new Position(x,y))); }
    void pursuer(int handle,int x,int y) { foes.put(handle,new Position(x,y)); }
    void unavailable(int handle,boolean dead) {
        unavailable.add(handle);
        if (dead) dying.add(handle);
    }

    void finish(BiPredicate<Integer,Integer> visible) {
        for (var entry:oldAllies.entrySet()) {
            int id=entry.getKey();
            if (allies.containsKey(id)) continue;
            var at=entry.getValue().pos;
            // A death order can be shorter than our scan. Also count apparent
            // attrition on a still-visible battlefield, never a gap in fog.
            if (dying.contains(id) || !unavailable.contains(id) && visible.test(at.x,at.y)
                    && oldFoes.values().stream().anyMatch(e->e.near(at,10)))
                losses.addLast(new Loss(last,entry.getValue()));
        }
    }

    Position current(int slot,int id) {
        var track=allies.get(id);
        return track!=null && track.slot==slot ? track.pos : null;
    }

    int enemies(Position center,int tiles) {
        int n=0;
        for (var pos:foes.values()) if (pos.near(center,tiles)) n++;
        return n;
    }

    private boolean homeward(int id,Position now,Position home) {
        var before=oldAllies.get(id);
        return before!=null && before.slot==allies.get(id).slot && before.pos.distance(home)-now.distance(home)>=TILE;
    }

    private int following(Position at,Position previous,Position home) {
        int n=0;
        for (var e:foes.entrySet()) {
            var now=e.getValue();
            if (!now.near(at,13) || now.distance(home)<at.distance(home)-2*TILE) continue;
            var then=oldFoes.get(e.getKey());
            if (then==null || then.distance(home)-now.distance(home)<TILE/2) continue;
            // Advancing on the same base on a parallel route isn't pursuit.
            double projection=(now.x-then.x)*(previous.x-then.x)+(now.y-then.y)*(previous.y-then.y);
            if (projection>0) n++;
        }
        return n;
    }

    // Choose a compact column heading toward a friendly depot. Do not mix
    // separate battles or treat a base's stationary garrison as the retreat.
    Group choose(int slot,boolean requested) {
        if (!bases.containsKey(slot) || !requested && losses.isEmpty()) return null;
        Group best=null;
        int score=-1;
        for (var entry:allies.entrySet()) {
            var fighter=entry.getValue();
            if (fighter.slot!=slot) continue;
            var at=fighter.pos;
            Position home=Collections.min(bases.get(slot),Comparator.comparingDouble(at::distance));
            if (at.near(home,12)) continue;
            if (!requested && (!homeward(entry.getKey(),at,home) ||
                    losses.stream().noneMatch(loss->loss.unit.slot==slot && loss.unit.pos.near(at,17)))) continue;
            int pursuit=following(at,oldAllies.getOrDefault(entry.getKey(),fighter).pos,home);
            if (!requested && pursuit<2) continue;
            var ids=new LinkedHashSet<Integer>();
            int x=0,y=0,moving=0;
            for (var piece:allies.entrySet()) {
                var other=piece.getValue();
                if (other.slot!=slot || !at.near(other.pos,10)) continue;
                if (homeward(piece.getKey(),other.pos,home)) moving++;
                else if (!requested) continue;
                ids.add(piece.getKey());
                x+=other.pos.x;
                y+=other.pos.y;
            }
            if (!requested && moving<2) continue;
            int value=8*pursuit+5*moving+3*enemies(at,12)+Math.min(10,ids.size());
            if (value<=score) continue;
            var centroid=new Position(x/ids.size(),y/ids.size());
            // A group can wrap around a cliff. Start the route on a real troop.
            var origin=ids.stream().map(id->allies.get(id).pos)
                    .min(Comparator.comparingDouble(centroid::distance)).orElseThrow();
            best=new Group(slot,origin,home,ids);
            score=value;
        }
        return best;
    }
}
