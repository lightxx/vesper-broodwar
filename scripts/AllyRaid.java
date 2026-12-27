import java.util.HashSet;
import java.util.Set;

/** One objective and a fixed set of witnessed handles. No replacements, no next objective. */
final class AllyRaid {
    private final AllyContainment.Target target;
    private final Set<Integer> squad;
    private final boolean air;
    private final AllyMarch outbound;
    private AllyMarch home;
    private final Set<Integer> released=new HashSet<>();
    private String reason;
    private int focus;
    private int lastContact;

    AllyRaid(AllyContainment.Target target,Set<Integer> squad,boolean air,int frame,int reserve) {
        this.target=target;
        this.squad=Set.copyOf(squad);
        this.air=air;
        outbound=new AllyMarch(frame);
        System.out.printf("RAID_START frame=%d owner=%d tile=%d,%d squad=%d reserve=%d kind=%s workers=%d%n",
                frame,target.owner(),target.x()/32,target.y()/32,squad.size(),reserve,air?"air":"ground",target.workers());
    }

    Set<Integer> squad() { return squad; }
    boolean returning() { return home!=null; }
    void release(int handle) { released.add(handle); }
    boolean released(int handle) { return released.contains(handle); }
    boolean arrived() { return outbound.arrivedAt()>=0; }
    AllyContainment.Target target() { return target; }
    String reason() { return reason; }
    int focus() { return focus; }

    void update(int frame,int count,int near,int distance,String interrupt,AllyContainment.Target sight,
                boolean clearView,int worker) {
        if (returning()) return;
        focus=worker;
        if (!arrived() && outbound.sample(frame,distance,near>=2)==AllyMarch.State.ARRIVED) {
            System.out.printf("RAID_ARRIVE frame=%d near=%d%n",frame,near);
            lastContact=frame;
        }
        if (focus!=0) lastContact=frame;
        if (interrupt!=null) reason=interrupt;
        else if (count*3<=squad.size()*2) reason="losses";
        else if (sight!=null && !(air ? sight.airSafe() : sight.groundSafe())) reason="defended";
        else if (sight==null && clearView) reason="cleared";
        else if (outbound.state()==AllyMarch.State.BLOCKED) reason="blocked";
        else if (!arrived() && frame-outbound.start>=3000) reason="distance";
        else if (arrived() && frame-lastContact>=72) reason="dispersed";
        else if (arrived() && frame-outbound.arrivedAt()>=480) reason="limit";
        else return;
        home=outbound.recall(frame);
        System.out.printf("RAID_RECALL frame=%d reason=%s survivors=%d%n",frame,reason,count);
    }

    boolean finished(int frame,int count,int back) {
        if (!returning()) return false;
        // Ground routes can double back around a choke. Keep recalling stragglers
        // after a stall, without pulling anyone who already returned off defense.
        if (count!=back && frame-home.start<3600) return false;
        System.out.printf("RAID_END frame=%d returned=%d survivors=%d%n",frame,back,count);
        return true;
    }
}
