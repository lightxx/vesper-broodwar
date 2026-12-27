import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.time.Instant;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.engine.map.storage.MapFolders;
import org.fogofwarlabs.sc4j.scr.content.ScrRaceIds;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandCodecs;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandIds;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayPositionCommand;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.Player;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTypes;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.net.lan.*;
import org.fogofwarlabs.sc4j.scr.net.room.*;

/** Headless Brood War LAN host for the two six-player maps. Optional chat and strategy run separately. */
public final class AllyHost implements LocalLanGuest.Controller {
    // Top vs Bottom game options with three home slots.
    static final RoomGameOptions TVB = RoomGameOptions.parse(HexFormat.of().parseHex(
        "0f00030003000000010101020200010100010000000000320000000000000000"));
    static final int PORT = 6118;
    static final String ROOM = "Vesper";
    private final AllyEconomy economy;
    final AllyStyle style;
    private final AllyTactics tactics;
    final AllyPosts posts;
    private volatile int requestedGuard;
    private int appliedGuard;
    private final java.util.concurrent.atomic.AtomicReference<String> pendingMode =
        new java.util.concurrent.atomic.AtomicReference<>();
    private AllyRadio radio;
    private boolean conversation, modelChat, strategy, banter;
    private final java.util.concurrent.atomic.AtomicBoolean patrolOverride=new java.util.concurrent.atomic.AtomicBoolean();
    AllyLearning learning;
    int patrolTicket(int sender,boolean whisper) { return learning==null ? 0 : learning.ticket(sender,whisper); }
    String patrolOrder(int sender,boolean whisper,int ticket,int age,String action) {
        return learning==null ? "No current patrol offer here." : learning.reply(sender,whisper,ticket,age,action,tactics);
    }
    AllyAdvisor advisor() { return tactics.advisor; }
    boolean escorting() { return tactics.escorting(); }
    int expansionVersion() { return tactics.expansionVersion(); }
    String expansionStatus(boolean whisper,int net) { return tactics.expansionStatus(whisper,net); }
    String expansionOrder(LiveGame live,Game sim,int slot,boolean whisper,String site,AllyPings.Mark mark) {
        return tactics.expansionOrder(live,sim,slot,whisper,site,mark,site.equals("cancel"));
    }
    private int nextCounterNote;
    String situation() { return teamState()+posts.publicStatus(); }
    String teamState() {
        return tactics.situation()+", style="+style+", priority="+economy.priority()
                +", defense emergency="+economy.defending()
                +(tactics.advisor==null ? "" : tactics.advisor.context());
    }
    boolean covering() { return tactics.covering(); }
    int coverVersion() { return tactics.coverVersion(); }
    String coverStatus(boolean whisper,int net) { return tactics.coverStatus(whisper,net); }
    String coverOrder(int slot,int frame,boolean whisper,boolean stop) {
        String reply=tactics.coverOrder(slot,frame,whisper,stop);
        economy.prepare(tactics.preparing());
        return reply;
    }
    boolean reserved() { return tactics.reserved(); }
    int launchTicket() { return tactics.launchTicket(); }
    String operationOrder(int slot,String action,int frame,int ticket) {
        int seat=slot==(center+5)%6 ? 1 : slot==(center+1)%6 ? 2 : 0;
        String answer=tactics.operationOrder(seat,action,frame,ticket);
        if (answer!=null) economy.prepare(tactics.preparing());
        return answer;
    }
    int leadIdentity() { return tactics.leadIdentity(); }
    int leadEpoch() { return tactics.leadEpoch(); }
    int leadVersion() { return tactics.leadVersion(); }
    AllyIntel.Threat leadTarget() { return tactics.leadTarget(); }
    AllyIntel.Threat proposedTarget() { return tactics.proposedTarget(); }

    String leadOrder(Game sim,int slot,String action,AllyIntel.Threat target,int frame) {
        int seat=slot==(center+5)%6 ? 1 : slot==(center+1)%6 ? 2 : 0;
        if (seat==0 || style!=AllyStyle.DEFENSE) return "No separate squad available.";
        String line=tactics.leadOrder(sim,seat,action,target,frame);
        if (tactics.leadVersion()!=0) {
            if (tactics.advisor!=null) tactics.advisor.clear(economy);
            if (learning!=null) learning.stop(tactics);
        }
        economy.prepare(tactics.preparing());
        return line;
    }
    int proposalId() { return tactics.proposalId(); }
    final int center, guests;
    final Path map;
    final String name;
    final ChkFile scenario;

    AllyHost(String key, int guests) throws IOException {
        this(key,guests,AllyStyle.DEFENSE);
    }

    AllyHost(String key, int guests, AllyStyle style) throws IOException {
        this.style = style;
        economy = new AllyEconomy(style);
        name = switch (key) {
            case "crown" -> "The Sunken Crown";
            case "road" -> "The Glass Road";
            default -> throw new IllegalArgumentException("Expected crown or road");
        };
        if (guests != 1 && guests != 2) throw new IllegalArgumentException("Expected one or two guests");
        this.guests = guests;
        map = AllyStarts.mapPath(name);
        scenario = ChkFile.parseTolerant(MpqArchive.open(map).readFile(ChkFile.ARCHIVE_ENTRY));
        center = AllyStarts.center(scenario);
        tactics = new AllyTactics(scenario,style);
        posts=tactics.posts;
        if (style==AllyStyle.DEFENSE) tactics.advisor=new AllyAdvisor();
    }

    static void log(String s) { LocalLanGuest.report(s); }

    public static void main(String[] args) throws Exception {
        var options = new ArrayList<>(Arrays.asList(args));
        boolean chat = options.remove("--live-chat"), operator = options.remove("--operator-chat");
        if (chat && operator) throw new IllegalArgumentException("Only one chat operator can be active");
        boolean containment=!options.remove("--no-containment");
        boolean full = options.remove("--full"), advisor=options.remove("--advisor");
        boolean learn=options.remove("--learn"), banter=options.remove("--banter");
        if (banter && !chat) throw new IllegalArgumentException("--banter requires --live-chat");
        if (full && learn) throw new IllegalArgumentException("--learn requires defensive play");
        if (full && advisor) throw new IllegalArgumentException("--advisor requires defensive play");
        args = options.toArray(String[]::new);
        if (args.length < 2 || args.length > 3) throw new IllegalArgumentException("crown|road 1|2 [test-frames] [--live-chat [--banter]] [--advisor] [--learn] [--full] [--no-containment]");
        var host = new AllyHost(args[0], Integer.parseInt(args[1]),full ? AllyStyle.FULL : AllyStyle.DEFENSE);
        int frames = args.length == 3 ? Integer.parseInt(args[2]) : Integer.MAX_VALUE;
        if (frames < 1) throw new IllegalArgumentException("Frame limit must be positive");
        host.strategy=advisor;
        if (containment) host.tactics.enableContainment();
        if (learn && (chat || operator)) {
            try { host.learning=new AllyLearning(AllyHistory.load()); }
            catch (IOException | IllegalArgumentException e) { log("History unavailable. Playing without patrol suggestions."); }
        }
        host.banter=banter;
        host.modelChat = chat;
        host.conversation = chat || operator;
        host.run(frames);
    }

    // Run a disposable local match before advertising so both guests skip cold startup.
    void warmUp(GameData data) throws Exception {
        long start = System.nanoTime();
        var setup = org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup.load(
            map,"Vesper","protoss","terran",0,GameSpeed.FASTEST);
        var live = new LiveGame(setup, center==1 ? 1005 : 1035);
        var rt = org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime.createLiveGame(
            live.getReplay(),scenario,data,live.getLocalPlayer(),live.getLocalSlot(),false,
            live.getTeamSlotRaces(),640,480,100000);
        try (var sim = rt.getGame()) {
            live.startSession(sim,rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            var bot = new AllyEconomy(style);
            var ai = new AllyTactics(scenario,style);
            for (int i=0; i<2400; i++) {
                bot.tick(live,sim);
                ai.tick(live,sim);
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
            }
            log("Offline warm-up completed, frames="+sim.getCurrentFrame()+" ms="+(System.nanoTime()-start)/1_000_000);
        }
    }

    void run(int frames) throws Exception {
        var folder = Files.createDirectories(Path.of("host-maps")).toAbsolutePath();
        try (var work = WorkService.create(WorkSettings.createDefault());
             var data = GameData.loadFrom(LocalLanGuest.INSTALL, work.getRoot().getCompute());
             var client = LanClient.open(work.getRoot(), "Vesper", MapFolders.of(List.of(folder), LanMapTransfer.DOWNLOAD_FOLDER))) {
            warmUp(data);
            client.setTurnRate(24);
            client.host(ROOM, ScrRoomClient.HostedMap.read(map, scenario, name), TVB, GameSpeed.FASTEST, PORT);
            var lobby = client.getLobby();
            lobby.setSeedSource(() -> {
                // Use the last confirmed lobby, including any late color or race changes.
                int seed = AllyStarts.choose(lobby.createResolutionTable(), lobby.createResolutionOptions(),
                    center, (int) Instant.now().getEpochSecond());
                log("Selected neighboring starts for " + name + " (seed " + seed + ")");
                return seed;
            });
            lobby.changeRace(ScrRaceIds.PROTOSS);
            log("Hosting " + ROOM + " on UDP " + PORT + " • " + name + " • Top vs Bottom • Fastest • "+style);
            log("Waiting for " + guests + " guest(s) on Home Team. Select your race to start.");
            attachRadio(new AllyRadio(new LanGameChat(client),conversation ? System.err::println : null),conversation);
            if (banter) radio.enableBanter();
            try (var mind=modelChat ? new AllyMind(radio) : null) {
                listenForPlans();
                waitForStart(client, lobby);
                radio.finishLobby();
                try (var advice=strategy ? startAdvisor() : null;
                     var remarks=banter ? startBanter() : null) {
                    try { LocalLanGuest.runMatch(client, lobby, data, map, frames, this); }
                    finally {
                        if (learning!=null) {
                            String path=System.getProperty("vesper.receipt");
                            learning.finish(path==null ? null : Path.of(path));
                        }
                    }
                }
            }
        }
    }

    private AllyMind startBanter() {
        try {
            var worker=new AllyMind(radio.banter());
            log("Optional banter enabled. Ask for quiet at any time.");
            return worker;
        } catch (IOException unavailable) {
            log("Spontaneous banter unavailable. Gameplay continues.");
            return null;
        }
    }

    private AllyMind startAdvisor() {
        try {
            var worker=new AllyMind(tactics.advisor);
            log("Codex strategy enabled. Anonymous summaries only, at most once per two game minutes.");
            return worker;
        } catch (IOException unavailable) {
            log("Strategy worker unavailable. Playing with local decisions.");
            return null;
        }
    }

    private String review(Game sim,int slot,int frame) {
        if (tactics.advisor==null || frame%24!=0) return null;
        var pt=sim.getPlayerTable();
        var scores=pt.getUnitAccounting().getScores();
        int losses=scores.getDeaths(slot,PROTOSS_ZEALOT)+scores.getDeaths(slot,PROTOSS_DRAGOON)
                +scores.getDeaths(slot,PROTOSS_SCOUT)+scores.getDeaths(slot,PROTOSS_HIGH_TEMPLAR);
        return tactics.advisor.tick(frame,tactics.canAdvise(),economy,
                pt.requirePlayer(slot).getGatheredMinerals(),losses,()->AllyRadio.status(sim,slot)+tactics.economyContext());
    }

    void attachRadio(AllyRadio channel,boolean chat) {
        radio=channel;
        conversation=chat;
        if (chat) tactics.enableDiscussion();
    }

    // Called only on the game thread after the sender, ID and channel have been rechecked.
    boolean applyDecision(String guard,String focus,String maneuver) {
        if (guard.equals("second") && guests!=2 || style==AllyStyle.FULL && !focus.equals("keep")) return false;
        if (tactics.advisor!=null && (!guard.equals("keep") || !focus.equals("keep") || !maneuver.equals("keep")))
            tactics.advisor.clear(economy);
        if (learning!=null && (!guard.equals("keep") || !maneuver.equals("keep"))) learning.stop(tactics);
        if (!guard.equals("keep")) plan(guard);
        if (!focus.equals("keep")) {
            economy.prioritize(focus);
            tactics.prioritizeDetection(focus.equals("detection"));
        }
        if (!maneuver.equals("keep")) {
            economy.prepare(maneuver.equals("prepare"));
            if (economy.preparing()) tactics.prepareOffensive();
            else tactics.direct(maneuver);
        }
        return true;
    }

    // Strategic decisions may arrive seconds apart. No reads, waits, or model calls on the turn thread.
    boolean plan(String line) {
        switch (line.strip().toLowerCase(Locale.ROOT)) {
            case "first" -> requestedGuard = -1;
            case "second" -> {
                if (guests != 2) return false;
                requestedGuard = 1;
            }
            case "home" -> requestedGuard = 0;
            case "regroup", "attack", "auto" -> pendingMode.set(line.strip().toLowerCase(Locale.ROOT));
            default -> { return false; }
        }
        patrolOverride.set(true);
        return true;
    }

    void listenForPlans() {
        log("Vesper ready. Choose home, first" + (guests==2?", second":"") + ", regroup, attack or auto.");
        if (modelChat) log("Live model chat enabled. Mention Vesper naturally or whisper in the match.");
        else if (conversation) log("Operator chat enabled. Reply with reply <id> <line>.");
        Thread.ofPlatform().daemon().name("ally-plans").start(() -> {
            var input = new Scanner(System.in);
            while (input.hasNextLine()) {
                String line = input.nextLine();
                if (line.isBlank()) continue;
                if (line.equals("status")) { statRequested = true; continue; }
                if (tactics.advisor!=null && tactics.advisor.guide(line)) continue;
                if (!plan(line) && (!conversation || !(radio.queue(line) || !modelChat && radio.decision(line))))
                    log("Unknown instruction or invalid reply. Maximum 78 UTF-8 bytes.");
            }
        });
    }

    // Only one setSlotState command may be pending. Wait for confirmation before setting another.
    boolean configure(LanLobby l) throws IOException {
        for (int i = guests + 1; i < 6; i++) {
            int type = l.getRecord(i).getType();
            if (type == PlayerTypes.HUMAN) return false;
            boolean cpu = i >= 3;
            if (type == (cpu ? PlayerTypes.EITHER_PREFER_COMPUTER : PlayerTypes.CLOSED)) continue;
            if (!l.setSlotState(i, cpu ? LobbyTable.SLOT_COMPUTER : LobbyTable.SLOT_CLOSED))
                throw new IOException("Unable to set slot " + (i + 1));
            return false;
        }
        return true;
    }

    void waitForStart(LanClient client, LanLobby l) throws Exception {
        long deadline = System.nanoTime() + 900_000_000_000L, ready = 0, setupAt = 0;
        String previous = "";
        boolean started = false, configured = false;
        while (System.nanoTime() < deadline) {
            client.update();
            long now = System.nanoTime();
            if (l.getState() == ScrGameRoom.State.GAME) return;
            if (conversation) radio.lobby(l,guests,now);
            if (l.isTimedOut() || l.hasLeft() || client.getState() == ScrRoomClient.State.FAILED)
                throw new IOException("Lobby closed or timed out");
            if (l.getState() == ScrGameRoom.State.LOBBY) {
                if (!configured && now >= setupAt) {
                    configured = configure(l);
                    setupAt = now + 250_000_000L;
                }
                boolean ok = configured && l.isMapTransferComplete();
                StringBuilder info = new StringBuilder();
                for (int i = 0; i < 6; i++) {
                    var r = l.getRecord(i);
                    boolean home = i <= guests;
                    if (home) {
                        ok &= r.getType() == PlayerTypes.HUMAN && r.getTeam() == 1
                            && r.getRace() != ScrRaceIds.INACTIVE && r.getRace() != 7;
                    } else {
                        ok &= r.getType() == (i >= 3 ? PlayerTypes.EITHER_PREFER_COMPUTER : PlayerTypes.CLOSED);
                    }
                    info.append(" ").append(i + 1).append("=").append(r.getName())
                        .append("/").append(r.getType()).append("/").append(r.getRace());
                }
                var roster = info.toString();
                if (!roster.equals(previous)) {
                    log("Lobby" + roster);
                    previous = roster;
                    ready = 0;
                }
                if (!ok) ready = 0;
                if (ok && ready == 0) {
                    ready = now;
                    log("Ready. Starting countdown in five seconds.");
                }
                if (!started && ready != 0 && now - ready > 5_000_000_000L) {
                    started = l.startGame();
                    if (!started) throw new IOException("Start refused");
                }
            } else if (l.getState() == ScrGameRoom.State.COUNTDOWN) {
                ready = 0;
                started = false;
            }
            Thread.sleep(3);
        }
        throw new IOException("No complete Home Team within 15 minutes");
    }

    private volatile boolean statRequested;

    @Override public boolean saveReplay() { return true; }

    public boolean tick(LiveGame live, Game sim) {
        int f = sim.getCurrentFrame();
        var players = sim.getPlayerTable();
        int slot = live.getLocalPlayer();
        var self = players.getPlayer(slot);
        if (f == 0) {
            if (slot != center || self.getTeam() != 1) throw new IllegalStateException("Unexpected host position");
            int allies = 0;
            for (int s = 0; s < 6; s++) {
                var p = players.getPlayer(s);
                if (p == null || p.getType() == PlayerTypes.NONE) continue;
                if (p.getTeam() == 1) {
                    if (Math.min(Math.floorMod(s-slot,6), Math.floorMod(slot-s,6)) > 1)
                        throw new IllegalStateException("Nonadjacent ally");
                    allies++;
                }
                log("Start " + (s+1) + " team=" + p.getTeam() + " netId=" + live.getPlayerId(s)
                    + " sharedVision=" + Integer.toBinaryString(players.getPlayerRelations().getSharedVision(s)));
            }
            if (allies != guests + 1) throw new IllegalStateException("Unexpected Home Team size");
        }
        if (f % 240 == 0) {
            var counts = players.getUnitAccounting();
            log("Economy: " + counts.getCompletedTypeCount(PROTOSS_PROBE, slot)
                + " probes, " + self.getMinerals() + " minerals, gathered=" + self.getGatheredMinerals()
                + " pylons=" + counts.getCompletedTypeCount(PROTOSS_PYLON, slot)
                + " gateways=" + counts.getCompletedTypeCount(PROTOSS_GATEWAY, slot)
                + " zealots=" + counts.getCompletedTypeCount(PROTOSS_ZEALOT, slot)
                + " dragoons=" + counts.getCompletedTypeCount(PROTOSS_DRAGOON, slot)
                + " observers=" + counts.getCompletedTypeCount(PROTOSS_OBSERVER, slot)
                + " templars=" + counts.getCompletedTypeCount(PROTOSS_HIGH_TEMPLAR, slot)
                + " scouts=" + counts.getCompletedTypeCount(PROTOSS_SCOUT, slot)
                + " priority=" + economy.priority()
                + " bases=" + counts.getCompletedTypeCount(PROTOSS_NEXUS, slot)
                + " gas=" + self.getGas());
        }
        if (self.isFinished() || self.getVictoryState() == Player.VICTORY_STATE_VICTORY
                || self.getVictoryState() == Player.VICTORY_STATE_DRAW) {
            log("Local game over");
            return false;
        }
        if (f > 24 && f % 24 == 0 && players.getOccupiedPlayers().stream()
            .noneMatch(p -> p.getType() == PlayerTypes.HUMAN && p.getSlotIndex() != slot && !p.isFinished())) {
            log("All human guests left or finished");
            return false;
        }
        // Expire before applying queued replies, even between tactical scans.
        tactics.expirePlan(f);
        if (learning!=null) {
            if (patrolOverride.getAndSet(false)) learning.stop(tactics);
            learning.tick(live,sim,tactics,radio);
        }
        if (radio!=null) radio.tick(live,sim,this);
        if (statRequested) {
            statRequested=false;
            log("VESPER_STATUS frame="+f+" "+AllyRadio.status(sim,slot)+" "+situation()
                    +(tactics.advisor==null ? "" : " "+tactics.advisor.sightings()));
        }
        String mode=pendingMode.getAndSet(null);
        if (mode!=null) {
            economy.prepare(false);
            tactics.direct(mode);
            log("Tactics at frame "+f+" "+mode);
        }
        int requested = requestedGuard;
        if (requested != appliedGuard) {
            tactics.guard(requested);
            appliedGuard = requested;
            log("Guard priority at frame " + f + ": " + (requested == 0 ? "home" : requested < 0 ? "first" : "second"));
        }
        economy.pressure(tactics.underAttack());
        economy.tick(live, sim);
        tactics.tick(live, sim);
        economy.adapt(tactics);
        economy.prepare(tactics.preparing());
        if (radio!=null && conversation && !radio.awaitingReply(f)) tactics.propose(sim,f,line -> {
            if (!radio.tellTeam(live,sim,line)) return false;
            log("VESPER_PROPOSAL frame="+f+" "+line);
            return true;
        });
        String guidance=review(sim,slot,f);
        String distress = tactics.takeDistress();
        if (distress!=null && radio!=null && radio.tellTeam(live,sim,distress))
            log("VESPER_HELP frame="+f+" "+distress);
        var warning=tactics.takeWarning();
        if (warning!=null && radio!=null) {
            String name=warning.slot()==slot ? null : live.getReplay().getHeader().getPlayers().get(warning.slot()).getName();
            if (radio.tellTeam(live,sim,warning.addressed(name))) {
                // Native Alt-click on the threatened depot. Neither camera nor unit selection changes.
                boolean ping=live.submit(ReplayCommandIds.MINIMAP_PING,ReplayCommandCodecs.encode(
                        ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(warning.x(),warning.y())));
                log("VESPER_WARNING frame="+f+" ping="+ping+" "+warning.text());
            }
        }
        String push = tactics.takePushCall();
        if (push!=null) {
            boolean sent=radio!=null && radio.tellTeam(live,sim,push);
            tactics.timingSent(f,sent);
            if (sent) log("VESPER_PUSH frame="+f+" "+push);
        }
        var mark=tactics.takeOperationPing();
        if (mark!=null && warning==null && radio!=null) {
            boolean ping=live.submit(ReplayCommandIds.MINIMAP_PING,
                    ReplayCommandCodecs.encode(ReplayCommandCodecs.MINIMAP_PING,mark));
            log("VESPER_OPERATION_PING frame="+f+" sent="+ping);
        }
        // Give imminent threats and launch signals the channel first.
        if (warning!=null || distress!=null || push!=null) nextCounterNote=f+96;
        String raidNote=tactics.takeRaidCall();
        if (radio!=null && f>=nextCounterNote) {
            String note=tactics.counterReport(f,economy.priority());
            if (note==null) note=raidNote;
            if (note==null && guidance!=null) note=guidance;
            if (note!=null && radio.tellTeam(live,sim,note)) {
                log((note.equals(guidance) ? "VESPER_STRATEGY" : note.equals(raidNote) ? "VESPER_ECONOMY" : "VESPER_COUNTER")+" frame="+f+" "+note);
                nextCounterNote=f+96;
            }
        }
        if (radio!=null) for (var notice=tactics.expansionNotice();notice!=null;notice=tactics.expansionNotice())
            radio.report(live,sim,notice);
        if (radio!=null) for (var notice=tactics.coverNotice();notice!=null;notice=tactics.coverNotice())
            radio.report(live,sim,notice);
        if (radio!=null) for (var notice=posts.poll();notice!=null;notice=posts.poll())
            radio.report(live,sim,notice);
        // Wait for this scan's warning, help, launch and assignment work, even if a
        // social reply was already queued before the scan discovered the raid.
        if (radio!=null && radio.banter()!=null && tactics.scanned(f) && !live.isPaused())
            radio.finish(live,sim,warning==null && distress==null && push==null && mark==null
                    && !economy.defending() && tactics.calm(f,radio.banter()));
        return true;
    }
}
