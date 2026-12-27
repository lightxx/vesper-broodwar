import java.util.*;

/**
 * A teammate asks Vesper to lead one column. Only Vesper's own observed fighters
 * can join it. Humans decide independently whether and when to follow.
 */
final class AllyLead {
    static final int SECOND=24, MIN=5, RESERVE=8, MAX=24;
    private static final int ASSEMBLY=9*32, CONTACT=12*32;
    int id,expires;
    final int identity,seat;
    final AllyIntel.Threat target;
    final AllyRoutes route;
    private enum Phase { SCOUTING, STAGING, READY, DEPARTING, MOVING, ARRIVED, PAUSED }
    private Phase phase;
    private int authorizedUntil, safeAfter, departure, lateReport, arrived=-1;
    private boolean announced;
    private AllyMarch march;
    private final Set<Integer> squad=new LinkedHashSet<>();
    private record Sample(int handle,int rally,int distance,int proximity,int eta) {}
    private final List<Sample> samples=new ArrayList<>();
    private String notice;
    int observer;

    AllyLead(int id,int seat,int frame,AllyIntel.Threat target,AllyRoutes route) {
        this.id=id;
        identity=id;
        this.seat=seat;
        this.target=target;
        this.route=route;
        expires=frame+(route==null ? 2 : 4)*AllyIntel.MINUTE;
        phase=route==null ? Phase.SCOUTING : Phase.STAGING;
    }

    boolean scout() { return route==null; }
    boolean paused() { return phase==Phase.PAUSED; }
    boolean moving() { return phase==Phase.MOVING || phase==Phase.ARRIVED; }
    boolean committed() { return moving() || phase==Phase.DEPARTING; }
    boolean needsTiming() { return phase==Phase.DEPARTING && !announced; }
    Set<Integer> squad() { return squad; }
    String rally() { return route.rallyX()/32+","+route.rallyY()/32; }
    String status() {
        return "lead="+phase.name().toLowerCase(Locale.ROOT)+", version="+id+", objective="+target.race()+" "+target.tile()
                +(scout() ? ", scout only, Observer="+(observer==0?"pending":"dispatched") : ", rally="+rally()+", assigned="+squad.size()
                +", reserve="+RESERVE+", Vesper leads, permission="+(committed()?"committed":authorizedUntil>0?"go":"waiting"));
    }
    String takeNotice() {
        String text=notice;
        notice=null;
        return text;
    }

    // No deferred launch after a defense or retreat. Retain the objective for a fresh call.
    void pause(int frame,String why) {
        if (!paused()) notice=why+" Keeping "+target.tile()+" on hold.";
        reset();
        phase=Phase.PAUSED;
        safeAfter=frame+10*SECOND;
    }

    private void reset() {
        squad.clear();
        announced=false;
        observer=0;
        authorizedUntil=0;
        arrived=-1;
        march=null;
    }

    String order(int frame,boolean go) {
        if (paused()) return "Busy defending or regrouping. I'll call when clear.";
        if (scout()) return "Checking "+target.tile()+" first. I'll report back.";
        if (go && committed()) return "Already leading the push to "+target.tile()+".";
        notice=null;
        String call="I'll lead on "+target.race()+" at "+target.tile()+". Rally "+rally()+". ";
        if (!go) {
            reset();
            phase=Phase.STAGING;
            return call+"Waiting for your go.";
        }
        // A fresh go near the staging deadline needs time to rally and travel.
        // A repeated go after commitment cannot keep the column out indefinitely.
        expires=Math.max(expires,frame+3*AllyIntel.MINUTE);
        authorizedUntil=frame+45*SECOND;
        return call+"Wait for my move-out call.";
    }

    void timingSent(boolean sent) {
        if (!needsTiming()) return;
        if (sent) announced=true;
        else {
            phase=Phase.STAGING;
            authorizedUntil=0;
            notice="Move-out call failed. Holding for a fresh go.";
        }
    }

    // At most one observation per free fighter on the current scan. Cargo, lost
    // handles, guards assigned elsewhere and the other players' units never count.
    void observe(int handle,int x,int y,boolean air,double speed) {
        int distance=route.distance(x,y,air);
        int eta=AllyMarch.eta(distance,speed);
        if (eta<0) return;
        samples.add(new Sample(handle,(int)Math.hypot(x-route.rallyX(),y-route.rallyY()),
                distance,(int)Math.hypot(x-target.x(),y-target.y()),eta));
    }

    boolean resume(int frame) {
        if (!paused()) return true;
        if (frame<safeAfter) return false;
        phase=scout() ? Phase.SCOUTING : Phase.STAGING;
        notice=scout() ? "Clear again. Checking "+target.tile()+"."
                : "Clear again. Rally "+rally()+" for "+target.tile()+". Give me a fresh go.";
        return true;
    }

    // Always retain a home reserve. Lock the roster when announcing the departure
    // so distant replacements cannot turn into a stream of individual attackers.
    String update(int frame) {
        try {
            if (committed()) {
                int total=samples.size();
                samples.removeIf(s->!squad.contains(s.handle));
                if (samples.size()<MIN) return "Too few survivors.";
                if (total-samples.size()<RESERVE) return "Home reserve is too thin.";
                squad.clear();
                for (var fighter:samples) squad.add(fighter.handle);
                if (phase==Phase.DEPARTING) {
                    if (!announced && frame>=departure) timingSent(false);
                    if (!announced || frame<departure) return null;
                    phase=Phase.MOVING;
                    march=new AllyMarch(frame);
                }
                samples.sort(Comparator.comparingInt(Sample::distance));
                int close=(int)samples.stream().filter(s->s.proximity<=CONTACT).count();
                var state=march.sample(frame,samples.get(samples.size()/2).distance,close>samples.size()/2);
                if (state==AllyMarch.State.BLOCKED) return "Column stalled.";
                if (state==AllyMarch.State.ARRIVED && phase!=Phase.ARRIVED) {
                    phase=Phase.ARRIVED;
                    arrived=frame;
                    notice="At "+target.tile()+" with "+close+" fighters.";
                } else if (phase==Phase.MOVING && lateReport>0 && frame>=lateReport) {
                    notice="Running late. "+close+"/"+samples.size()+" near "+target.tile()+". Still moving.";
                    lateReport=0;
                }
                if (phase==Phase.ARRIVED && frame-arrived>=60*SECOND) return "Ending this push.";
                return null;
            }
            int size=Math.min(MAX,samples.size()-RESERVE);
            if (size<MIN) size=0;
            samples.sort(Comparator.comparingInt(Sample::rally).thenComparingInt(Sample::handle));
            squad.clear();
            int here=0;
            for (int i=0;i<size;i++) {
                var s=samples.get(i);
                squad.add(s.handle);
                if (s.rally<=ASSEMBLY) here++;
            }
            if (authorizedUntil>0 && frame>authorizedUntil) {
                authorizedUntil=0;
                notice="Taking too long to rally. I'll wait for a fresh go.";
            }
            if (here<MIN || here*3<size*2) {
                if (phase==Phase.READY && notice==null) notice="Still regrouping at "+rally()+".";
                phase=Phase.STAGING;
                return null;
            }
            if (authorizedUntil==0) {
                if (phase!=Phase.READY && notice==null) notice="At rally "+rally()+" with "+here+". Say when to launch.";
                phase=Phase.READY;
                return null;
            }
            var column=samples.subList(0,here);
            squad.clear();
            for (var fighter:column) squad.add(fighter.handle);
            column.sort(Comparator.comparingInt(Sample::eta));
            int eta=column.get(here/2).eta;
            if (eta>150*SECOND) return "Route is too long.";
            phase=Phase.DEPARTING;
            departure=frame+4*SECOND;
            lateReport=departure+eta+8*SECOND;
            notice="Leading "+here+" to "+target.tile()+" in 4s. ETA ~"+(4+Math.ceilDiv(eta,SECOND))+"s.";
            return null;
        } finally {
            samples.clear();
        }
    }
}
