import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.NONE;
import static org.fogofwarlabs.sc4j.scr.content.ScrUpgradeIds.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrTechIds.PSIONIC_STORM;
import static org.fogofwarlabs.sc4j.scr.game.production.ScrRequirementSystem.isAccepted;
import java.util.HashMap;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayBuildCommand;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandCodecs;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandIds;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitQueries;

/** Production for the two Vesper host starts. Static terrain knowledge only. */
final class AllyBuild {
    private static final int[][] PYLONS = {
        {3,3},{0,4},{7,3},{-3,4},{3,-6},{8,-5},{1,8},{7,10},{10,2},{11,7},
        {-4,8},{-7,7},{-10,6},{-9,3},{-10,-1},{-6,-9},{-3,-10},{0,-10},
        {4,-10},{9,-9},{12,-4},{14,0},{14,5},{10,10},{3,11},{-2,12}
    };
    private static final int[][] PRODUCTION = {
        {4,-2},{8,-2},{3,6},{8,6},{-4,7},{4,-6},{-1,10},{5,10},{12,-2},
        {8,-6},{-8,8},{-1,7},{4,-10},{9,-10},{-6,11},{-10,4}
    };
    private static final int[][] CORE = {{-3,7},{4,7},{8,6},{4,-6},{4,3},{0,7}};
    private static final int[][] EXPANSION = {{-2,-1},{-3,-1},{-2,0},{-3,0},{-2,1}};
    private final HashMap<Integer,Integer> retryAfter = new HashMap<>();
    private int homeX, homeY, naturalX, naturalY, nextOrder, building, previous, deadline, builder, retry;
    private int scout, scoutUntil, checkDefense;
    private int thirdWorker, thirdX, thirdDeadline, nextSurvey, surveyCount;
    private boolean securedThird;
    private Unit home;
    private AllyEconomy e;
    private Game sim;
    private int minerals, gas, room;

    boolean reserved(Unit worker) {
        return worker.getIndex() == thirdWorker || worker.getIndex() == scout || worker.getIndex() == builder;
    }

    void tick(Game state, AllyEconomy economy) {
        e = economy;
        sim = state;
        if (e.frame < nextOrder) return;
        if (homeX == 0) {
            var s = e.bases.get(0).getSpriteOrNull();
            homeX = s.getX()/32; homeY = s.getY()/32;
            naturalX = homeX + 28;
            naturalY = homeY + (homeX == 19 ? 20 : 22);
        }
        home = e.bases.get(0);
        for (var b : e.bases)
            if (AllyEconomy.distance(b, homeX*32, homeY*32) < 160*160) home = b;

        var player = sim.getPlayerTable().getPlayer(e.owner);
        minerals = player.getMinerals();
        gas = player.getGas();
        room = sim.getSupplyCheck().getAvailableSupply(PROTOSS_PROBE, e.owner);
        var types = sim.requireGameData().getUnitTypes();
        if (building != 0) {
            if (e.count[building] > previous) retry = 0;
            else if (e.frame < deadline) {
                minerals -= types.getMineralCost(building);
                gas -= types.getGasCost(building);
            } else {
                retryAfter.put(building, e.frame + 80);
                retry++;
            }
            if (e.count[building] > previous || e.frame >= deadline) { building = 0; builder = 0; }
        }

        var score=sim.getPlayerTable().getUnitAccounting().getScores();
        int losses=score.getDeaths(e.owner,PROTOSS_ZEALOT)+score.getDeaths(e.owner,PROTOSS_DRAGOON);
        int workers = e.count[PROTOSS_PROBE];
        int gates = e.count[PROTOSS_GATEWAY];
        int nexuses = e.count[PROTOSS_NEXUS];
        if (scout != 0 && (e.frame >= scoutUntil || nexuses >= 2)) scout = 0;
        if (workers >= 17 && nexuses == 1 && scout == 0 && building != PROTOSS_NEXUS && e.frame >= scoutUntil) {
            Unit u = e.available(home);
            if (u != null && e.order(u,naturalX*32,naturalY*32+16,0)) {
                scout = u.getIndex(); scoutUntil = e.frame + 1250;
            }
        }

        // Road has two neutral high mines near the northern team. Survey only
        // after establishing two working bases and a reserve for replacement troops.
        if (e.style==AllyStyle.DEFENSE && homeX==118 && thirdBase(nexuses,player.getGatheredMinerals())) return;

        // During the most vulnerable part of the expansion, build a garrison before
        // saturating both mineral lines. Resume if the fight lasts into midgame.
        int ground = e.ready[PROTOSS_ZEALOT]+e.ready[PROTOSS_DRAGOON];
        boolean garrison = e.frame < 10800 && ground < 9;
        boolean defensive = e.style==AllyStyle.DEFENSE;
        boolean established = defensive && e.bases.size() >= 2 && e.ready[PROTOSS_CYBERNETICS_CORE]>0;
        boolean secure = established && !e.defending() && ground >= 6 && !missing(SINGULARITY_CHARGE);
        // The team may need sight to survive the current wave. Keep enough
        // for another Dragoon and let only detection override the tech pause.
        boolean needEyes = established && e.detection() && ground>=4
                && e.count[PROTOSS_OBSERVER]==0 && (!e.defending() || minerals>=325 && gas>=250);
        int project = building!=0 ? 0 : needEyes ? detectionProject() : secure ? nextProject(ground) : 0;
        int target = 0;
        if (building == 0) {
            if (e.count[PROTOSS_PYLON] == 0 && workers >= 7) target = PROTOSS_PYLON;
            else if (e.ready[PROTOSS_PYLON] > 0 && gates == 0) target = PROTOSS_GATEWAY;
            else if (e.count[PROTOSS_PYLON] == e.ready[PROTOSS_PYLON] && gates > 0 && room <= Math.min(28, 4 + 4*gates)
                    && sim.getSupplyCheck().getSupplyUsed(PROTOSS_PROBE, e.owner) + room < 400) target = PROTOSS_PYLON;
            else if (gates > 0 && workers >= 10 && e.count[PROTOSS_ASSIMILATOR] == 0) target = PROTOSS_ASSIMILATOR;
            else if (e.ready[PROTOSS_GATEWAY] > 0 && workers >= 12 && e.count[PROTOSS_CYBERNETICS_CORE] == 0) target = PROTOSS_CYBERNETICS_CORE;
            else if (workers >= 14 && gates < 2 && e.count[PROTOSS_CYBERNETICS_CORE] > 0) target = PROTOSS_GATEWAY;
            else if (workers >= 18 && nexuses == 1 && scout != 0) target = PROTOSS_NEXUS;
            else if (e.bases.size() >= 2 && !garrison && e.count[PROTOSS_ASSIMILATOR] < e.bases.size()) target = PROTOSS_ASSIMILATOR;
            else if (project != 0 && gates >= 2 && gates < 3) target = project;
            else if (workers >= 18 && gates < e.style.productionLimit(workers,losses)
                    && (gates<3 || e.frame>=retryAfter.getOrDefault(PROTOSS_GATEWAY,0))) target = PROTOSS_GATEWAY;
            else if (workers >= 26 && gates >= 3 && e.count[PROTOSS_FORGE] == 0) target = PROTOSS_FORGE;
            else target = project;
        }

        if (target != 0 && e.frame >= retryAfter.getOrDefault(target, 0)) {
            int cost = types.getMineralCost(target);
            int fuel = types.getGasCost(target);
            if (minerals >= cost && gas >= fuel && place(target)) return;
            if (minerals < cost || gas < fuel || target == PROTOSS_NEXUS) {
                if (gas >= fuel) minerals -= cost;
                gas -= fuel;
            }
            else retryAfter.put(target,e.frame+32);
        }

        if (e.style==AllyStyle.DEFENSE && building==0 && target==0 && e.frame>=checkDefense &&
                e.ready[PROTOSS_FORGE]>0 && minerals>=400 && e.ready[PROTOSS_ZEALOT]+e.ready[PROTOSS_DRAGOON]>=8) {
            checkDefense=e.frame+80;
            if (fortify()) return;
        }
        if (workers < (e.bases.size() == 1 ? 21 : garrison ? 24 : e.style.probes)) {
            for (Unit b : e.bases) if (train(b, PROTOSS_PROBE)) return;
        }
        for (Unit u : e.structures) {
            if (u.getUnitId() == PROTOSS_CYBERNETICS_CORE && e.count[PROTOSS_DRAGOON] > 0 && upgrade(u, SINGULARITY_CHARGE)) return;
            if (!defensive && u.getUnitId() == PROTOSS_FORGE && (upgrade(u, PROTOSS_GROUND_WEAPONS) || upgrade(u, PROTOSS_GROUND_ARMOR))) return;
        }
        // A lost detector may need immediate replacement, even in a fight.
        if (defensive && e.ready[PROTOSS_OBSERVATORY]>0 && e.count[PROTOSS_OBSERVER]==0
                && (secure || ground>=3) && specialist(PROTOSS_ROBOTICS_FACILITY,PROTOSS_OBSERVER,1)) return;
        // A threat changes the mix first. At the normal target, allow only a
        // small top-up if too few of the existing fighters can shoot back.
        boolean airDefense=defensive && e.antiAir() && e.ready[PROTOSS_CYBERNETICS_CORE]>0;
        if (defensive) {
            var c=sim.getPlayerTable().getUnitAccounting();
            int ranged=c.getTypeCount(PROTOSS_DRAGOON,e.owner)+c.getTypeCount(PROTOSS_SCOUT,e.owner);
            int army=c.getTypeCount(PROTOSS_ZEALOT,e.owner)+ranged;
            int goal=e.style.defensiveArmy(losses);
            if (e.preparing()) goal=Math.max(goal,32);
            if (e.fundReserve(minerals)) goal=Math.max(goal,48);
            // Probe production, supply, range and the first detector take precedence.
            if (airDefense && ranged<16 && army<goal+3 && !missing(SINGULARITY_CHARGE)
                    && specialist(PROTOSS_GATEWAY,PROTOSS_DRAGOON,16)) return;
            if (secure && develop(ground)) return;
            if (army>=goal) return;
        }
        // Avoid waiting forever for 125 minerals with only a Zealot's cost
        // left at a mined-out base. Preserve normal Dragoon savings while mining.
        boolean lastZealot=e.style==AllyStyle.DEFENSE && minerals<types.getMineralCost(PROTOSS_DRAGOON)
                && minerals>=types.getMineralCost(PROTOSS_ZEALOT) && player.getGatheredMinerals()>=20000
                && e.patches.stream().noneMatch(p->AllyEconomy.distance(p,AllyEconomy.nearest(e.bases,p))<=350*350);
        boolean tech = e.ready[PROTOSS_CYBERNETICS_CORE] > 0;
        boolean needRange = tech && e.count[PROTOSS_DRAGOON] > 0 && missing(SINGULARITY_CHARGE);
        for (Unit gate : e.structures) {
            if (gate.getUnitId() != PROTOSS_GATEWAY) continue;
            if (tech && !lastZealot && !needRange && gas >= 50 && (airDefense || e.count[PROTOSS_DRAGOON] <= 2 * e.count[PROTOSS_ZEALOT] + 1)) {
                if (train(gate, PROTOSS_DRAGOON)) return;
            } else if (airDefense && !e.defending() && !lastZealot && e.count[PROTOSS_ZEALOT]>=8
                    && !e.gas.isEmpty() && e.count[PROTOSS_DRAGOON]<16 && !needRange) {
                // Leave room for a Dragoon instead of filling the last slots with melee.
                break;
            } else if (train(gate, PROTOSS_ZEALOT)) return;
        }
    }

    // Invest before a third Gateway when safe. After the first branch,
    // require a larger home guard before opening the next one.
    private int nextProject(int ground) {
        boolean air = e.focus().equals("air"), science = e.focus().equals("research");
        if (air && wanted(PROTOSS_STARGATE)) return PROTOSS_STARGATE;
        if (science && wanted(PROTOSS_CITADEL_OF_ADUN)) return PROTOSS_CITADEL_OF_ADUN;
        if (science && e.ready[PROTOSS_CITADEL_OF_ADUN]>0 && wanted(PROTOSS_TEMPLAR_ARCHIVES))
            return PROTOSS_TEMPLAR_ARCHIVES;
        int detection = detectionProject();
        if (detection!=0) return detection;
        if (ground<10) return 0;
        if (wanted(PROTOSS_CITADEL_OF_ADUN)) return PROTOSS_CITADEL_OF_ADUN;
        if (e.ready[PROTOSS_CITADEL_OF_ADUN]>0 && wanted(PROTOSS_TEMPLAR_ARCHIVES))
            return PROTOSS_TEMPLAR_ARCHIVES;
        if (ground>=15 && e.count[PROTOSS_TEMPLAR_ARCHIVES]>0 && wanted(PROTOSS_STARGATE))
            return PROTOSS_STARGATE;
        if (e.ready[PROTOSS_SCOUT]>=2 && wanted(PROTOSS_FLEET_BEACON)) return PROTOSS_FLEET_BEACON;
        return 0;
    }

    private int detectionProject() {
        if (wanted(PROTOSS_ROBOTICS_FACILITY)) return PROTOSS_ROBOTICS_FACILITY;
        if (e.ready[PROTOSS_ROBOTICS_FACILITY]>0 && wanted(PROTOSS_OBSERVATORY)) return PROTOSS_OBSERVATORY;
        return 0;
    }

    private boolean wanted(int type) {
        return e.count[type]==0 && e.frame >= retryAfter.getOrDefault(type,0);
    }

    private boolean specialist(int producer, int type, int goal) {
        if (sim.getPlayerTable().getUnitAccounting().getTypeCount(type,e.owner)>=goal) return false;
        for (Unit u:e.structures)
            if (u.getUnitId()==producer && sim.getRequirements().checkBuild(u,type,e.owner)==0 && train(u,type)) return true;
        return false;
    }

    private boolean develop(int ground) {
        boolean air = e.focus().equals("air"), science = e.focus().equals("research");
        boolean detection = e.detection();
        if (air && specialist(PROTOSS_STARGATE,PROTOSS_SCOUT,5)) return true;
        if (e.ready[PROTOSS_OBSERVATORY]>0 && specialist(PROTOSS_ROBOTICS_FACILITY,PROTOSS_OBSERVER,detection?3:2)) return true;
        var tech = sim.getPlayerTable().requirePlayerTechnology();
        if (e.ready[PROTOSS_TEMPLAR_ARCHIVES]>0) {
            if (tech.isResearched(e.owner,PSIONIC_STORM) || tech.isResearching(e.owner,PSIONIC_STORM)) {
                if (specialist(PROTOSS_GATEWAY,PROTOSS_HIGH_TEMPLAR,science?3:2)) return true;
            } else {
                var costs = sim.requireGameData().getTechTypes();
                for (Unit u:e.structures) if (u.getUnitId()==PROTOSS_TEMPLAR_ARCHIVES &&
                        idleLab(u) && isAccepted(sim.getRequirements().checkResearch(u,PSIONIC_STORM,e.owner))) {
                    if (gas>=costs.getGasCost(PSIONIC_STORM) && minerals>=costs.getMineralCost(PSIONIC_STORM))
                        return value(u,ReplayCommandIds.TECH,PSIONIC_STORM);
                    gas-=costs.getGasCost(PSIONIC_STORM);
                    break;
                }
            }
        }
        if (ground>=12 && specialist(PROTOSS_STARGATE,PROTOSS_SCOUT,e.preparing() || e.airRaid() ? 4 : 2)) return true;
        if (ground < (science || detection ? 7 : 10)) return false;
        if (!science && minerals<650 && sim.getPlayerTable().requirePlayer(e.owner).getGatheredMinerals()>=20000)
            return false;
        for (Unit u:e.structures) {
            if (!idleLab(u)) continue;
            boolean started = switch (u.getUnitId()) {
                case PROTOSS_OBSERVATORY -> improve(u,SENSOR_ARRAY) || improve(u,GRAVITIC_BOOSTERS);
                case PROTOSS_CITADEL_OF_ADUN -> improve(u,LEG_ENHANCEMENTS);
                case PROTOSS_TEMPLAR_ARCHIVES -> tech.isResearched(e.owner,PSIONIC_STORM) && improve(u,KHAYDARIN_AMULET);
                case PROTOSS_CYBERNETICS_CORE -> e.count[PROTOSS_SCOUT]>0
                        && (improve(u,PROTOSS_AIR_WEAPONS) || improve(u,PROTOSS_AIR_ARMOR));
                case PROTOSS_FLEET_BEACON -> improve(u,GRAVITIC_THRUSTERS) || improve(u,APIAL_SENSORS);
                case PROTOSS_FORGE -> improve(u,PROTOSS_GROUND_ARMOR) || improve(u,PROTOSS_GROUND_WEAPONS)
                        || improve(u,PROTOSS_PLASMA_SHIELDS);
                default -> false;
            };
            if (started) return true;
        }
        return false;
    }

    // SC4J decrements the unsigned research timer even on the completion
    // frame. The active IDs, not that leftover timer, determine availability.
    private static boolean idleLab(Unit u) {
        return !UnitQueries.isResearching(u) && !UnitQueries.isUpgrading(u);
    }

    private boolean improve(Unit u,int id) {
        if (!isAccepted(sim.getRequirements().checkUpgrade(u,id,e.owner))) return false;
        int level = sim.getPlayerTable().requirePlayerUpgrades().getLevel(e.owner,id);
        var costs = sim.requireGameData().getUpgradeTypes();
        return minerals>=costs.getMineralCost(id)+level*costs.getMineralCostFactor(id)
                && gas>=costs.getGasCost(id)+level*costs.getGasCostFactor(id) && value(u,ReplayCommandIds.UPGRADE,id);
    }

    private boolean thirdBase(int nexuses,int gathered) {
        if (nexuses>=3) { securedThird=true; thirdWorker=0; return false; }
        if (securedThird || nexuses!=2 || e.bases.size()!=2) { thirdWorker=0; return false; }
        if (thirdWorker==0) {
            if (e.frame<nextSurvey || surveyCount>=4 || gathered<17500 || minerals<1000 || building!=0) return false;
            Unit w=e.available(home);
            if (w==null) for (Unit b:e.bases) { w=e.available(b); if (w!=null) break; }
            if (w==null) return false;
            thirdX=(surveyCount++%2==0) ? 62 : 194;
            nextSurvey=e.frame+2400;
            if (e.order(w,thirdX*32,25*32+16,0)) {
                thirdWorker=w.getIndex();
                thirdDeadline=e.frame+2200;
                System.out.println("Surveying high mine x="+thirdX+" frame="+e.frame);
            }
            return false;
        }
        if (e.frame>=thirdDeadline) { thirdWorker=0; return false; }
        if (building!=0 || minerals<500) return false;
        for (Unit w:e.workers) if (w.getIndex()==thirdWorker) {
            int x=thirdX*32, y=25*32+16;
            if (AllyEconomy.distance(w,x,y)>160*160) return false;
            int fields=0;
            for (Unit patch:e.patches) if (AllyEconomy.distance(patch,x,y)<320*320) fields++;
            // The placement test sees occupied footprints. Leave an allied mine alone.
            boolean placed=fields>=3 && sites(w,PROTOSS_NEXUS,thirdX,25,EXPANSION);
            if (placed) System.out.println("Ordered third Nexus at x="+thirdX+" frame="+e.frame);
            thirdWorker=0;
            return placed;
        }
        thirdWorker=0;
        return false;
    }

    // Power and cover each of our mineral lines. A stationary detector lets the
    // reserve fight cloaked units without forcing a rush to prevent late tech.
    private static final int[][] COVER={{3,3},{-4,3},{3,-3},{-4,-3},{0,4},{4,0},{-6,0},{0,-5},
            {4,4},{-5,4},{4,-5},{-5,-5},{0,6},{6,0},{-7,1},{1,-6}};
    private boolean fortify() {
        for (Unit base:e.bases) {
            boolean covered=false, powered=false;
            for (Unit u:e.defenses) {
                if (AllyEconomy.distance(u,base)>8*8*1024) continue;
                if (u.getUnitId()==PROTOSS_PHOTON_CANNON) covered=true;
                else powered=true;
            }
            if (covered && powered) continue;
            Unit worker=e.available(base);
            if (worker==null) continue;
            var sprite=base.getSpriteOrNull();
            int type=powered ? PROTOSS_PHOTON_CANNON : PROTOSS_PYLON;
            if (sites(worker,type,sprite.getX()/32,sprite.getY()/32,COVER)) return true;
        }
        return false;
    }

    private boolean missing(int upgrade) {
        var upgrades = sim.getPlayerTable().requirePlayerUpgrades();
        return upgrades.getLevel(e.owner, upgrade) == 0 && !upgrades.isUpgrading(e.owner, upgrade);
    }

    private boolean upgrade(Unit u, int id) {
        var costs = sim.requireGameData().getUpgradeTypes();
        return u.getUpgradeResearchTime() == 0 && missing(id) && minerals >= costs.getMineralCost(id)
                && gas >= costs.getGasCost(id) && value(u, ReplayCommandIds.UPGRADE, id);
    }

    private boolean train(Unit u,int type) {
        var costs = sim.requireGameData().getUnitTypes();
        return minerals >= costs.getMineralCost(type) && gas >= costs.getGasCost(type)
                && room >= costs.getSupplyRequired(type) && u.getBuildQueueUnitType(u.getBuildQueueIndex()) == NONE
                && value(u, ReplayCommandIds.TRAIN, type);
    }

    private boolean value(Unit u, int command, int value) {
        if (!AllyEconomy.select(e.live, e.pool, u)
                || !e.live.submit(command, ReplayCommandCodecs.encodeValue(command,value))) return false;
        nextOrder = e.frame + 16;
        return true;
    }

    private boolean place(int type) {
        if (type == PROTOSS_NEXUS) {
            for (Unit w : e.workers)
                if (w.getIndex() == scout && AllyEconomy.distance(w, naturalX*32, naturalY*32) < 144*144)
                    return sites(w,type,naturalX,naturalY,EXPANSION);
            return false;
        }
        if (type == PROTOSS_ASSIMILATOR) {
            for (Unit geyser : e.geysers) {
                Unit base = AllyEconomy.nearest(e.bases, geyser);
                if (AllyEconomy.distance(base, geyser) > 320*320) continue;
                Unit worker = e.available(base);
                var s = geyser.getSpriteOrNull();
                if (worker != null && attempt(worker,type,s.getX()/32 - 2,s.getY()/32 - 1)) return true;
            }
            return false;
        }
        // A developed tech tree can fill the main. Use powered expansion
        // sites with a local builder rather than losing all replacement capacity.
        if (localSite(home,type,homeX,homeY)) return true;
        if (e.style==AllyStyle.DEFENSE) for (Unit b:e.bases) if (b!=home) {
            var s=b.getSpriteOrNull();
            if (localSite(b,type,s.getX()/32,s.getY()/32)) return true;
        }
        return false;
    }

    private boolean localSite(Unit base,int type,int x,int y) {
        Unit worker=e.available(base);
        if (worker==null) return false;
        if (type==PROTOSS_PYLON) return sites(worker,type,x,y,PYLONS);
        if (type!=PROTOSS_GATEWAY && sites(worker,type,x,y,CORE)) return true;
        return sites(worker,type,x,y,PRODUCTION);
    }

    private boolean sites(Unit worker, int type, int x, int y, int[][] sites) {
        for (int i=0; i<sites.length; i++) {
            var d = sites[(retry+i)%sites.length];
            if (attempt(worker,type,x+d[0],y+d[1])) return true;
        }
        return false;
    }

    private boolean attempt(Unit worker, int type, int x, int y) {
        var types = sim.requireGameData().getUnitTypes();
        int width = types.getPlacementWidth(type) / 32, height = types.getPlacementHeight(type) / 32;
        if (!visible(sim,e.owner,x,y,width,height) || !sim.getUnitPlacement().canPlaceBuilding(worker,e.owner,type,
                x*32 + width*16, y*32 + height*16,false,false)) return false;
        var order = new ReplayBuildCommand(ScrOrderIds.PLACE_PROTOSS_BUILDING, x,y,type);
        if (!AllyEconomy.select(e.live, e.pool, worker)
                || !e.live.submit(ReplayCommandIds.BUILD,ReplayCommandCodecs.encode(ReplayCommandCodecs.BUILD,order))) return false;
        building = type;
        builder = worker.getIndex();
        previous = e.count[type];
        deadline = e.frame + 300;
        nextOrder = e.frame + 16;
        return true;
    }

    private static boolean visible(Game sim, int owner, int x, int y, int width, int height) {
        var map = sim.getMap();
        if (x < 0 || y < 0 || x + width > map.getWidth() || y + height > map.getHeight()) return false;
        for (int row = y; row < y + height; row++)
            for (int col = x; col < x + width; col++)
                if ((map.getTileFlags(col, row) & (1 << owner)) != 0) return false;
        return true;
    }
}
