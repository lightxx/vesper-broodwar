import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandCodecs;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandIds;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplaySelectionCommand;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayTargetCommand;
import org.fogofwarlabs.sc4j.scr.data.format.replay.SelectionRequest;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTable;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitPool;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;

/** Local Protoss resources and production. Keep one controller per match. */
public final class AllyEconomy {
    final AllyStyle style;
    AllyEconomy(AllyStyle style) { this.style = style; }
    private String priority = "auto", guidance = "auto";

    void advise(String plan) { guidance=plan; }

    // Human requests outrank automatic counters. Both outrank optional strategic advice.
    String focus() {
        if (!priority.equals("auto")) return priority;
        if (defending() || preparing || scouting || counters!=null && (counters.antiAir() || counters.detection())) return "auto";
        return guidance;
    }
    private boolean preparing, scouting;
    private AllyCounter counters;

    private int airWindow, reserveWindow;

    // Keep the human priority separate so a new instruction takes effect even between scans.
    void adapt(AllyTactics tactics) {
        if (style!=AllyStyle.DEFENSE) return;
        counters=tactics.counters;
        scouting=tactics.needsScout();
        // The extra Scouts take time to train. Prepare while the economy is growing.
        var rival=tactics.containment()==null ? null : tactics.containment().threat();
        if (rival!=null && rival.level()!=AllyContainment.Level.BALANCED) airWindow=frame+AllyIntel.MINUTE;
        if (rival!=null && rival.level().compareTo(AllyContainment.Level.SUPERIOR)>=0)
            reserveWindow=frame+3*AllyIntel.MINUTE;
    }
    // A third mining base gives us the income to prebuild some replacements.
    // Wait for observed pressure from an expanding enemy and protect tech savings.
    boolean fundReserve(int minerals) {
        return frame<reserveWindow && ready[PROTOSS_NEXUS]>=3 && minerals>=1500;
    }
    boolean airRaid() { return frame<airWindow && focus().equals("auto") && !defending() && !detection() && !antiAir(); }
    boolean antiAir() {
        return focus().equals("antiair") || priority.equals("auto") && counters!=null && counters.antiAir();
    }
    boolean detection() {
        return focus().equals("detection") || priority.equals("auto") && (scouting || counters!=null && counters.detection());
    }
    private int defendUntil;

    void prioritize(String plan) {
        guidance="auto";
        priority = switch (plan) {
            case "auto", "detection", "research", "air", "antiair" -> plan;
            default -> throw new IllegalArgumentException(plan);
        };
    }

    String priority() { return priority; }
    boolean preparing() { return preparing; }
    void prepare(boolean waiting) { preparing = waiting; }

    // Let the last wave clear before spending the replacement budget on research.
    void pressure(boolean danger) {
        if (danger) defendUntil = frame + 360;
    }

    boolean defending() { return frame < defendUntil; }
    final List<Unit> workers = new ArrayList<>(), bases = new ArrayList<>(), gas = new ArrayList<>();
    final List<Unit> geysers = new ArrayList<>(), patches = new ArrayList<>(), structures = new ArrayList<>();
    final List<Unit> defenses = new ArrayList<>();
    final int[] count = new int[NONE], ready = new int[NONE];
    private final Map<Integer, Integer> pending = new HashMap<>();
    private final AllyBuild opening = new AllyBuild();
    private int nextScan, nextBalance;
    int owner, frame;
    UnitPool pool;
    LiveGame live;

    public void tick(LiveGame live, Game sim) {
        frame = sim.getCurrentFrame();
        if (frame < nextScan || live.isPaused() || live.isLocalObserver()) return;
        nextScan = frame + 8;
        this.live = live;
        owner = live.getLocalPlayer();
        pool = sim.getUnitSystem().getUnitPool();
        defenses.clear();
        workers.clear(); bases.clear(); gas.clear(); geysers.clear(); patches.clear(); structures.clear();
        java.util.Arrays.fill(count, 0);
        java.util.Arrays.fill(ready, 0);
        for (int i = pool.getFirstOwnerIndex(owner); i != 0; i = pool.getNextOwnerIndex(i)) {
            Unit u = pool.getUnit(i);
            int type = u.getUnitId();
            if (type >= NONE || u.getPrimaryOrder() == ScrOrderIds.DIE || u.getSpriteOrNull() == null) continue;
            count[type]++;
            if (type==PROTOSS_PYLON || type==PROTOSS_PHOTON_CANNON) defenses.add(u);
            if ((u.getStatus() & (UnitStatusFlags.COMPLETED | UnitStatusFlags.DISABLED)) != UnitStatusFlags.COMPLETED) continue;
            ready[type]++;
            switch (type) {
                case PROTOSS_NEXUS -> bases.add(u);
                case PROTOSS_PROBE -> workers.add(u);
                case PROTOSS_ASSIMILATOR -> gas.add(u);
                case PROTOSS_GATEWAY, PROTOSS_CYBERNETICS_CORE, PROTOSS_FORGE,
                     PROTOSS_ROBOTICS_FACILITY, PROTOSS_OBSERVATORY, PROTOSS_CITADEL_OF_ADUN,
                     PROTOSS_TEMPLAR_ARCHIVES, PROTOSS_STARGATE, PROTOSS_FLEET_BEACON -> structures.add(u);
            }
        }
        if (bases.isEmpty()) return;
        for (int i = pool.getFirstOwnerIndex(PlayerTable.NEUTRAL_PLAYER_ID); i != 0; i = pool.getNextOwnerIndex(i)) {
            Unit u = pool.getUnit(i);
            var sprite = u.getSpriteOrNull();
            if (sprite == null || (sprite.getVisibilityFlags() & (1 << owner)) == 0 || (sprite.getFlags() & Sprite.FLAG_HIDDEN) != 0) continue;
            if (u.getUnitId() == RESOURCE_VESPENE_GEYSER) geysers.add(u);
            if (u.getUnitId() >= RESOURCE_MINERAL_FIELD && u.getUnitId() <= RESOURCE_MINERAL_FIELD_TYPE_3
                    && u.getResources() > 0) patches.add(u);
        }
        pending.values().removeIf(until -> until <= frame);
        reservedPatches.clear();
        opening.tick(sim, this);
        if (frame >= nextBalance) {
            nextBalance = frame + 40;
            balance(sim.getPlayerTable().getPlayer(owner).getGas());
        }
        for (Unit worker : workers) {
            if (busy(worker) || worker.getFirstOrder() != null) continue;
            switch (worker.getPrimaryOrder()) {
                case ScrOrderIds.STOP, ScrOrderIds.GUARD, ScrOrderIds.PLAYER_GUARD, ScrOrderIds.NOTHING ->
                    mine(worker, nearest(bases, worker));
            }
        }
    }

    private boolean busy(Unit worker) {
        return pending.containsKey(worker.getIndex()) || opening.reserved(worker);
    }

    static int distance(Unit a, int x, int y) {
        var sprite = a.getSpriteOrNull();
        int dx = sprite.getX() - x, dy = sprite.getY() - y;
        return dx * dx + dy * dy;
    }

    static int distance(Unit a, Unit b) {
        return distance(a, b.getSpriteOrNull().getX(), b.getSpriteOrNull().getY());
    }

    static Unit nearest(List<Unit> choices, Unit to) {
        Unit best = null;
        for (var u : choices) if (best == null || distance(u, to) < distance(best, to)) best = u;
        return best;
    }

    Unit available(Unit base) {
        for (Unit u : workers)
            if (!busy(u) && u.getPrimaryOrder() == ScrOrderIds.MOVE_TO_MINERALS && u.getCarriedResourceAmount() == 0
                    && distance(u, base) < 350 * 350) return u;
        return null;
    }

    private void balance(int stockpile) {
        for (Unit refinery : gas) {
            int assigned = 0, local = 0;
            Unit returning = null, base = nearest(bases, refinery);
            for (Unit w : workers) {
                if (nearest(bases,w) == base) local++;
                int order = w.getPrimaryOrder();
                if (order >= ScrOrderIds.MOVE_TO_GAS && order <= ScrOrderIds.RETURN_GAS
                        && nearest(gas, w) == refinery) {
                    assigned++;
                    if (order == ScrOrderIds.MOVE_TO_GAS && !busy(w)) returning = w;
                }
            }
            // Leave enough workers on minerals after a raid. Extra gas cannot train a Probe.
            int quota = local < 6 ? 0 : stockpile > 450 ? 1 : 2;
            if (style==AllyStyle.DEFENSE && bases.size()>=2 && local>=9 && stockpile<700) quota=3;
            // Keep gas crews at the old bases when the mineral miners move to the third.
            if (style==AllyStyle.DEFENSE && bases.size()>=3 && workers.size()>=18) quota=3;
            if (assigned > quota && returning != null) mine(returning,base);
            if (assigned < quota) {
                Unit u = available(base);
                if (u != null) rightClick(u, refinery);
            }
        }
        if (style==AllyStyle.DEFENSE && bases.size()>=3) {
            // Transfer one Probe at a time to the new mineral line without
            // interrupting loaded workers or repeatedly ordering one in transit.
            for (Unit b:bases) {
                int fields=0, assigned=0;
                for (Unit p:patches) if (distance(p,b)<=350*350) fields++;
                for (Unit u:workers) if (nearest(bases,u)==b) assigned++;
                if (fields<3 || assigned>=fields*2) continue;
                for (Unit src:bases) if (src!=b) {
                    int local=0;
                    for (Unit u:workers) if (nearest(bases,u)==src) local++;
                    if (local<=assigned+2) continue;
                    Unit w=available(src);
                    if (w!=null) { mine(w,b); return; }
                }
            }
            return;
        }
        if (bases.size() != 2) return;
        int first = 0;
        for (Unit w : workers) if (nearest(bases, w) == bases.get(0)) first++;
        int difference = 2 * first - workers.size();
        if (Math.abs(difference) > 4) {
            Unit w = available(bases.get(difference > 0 ? 0 : 1));
            if (w != null) mine(w, bases.get(difference > 0 ? 1 : 0));
        }
    }

    private void mine(Unit worker, Unit base) {
        Unit best = null;
        int score = Integer.MAX_VALUE;
        for (Unit patch : patches) {
            int d = distance(patch, base);
            if (d > 350 * 350) continue;
            // Spread departing Probes across the closest mineral line.
            for (Unit other : workers) if (other.getOrderTargetUnit() == patch || other.getTargetResourceUnit() == patch) d += 35000;
            d += reservedPatches.getOrDefault(patch.getIndex(), 0) * 50000;
            if (d < score) { score = d; best = patch; }
        }
        if (best==null && style==AllyStyle.DEFENSE && bases.size()>=3) {
            int shortest=Integer.MAX_VALUE;
            for (Unit patch:patches) {
                if (distance(patch,nearest(bases,patch))>350*350) continue;
                int d=distance(worker,patch);
                if (d<shortest) { best=patch; shortest=d; }
            }
        }
        if (best != null && rightClick(worker, best)) reservedPatches.merge(best.getIndex(), 1, Integer::sum);
    }
    private final Map<Integer, Integer> reservedPatches = new HashMap<>();

    private boolean rightClick(Unit worker, Unit target) {
        var sprite = target.getSpriteOrNull();
        return order(worker, sprite.getX(), sprite.getY(), Integer.toUnsignedLong(pool.getHandle(target.getIndex())));
    }

    boolean order(Unit worker, int x, int y, long target) {
        var click = ReplayTargetCommand.createRightClick(x, y, target, Integer.BYTES, NONE, 0);
        if (!select(live, pool, worker) || !live.submit(ReplayCommandIds.RIGHT_CLICK_121,
                ReplayCommandCodecs.encode(ReplayCommandCodecs.RIGHT_CLICK_121, click))) return false;
        pending.put(worker.getIndex(), frame + 32);
        return true;
    }

    static boolean select(LiveGame live, UnitPool pool, Unit unit) {
        var selection = ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE, Integer.BYTES,
                new long[]{Integer.toUnsignedLong(pool.getHandle(unit.getIndex()))});
        return live.submit(ReplayCommandIds.SELECT_121, ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121, selection));
    }
}
