import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.content.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayFile;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.*;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUpgradeIds.*;
import static org.fogofwarlabs.sc4j.scr.game.session.SyncChecksumUtils.*;

/** Offline Melee or Top vs Bottom. The scorekeeper observes both players, never supplies information to the bot. */
final class AllyBenchmark {
    static AllyStyle style = AllyStyle.FULL;
    static String plan = "auto";
    static boolean containment=true;

    // Benchmark-only, map-wide deaths of the target player during a raid. No killer attribution.
    private record Audit(int owner,int workers,int depots) {
        static Audit read(PlayerScores score,int p) {
            return new Audit(p,score.getDeaths(p,TERRAN_SCV)+score.getDeaths(p,ZERG_DRONE)+score.getDeaths(p,PROTOSS_PROBE),
                    score.getDeaths(p,PROTOSS_NEXUS)+score.getDeaths(p,TERRAN_COMMAND_CENTER)
                    +score.getDeaths(p,ZERG_HATCHERY)+score.getDeaths(p,ZERG_LAIR)+score.getDeaths(p,ZERG_HIVE));
        }
        void report(PlayerScores score,int frame) {
            var end=read(score,owner);
            System.out.printf("RAID_AUDIT frame=%d workerLoss=%d depotLoss=%d%n",frame,end.workers-workers,end.depots-depots);
        }
    }
    static boolean discussion;
    static final Path INSTALL = Path.of("/Applications/StarCraft");
    static final List<String> MAPS = List.of("crown", "road");
    static final List<String> RACES = List.of("terran", "protoss", "zerg");
    static final String HEADER = "map,race,seed,home,away,result,frames,fastest,ourState,theirState,core,dragoon,range,nexus2,mining2,peakProbes,peakArmy,peakGates,kills,losses,razed,buildingsLost,minerals,gas,enemyMinerals,enemyGas,enemyUnitsBuilt,enemyBuildingsBuilt,plan,stormsOrdered,observerMoves,"+Tech.header()+",replay";

    // Measure completed units by handle, even when a replacement and a loss coincide.
    // A Storm order can be interrupted. Count each actual Storm projectile once.
    static final class Tech {
        static final int[] TYPES = {PROTOSS_ROBOTICS_FACILITY,PROTOSS_OBSERVATORY,PROTOSS_CITADEL_OF_ADUN,
            PROTOSS_TEMPLAR_ARCHIVES,PROTOSS_STARGATE,PROTOSS_OBSERVER,PROTOSS_HIGH_TEMPLAR,PROTOSS_SCOUT};
        static final int[] UPGRADES = {PROTOSS_GROUND_WEAPONS,PROTOSS_GROUND_ARMOR,PROTOSS_AIR_WEAPONS,
            PROTOSS_AIR_ARMOR,PROTOSS_PLASMA_SHIELDS,LEG_ENHANCEMENTS,SENSOR_ARRAY,GRAVITIC_BOOSTERS,
            KHAYDARIN_AMULET,APIAL_SENSORS,GRAVITIC_THRUSTERS};
        static final String[] NAMES = {"robotics","observatory","citadel","archives","stargate","observer",
            "templar","scout","groundWeapons","groundArmor","airWeapons","airArmor","shields","legs",
            "sensorArray","boosters","amulet","apialSensors","thrusters","stormResearch","stormCast"};
        static String header() {
            return String.join(",",Arrays.stream(NAMES).map(s -> s+","+s+"Total").toList());
        }
        final int[] first = new int[NAMES.length], total = new int[NAMES.length], column = new int[ScrUnitIds.NONE+1];
        final StringBuilder events = new StringBuilder("frame,milestone,total\n");
        final Set<Long> storms = new HashSet<>();
        int[] seen = new int[0];
        Tech() {
            Arrays.fill(column,-1);
            for (int i=0; i<TYPES.length; i++) column[TYPES[i]]=i;
        }
        void record(int frame,int index) {
            if (first[index]==0) first[index]=frame;
            events.append(frame).append(',').append(NAMES[index]).append(',').append(++total[index]).append('\n');
        }
        void sample(Game sim,int me,int frame) {
            var pool=sim.getUnitSystem().getUnitPool();
            if (seen.length<=pool.getCapacity()) seen=Arrays.copyOf(seen,pool.getCapacity()+1);
            for (int i=pool.getFirstOwnerIndex(me); i!=0; i=pool.getNextOwnerIndex(i)) {
                var u=pool.getUnit(i);
                int index=column[u.getUnitId()];
                if (index<0 || (u.getStatus() & UnitStatusFlags.COMPLETED)==0 || seen[i]==pool.getHandle(i)) continue;
                seen[i]=pool.getHandle(i);
                record(frame,index);
            }
            var pt=sim.getPlayerTable();
            var upgrades=pt.requirePlayerUpgrades();
            for (int i=0; i<UPGRADES.length; i++) {
                int index=TYPES.length+i;
                if (upgrades.getLevel(me,UPGRADES[i])>total[index]) record(frame,index);
            }
            int research=NAMES.length-2;
            if (first[research]==0 && pt.requirePlayerTechnology().isResearched(me,ScrTechIds.PSIONIC_STORM))
                record(frame,research);
            if (first[research]==0) return;
            var projectiles=sim.requireFrame().getProjectiles();
            for (int i=projectiles.getFirstActive(); i>=0; i=projectiles.getNext(i)) {
                var b=projectiles.getBullet(i);
                if (b.getOwner()==me && b.getWeapon()==ScrWeaponIds.PSIONIC_STORM && storms.add(b.getGeneration()))
                    record(frame,research+1);
            }
        }
        String summary() {
            var parts=new StringJoiner(",");
            for (int i=0; i<NAMES.length; i++) parts.add(csv(first[i],total[i]));
            return parts.toString();
        }
    }

    static String result(int state) {
        return switch (state) {
            case Player.VICTORY_STATE_VICTORY -> "win";
            case Player.VICTORY_STATE_DEFEATED -> "loss";
            case Player.VICTORY_STATE_DROPPED -> "dropped";
            case Player.VICTORY_STATE_DRAW -> "draw";
            case Player.VICTORY_STATE_NONE -> "timeout";
            default -> throw new IllegalStateException("Unknown victory state " + state);
        };
    }

    static String time(int frames) {
        int seconds = frames * GameSpeed.FASTEST_DURATION / 1000;
        return "%02d:%02d".formatted(seconds / 60, seconds % 60);
    }

    // Positive evidence of an active second mineral line. A loaded Probe is actually returning
    // minerals to a completed Nexus other than the original, within 10 tiles of that Nexus.
    static boolean returnAtExpansion(Game sim, int me, int main) {
        var pool = sim.getUnitSystem().getUnitPool();
        for (int i = pool.getFirstOwnerIndex(me); i != 0; i = pool.getNextOwnerIndex(i)) {
            var u = pool.getUnit(i);
            if (u.getUnitId() != PROTOSS_PROBE || u.getPrimaryOrder() != ScrOrderIds.RETURN_MINERALS
                    || u.getCarryingFlags() == 0 || u.getSpriteOrNull() == null) continue;
            var target = u.getOrderTargetUnit();
            if (target == null || target.getUnitId() != PROTOSS_NEXUS || target == pool.getUnit(main)
                    || target.getSpriteOrNull() == null || (target.getStatus() & UnitStatusFlags.COMPLETED) == 0) continue;
            var a = u.getSpriteOrNull();
            var b = target.getSpriteOrNull();
            if (Math.hypot(a.getX()-b.getX(), a.getY()-b.getY()) < 320) return true;
        }
        return false;
    }

    static int initialNexus(Game sim, int me) {
        var pool = sim.getUnitSystem().getUnitPool();
        for (int i = pool.getFirstOwnerIndex(me); i != 0; i = pool.getNextOwnerIndex(i))
            if (pool.getUnit(i).getUnitId() == PROTOSS_NEXUS) return i;
        throw new IllegalStateException("Missing starting Nexus");
    }

    static String csv(Object... values) {
        return String.join(",", Arrays.stream(values).map(Object::toString).toList());
    }

    static void run(GameData data, Path out, String key, String race, int from, int cap, boolean sweep) throws Exception {
        String title = key.equals("crown") ? "The Sunken Crown" : "The Glass Road";
        Path map = AllyStarts.mapPath(title);
        var scenario = ChkFile.parseTolerant(MpqArchive.open(map).readFile(ChkFile.ARCHIVE_ENTRY));
        int me = AllyStarts.center(scenario);
        if (race.equals("pair")) {
            AllyMatches.pair(out,key,map,scenario,from,cap,data);
        } else if (race.equals("team")) {
            var setup = AllyMatches.team(map,scenario);
            int seed = AllyMatches.teamSeed(setup,me,from);
            play(data,out,key,race,seed,cap,map,scenario,new LiveGame(setup,seed,0));
        } else {
            var setup = MeleeGameSetup.load(map, "Vesper", "protoss", race, 0, GameSpeed.FASTEST);
            for (int seed : AllyMatches.seeds(setup,me,from,sweep))
                play(data,out,key,race,seed,cap,map,scenario,new LiveGame(setup,seed));
        }
    }

    static String slots(List<Player> players, java.util.function.ToIntFunction<Player> field) {
        return String.join("+",players.stream().map(p -> String.valueOf(field.applyAsInt(p))).toList());
    }

    static void play(GameData data, Path out, String key, String race, int seed, int cap, Path map,
                     ChkFile scenario, LiveGame live) throws Exception {
        boolean pair = race.length()==2;
        boolean team = race.equals("team") || pair;
        int me = live.getLocalPlayer();
        String id = key + "-" + race + "-" + seed;
        System.out.println("Starting " + id);
        var bot = new AllyEconomy(style);
        var tactics = new AllyTactics(scenario,style);
        if (discussion && race.equals("team")) tactics.simulateDiscussion();
        if (containment && race.equals("team")) tactics.enableContainment();
        Audit audit=null;
        int offered=0;
        if (plan.equals("prepare")) {
            bot.prepare(true);
            tactics.prepareOffensive();
        } else {
            bot.prioritize(plan);
            tactics.prioritizeDetection(plan.equals("detection"));
        }
        var tech = new Tech();
        var rt = ReplayRuntime.createLiveGame(live.getReplay(), scenario, data, me, live.getLocalSlot(),
            team, live.getTeamSlotRaces(), 640, 480, 100000);
        if (team) rt.setSourceFile(GameSourceFile.read(map));
        StringBuilder history = new StringBuilder("frame,probes,nexus,gates,zealots,dragoons,minerals,gas,ourGathered,enemyGathered,kills,losses,razed,buildingsLost,observers,templars,scouts\n");
        int[] unitHash = new int[cap+1], resourceHash = new int[cap+1];
        int rng, frames;
        String stats;
        Path replayFile = out.resolve(id + ".rep");
        try (var sim = rt.getGame()) {
            live.startSession(sim, rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure() != null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            var pt = sim.getPlayerTable();
            var us = pt.requirePlayer(me);
            var computers = pt.getOccupiedPlayers().stream().filter(p -> p.getType() == PlayerTypes.COMPUTER).toList();
            var opponents = computers.stream().filter(p -> !team || p.getTeam()!=us.getTeam()).toList();
            if (computers.size() != (pair?2:team?5:1) || opponents.size() != (pair?2:team?3:1)
                    || !sim.requireComputerPlayerPhase().hasComputerPlayers()
                    || live.getReplay().getHeader().getSettings().getVictoryCondition() != 1)
                throw new IllegalStateException("Expected standard Computer opposition");
            if (team) {
                for (int i=0; i<6; i++) {
                    var p = pt.requirePlayer(i);
                    int distance = Math.min(Math.floorMod(i-me,6),Math.floorMod(me-i,6));
                    if (pair && p.getType()==PlayerTypes.NONE) continue;
                    if ((p.getTeam()==us.getTeam()) != (distance<=1)) throw new IllegalStateException("Nonadjacent team");
                    System.out.printf("Seat %d team=%d race=%d type=%d%n",i+1,p.getTeam(),p.getRace(),p.getType());
                }
            }
            if (pair && (opponents.get(0).getTeam()!=opponents.get(1).getTeam()
                || pt.requirePlayerRelations().getAlliance(opponents.get(0).getSlotIndex(),opponents.get(1).getSlotIndex())==PlayerRelations.ENEMY))
                throw new IllegalStateException("Opponents are not allied");
            var count = pt.getUnitAccounting();
            var score = count.getScores();
            int[] units0 = new int[8], buildings0 = new int[8];
            for (var p : computers) {
                int i = p.getSlotIndex();
                units0[i] = count.getProducedUnitCount(i);
                buildings0[i] = count.getProducedBuildingCount(i);
            }
            int main = initialNexus(sim, me);
            int core=0, dragoon=0, range=0, nexus=0, mining=0, peakProbes=0, peakArmy=0, peakGates=0;
            int alert=-1,dead=0,lostBase=0,firstWorker=-1,tenWorkers=-1,baseLost=-1;
            frames = 0;
            do {
                bot.pressure(tactics.underAttack());
                bot.tick(live,sim);
                tactics.tick(live,sim);
                if (tactics.scanned(frames)) {
                    String note=tactics.takeRaidCall();
                    if (note!=null) System.out.println("VESPER_ECONOMY frame="+frames+" "+note);
                    var raid=tactics.raid();
                    if (raid!=null && !raid.returning()) {
                        if (audit==null) audit=Audit.read(score,raid.target().owner());
                    } else if (audit!=null) {
                        audit.report(score,frames);
                        audit=null;
                    }
                }
                bot.adapt(tactics);
                // Offline teammates exercise the same staging and release path as chat.
                if (discussion) {
                    if (tactics.propose(sim,frames,line -> {
                        System.out.println("PROPOSAL frame="+sim.getCurrentFrame()+" "+line);
                        return true;
                    })) {
                        offered=frames;
                        System.out.println(tactics.situation());
                    }
                    if (tactics.proposalId()!=0 && frames==offered+120) {
                        tactics.operationOrder(1,"prepare",frames,0);
                        System.out.println("SIMULATED staging frame="+frames);
                    }
                    if (tactics.proposalId()!=0 && frames==offered+240) tactics.operationOrder(1,"ready",frames,0);
                    if (tactics.proposalId()!=0 && frames==offered+480) tactics.operationOrder(2,"ready",frames,0);
                    if (tactics.launchTicket()!=0 && frames>=offered+720) {
                        tactics.operationOrder(1,"attack",frames,tactics.launchTicket());
                        System.out.println("SIMULATED go frame="+frames);
                    }
                    bot.prepare(tactics.preparing());
                }
                String counter=tactics.counterReport(frames,bot.priority());
                if (counter!=null) System.out.println("VESPER_COUNTER frame="+frames+" "+counter);
                String push=tactics.takePushCall();
                if (push!=null) {
                    tactics.timingSent(frames,true);
                    System.out.println("TEAM frame="+frames+" "+push);
                }
                String warning=tactics.takeDistress();
                if (warning!=null) {
                    System.out.printf("HELP %s frame=%d %s%n",id,frames,warning);
                    if (alert<0) {
                        alert=frames;
                        dead=score.getDeaths(me,PROTOSS_PROBE);
                        lostBase=score.getDeaths(me,PROTOSS_NEXUS);
                    }
                }
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure() != null) throw rt.getFailure();
                int f = ++frames;
                if (sim.getCurrentFrame() != f) throw new IllegalStateException("Stalled on frame " + f);
                unitHash[f] = calculateUnitHash(sim);
                resourceHash[f] = calculateResourceHash(sim);
                if (alert>=0) {
                    int casualties=score.getDeaths(me,PROTOSS_PROBE)-dead;
                    if (firstWorker<0 && casualties>0) firstWorker=f-alert;
                    if (tenWorkers<0 && casualties>=10) tenWorkers=f-alert;
                    if (baseLost<0 && score.getDeaths(me,PROTOSS_NEXUS)>lostBase) baseLost=f-alert;
                }
                int bases = count.getCompletedTypeCount(PROTOSS_NEXUS, me);
                int probes = count.getCompletedTypeCount(PROTOSS_PROBE, me);
                int gates = count.getCompletedTypeCount(PROTOSS_GATEWAY, me);
                int z = count.getCompletedTypeCount(PROTOSS_ZEALOT, me);
                int d = count.getCompletedTypeCount(PROTOSS_DRAGOON, me);
                int obs = count.getCompletedTypeCount(PROTOSS_OBSERVER,me);
                int ht = count.getCompletedTypeCount(PROTOSS_HIGH_TEMPLAR,me);
                int scouts = count.getCompletedTypeCount(PROTOSS_SCOUT,me);
                tech.sample(sim,me,f);
                if (core == 0 && count.getCompletedTypeCount(PROTOSS_CYBERNETICS_CORE, me)>0) core=f;
                if (dragoon == 0 && d>0) dragoon=f;
                if (range == 0 && pt.requirePlayerUpgrades().getLevel(me,ScrUpgradeIds.SINGULARITY_CHARGE)>0) range=f;
                if (nexus == 0 && bases>=2) nexus=f;
                if (mining == 0 && bases>=2 && returnAtExpansion(sim,me,main)) mining=f;
                peakProbes = Math.max(peakProbes,probes);
                peakArmy = Math.max(peakArmy,z+d+ht+scouts);
                peakGates = Math.max(peakGates,gates);
                if (f%240 == 0 || f==cap || f==1 || us.getVictoryState()!=0) {
                    String line = csv(f,probes,bases,gates,z,d,us.getMinerals(),us.getGas(),us.getGatheredMinerals(),
                        opponents.stream().mapToInt(Player::getGatheredMinerals).sum(),score.getUnitsKilled(me),score.getUnitsLost(me),
                        score.getBuildingsRazed(me),score.getBuildingsLost(me),obs,ht,scouts);
                    history.append(line).append('\n');
                    if (f%4800 == 0) System.out.println(id+" "+time(f)+" "+line);
                }
            } while (us.getVictoryState() == Player.VICTORY_STATE_NONE && frames < cap);
            if (audit!=null) audit.report(score,frames);
            rng = sim.getRandom().getState();
            int built=0, structures=0;
            for (var p : computers) {
                int i=p.getSlotIndex();
                int units=count.getProducedUnitCount(i)-units0[i];
                int buildings=count.getProducedBuildingCount(i)-buildings0[i];
                if (units<=0 || buildings<=0) throw new IllegalStateException("No production for Computer "+i);
                if (opponents.contains(p)) { built+=units; structures+=buildings; }
                if (team) System.out.printf("Seat %d built %d units, %d structures, state=%d%n",
                    i+1,units,buildings,p.getVictoryState());
            }
            stats = csv(key,race,seed,me+1,slots(opponents,p->p.getSlotIndex()+1),result(us.getVictoryState()),frames,time(frames),
                us.getVictoryState(),slots(opponents,Player::getVictoryState),core,dragoon,range,nexus,mining,peakProbes,peakArmy,peakGates,
                score.getUnitsKilled(me),score.getUnitsLost(me),score.getBuildingsRazed(me),score.getBuildingsLost(me),
                us.getGatheredMinerals(),us.getGatheredGas(),opponents.stream().mapToInt(Player::getGatheredMinerals).sum(),
                opponents.stream().mapToInt(Player::getGatheredGas).sum(),built,structures,
                plan,tactics.stormsOrdered(),tactics.observerMoves(),tech.summary());
            if (pair) {
                System.out.printf("Rescue %s alert=%d worker=%d ten=%d nexus=%d end=%d%n",
                    id,alert,firstWorker,tenWorkers,baseLost,frames);
                Path file=out.resolve("rescue.csv");
                if (!Files.exists(file)) Files.writeString(file,
                    "match,alertFrame,framesToProbeLoss,framesToTenProbeLosses,framesToNexusLoss,endFrame,outcome\n");
                Files.writeString(file,csv(id,alert,firstWorker,tenWorkers,baseLost,frames,result(us.getVictoryState()))+"\n",
                    StandardOpenOption.APPEND);
            }
            System.out.println("Result " + stats);
            Files.writeString(out.resolve(id+".csv"), history);
            Files.write(replayFile, live.writeReplay(frames,0));
        }
        verifyReplay(data,replayFile,unitHash,resourceHash,rng,frames,me,tech);
        Files.writeString(out.resolve(id+"-tech.csv"),tech.events);
        Files.writeString(out.resolve("results.csv"), stats + ",verified\n", StandardOpenOption.APPEND);
    }

    static void verifyReplay(GameData data, Path replayFile, int[] unitHash, int[] resourceHash,
                             int rng, int frames,int me,Tech tech) throws Exception {
        var observed=new Tech();
        var saved = ReplayFile.parse(Files.readAllBytes(replayFile));
        var playback = new ReplayRuntime(saved,ChkFile.parseTolerant(saved.getMapData()),data,640,480,100000);
        try (var sim = playback.getGame()) {
            playback.start(0);
            if (playback.getFailure() != null) throw playback.getFailure();
            for (int f=1; f<=frames; f++) {
                playback.step(GameSpeed.FASTEST_DURATION);
                if (playback.getFailure()!=null) throw playback.getFailure();
                observed.sample(sim,me,f);
                if (f!=sim.getCurrentFrame() || unitHash[f]!=calculateUnitHash(sim) || resourceHash[f]!=calculateResourceHash(sim))
                    throw new IllegalStateException("Replay divergence in " + replayFile + " at " + f);
            }
            if (rng!=sim.getRandom().getState()) throw new IllegalStateException("Replay random state differs");
            if (observed.events.compareTo(tech.events)!=0) throw new IllegalStateException("Replay technology differs");
            System.out.println("Verified " + replayFile.getFileName() + " through " + frames + " frames");
        }
    }

    public static void main(String[] args) throws Exception {
        var options = new ArrayList<>(Arrays.asList(args));
        containment=!options.remove("--no-containment");
        if (options.remove("--defense")) style = AllyStyle.DEFENSE;
        if (options.remove("--discuss")) {
            style=AllyStyle.DEFENSE;
            discussion=true;
        }
        for (String option : args) if (option.startsWith("--plan=")) {
            if (!plan.equals("auto") || !Set.of("air","antiair","research","detection","prepare").contains(option.substring(7)))
                throw new IllegalArgumentException("Expected one --plan=air|antiair|research|detection|prepare");
            plan=option.substring(7);
            style=AllyStyle.DEFENSE;
            options.remove(option);
        }
        args = options.toArray(String[]::new);
        System.out.println("Style "+style+" plan="+plan);
        if (discussion) System.out.println("Offline test with simulated agreement and launch orders.");
        Path out = Path.of(args[0]);
        String map = args.length>1 ? args[1] : "all";
        String race = args.length>2 ? args[2] : "all";
        boolean sweep = args.length>3 && args[3].equals("sweep");
        int from = args.length>3 && !sweep ? Integer.parseInt(args[3]) : 1001;
        int cap = args.length>4 ? Integer.parseInt(args[4]) : 64000;
        if (args.length>5 || !(map.equals("all") || MAPS.contains(map)) || !(race.equals("all") || race.equals("team") || race.equals("pair") || RACES.contains(race))
                || (sweep && (race.equals("team") || race.equals("pair"))) || from<1 || from>Integer.MAX_VALUE-4096 || cap<4800 || cap>1000000)
            throw new IllegalArgumentException("[all|crown|road] [all|terran|protoss|zerg|team|pair] [first-seed|sweep] [frame-limit] [--defense|--discuss] [--no-containment] [--plan=air|antiair|research|detection|prepare]");
        Files.createDirectories(out);
        Files.writeString(out.resolve("style.txt"),style+"\n");
        Files.writeString(out.resolve("results.csv"), HEADER+"\n", StandardOpenOption.CREATE_NEW);
        try (var work = WorkService.create(WorkSettings.createDefault());
             var data = GameData.loadFrom(INSTALL, work.getRoot().getCompute())) {
            for (String r : race.equals("all") ? RACES : List.of(race))
                for (String m : map.equals("all") ? MAPS : List.of(map))
                    run(data,out,m,r,from,cap,sweep);
        }
    }
}
