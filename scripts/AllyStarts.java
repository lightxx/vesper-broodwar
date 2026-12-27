import java.nio.file.Path;
import java.util.Arrays;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTypes;
import org.fogofwarlabs.sc4j.scr.game.session.setup.LobbyResolution;

/** Pre-game placement for the two six-start Vesper maps. All indices are zero-based. */
final class AllyStarts {
    private AllyStarts() {}

    static Path mapPath(String title) {
        return Path.of(System.getProperty("vesper.maps", "maps"), "(6)" + title + ".scx")
                .toAbsolutePath().normalize();
    }

    // CHK start markers in owner order, in pixels. Both sequences form a ring.
    private static final int[][] CROWN = {
        {1920,1168}, {608,3568}, {1920,6000}, {6272,6000}, {7584,3568}, {6272,1168}
    };
    private static final int[][] GLASS = {
        {3776,880}, {7360,2416}, {7424,5040}, {4672,6352}, {768,5040}, {832,2416}
    };

    static int center(ChkFile map) {
        int[][] starts = new int[6][];
        for (var unit : map.getUnits()) {
            if (unit.getUnitId() != 214) continue; // Start Location
            int slot = unit.getOwner();
            if (slot < 0 || slot >= starts.length || starts[slot] != null)
                throw new IllegalArgumentException("Invalid or duplicate start marker");
            starts[slot] = new int[]{unit.getX(), unit.getY()};
        }
        if (Arrays.deepEquals(starts, CROWN)) return 1; // west
        if (Arrays.deepEquals(starts, GLASS)) return 0; // north
        throw new IllegalArgumentException("Unrecognized start locations for adjacent play");
    }

    /** Return a seed for the unmodified lobby. Match positions only, even for random races. */
    static int choose(LobbyResolution.Table t, LobbyResolution.Options o, int center, int initialSeed) {
        if (center < 0 || center >= 6 || !o.isNetwork() || o.isUseMapSettings()
                || o.hasFixedStartPositions() || o.isTeamGame())
            throw new IllegalArgumentException("Expected a six-start Top vs Bottom LAN game");

        // A reconnect may leave gaps in player IDs. Use lobby seat order for the two flanks.
        int[] guests = {-1, -1};
        int count = 0;
        boolean host = false;
        int opponents = 0;
        for (int i = 0; i < t.type.length; i++) {
            int type = t.type[i];
            if (type == PlayerTypes.NONE || type == LobbyResolution.TYPE_OPEN
                    || type == LobbyResolution.TYPE_CLOSED) continue;
            if (i >= 6 || t.team[i] != (i < 3 ? 1 : 2))
                throw new IllegalArgumentException("Expected Home and Away teams of up to three players");
            if (t.team[i] == 2) {
                if (type != LobbyResolution.TYPE_COMPUTER && type != PlayerTypes.COMPUTER
                        && type != PlayerTypes.HUMAN)
                    throw new IllegalArgumentException("Unexpected Away slot");
                opponents++;
            } else if (type != PlayerTypes.HUMAN || t.playerId[i] < 0) {
                throw new IllegalArgumentException("Home slots are reserved for the host and human allies");
            } else if (t.playerId[i] == 0) {
                if (host) throw new IllegalArgumentException("Duplicate host");
                host = true;
            } else {
                if (count == guests.length || guests[0] == t.playerId[i])
                    throw new IllegalArgumentException("Invalid guest list");
                guests[count++] = t.playerId[i];
            }
        }
        if (!host || count == 0 || opponents == 0)
            throw new IllegalArgumentException("Expected host, one or two allies and at least one opponent");

        int first = (center + 5) % 6, second = (center + 1) % 6;
        // An odd stride visits each offset exactly once. Keep the seed near the input
        // while avoiding repeated layouts when nearby timestamps start new searches.
        final int limit = 4096;
        int origin = Math.max(1, initialSeed & Integer.MAX_VALUE);
        int start = Math.clamp(origin - limit / 2, 1, Integer.MAX_VALUE - limit + 1);
        for (int i = 0; i < limit; i++) {
            int seed = start + (origin - start + i * 2531) % limit;
            var a = LobbyResolution.resolve(t, o, seed).getRecords();
            if (a[center].getPlayerId() != 0 || a[first].getPlayerId() != guests[0]
                    || a[second].getPlayerId() != guests[1]) continue;
            if (count == 1 && a[second].getType() != PlayerTypes.NONE) continue;
            int away = 0;
            for (int s = 0; s < 6; s++) {
                if (s == center || s == first || s == second) continue;
                if (a[s].getTeam() == 2 && a[s].getType() != PlayerTypes.NONE) away++;
            }
            if (away == opponents) return seed;
        }
        throw new IllegalStateException("Could not place allies together within " + limit + " lobby seeds");
    }
}
