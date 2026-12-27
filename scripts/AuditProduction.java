import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayFile;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTable;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUpgradeIds.SINGULARITY_CHARGE;
import static org.fogofwarlabs.sc4j.scr.content.ScrUpgradeIds.PROTOSS_GROUND_ARMOR;
import static org.fogofwarlabs.sc4j.scr.content.ScrUpgradeIds.PROTOSS_GROUND_WEAPONS;

/** Audit Vesper's two-base Protoss opening in a local replay, without loading any of the bot code. */
public class AuditProduction {
    record Birth(int frame,int producer,int type,int remaining) {}
    static String name(int id) {
        return switch (id) {
            case PROTOSS_NEXUS -> "Nexus"; case PROTOSS_GATEWAY -> "Gateway";
            case PROTOSS_PROBE -> "Probe"; case PROTOSS_DRAGOON -> "Dragoon";
            case PROTOSS_ZEALOT -> "Zealot"; case PROTOSS_PYLON -> "Pylon";
            case PROTOSS_FORGE -> "Forge"; case PROTOSS_CYBERNETICS_CORE -> "Cybernetics Core";
            case PROTOSS_ASSIMILATOR -> "Assimilator"; default -> "type-"+id;
        };
    }
    final Map<Integer,Birth> training = new HashMap<>();
    final Set<Integer> complete = new HashSet<>();
    final int[] made = new int[NONE];
    final StringBuilder builds = new StringBuilder("unit,producerIndex,unitHandle,startFrame,finishFrame,initialTimer,elapsedFrames,baseFrames,x,y\n");
    final StringBuilder timeline = new StringBuilder("frame,probes,minerals,gathered,pylons,gateways,zealots,dragoons,bases,gas,collectedGas,training,armyLosses,supplyUsedHalfUnits,supplyAvailableHalfUnits,producedZealots,producedDragoons\n");
    int owner, checks, firstSix = -1, maxBusy, minM = Integer.MAX_VALUE, minG = Integer.MAX_VALUE;
    void sample(Game sim,int f,boolean last) {
        var pool = sim.getUnitSystem().getUnitPool();
        var types = sim.requireGameData().getUnitTypes();
        var players = sim.getPlayerTable();
        var me = players.requirePlayer(owner);
        var c = players.getUnitAccounting();
        int active=0;
        for (int i=pool.getFirstOwnerIndex(owner);i!=0;i=pool.getNextOwnerIndex(i)) {
            var u=pool.getUnit(i);
            int type=u.getUnitId();
            if ((u.getStatus() & UnitStatusFlags.COMPLETED)==0) continue;
            if (type==PROTOSS_GATEWAY || type==PROTOSS_NEXUS) {
                var kid=u.getCurrentBuildUnit();
                if (kid==null) continue;
                if (type==PROTOSS_GATEWAY) active++;
                if (kid.getUnitId()!=u.getBuildQueueUnitType(u.getBuildQueueIndex())
                        || kid.getOwnerIndex()!=owner || (kid.getUnitId()==PROTOSS_PROBE)!=(type==PROTOSS_NEXUS))
                    throw new IllegalStateException("Training queue mismatch at "+f);
                training.putIfAbsent(pool.getHandle(kid.getIndex()),new Birth(f,i,kid.getUnitId(),kid.getRemainingBuildTime()));
            }
            if (type!=PROTOSS_ZEALOT && type!=PROTOSS_DRAGOON && type!=PROTOSS_PROBE) continue;
            int id=pool.getHandle(i);
            if (!complete.add(id) || f==0) continue;
            var b=training.remove(id);
            if (b==null || b.type!=type) throw new IllegalStateException("No matching producer, frame="+f+" id="+id);
            int duration=types.getBuildTime(type);
            if (f-b.frame < duration) throw new IllegalStateException("Short build time at "+f);
            var pos=u.getSpriteOrNull();
            builds.append(name(type)+","+b.producer+","+id+","+b.frame+","+f+","+b.remaining+","+(f-b.frame)+","+duration+","+pos.getX()+","+pos.getY()+"\n");
            made[type]++;
        }
        minM=Math.min(minM,me.getMinerals());
        minG=Math.min(minG,me.getGas());
        maxBusy=Math.max(maxBusy,active);
        int gates=c.getCompletedTypeCount(PROTOSS_GATEWAY,owner);
        if (gates==6 && firstSix<0) firstSix=f;
        var scores=c.getScores();
        int lost=scores.getDeaths(owner,PROTOSS_ZEALOT)+scores.getDeaths(owner,PROTOSS_DRAGOON);
        int z=c.getCompletedTypeCount(PROTOSS_ZEALOT,owner), d=c.getCompletedTypeCount(PROTOSS_DRAGOON,owner);
        if (f%24==0 || last) {
            int supply=me.getRace()*PlayerTable.PLAYER_SLOTS+owner;
            timeline.append(f+","+c.getCompletedTypeCount(PROTOSS_PROBE,owner)+","+me.getMinerals()+","+me.getGatheredMinerals()+","+c.getCompletedTypeCount(PROTOSS_PYLON,owner)+","+gates+","+z+","+d+","+c.getCompletedTypeCount(PROTOSS_NEXUS,owner)+","+me.getGas()+","+me.getGatheredGas()+","+active+","+lost+","+c.getSupplyUsed(supply)+","+c.getSupplyAvailable(supply)+","+made[PROTOSS_ZEALOT]+","+made[PROTOSS_DRAGOON]+"\n");
            if (made[PROTOSS_ZEALOT]+made[PROTOSS_DRAGOON]==lost+z+d) checks++;
        }
        if (!last) return;
        int m=0,g=0;
        for (int id:new int[]{PROTOSS_ZEALOT,PROTOSS_DRAGOON,PROTOSS_PROBE,PROTOSS_NEXUS,PROTOSS_GATEWAY,
                PROTOSS_ASSIMILATOR,PROTOSS_FORGE,PROTOSS_CYBERNETICS_CORE,PROTOSS_PYLON}) {
            int n=(id==PROTOSS_PROBE || id==PROTOSS_ZEALOT || id==PROTOSS_DRAGOON) ? made[id] : c.getTypeCount(id,owner)-(id==PROTOSS_NEXUS?1:0);
            m+=types.getMineralCost(id)*n; g+=types.getGasCost(id)*n;
            System.out.printf("%s count=%d cost=%d/%d frames=%d losses=%d%n",name(id),n,types.getMineralCost(id),types.getGasCost(id),types.getBuildTime(id),scores.getDeaths(owner,id));
        }
        var upgrades=sim.requireGameData().getUpgradeTypes();
        for (int id:new int[]{SINGULARITY_CHARGE,PROTOSS_GROUND_WEAPONS,PROTOSS_GROUND_ARMOR}) {
            int n=players.requirePlayerUpgrades().getLevel(owner,id);
            System.out.printf("Upgrade id=%d level=%d cost=%d/%d%n",id,n,upgrades.getMineralCost(id),upgrades.getGasCost(id));
            if(n>1) throw new IllegalStateException("Expected single-level upgrades");
            m+=n*upgrades.getMineralCost(id); g+=n*upgrades.getGasCost(id);
        }
        System.out.printf("frame=%d sixGatesFrame=%d maxBusy=%d incomplete=%d checkSamples=%d minBank=%d/%d%n",f,firstSix,maxBusy,training.size(),checks,minM,minG);
        System.out.printf("spent=%d/%d calculated=%d/%d bank=%d/%d gathered=%d/%d%n",me.getGatheredMinerals()-me.getMinerals(),me.getGatheredGas()-me.getGas(),m,g,me.getMinerals(),me.getGas(),me.getGatheredMinerals(),me.getGatheredGas());
        System.out.printf("aliveZ=%d aliveD=%d losses=%d kills=%d razes=%d%n",z,d,lost,scores.getUnitsKilled(owner),scores.getBuildingsRazed(owner));
    }
    public static void main(String[] args) throws Exception {
        var file=ReplayFile.parse(Files.readAllBytes(Path.of(args[0])));
        var a=new AuditProduction();
        a.owner=file.getPlayerNames().indexOf("Vesper");
        if (a.owner<0) for(int j=0;j<8;j++) if(file.getHeader().getPlayers().get(j).getName().equals("Vesper")) a.owner=j;
        if (a.owner<0) throw new IllegalArgumentException("Vesper was not in this recording");
        long length=file.getHeader().getFrames();
        System.out.println("Frames="+length+" player="+a.owner);
        try(var work=WorkService.create(WorkSettings.createDefault());
            var data=GameData.loadFrom(Path.of("/Applications/StarCraft"),work.getRoot().getCompute());
            var rt=new ReplayRuntime(file,ChkFile.parseTolerant(file.getMapData()),data,640,480,100000)) {
            rt.start(0);
            if(rt.getFailure()!=null) throw rt.getFailure();
            var game=rt.getGame();
            a.sample(game,0,false);
            int stall=0;
            while(game.getCurrentFrame()<length) {
                int f=game.getCurrentFrame();
                boolean running=rt.step(GameSpeed.FASTEST_DURATION);
                if(rt.getFailure()!=null) throw rt.getFailure();
                int now=game.getCurrentFrame();
                if (now==f && running && ++stall<256) continue;
                if (now!=f+1) throw new IllegalStateException("Playback failed at "+f);
                stall=0;
                a.sample(game,now,now==length);
            }
        }
        Files.writeString(Path.of(args[1]+"-production.csv"),a.builds);
        Files.writeString(Path.of(args[1]+"-timeline.csv"),a.timeline);
    }
}
