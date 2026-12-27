import java.util.Arrays;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.content.ScrUnitIds;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandCodecs;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandIds;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplaySelectionCommand;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayTargetCommand;
import org.fogofwarlabs.sc4j.scr.data.format.replay.SelectionRequest;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerRelations;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTable;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitPool;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;

/** One instance per match. Sends normal ground attack-moves through the local player's turn. */
public final class AllyDefense {
    // Home team sites in AllyStarts flank order. Stage on the high side, clear of the ramp.
    private record Site(int slot, int x, int y, int rallyX, int rallyY) {}
    private static final Site[] CROWN = {
        new Site(0, 1920, 1168, 74*32, 46*32), new Site(1, 608, 3568, 32*32, 121*32),
        new Site(2, 1920, 6000, 74*32, 198*32)
    };
    private static final Site[] ROAD = {
        new Site(5, 832, 2416, 38*32, 86*32), new Site(0, 3776, 880, 130*32, 38*32),
        new Site(1, 7360, 2416, 218*32, 86*32)
    };
    private int flank, nextScan, nextOrder;
    private Site alarm;
    private int lastSeen, targetX, targetY;

    /** -1 and +1 choose the first and second human flanks. Zero guards our own ramp. */
    public void guard(int flank) {
        if (flank < -1 || flank > 1) throw new IllegalArgumentException("Expected -1, 0 or 1");
        this.flank = flank;
    }

    public void tick(LiveGame live, Game sim) {
        int frame = sim.getCurrentFrame();
        if (frame < nextScan || live.isPaused() || live.isLocalObserver()) return;
        nextScan = frame + 12;
        int owner = live.getLocalPlayer();
        if (owner != 0 && owner != 1) return;
        var sites = owner == 1 ? CROWN : ROAD;
        var relations = sim.getPlayerTable().requirePlayerRelations();
        var pool = sim.getUnitSystem().getUnitPool();
        Site guard = sites[1];
        for (var site : sites) {
            if (site == sites[flank + 1] && friendly(live, relations, owner, site)) guard = site;
        }
        if (alarm != null && (!friendly(live, relations, owner, alarm) || frame - lastSeen > 144)) alarm = null;
        watch(live, pool, relations, sites, owner, frame);
        if (frame < nextOrder) return;
        int x = alarm == null ? guard.rallyX : targetX;
        int y = alarm == null ? guard.rallyY : targetY;
        long[] group = new long[12];
        int n = 0;
        for (int i = pool.getFirstOwnerIndex(owner); i != 0 && n < group.length; i = pool.getNextOwnerIndex(i)) {
            var unit = pool.getUnit(i);
            if (unit.getUnitId() != ScrUnitIds.PROTOSS_ZEALOT || unit.getSpriteOrNull() == null
                    || (unit.getStatus() & (UnitStatusFlags.COMPLETED | UnitStatusFlags.LOADED
                    | UnitStatusFlags.DISABLED)) != UnitStatusFlags.COMPLETED) continue;
            var sprite = unit.getSpriteOrNull();
            int order = unit.getPrimaryOrder();
            if (order == ScrOrderIds.DIE || order == ScrOrderIds.ATTACK_UNIT || order == ScrOrderIds.MOVE_TO_ATTACK)
                continue; // Let a local engagement finish.
            if (order == ScrOrderIds.ATTACK_MOVE) {
                if (distance(unit.getOrderTargetX(), unit.getOrderTargetY(), x, y) <= radius(5)) continue;
            } else if (distance(sprite.getX(), sprite.getY(), x, y) <= radius(alarm == null ? 4 : 1)) continue;
            group[n++] = Integer.toUnsignedLong(pool.getHandle(i));
        }
        if (n == 0) return;
        nextOrder = frame + 48;
        var selection = ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE, Integer.BYTES,
                Arrays.copyOf(group, n));
        if (!live.submit(ReplayCommandIds.SELECT_121, ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121, selection))) return;
        var order = ReplayTargetCommand.createTargetedOrder(x, y, 0, Integer.BYTES, ScrUnitIds.NONE, ScrOrderIds.ATTACK_MOVE, 0);
        if (live.submit(ReplayCommandIds.TARGETED_ORDER_121, ReplayCommandCodecs.encode(ReplayCommandCodecs.TARGETED_ORDER_121, order)))
            System.out.printf("Defense frame=%d %s start=%d zealots=%d target=%d,%d%n",
                frame, alarm == null ? "guard" : "respond", (alarm == null ? guard : alarm).slot + 1, n, x, y);
    }

    private void watch(LiveGame live, UnitPool pool, PlayerRelations relations, Site[] sites, int owner, int frame) {
        int best = Integer.MAX_VALUE;
        Site chosen = null;
        for (int p = 0; p < PlayerTable.PLAYABLE_PLAYER_SLOTS; p++) {
            if (p == owner || relations.getAlliance(owner, p) != PlayerRelations.ENEMY) continue;
            for (int i = pool.getFirstOwnerIndex(p); i != 0; i = pool.getNextOwnerIndex(i)) {
                Unit u = pool.getUnit(i);
                var s = u.getSpriteOrNull();
                // SC4J includes shared sight in the local visibility bit. Never combine other players' masks.
                if (s == null || (s.getVisibilityFlags() & (1 << owner)) == 0 || (s.getFlags() & Sprite.FLAG_HIDDEN) != 0)
                    continue;
                if ((u.getStatus() & UnitStatusFlags.REQUIRES_DETECTOR) != 0 && (u.getDetectionFlags() & (1 << owner)) == 0)
                    continue;
                if ((u.getStatus() & (UnitStatusFlags.FLYING | UnitStatusFlags.LOADED | UnitStatusFlags.INVINCIBLE)) != 0
                        || u.getPrimaryOrder() == ScrOrderIds.DIE) continue;
                boolean worker = switch (u.getUnitId()) {
                    case ScrUnitIds.PROTOSS_PROBE, ScrUnitIds.ZERG_DRONE, ScrUnitIds.TERRAN_SCV -> true;
                    default -> false;
                };
                for (Site site : sites) {
                    if (!friendly(live, relations, owner, site)) continue;
                    int d = distance(s.getX(), s.getY(), site.x, site.y);
                    if (d > radius(worker ? 12 : 26)) continue;
                    // Favor deep incursions and stay committed when two bases face similar pressure.
                    int score = d + (worker ? radius(20) : 0) - (site == alarm ? radius(12) : 0);
                    if (score >= best) continue;
                    best = score;
                    chosen = site;
                    targetX = s.getX();
                    targetY = s.getY();
                }
            }
        }
        if (chosen != null) {
            alarm = chosen;
            lastSeen = frame;
        }
    }

    private static boolean friendly(LiveGame live, PlayerRelations relations, int owner, Site site) {
        return site.slot == owner || (live.getPlayerId(site.slot) >= 0
                && relations.getAlliance(owner, site.slot) != PlayerRelations.ENEMY);
    }

    private static int distance(int x, int y, int a, int b) {
        return (x-a)*(x-a) + (y-b)*(y-b);
    }

    private static int radius(int tiles) { return tiles * tiles * 32 * 32; }
}
