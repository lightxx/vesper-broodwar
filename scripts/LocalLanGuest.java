import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.LocalTime;
import java.util.*;
import java.util.regex.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.engine.map.storage.MapFolders;
import org.fogofwarlabs.sc4j.scr.content.ScrRaceIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.net.discovery.LanRecord;
import org.fogofwarlabs.sc4j.scr.net.lan.*;
import org.fogofwarlabs.sc4j.scr.net.room.*;

/** Passive SC4J v0.3.0 interoperability test. Only joins a host on this Mac. */
public class LocalLanGuest {
    static final int HOST = 6112, GUEST = 6118;
    static final Path INSTALL = Path.of("/Applications/StarCraft");

    static void report(String message) {
        System.out.println(LocalTime.now().withNano(0) + " " + message);
    }

    // macOS can answer local DNS-SD queries even when Java's multicast browser
    // does not see the local announcement. SC4J parses the actual LAN record.
    static ListedGame findLocal(String name) throws Exception {
        if (!name.matches("[A-Za-z0-9_-]{1,31}")) throw new IllegalArgumentException("Use a simple LAN name");
        String instance = name + "._blizzard._udp.local.";
        var dns = new ProcessBuilder("/usr/bin/dns-sd", "-Q", instance, "66", "IN").start();
        try (var reader = dns.inputReader()) {
            long until = System.nanoTime() + 8_000_000_000L;
            var answer = Pattern.compile(".*\\sAdd\\s+\\S+\\s+\\d+\\s+" + Pattern.quote(instance)
                + "\\s+TYPE66\\s+IN\\s+(\\d+) bytes:\\s+([0-9A-Fa-f ]+)");
            while (System.nanoTime() < until) {
                if (!reader.ready()) { Thread.sleep(25); continue; }
                String line = reader.readLine();
                if (line == null) break;
                var match = answer.matcher(line);
                if (!match.matches()) continue;
                byte[] bytes = HexFormat.of().parseHex(match.group(2).replace(" ", ""));
                if (bytes.length != Integer.parseInt(match.group(1))) continue;
                var record = LanRecord.parse(bytes);
                var info = GameInformation.of(record);
                if (info == null || !name.equals(info.getName()) || info.isReplay()) continue;
                return new ListedGame(info, new InetSocketAddress("127.0.0.1", HOST), record.getRevision());
            }
            throw new IOException("No LAN game named '" + name
                + "' found via Bonjour. Create the LAN lobby in StarCraft on this Mac, then try again.");
        } finally {
            dns.destroy();
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            join(args);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("SC4JTest: " + e.getMessage());
            System.exit(1);
        }
    }

    static void join(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected lobby name and installed map filename");
        Path map = INSTALL.resolve("Maps").resolve(args[1]).normalize();
        if (!INSTALL.resolve("Maps").equals(map.getParent()) || !Files.isRegularFile(map))
            throw new IOException("Expected an installed map in StarCraft/Maps");
        ListedGame game = findLocal(args[0]);
        var info = game.getInformation();
        report("Bonjour: " + info.getName() + " " + info.getMapName() + " " + info.getMapFileName()
            + " bytes=" + info.getMapFileSize() + " seats=" + info.getPlayersCurrent() + "/" + info.getPlayersMaximum()
            + " TR=" + info.getNetworkTurnRate() + " speed=" + info.getGameSpeed());
        if (info.getMapFileSize() != Files.size(map) || !map.getFileName().toString().equals(info.getMapFileName()))
            throw new IOException("The advertised map does not match the requested test map");
        Path folder = Files.createDirectories(Path.of("guest-maps")).toAbsolutePath();
        try (var service = WorkService.create(WorkSettings.createDefault());
             var data = GameData.loadFrom(INSTALL, service.getRoot().getCompute());
             var client = LanClient.open(service.getRoot(), "SC4JTest", MapFolders.of(List.of(folder), LanMapTransfer.DOWNLOAD_FOLDER))) {
            report("Loaded local game data. Joining " + game.getAddress() + " on guest port " + GUEST);
            client.join(game, GUEST);
            String previous = "";
            boolean requested = false;
            long deadline = System.nanoTime() + 300_000_000_000L;
            while (System.nanoTime() < deadline) {
                client.update();
                var lobby = client.getLobby();
                String state = client.getState().toString();
                if (client.getState() == ScrRoomClient.State.FAILED)
                    throw new IOException("SC4J join failure: " + client.getJoinFailure());
                if (lobby != null) {
                    int slot = lobby.getLocalPlayerSlot();
                    state += " " + lobby.getState() + " slot=" + slot + " map=" + client.getMapPath();
                    if (slot >= 0) {
                        var player = lobby.getRecord(slot);
                        state += " name=" + player.getName() + " race=" + player.getRace() + " team=" + player.getTeam();
                        if (!requested && lobby.getState() == ScrGameRoom.State.LOBBY && client.getMapPath() != null) {
                            lobby.changeRace(ScrRaceIds.PROTOSS);
                            requested = true;
                        }
                    }
                    if (lobby.hasHostLeft() || lobby.isTimedOut()) throw new IOException("Lost host");
                }
                if (!state.equals(previous)) { report(state); previous = state; }
                if (lobby != null && lobby.getState() == ScrGameRoom.State.GAME) {
                    var host = lobby.getRecord(0);
                    var guest = lobby.getRecord(lobby.getLocalPlayerSlot());
                    report("Start slots: " + host.getName() + " team=" + host.getTeam()
                        + ", " + guest.getName() + " team=" + guest.getTeam());
                    runMatch(client, lobby, data, map);
                    return;
                }
                Thread.sleep(4);
            }
            throw new IOException("Lobby wait timed out");
        }
    }

    // The smoke-test guest stays passive. A host can supply a per-frame controller.
    static void runMatch(LanClient client, LanLobby lobby, GameData data, Path original) throws Exception {
        runMatch(client, lobby, data, original, 2160, null);
    }

    interface Controller {
        default boolean saveReplay() { return false; }
        boolean tick(LiveGame live, org.fogofwarlabs.sc4j.scr.game.state.Game sim);
    }

    static void runMatch(LanClient client, LanLobby lobby, GameData data, Path original,
                         int frameLimit, Controller controller) throws Exception {
        Path path = client.getMapPath();
        if (path == null || Files.mismatch(original, path) != -1) throw new IOException("Map bytes differ");
        client.startNetworkThread();
        try {
            runSession(client, lobby, data, path, frameLimit, controller);
        } finally {
            client.stopNetworkThread();
        }
    }

    private static void runSession(LanClient client, LanLobby lobby, GameData data, Path path,
                                   int frameLimit, Controller controller) throws Exception {
        var archive = MpqArchive.open(path);
        byte[] raw = archive.readFile(ChkFile.ARCHIVE_ENTRY);
        int speed = client.getSpeed();
        int duration = GameSpeed.getBaseDuration(speed);
        var setup = lobby.createGameSetup(raw, speed, true);
        setup.setMapArchive(archive);
        setup.setClassicLimits((client.getGameFlags() & ScrRoomClient.ORIGINAL_LIMITS_FLAG) != 0);
        var live = new LiveGame(setup, lobby.getSeed(), client.getSession().getLocalId());
        live.setGameFlags(client.getGameFlags());
        var transport = client.createTurnTransport();
        live.attachNetwork(transport, 3);
        var rt = ReplayRuntime.createLiveGame(live.getReplay(), ChkFile.parseTolerant(raw), data,
            live.getLocalPlayer(), live.getLocalSlot(), true, live.getTeamSlotRaces(), 640, 480, 100000);
        rt.setSourceFile(GameSourceFile.read(path));
        try (var sim = rt.getGame()) {
            live.startSession(sim, rt.getFrameTiming());
            live.setSyncSource(sim, () -> 0);
            rt.start(0);
            if (rt.getFailure() != null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            report("GAME: map byte match, local player=" + live.getLocalPlayerId() + " frame ms=" + duration);
            long start = System.nanoTime(), next = start, progress = start;
            try {
                int last = -1;
                long previous = start, waiting = 0;
                boolean reportedWait = false;
                while (sim.getCurrentFrame() < frameLimit) {
                    long now = System.nanoTime();
                    int frame = sim.getCurrentFrame();
                    if (now - previous > 250_000_000L)
                        report("SLOW loop frame="+frame+" gapMs="+(now-previous)/1_000_000);
                    previous = now;
                    if (frame != last) {
                        last = frame;
                        progress = now;
                        if (frame % 240 == 0 || frame == 1 || frame == 24)
                            report("frame=" + frame + " syncMismatches=" + live.getSyncMismatches()
                                + " in=" + client.getPacketsIn() + " out=" + client.getPacketsOut());
                        if (controller != null && !controller.tick(live, sim)) break;
                        long done = System.nanoTime();
                        if (done-now > 250_000_000L) report("SLOW controller frame="+frame+" ms="+(done-now)/1_000_000);
                        now = done;
                    }
                    if (live.isPaused()) progress = now;
                    if (live.getLocalDeparture() != null || now - progress > 50_000_000_000L)
                        throw new IOException("Connection ended or stalled on frame " + frame + ": " + live.getLocalDeparture());
                    if (now < next) { Thread.sleep(1); continue; }
                    boolean ready = live.exchangeTurn(frame);
                    long exchanged = System.nanoTime();
                    if (exchanged-now > 250_000_000L) report("SLOW exchange frame="+frame+" ms="+(exchanged-now)/1_000_000);
                    if (!ready) {
                        if (waiting == 0) waiting = now;
                        if (!reportedWait && exchanged-waiting > 250_000_000L && !live.isPaused()) {
                            report("WAIT turn frame="+frame+" in="+client.getPacketsIn()+" out="+client.getPacketsOut());
                            report(transport.describe());
                            reportedWait = true;
                        }
                        Thread.sleep(1);
                        continue;
                    }
                    if (reportedWait) report("RESUME turn frame="+frame+" ms="+(exchanged-waiting)/1_000_000);
                    waiting = 0;
                    reportedWait = false;
                    rt.step(duration);
                    long stepped = System.nanoTime();
                    if (stepped-exchanged > 250_000_000L) report("SLOW simulation frame="+frame+" ms="+(stepped-exchanged)/1_000_000);
                    if (rt.getFailure() != null) throw rt.getFailure();
                    if (live.getSyncMismatches() != 0) throw new IOException("Desync at frame " + frame);
                    next = Math.max(next + duration * 1_000_000L, now - duration * 1_000_000L);
                }
                report((sim.getCurrentFrame() >= frameLimit ? "PASS" : "END") + " frame=" + sim.getCurrentFrame() + " syncMismatches=" + live.getSyncMismatches()
                    + " elapsedSeconds=" + (System.nanoTime() - start) / 1e9);
            } finally {
                if (controller!=null && controller.saveReplay()) {
                    try {
                        Path folder = Files.createDirectories(Path.of("matches"));
                        Path replay = Files.createTempFile(folder,"Vesper-"+System.currentTimeMillis()+"-", ".rep");
                        Files.write(replay,live.writeReplay(rt.getSession().getLastCompletedFrame(),
                            System.currentTimeMillis()/1000));
                        report("MATCH_REPLAY " + replay.toAbsolutePath());
                    } catch (IOException | RuntimeException e) {
                        report("Replay save failed. "+e.getMessage());
                    }
                }
            }
            live.leaveNetwork();
            client.endGame(transport);
        }
    }
}
