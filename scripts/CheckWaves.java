import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayFile;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerRelations;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Read-only replay checks. Score contact with a depot, not damage or the intent of the enemy. */
final class CheckWaves {
    private static final int STEP=24, HORIZON=45000/GameSpeed.FASTEST_DURATION;
    record Base(int slot,int x,int y) {
        String label() { return "P"+(slot+1)+" ("+x/32+","+y/32+")"; }
    }
    record Foe(int handle,int x,int y) {
        int distance2(Base b) { return (x-b.x)*(x-b.x)+(y-b.y)*(y-b.y); }
    }
    record Call(int frame,Base base,Set<Integer> handles,boolean incoming,String text) {}
    record Contact(int frame,Base base,Set<Integer> handles) {}
    private final List<Call> calls=new ArrayList<>();
    private final List<Contact> contacts=new ArrayList<>();
    private final Map<Call,Integer> closest=new HashMap<>();

    private static String time(int f) {
        int seconds=f*GameSpeed.FASTEST_DURATION/1000;
        return "%02d:%02d".formatted(seconds/60,seconds%60);
    }

    // Score independently using visible, detected, armed mobiles on the same scan cadence.
    // The test never supplies this list, future information or orders to the controller.
    private void sample(Game sim,int center,int frame,AllyWatch.Warning warning) {
        var pool=sim.getUnitSystem().getUnitPool();
        var pt=sim.getPlayerTable();
        var relations=pt.requirePlayerRelations();
        var types=sim.requireGameData().getUnitTypes();
        var bases=new ArrayList<Base>();
        var foes=new ArrayList<Foe>();
        int bit=1<<center;
        for (int p=0;p<6;p++) for (int i=pool.getFirstOwnerIndex(p);i!=0;i=pool.getNextOwnerIndex(i)) {
            var u=pool.getUnit(i);
            var s=u.getSpriteOrNull();
            if (s==null || (s.getFlags()&Sprite.FLAG_HIDDEN)!=0 || p!=center && (s.getVisibilityFlags()&bit)==0) continue;
            int status=u.getStatus(), type=u.getUnitId();
            if ((status&UnitStatusFlags.REQUIRES_DETECTOR)!=0 && (u.getDetectionFlags()&bit)==0) continue;
            if ((status&UnitStatusFlags.LOADED)!=0 || u.getPrimaryOrder()==ScrOrderIds.DIE) continue;
            if (p==center || relations.getAlliance(center,p)!=PlayerRelations.ENEMY) {
                if (pt.requirePlayer(p).getTeam()==pt.requirePlayer(center).getTeam()
                        && (status&UnitStatusFlags.FLYING)==0 && (type==PROTOSS_NEXUS || type==TERRAN_COMMAND_CENTER
                        || type==ZERG_HATCHERY || type==ZERG_LAIR || type==ZERG_HIVE))
                    bases.add(new Base(p,s.getX(),s.getY()));
            } else if ((status&(UnitStatusFlags.COMPLETED|UnitStatusFlags.INVINCIBLE))==UnitStatusFlags.COMPLETED
                    && (types.getFlags(type)&(UnitTypeFlags.BUILDING|UnitTypeFlags.SUBUNIT))==0
                    && type!=PROTOSS_PROBE && type!=TERRAN_SCV && type!=ZERG_DRONE && type!=PROTOSS_INTERCEPTOR
                    && type!=ZERG_BROODLING && type!=PROTOSS_SCARAB && type!=TERRAN_VULTURE_SPIDER_MINE
                    && type!=PROTOSS_CORSAIR && type!=ZERG_SCOURGE && type!=ZERG_DEVOURER && type!=TERRAN_VALKYRIE
                    && sim.getUnitQueries().canAttack(u))
                foes.add(new Foe(pool.getHandle(i),s.getX(),s.getY()));
        }
        observe(frame,bases,foes,warning);
    }

    void observe(int frame,List<Base> bases,List<Foe> foes,AllyWatch.Warning w) {
        if (w!=null) calls.add(new Call(frame,new Base(w.slot(),w.x(),w.y()),Set.copyOf(w.handles()),w.incoming(),w.text()));
        for (var call:calls) if (frame-call.frame<=HORIZON)
            for (var foe:foes) if (call.handles.contains(foe.handle))
                closest.merge(call,foe.distance2(call.base),Math::min);
        for (Base b:bases) {
            var hits=new HashSet<Integer>();
            for (Foe f:foes) if (f.distance2(b)<=12*12*32*32) hits.add(f.handle);
            if (!hits.isEmpty()) contacts.add(new Contact(frame,b,hits));
        }
    }

    private static boolean matches(Call call,Contact contact) {
        int delta=contact.frame-call.frame;
        return delta>=0 && delta<=HORIZON && call.base.equals(contact.base)
                && !Collections.disjoint(call.handles,contact.handles);
    }

    void report(int center,int duration) {
        int forecasts=0,early=0;
        for (Call call:calls) {
            int first=-1;
            var reached=new HashSet<Integer>();
            for (Contact contact:contacts) if (matches(call,contact)) {
                if (first<0) first=contact.frame;
                for (int h:contact.handles) if (call.handles.contains(h)) reached.add(h);
            }
            if (call.incoming) {
                forecasts++;
                if (first>call.frame) early++;
            }
            String lead=first<0 ? duration-call.frame<HORIZON ? "truncated" : "none"
                    : "%.1fs".formatted((first-call.frame)*GameSpeed.FASTEST_DURATION/1000.);
            double tiles=closest.containsKey(call) ? Math.sqrt(closest.get(call))/32 : Double.NaN;
            System.out.printf("%s f=%d %s %s contact=%d/%d lead=%s nearest=%.1f tiles | %s%n",time(call.frame),call.frame,
                    call.incoming?"approach":"nearby",call.base.label(),reached.size(),call.handles.size(),lead,tiles,call.text);
        }
        // Count a group once per human/Computer flank depot, rearming after ~15 seconds below three.
        Map<Base,Integer> last=new HashMap<>();
        int groups=0,previouslyWarned=0;
        for (Contact c:contacts) {
            if (c.base.slot==center || c.handles.size()<3) continue;
            Integer before=last.put(c.base,c.frame);
            if (before!=null && c.frame-before<=15*STEP) continue;
            groups++;
            boolean warned=calls.stream().anyMatch(a->matches(a,c));
            if (warned) previouslyWarned++;
            else System.out.printf("%s f=%d unmatched group %s enemies=%d%n",time(c.frame),c.frame,c.base.label(),c.handles.size());
        }
        System.out.printf("Frames=%d, advance calls with later tracked contact=%d/%d, nearby calls=%d, "+
                "flank group entries matched by time of entry=%d/%d%n",duration,early,forecasts,calls.size()-forecasts,previouslyWarned,groups);
    }

    private void replay(Path path,GameData data) throws Exception {
        var file=ReplayFile.parse(Files.readAllBytes(path));
        var scenario=ChkFile.parseTolerant(file.getMapData());
        int center=AllyStarts.center(scenario);
        int end=Math.toIntExact(file.getHeader().getFrames());
        var tactics=new AllyTactics(scenario,AllyStyle.DEFENSE);
        System.out.println("Replay "+path.getFileName()+" from P"+(center+1));
        try (var rt=new ReplayRuntime(file,scenario,data,640,480,100000)) {
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            var game=rt.getGame();
            int stalls=0;
            for (int f=0;;) {
                if (f%STEP==0) {
                    tactics.scan(game,f);
                    sample(game,center,f,tactics.takeWarning());
                    tactics.takeDistress();
                }
                if (f==end) break;
                boolean progressed;
                do {
                    progressed=rt.step(GameSpeed.FASTEST_DURATION);
                    if (rt.getFailure()!=null) throw rt.getFailure();
                } while (game.getCurrentFrame()==f && progressed && ++stalls<256);
                if (game.getCurrentFrame()!=++f) throw new IllegalStateException("Replay stalled or skipped frame "+f);
                stalls=0;
            }
        }
        report(center,end);
    }

    public static void main(String[] args) throws Exception {
        if (args.length==0) throw new IllegalArgumentException("Expected one or more allied Top vs Bottom replays");
        try (var work=WorkService.create(WorkSettings.createDefault());
             var data=GameData.loadFrom(Path.of("/Applications/StarCraft"),work.getRoot().getCompute())) {
            for (String arg:args) new CheckWaves().replay(Path.of(arg),data);
        }
    }
}
