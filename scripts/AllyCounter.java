import java.util.ArrayList;
import java.util.List;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags.*;

/** Per-match evidence from visible combatants only. No pool access, orders or inference. */
final class AllyCounter {
    static final int HIDDEN = CLOAKED | REQUIRES_DETECTOR;
    private static final int SECOND=24, AIR=1, EYES=2;
    record Site(int x,int y) {
        int distance(Site b) { return (x-b.x)*(x-b.x)+(y-b.y)*(y-b.y); }
    }

    private static final class Opponent {
        // Only this scan's positions. Never follow a handle into the fog.
        final List<Site> flock=new ArrayList<>(), cloaked=new ArrayList<>();
        int massScans, cloakScans, raidScans, lastRaid=-1;
        int airUntil, eyesUntil, baseUntil;
        Site base;

        void finish(int frame,boolean consecutive,List<Site> homes) {
            if (!consecutive) massScans=cloakScans=raidScans=0;
            boolean mass=false, raid=false;
            for (var bird:flock) {
                int count=0;
                for (var other:flock) if (bird.distance(other)<=14*14*1024 && ++count==4) break;
                if (count>=4) mass=true;
                if (count>=2 && nearby(bird,homes)!=null) raid=true;
                if (mass && raid) break;
            }
            massScans=mass ? massScans+1 : 0;
            raidScans=raid ? raidScans+1 : 0;
            if (massScans>=3) airUntil=frame+90*SECOND;
            // A second visit by a small pack counts, lingering or flickering does not.
            if (raidScans>=2) {
                if (lastRaid>=0 && frame-lastRaid>=10*SECOND && frame-lastRaid<=60*SECOND)
                    airUntil=frame+90*SECOND;
                lastRaid=frame;
            }
            cloakScans=cloaked.isEmpty() ? 0 : cloakScans+1;
            if (cloakScans>=2) {
                eyesUntil=frame+120*SECOND;
                for (var threat:cloaked) {
                    var home=nearby(threat,homes);
                    if (home!=null) {
                        base=home;
                        baseUntil=frame+30*SECOND;
                        break;
                    }
                }
            }
            flock.clear();
            cloaked.clear();
        }

        private Site nearby(Site p,List<Site> homes) {
            Site best=null;
            for (Site h:homes) if (p.distance(h)<=18*18*1024 && (best==null || p.distance(h)<p.distance(best))) best=h;
            return best;
        }
    }

    private final Opponent[] rivals=new Opponent[6];
    private final List<Site> homes=new ArrayList<>();
    private int lastScan=-1, threats, announced, nextReport;
    private Site post;

    void base(int x,int y) { homes.add(new Site(x,y)); }
    void fighter(int owner,int type,int status,int x,int y) {
        if (owner<0 || owner>=rivals.length) return;
        boolean hidden=(status&HIDDEN)!=0 && ((status&BURROWED)==0 || type==ZERG_LURKER);
        if (!hidden && type!=ZERG_MUTALISK) return;
        var enemy=rivals[owner];
        if (enemy==null) rivals[owner]=enemy=new Opponent();
        if (type==ZERG_MUTALISK) enemy.flock.add(new Site(x,y));
        if (hidden) enemy.cloaked.add(new Site(x,y));
    }

    void finish(int frame) {
        threats=0;
        post=null;
        int latest=frame;
        for (var enemy:rivals) if (enemy!=null) {
            enemy.finish(frame,lastScan>=0 && frame-lastScan==SECOND,homes);
            if (frame<enemy.airUntil) threats|=AIR;
            if (frame<enemy.eyesUntil) threats|=EYES;
            if (enemy.baseUntil>latest && homes.contains(enemy.base)) {
                post=enemy.base;
                latest=enemy.baseUntil;
            }
        }
        lastScan=frame;
        homes.clear();
        if (threats==0) announced=0;
    }

    boolean detection() { return (threats&EYES)!=0; }
    boolean antiAir() { return (threats&AIR)!=0; }
    Site threatenedBase() { return post; }

    String context() {
        return threats==0 ? "" : ", recent evidence="+reason()+", recommended production="+response();
    }
    private String reason() {
        return detection() ? antiAir() ? "Mutalisks and cloaked attackers" : "Cloaked attackers" : "Mutalisk pack";
    }
    private String response() {
        return detection() ? antiAir() ? "Observers and Dragoons" : "Observers" : "Dragoons";
    }

    // Do not identify a requester, repeat a whisper or promise units before they finish.
    String report(int frame,String focus) {
        if (threats==0 || frame<nextReport) return null;
        boolean conflict=!focus.equals("auto") && !(focus.equals("detection") && !antiAir())
                && !(focus.equals("antiair") && !detection());
        int state=threats | (conflict ? 4 : 0);
        if (announced==state) return null;
        announced=state;
        nextReport=frame+20*SECOND;
        return reason()+". "+(conflict ? "Orders stand. Suggest "+response()+"." : "Prioritizing "+response()+".");
    }
}
