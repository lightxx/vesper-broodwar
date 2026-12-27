import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.*;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.setup.GameTemplate;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Read-only replay analysis. All counters come from the offline replay simulation. */
public final class ReviewMatch {
    private static final int STEP = 24;
    private static final int[] WORKERS = {TERRAN_SCV, PROTOSS_PROBE, ZERG_DRONE};
    private static final int[] BASES = {TERRAN_COMMAND_CENTER, PROTOSS_NEXUS, ZERG_HATCHERY, ZERG_LAIR, ZERG_HIVE};
    private static final String[] RACES = {"Zerg", "Terran", "Protoss"};
    private final StringBuilder out = new StringBuilder();
    private final List<Seat> players = new ArrayList<>();
    private ReplayFile file;
    private int frame;
    private String failure;
    private int interval;
    private MatchEvidence evidence;
    private MatchDebrief debrief;
    private String skipped;

    private static String text(String raw) {
        return raw.replaceAll("[\\p{Cntrl}]+", " ").replace("&","&amp;").replace("<","&lt;")
                .replace(">","&gt;").replace("|","&#124;").replace("*","&#42;").replace("`","&#96;")
                .replace("[","&#91;").replace("]","&#93;").strip();
    }

    private static String time(long frame) {
        long seconds = frame * GameSpeed.FASTEST_DURATION / 1000;
        return "%d:%02d".formatted(seconds/60, seconds%60);
    }

    private void line(String template, Object... args) {
        out.append(template.formatted(args)).append('\n');
    }

    record Point(int f, int bases, int workers, int units, int buildings, int lost, int deadWorkers,
                         int deadBuildings, int minerals, int gas, int mined, int gatheredGas, int state) {}

    static final class Seat {
        final int slot, race, initialUnits, initialBuildings;
        final String name, label;
        final List<Point> timeline = new ArrayList<>();
        final Deque<Point> recent = new ArrayDeque<>();
        Point last, before, after;
        int worst, peak, second = -1, peakBank, bankFrame, fullStart = -1, fullDuration, fullAt;
        int exit = -1, defeated = -1, firstKill = -1, firstRaze = -1;
        int kills, workerKills, razed;

        Seat(Game game, int slot, String name, String group) {
            this.slot = slot;
            this.name = "P" + (slot+1) + " " + name;
            Player player = game.getPlayerTable().requirePlayer(slot);
            race = player.getRace();
            label = (race >= 0 && race < 3 ? RACES[race] : "Unresolved") + group;
            UnitAccounting counts = game.getPlayerTable().requireUnitAccounting();
            initialUnits = counts.getProducedUnitCount(slot);
            initialBuildings = counts.getProducedBuildingCount(slot);
        }

        void sample(Game game, int f, boolean save) {
            var table = game.getPlayerTable();
            Player player = table.requirePlayer(slot);
            UnitAccounting counts = table.requireUnitAccounting();
            PlayerScores score = counts.getScores();
            int workers = 0, dead = 0, bases = 0;
            for (int id : WORKERS) {
                workers += counts.getCompletedTypeCount(id,slot);
                dead += score.getDeaths(slot,id);
            }
            for (int id : BASES) bases += counts.getCompletedTypeCount(id,slot);
            Point point = new Point(f, bases, workers, counts.getProducedUnitCount(slot)-initialUnits,
                    counts.getProducedBuildingCount(slot)-initialBuildings, score.getUnitsLost(slot), dead,
                    score.getBuildingsLost(slot), player.getMinerals(), player.getGas(),
                    player.getGatheredMinerals(), player.getGatheredGas(), player.getVictoryState());
            last = point;
            if (defeated < 0 && point.state == Player.VICTORY_STATE_DEFEATED) defeated = f;
            if (save && (timeline.isEmpty() || timeline.getLast().f != f)) timeline.add(point);
            peak = Math.max(peak,workers);
            if (bases >= 2 && second < 0) second = f;
            if (exit >= 0 && f >= exit) return; // Departure cleanup can remove a whole army.
            kills = score.getUnitsKilled(slot);
            razed = score.getBuildingsRazed(slot);
            workerKills = 0;
            for (int id : WORKERS) workerKills += score.getKills(slot,id);
            if (kills > 0 && firstKill < 0) firstKill = f;
            if (razed > 0 && firstRaze < 0) firstRaze = f;
            if (point.minerals > peakBank && workers > 0) { peakBank = point.minerals; bankFrame = f; }
            if (race >= 0 && race < 3) {
                int index = race * PlayerTable.PLAYER_SLOTS + slot;
                int capacity = counts.getSupplyAvailable(index);
                if (workers > 0 && bases > 0 && capacity > 0 && counts.getSupplyUsed(index) >= capacity) {
                    if (fullStart < 0) fullStart = f;
                    if (f - fullStart > fullDuration) { fullDuration = f - fullStart; fullAt = fullStart; }
                } else fullStart = -1;
            }
            while (!recent.isEmpty() && f - recent.getFirst().f > STEP * 30) recent.removeFirst();
            recent.addLast(point);
            Point start = recent.getFirst();
            int impact = point.lost - start.lost + point.deadWorkers - start.deadWorkers
                    + 2 * (point.deadBuildings - start.deadBuildings);
            if (impact > worst) { worst = impact; before = start; after = point; }
        }

        String outcome() {
            if (exit >= 0 && last.f >= exit) return "Left at " + time(exit);
            return switch (last.state) {
                case Player.VICTORY_STATE_VICTORY -> "Victory";
                case Player.VICTORY_STATE_DEFEATED -> "Defeated";
                case Player.VICTORY_STATE_DROPPED -> "Dropped";
                case Player.VICTORY_STATE_DRAW -> "Draw";
                default -> "Unresolved";
            };
        }
    }

    private void read(Path source,boolean learn) throws Exception {
        file = ReplayFile.parse(Files.readAllBytes(source));
        var header = file.getHeader();
        long length = header.getFrames();
        if (length > Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid replay duration");
        interval = STEP * Math.max(10, (int) Math.ceil(length / (STEP * 60.0 * 8)) * 60);
        if (length < STEP * 180) interval = STEP*30;
        if (file.getMapData() == null) throw new IllegalArgumentException("Missing embedded map");
        var map=ChkFile.parseTolerant(file.getMapData());
        if (learn) {
            try { evidence=new MatchEvidence(file,map); }
            catch (MatchEvidence.Skip ex) { skipped=ex.getMessage(); }
            catch (Exception ex) { skipped="Unable to verify replay or map"; }
        }
        try (var work = WorkService.create(WorkSettings.createDefault());
             var data = GameData.loadFrom(Path.of("/Applications/StarCraft"), work.getRoot().getCompute());
             var rt = new ReplayRuntime(file,map,data,640,480,100000)) {
            rt.start(0);
            if (rt.getFailure() != null) throw rt.getFailure();
            Game game = rt.getGame();
            boolean teams = header.getType() == GameTemplate.TYPE_TOP_VS_BOTTOM || header.getSettings().getTeamsEnabled() != 0;
            for (int i=0; i<Math.min(8,header.getPlayers().size()); i++) {
                var rec = header.getPlayers().get(i);
                if (rec.getType() != PlayerTypes.HUMAN && rec.getType() != PlayerTypes.COMPUTER) continue;
                String name = file.getPlayerNames().get(i);
                if (name.isBlank()) name = rec.getName();
                if (name.isBlank()) name = rec.getType() == PlayerTypes.COMPUTER ? "Computer" : "Player";
                Seat seat = new Seat(game, i, text(name), teams ? " · Team " + rec.getTeam() : "");
                for (var c : file.getCommands()) {
                    if (rec.getId() >= 0 && c.getPlayerId() == rec.getId() && c.getTypeId() == ReplayCommandIds.LEAVE_GAME) {
                        seat.exit = (int)c.getFrame();
                        break;
                    }
                }
                seat.sample(game,0,true);
                players.add(seat);
            }
            if (players.isEmpty()) throw new IllegalArgumentException("No playable human or computer slots");
            try { debrief=MatchDebrief.start(file,map,game,players); }
            catch (RuntimeException ex) { System.err.println("Map trace unavailable. Keeping the standard review."); }
            int stalls = 0;
            while (frame < length) {
                boolean progressed = rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure() != null) throw rt.getFailure();
                int next = game.getCurrentFrame();
                if (next == frame && progressed && ++stalls < 256) continue;
                if (next != frame+1) throw new IllegalStateException("Playback stopped or skipped a frame in " + rt.getPhase());
                stalls = 0;
                frame = next;
                if (frame % STEP == 0 || frame == length) {
                    for (Seat s : players) {
                        s.sample(game,frame,frame%interval == 0 || frame == length);
                        if (evidence!=null) evidence.sample(game,s.slot,frame,s.last.state,s.second,
                                s.last.deadWorkers,s.last.deadBuildings);
                    }
                    if (debrief!=null) try { debrief.sample(game,frame); }
                    catch (RuntimeException ex) {
                        debrief=null;
                        System.err.println("Map trace interrupted. Keeping the standard review.");
                    }
                }
            }
        }
    }

    private String history(Path trial) {
        if (failure!=null) return "History skipped. Incomplete playback.";
        try {
            if (evidence==null) throw new MatchEvidence.Skip(skipped);
            return evidence.save(frame,trial);
        } catch (MatchEvidence.Skip ex) {
            return "History skipped. "+ex.getMessage()+".";
        } catch (Exception ex) {
            return "History skipped. Could not record match ("+ex.getClass().getSimpleName()+").";
        }
    }

    private void report(Path source) {
        line("# Match review · %s",file == null ? text(source.getFileName().toString()) : text(file.getHeader().getMap()));
        line("\nSource file **%s**",text(source.getFileName().toString()));
        if (file != null) line("\nPlayed %d of %d frames · %s at Fastest", frame, file.getHeader().getFrames(),time(frame));
        if (failure != null) line("\n**Incomplete playback.** SC4J stopped at frame %d. %s",frame,text(failure));
        if (players.isEmpty()) { line("\nNo player statistics were recovered. Synchronization could not be checked."); return; }
        boolean left = players.stream().anyMatch(p -> p.exit >= 0 && p.exit <= frame);
        boolean resolved = players.stream().anyMatch(p -> p.outcome().equals("Victory") || p.outcome().equals("Draw"));
        var defeats = players.stream().filter(s -> s.outcome().equals("Defeated")).map(s -> s.name).toList();
        if (!resolved && !defeats.isEmpty()) line("\n**Recorded defeat for %s.** The recording ends without a confirmed winner.",String.join(", ",defeats));
        else if (!resolved || failure != null) line("\n**No confirmed winner.** The recording may end mid-match. Individual results below reflect the last simulated state.");
        if (left) line("\nA player left during the recording. Later losses can include cleanup after a departure.");
        line("\n## Players\n");
        line("| Replay seat | Race and team | Final state | Peak workers | Second base | Gathered M / G | Units / buildings made | Units / workers / buildings lost |");
        line("|---|---|---|---:|---:|---:|---:|---:|");
        for (Seat s : players) {
            Point v = s.last;
            line("| %s | %s | %s | %d | %s | %d / %d | %d / %d | %d / %d / %d |",s.name,s.label,s.outcome(),s.peak,
                    s.second < 0 ? "—" : time(s.second),v.mined,v.gatheredGas,v.units,v.buildings,v.lost,v.deadWorkers,v.deadBuildings);
        }
        line("\n## Combat\n");
        line("| Replay seat | Units killed | Of those, workers | Buildings razed | First unit kill | First building razed | Defeat recorded |");
        line("|---|---:|---:|---:|---:|---:|---:|");
        for (Seat s : players)
            line("| %s | %d | %d | %d | %s | %s | %s |",s.name,s.kills,s.workerKills,s.razed,
                    s.firstKill < 0 ? "—" : time(s.firstKill),s.firstRaze < 0 ? "—" : time(s.firstRaze),
                    s.defeated < 0 || (s.exit >= 0 && s.defeated >= s.exit) ? "—" : time(s.defeated));
        line("\nThese are credited kills and razes before departure. Unit counts give the same weight to a Marine and a Battlecruiser.");
        line("\n## Moments to review\n");
        int findings = 0;
        for (Seat s : players) {
            if (s.worst > 0) {
                var a=s.before; var b=s.after;
                int lost=b.lost-a.lost, workers=b.deadWorkers-a.deadWorkers, buildings=b.deadBuildings-a.deadBuildings;
                line("- **%s · %s–%s** lost %d %s including %d %s, plus %d %s. Completed workers went from %d to %d.",
                        s.name,time(a.f),time(b.f),lost,lost==1?"unit":"units",workers,workers==1?"worker":"workers",
                        buildings,buildings==1?"building":"buildings",a.workers,b.workers);
                findings++;
            }
            if (s.fullDuration >= 15 * STEP) {
                line("- **%s · %s–%s** was at or above the supply limit. Check supply timing and the production queue.",
                        s.name,time(s.fullAt),time(s.fullAt+s.fullDuration));
                findings++;
            }
            if (s.peakBank >= 600) {
                line("- **%s · %s** held %d minerals. Check whether production or an expansion could have started sooner.",
                        s.name,time(s.bankFrame),s.peakBank);
                findings++;
            }
        }
        if (findings == 0) line("No recorded losses, sustained supply limits or large mineral balances in this segment.");
        line("\n## Timeline\n");
        line("M / G means minerals and gas. Production, gathering and losses are cumulative. Workers are included in unit losses. SC4J counts starting resources in gathered totals.");
        for (Seat s : players) {
            line("\n### %s\n",s.name);
            line("| Time | Bases | Workers | Bank M / G | Gathered M / G | Made units / buildings | Lost units / workers / buildings |");
            line("|---:|---:|---:|---:|---:|---:|---:|");
            if (s.timeline.getLast().f != s.last.f) s.timeline.add(s.last);
            for (Point v:s.timeline)
                line("| %s | %d | %d | %d / %d | %d / %d | %d / %d | %d / %d / %d |",time(v.f),v.bases,v.workers,v.minerals,v.gas,
                        v.mined,v.gatheredGas,v.units,v.buildings,v.lost,v.deadWorkers,v.deadBuildings);
        }
        line("\n## Reading the numbers\n");
        line("SC4J 0.3.0 replayed the embedded map and recorded commands offline. Times use 42 ms per frame. Sampling every 24 frames can miss short events. No independent live checksums were available to detect a silent desync.");
        line("\nBases count completed resource depots, including extra Hatcheries. Production uses SC4J score counters since the opening frame. Morphs and scripted maps can affect counts. Shared-control teammates can share one production slot.");
        line("\nFor each player, the highlighted loss window spans up to about 30 seconds. Workers and buildings get double weight. The longest supply-limit stretch of at least 15 seconds and the peak bank of at least 600 minerals are prompts for review. Saving may be deliberate, and a full supply bar alone cannot establish idle time.");
    }

    public static void main(String[] args) throws Exception {
        Thread.currentThread().setPriority(Thread.MIN_PRIORITY);
        if (args.length<1 || args.length>3 || (args.length>1 && !args[1].equals("--learn")))
            throw new IllegalArgumentException("ReviewMatch INPUT [--learn [TRIAL_PATH]]");
        boolean learn=args.length>1;
        Path source=Path.of(args[0]).toRealPath();
        var run = new ReviewMatch();
        try { run.read(source,learn); }
        catch (Exception ex) { run.failure=ex.toString(); }
        run.report(source);
        if (learn) {
            String result=run.history(args.length==3 ? Path.of(args[2]) : null);
            run.line("\n## Local history\n\n%s",text(result));
            System.out.println(result);
        }
        Path folder=Files.createDirectories(Path.of("build/sc4j/reviews"));
        String stem=source.getFileName().toString().replaceFirst("(?i)\\.rep$","").replaceAll("[^A-Za-z0-9._-]+","-").replaceAll("-+","-");
        String stamp=LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path report=folder.resolve(stem.substring(0,Math.min(100,stem.length()))+"-"+stamp+".md");
        if (run.debrief!=null) try {
            Path page=report.resolveSibling(report.getFileName().toString().replaceFirst("[.]md$",".html"));
            run.debrief.write(source,page,run.failure!=null);
            run.out.insert(run.out.indexOf("\n")+1,"\n[Open the interactive debrief]("+page.getFileName()+")\n");
            System.out.println("Interactive debrief "+page.toAbsolutePath());
        } catch (Exception ex) {
            System.err.println("Interactive debrief unavailable ("+ex.getClass().getSimpleName()+"). Keeping Markdown.");
        }
        Files.writeString(report,run.out,StandardOpenOption.CREATE_NEW);
        System.out.println(report.toAbsolutePath());
        if (run.failure!=null) { System.err.println(run.failure); System.exit(1); }
    }
}
