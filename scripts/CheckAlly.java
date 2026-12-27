import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.content.ScrRaceIds;
import org.fogofwarlabs.sc4j.scr.content.ScrUpgradeIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayFile;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.Player;
import org.fogofwarlabs.sc4j.scr.game.replay.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.*;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;
import static org.fogofwarlabs.sc4j.scr.game.session.SyncChecksumUtils.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Run the real SC4J lobby resolver and two openings locally, without a network or GUI. */
final class CheckAlly {
    static final int FRAMES = 10500;
    static boolean testModel;

    // A repeatable opening with time for the guard and upgrade assertions on both maps.
    // Override only for diagnostics. A raid can interrupt the expected opening.
    static final int FIXTURE_SEED = Integer.getInteger("vesper.fixtureSeed", 2001);

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static LobbyResolution.Table seats(AllyHost h, boolean random) {
        var table = LobbyTable.create(h.scenario, AllyHost.TVB);
        for (int i = 0; i <= h.guests; i++) {
            int seat = table.placePlayer(AllyHost.TVB, new boolean[LobbyTable.RECORDS], null, null, i, "Seat"+i, 0, 0);
            check(i == seat, "seat order");
            table.applyRaceRequest(AllyHost.TVB, i, i == 0 ? ScrRaceIds.PROTOSS : random ? ScrRaceIds.RANDOM : 2-i);
        }
        for (int i = h.guests + 1; i < 6; i++)
            table.applySlotState(AllyHost.TVB, i, i < 3 ? LobbyTable.SLOT_CLOSED : LobbyTable.SLOT_COMPUTER, 0);
        return table.createResolutionTable(AllyHost.TVB);
    }

    static void checkStarts(AllyHost h) {
        check(!h.plan("wrong") && h.plan("second") == (h.guests == 2) && h.plan("home"), "guard selection");
        var options = LobbyTable.createResolutionOptions(AllyHost.TVB);
        for (boolean random : new boolean[]{true, false}) {
            var t = seats(h, random);
            for (int k = 0; k < 100; k++) {
                int seed = AllyStarts.choose(t, options, h.center, FIXTURE_SEED + k * 211);
                var a = LobbyResolution.resolve(t, options, seed).getRecords();
                for (int i = 0; i < 6; i++) {
                    int d = Math.floorMod(i - h.center, 6);
                    int id = d == 0 ? 0 : d == 5 ? 1 : d == 1 && h.guests == 2 ? 2 : -1;
                    check(a[i].getPlayerId() == id, "unexpected guest position");
                    if (d == 1 && h.guests == 1) check(a[i].getType() == 0, "vacant start");
                    else check(a[i].getTeam() == (id >= 0 ? 1 : 2), "wrong team");
                }
            }
        }
        System.out.println("PASS " + h.name + " " + (h.guests+1) + "v3, 200 lobby checks");
    }

    static void checkRadio(AllyHost h, LiveGame live, org.fogofwarlabs.sc4j.scr.game.state.Game sim) throws Exception {
        class RadioTest implements ScrGameChat {
            final List<Message> incoming = new ArrayList<>();
            final List<String> sent = new ArrayList<>();
            public boolean sendToAll(byte[] packet) { throw new AssertionError("Sent public chat"); }
            public int getPlayerCount() { return 3; }
            public boolean send(byte[] data,int[] recipients) {
                Arrays.sort(recipients);
                sent.add(Arrays.toString(recipients)+" "+data[0]+" "+AllyRadio.decode(data));
                return true;
            }
            public List<Message> receive() {
                var copy = List.copyOf(incoming);
                incoming.clear();
                return copy;
            }
        }
        var channel = new RadioTest();
        var inbox = new ArrayList<String>();
        var radio = new AllyRadio(channel,inbox::add);
        channel.incoming.add(new ScrGameChat.Message(2, AllyRadio.encode("Ordinary chat",false)));
        for (int id:new int[]{-1,0,3,7,128})
            channel.incoming.add(new ScrGameChat.Message(id, AllyRadio.encode("Vesper hello",false)));
        channel.incoming.add(new ScrGameChat.Message(1,new byte[]{0,0,65}));
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("Vesper, can we hold the ramp?",false)));
        channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode("Any ideas?",true)));
        radio.tick(live,sim,h);
        check(inbox.size()==2 && inbox.get(0).contains("flank=first") && inbox.get(1).contains("private"),
            "chat filtering or seat resolution");
        check(!radio.queue("reply 1 "+"é".repeat(40)) && !radio.queue("reply 0 hello"),"chat limit and id");
        check(radio.queue("reply 1 Yes") && radio.queue("reply 2 Sure") && radio.queue("team Ready"),"reply queue");
        check(radio.queue("reply 2 Duplicate"),"duplicate queued");
        radio.tick(live,sim,h);
        check(channel.sent.equals(List.of("[1, 2] 0 Yes","[2] 1 Sure","[1, 2] 0 Ready")), "incorrect recipients "+channel.sent);
        check("second".equals(AllyChat.offlineShortcut("Vesper, help me!",1,"A","B")), "distress call");
        check("first".equals(AllyChat.offlineShortcut("v: cover PlayerOne",1,"PlayerOne","B")), "named cover");
        inbox.clear();
        channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode("v: attack?",false)));
        channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode("v: attack",false)));
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("v: regroup",false)));
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("v: auto",false)));
        radio.tick(live,sim,h);
        check(inbox.size()==4 && h.situation().contains("order=auto"), "live messages must await interpretation");
        // Simulate the asynchronous model, including an out-of-date and malformed reply.
        var prompts=new ArrayList<String>();
        radio.connect(prompts::add);
        channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode("Could you spot for me, Vesper?",false)));
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("Don't attack until we say so",true)));
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("Ordinary chatter",false)));
        channel.incoming.add(new ScrGameChat.Message(3,AllyRadio.encode("Vesper, go!",false)));
        radio.tick(live,sim,h);
        check(prompts.size()==2 && prompts.get(0).startsWith("7\tteam\tsecond\t")
                && prompts.get(1).startsWith("8\tprivate\tfirst\t"),"context/ally filtering");
        check(!radio.decision("decide 7 both air attack Bad target")
                && !radio.decision("decide 7 keep air attack Inject\nattack")
                && !radio.decision("decide 0 keep air attack Public"), "invalid decision");
        check(radio.decision("decide 7 second detection keep Sending eyes.")
                && radio.decision("decide 8 keep keep prepare I'll wait.")
                && radio.decision("decide 8 keep air attack Duplicate"), "model queue");
        radio.tick(live,sim,h);
        check(h.situation().contains("priority=detection") && h.situation().contains("order=prepare")
                && channel.sent.subList(3,channel.sent.size()).equals(List.of("[1, 2] 0 Sending eyes.","[1] 1 I'll wait.")),
                "model decision and channel isolation");
        check(h.applyDecision("home","auto","auto"),"reset");
        // Optional integration with synthetic inputs only. No LAN, player chat or replay data.
        if (testModel && h.center==0) {
            var actual=new AllyRadio(channel,System.out::println);
            try (var mind=new AllyMind(actual)) {
                String[][] examples={
                    {"Those invisible guys are wrecking my mineral line, Vesper!", "priority=detection", "order=auto"},
                    {"Can we get some planes up to help?","priority=air","order=auto"},
                    {"Vesper, bitte investiere jetzt vor allem in Forschung und Upgrades.", "priority=research","order=auto"},
                    {"Vesper, get us ready for a big push but wait for my signal.", "priority=research","order=prepare"},
                    {"Vesper, are we ready yet?", "priority=research","order=prepare"},
                    {"Vesper, launch the attack now!", "priority=research","order=attack"}
                };
                for (int i=0;i<examples.length;i++) {
                    var sample=examples[i];
                    long start=System.nanoTime();
                    int before=channel.sent.size();
                    channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode(sample[0],i==1)));
                    while (before==channel.sent.size() && System.nanoTime()-start<16_000_000_000L) {
                        actual.tick(live,sim,h);
                        Thread.sleep(20);
                    }
                    check(channel.sent.size()==before+1 && channel.sent.get(before).startsWith(i==1?"[2] 1 ":"[1, 2] 0 "),
                            "model response missing or misdirected at "+i);
                    System.out.println("MODEL "+(System.nanoTime()-start)/1000000+" ms "+channel.sent.get(before));
                    check(h.situation().contains(sample[1]) && h.situation().contains(sample[2]),"model "+i+" "+h.situation());
                }
            }
            h.applyDecision("home","auto","auto");
        }
        var standalone = new AllyRadio(channel,null);
        channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode("v: regroup",false)));
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("v: auto",false)));
        standalone.tick(live,sim,h);
        System.out.println("PASS "+h.name+" live chat routing, private replies, filtering and team announcements");
    }

    /** Isolated sensor fixture. These units are never in a real match or a benchmark. */
    static void checkDistress(AllyHost h, GameData data, MeleeGameSetup setup, int seed) throws Exception {
        var live = new LiveGame(setup,seed,0);
        var rt = ReplayRuntime.createLiveGame(live.getReplay(),h.scenario,data,live.getLocalPlayer(),
            live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000);
        rt.setSourceFile(GameSourceFile.read(h.map));
        try (var sim=rt.getGame()) {
            live.startSession(sim,rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            int me=h.center, one=(me+2)%6, two=(me+3)%6;
            var target=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
            var actions=sim.getTriggerUnitActions();
            var scope=sim.getExecutionScope();
            int x=target.getX()+192,y=target.getY()+64;
            var ai=new AllyTactics(h.scenario);
            scope.beginFramePhase(0);
            try {
                var a=actions.createUnit(TERRAN_MARINE,x,y,one,100000);
                var b=actions.createUnit(TERRAN_MARINE,x,y+64,one,100000);
                var c=actions.createUnit(TERRAN_MARINE,x,y+128,two,100000);
                var worker=actions.createUnit(TERRAN_SCV,x+64,y,two,100000);
                var friendly=actions.createUnit(TERRAN_MARINE,x+64,y+64,(me+1)%6,100000);
                for (var unit : List.of(a,b,worker,friendly)) unit.getSpriteOrNull().setVisibilityFlags(1<<me);
                c.getSpriteOrNull().setVisibilityFlags(0);
                ai.tick(live,sim);
                check(ai.takeDistress()==null,"false alarm on worker, ally or unseen enemy");
                c.getSpriteOrNull().setVisibilityFlags(1<<me);
                sim.setCurrentFrame(24);
                ai.tick(live,sim);
                String message=ai.takeDistress();
                check(message!=null && message.contains("my main") && message.contains("3 units from 2 opponents"),"missing call "+message);
                sim.setCurrentFrame(48);
                ai.tick(live,sim);
                check(ai.takeDistress()==null,"duplicate call");
                c.getSpriteOrNull().setVisibilityFlags(0);
                sim.setCurrentFrame(600);
                ai.tick(live,sim);
                c.getSpriteOrNull().setVisibilityFlags(1<<me);
                sim.setCurrentFrame(624);
                ai.tick(live,sim);
                check(ai.takeDistress()==null,"cooldown ignored");
                sim.setCurrentFrame(1488);
                ai.tick(live,sim);
                check(ai.takeDistress()!=null,"second attack missed");
                System.out.println("PASS "+h.name+" distress call with no army, visibility, owners, cooldown. "+message);
            } finally { scope.endFramePhase(); }
        }
    }

    static void opening(AllyHost h, GameData data) throws Exception {
        var table = seats(h, false);
        var opts = LobbyTable.createResolutionOptions(AllyHost.TVB);
        int seed = AllyStarts.choose(table, opts, h.center, FIXTURE_SEED);
        var mpq = MpqArchive.open(h.map);
        byte[] raw = mpq.readFile(ChkFile.ARCHIVE_ENTRY);
        var setup = MeleeGameSetup.createNetwork(raw, "Seat0", table, opts, AllyHost.TVB.createTemplate(), GameSpeed.FASTEST, true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Neighbors", 24);
        var live = new LiveGame(setup, seed, 0);
        var rt = ReplayRuntime.createLiveGame(live.getReplay(),h.scenario,data,live.getLocalPlayer(),
            live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000);
        rt.setSourceFile(GameSourceFile.read(h.map));
        int[] units = new int[FRAMES], resources = new int[FRAMES];
        int rng, frames=FRAMES;
        ReplayFile replay;
        try (var sim = rt.getGame()) {
            live.startSession(sim, rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure() != null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            checkRadio(h,live,sim);
            boolean reached = false;
            boolean expanded = false, dragoon = false, zealot = false;
            int main = AllyBenchmark.initialNexus(sim,h.center);
            for (int i=0; i<FRAMES; i++) {
                if (i == 3000) check(h.plan("first"), "guard first ally");
                if (!h.tick(live,sim)) {
                    // Both guest clients are deliberately idle. Respect the LAN host's actual exit rule.
                    var players = sim.getPlayerTable();
                    check(i>=8000 && players.requirePlayer(h.center).getVictoryState()==Player.VICTORY_STATE_NONE
                            && players.requirePlayer((h.center+5)%6).isFinished()
                            && players.requirePlayer((h.center+1)%6).isFinished(), "unexpected end at frame "+i);
                    frames=i;
                    System.out.println("PASS stopped after both passive guests were eliminated at "+frames);
                    break;
                }
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure() != null) throw rt.getFailure();
                units[i] = calculateUnitHash(sim);
                resources[i] = calculateResourceHash(sim);
                var unitsNow = sim.getPlayerTable().getUnitAccounting();
                if (!expanded && unitsNow.getCompletedTypeCount(PROTOSS_NEXUS,h.center)>=2
                        && AllyBenchmark.returnAtExpansion(sim,h.center,main)) expanded = true;
                dragoon |= unitsNow.getCompletedTypeCount(PROTOSS_DRAGOON,h.center)>0;
                zealot |= unitsNow.getCompletedTypeCount(PROTOSS_ZEALOT,h.center)>0;
                if (i > 3400 && i < 5600 && i % 12 == 0 && !reached) {
                    var pool = sim.getUnitSystem().getUnitPool();
                    for (int u=pool.getFirstOwnerIndex(h.center); u!=0; u=pool.getNextOwnerIndex(u)) {
                        var unit = pool.getUnit(u);
                        var sprite = unit.getSpriteOrNull();
                        if (unit.getUnitId()!=PROTOSS_ZEALOT || sprite==null) continue;
                        int targetX = h.center==1 ? 74 : 38, targetY = h.center==1 ? 46 : 86;
                        if (Math.hypot(sprite.getX()/32d-targetX,sprite.getY()/32d-targetY) <= 5) {
                            reached = true;
                            System.out.println("Reached first teammate's ramp on frame "+i);
                            break;
                        }
                    }
                }
            }
            check(reached,"no reinforcement at first flank");
            var count = sim.getPlayerTable().getUnitAccounting();
            check(count.getCompletedTypeCount(PROTOSS_PROBE,h.center) >= 9, "probe growth");
            check(count.getCompletedTypeCount(PROTOSS_PYLON,h.center) >= 1, "power");
            check(count.getCompletedTypeCount(PROTOSS_GATEWAY,h.center) >= 1, "gateway");
            check(zealot && dragoon,"mixed production");
            check(expanded,"loaded Probe returning to second Nexus");
            var upgrades = sim.getPlayerTable().requirePlayerUpgrades();
            boolean range = upgrades.getLevel(h.center,ScrUpgradeIds.SINGULARITY_CHARGE)>0;
            check(range, "Dragoon range");
            System.out.println("PASS "+h.name+" mixed army, second mineral line, Dragoon range "+(range?"complete":"underway"));
            rng = sim.getRandom().getState();
            replay = ReplayFile.parse(live.writeReplay(sim.getCurrentFrame(),0));
        }
        var playback = new ReplayRuntime(replay, ChkFile.parseTolerant(replay.getMapData()),data,640,480,100000);
        try (var sim = playback.getGame()) {
            playback.start(0);
            if (playback.getFailure() != null) throw playback.getFailure();
            for (int i=0; i<frames; i++) {
                check(playback.step(GameSpeed.FASTEST_DURATION), "playback at "+i);
                check(units[i]==calculateUnitHash(sim) && resources[i]==calculateResourceHash(sim), "replay divergence at "+i);
            }
            check(rng == sim.getRandom().getState(), "replay random state");
        }
        checkDistress(h,data,setup,seed);
        System.out.println("PASS " + h.name + " opening, replay unit/resource checks for "+frames+" frames, final random state");
    }

    public static void main(String[] args) throws Exception {
        testModel=List.of(args).contains("--model-chat");
        var style=AllyStyle.DEFENSE;
        check(style.productionLimit(30,0)==3 && style.productionLimit(30,12)==4
                && style.productionLimit(30,36)==5 && style.defensiveArmy(0)==24
                && style.defensiveArmy(99)==48 && AllyStyle.FULL.productionLimit(39,0)==6,
                "reserve and production thresholds");
        check(!AllyTactics.readyToBreak(7142,12) && !AllyTactics.readyToBreak(7143,11)
                && AllyTactics.readyToBreak(7143,12), "quiet front threshold");
        try (var work = WorkService.create(WorkSettings.createDefault());
             var data = GameData.loadFrom(LocalLanGuest.INSTALL, work.getRoot().getCompute())) {
            for (String key : List.of("crown", "road")) {
                checkStarts(new AllyHost(key,1));
                var h = new AllyHost(key,2);
                check(h.style==AllyStyle.DEFENSE,"default host style");
                checkStarts(h);
                opening(h,data);
            }
        }
    }
}
