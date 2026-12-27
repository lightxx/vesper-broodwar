import java.util.*;

/** One proposal. Seats 1 and 2 are the adjacent flanks, never chat-supplied names.
 * Human columns are observations only. Only seat 0 contributes command handles. */
final class AllyOperation {
    static final int RESERVE=8, MIN_STRIKE=10, MAX_STRIKE=24;
    private static final int SECOND=AllyMarch.SECOND;
    final AllyIntel.Threat target;
    final AllyRoutes route;
    final int id, mask;
    private final String[] label;
    private int ready, visible, generation, expires, scheduled=-1;
    private boolean staging, staged, authorized, announced;
    private final AllyMarch muster;
    private final Column[] columns={new Column(),new Column(),new Column()};
    String notice;
    private record Sample(int handle,int route,int proximity,int toRally,int eta) {}
    private static final class Column {
        final List<Sample> seen=new ArrayList<>();
        final Set<Integer> selected=new LinkedHashSet<>();
        AllyMarch travel;
        int eta=-1;
        void select(int n) {
            selected.clear();
            seen.sort(Comparator.comparingInt(Sample::toRally).thenComparingInt(Sample::handle));
            for (var s:seen) {
                if (selected.size()>=n) break;
                if (s.eta>=0) selected.add(s.handle);
            }
        }
        int median(java.util.function.ToIntFunction<Sample> field) {
            int[] values=seen.stream().filter(s->selected.contains(s.handle)).mapToInt(field)
                    .filter(i->i>=0).sorted().toArray();
            return values.length==0 ? -1 : values[values.length/2];
        }
    }

    AllyOperation(int frame,AllyIntel.Threat target,AllyRoutes route,int center,int mask) {
        this.id=frame;
        this.target=target;
        this.route=route;
        this.mask=mask;
        label=new String[]{"me","NW",center==0 ? "NE" : "SW"};
        expires=frame+2*AllyIntel.MINUTE;
        muster=new AllyMarch(frame);
    }

    boolean includes(int seat) { return seat>=1 && seat<=2 && (mask & 1<<seat)!=0; }
    boolean needsTiming() { return scheduled>=0 && !announced; }
    void timingSent() { announced=true; }
    boolean committed() { return authorized; }
    boolean expired(int frame) { return frame>=expires; }
    boolean moving(int frame) { return announced && frame>=columns[0].travel.start; }
    Set<Integer> squad() { return columns[0].selected; }
    int ticket() { return !authorized && staged && ready==mask && visible==mask ? generation : 0; }
    String rally() { return route.rallyX()/32+","+route.rallyY()/32; }
    String roles() {
        return "Rally "+rally()+". "+(includes(1) ? "NW lead" : "")+
                (includes(2) ? (includes(1) ? ", " : "")+label[2]+" flank" : "")+
                ". I'll keep 8 home. Tell me when ready.";
    }

    private String waiting() {
        if (!staged) return "I'm still rallying at "+rally()+". Wait for my call.";
        if (ready==mask && visible!=mask) return "I need sight of "+label[(mask&~visible&2)!=0 ? 1 : 2]+"'s troops.";
        if (ready==mask) return "Everyone ready. Waiting for a separate go.";
        StringJoiner late=new StringJoiner(" and ");
        for (int i=1;i<=2;i++) if (includes(i) && (ready & 1<<i)==0) late.add(label[i]);
        return "Waiting for "+late+" to confirm readiness.";
    }

    String status() {
        StringBuilder text=new StringBuilder("counterplan=").append(authorized?"committed":staging?"staging":"offered")
            .append(", rally ").append(rally()).append(", 8 home reserve, ready=").append(staged)
            .append(", launchable=").append(ticket()!=0);
        for (int i=1;i<=2;i++) if (includes(i))
            text.append(i==1?", first=":", second=").append(label[i]).append(i==1?" lead ":" flank ")
                .append((ready & 1<<i)!=0 ? "ready" : "waiting");
        if (!authorized) text.append(", ").append(staging?waiting():"waiting for agreement");
        if (scheduled>=0) for (int i=0;i<3;i++) {
            var c=columns[i];
            if (c.travel!=null) text.append(", ").append(label[i]).append(" departure +")
                    .append(seconds(c.travel.start-scheduled)).append("s")
                    .append(c.travel.arrivedAt()>=0 ? " arrived" : "");
        }
        return text.toString();
    }

    void stage(int frame) {
        if (staging) return;
        staging=true;
        expires=frame+3*AllyIntel.MINUTE;
    }

    String signal(int seat,boolean isReady,int frame) {
        if (!includes(seat) || authorized) return "That plan isn't waiting for check-ins.";
        stage(frame);
        int before=ready;
        if (isReady) ready|=1<<seat;
        else ready&=~(1<<seat);
        if (before!=ready) generation++;
        return (isReady ? label[seat]+" ready. " : "Holding for "+label[seat]+". ")+waiting();
    }

    String go(int sentTicket) {
        if (authorized) return "Already committed to "+target.tile()+".";
        if (ticket()==0) return "Holding. "+waiting();
        if (ticket()!=sentTicket) return "Readiness changed. Please give a fresh go.";
        authorized=true;
        return "Go received. I'll call the departure times.";
    }

    void beginScan() { for (var col:columns) col.seen.clear(); }

    void observe(int seat,int handle,int x,int y,boolean air,double speed) {
        if (seat!=0 && !includes(seat)) return;
        int distance=route.distance(x,y,air);
        columns[seat].seen.add(new Sample(handle,distance,
                (int)Math.ceil(Math.hypot(x-target.x(),y-target.y())),
                (int)Math.ceil(Math.hypot(x-route.rallyX(),y-route.rallyY())),
                AllyMarch.eta(distance,speed)));
    }

    // Only the local force is ordered. Estimate human travel from the nearest
    // observed fighters to the rendezvous, and never infer a human's consent.
    private String schedule(int frame) {
        int longest=0;
        for (int i=0;i<3;i++) {
            var c=columns[i];
            if (i!=0) c.select(12);
            c.eta=c.median(Sample::eta);
            longest=Math.max(longest,c.eta);
        }
        if (columns[0].eta<0 || longest>120*SECOND) return "No timely route to the target.";
        scheduled=frame;
        expires=frame+longest+90*SECOND;
        StringJoiner calls=new StringJoiner(", ");
        for (int i=2;i>=0;i--) {
            if (i>0 && !includes(i)) continue;
            var c=columns[i];
            if (c.eta<0) return "Lost sight of "+label[i]+" troops.";
            int offset=4*SECOND+AllyMarch.delay(longest,c.eta);
            c.travel=new AllyMarch(frame+offset);
            calls.add(label[i]+" +"+seconds(offset)+"s");
            System.out.printf("OP_TIMING id=%d seat=%d eta=%d delay=%d depart=%d%n",id,i,c.eta,offset,c.travel.start);
        }
        notice="Hit "+target.tile()+". "+calls+". Meet in ~"+seconds(longest+4*SECOND)+"s.";
        return null;
    }

    // A missing human arrival is unknown, never an arrival at the predicted time.
    int spread() {
        int first=Integer.MAX_VALUE,last=-1;
        for (int i=0;i<3;i++) {
            if (i!=0 && !includes(i)) continue;
            var leg=columns[i].travel;
            if (leg==null || leg.arrivedAt()<0) return -1;
            first=Math.min(first,leg.arrivedAt());
            last=Math.max(last,leg.arrivedAt());
        }
        return last-first;
    }

    private static int seconds(int frames) { return (int)Math.round(frames/24.0); }

    // Returns a cancellation reason, or null while the operation is viable.
    String update(int frame) {
        if (!staging) return null;
        var own=columns[0];
        int capacity=Math.min(MAX_STRIKE,own.seen.size()-RESERVE);
        if (scheduled<0) {
            if (!authorized) own.select(Math.max(0,capacity));
            int gathered=0;
            for (var s:own.seen) if (own.selected.contains(s.handle) && s.toRally<=AllyMarch.RADIUS) gathered++;
            boolean here=capacity>=MIN_STRIKE && gathered>=Math.max(MIN_STRIKE,(own.selected.size()*3+3)/4);
            int observed=0;
            for (int i=1;i<=2;i++) if (includes(i) && columns[i].seen.stream().anyMatch(s->s.eta>=0)) observed|=1<<i;
            boolean lost=visible==mask && observed!=mask;
            if (here!=staged || observed!=visible) {
                boolean changed=here!=staged;
                staged=here;
                visible=observed;
                generation++;
                if (here && (changed || ready==mask && (lost || visible==mask)))
                    notice="At "+rally()+" with "+gathered+". "+waiting();
                if (changed && !here) notice="Reforming at "+rally()+". Hold the launch.";
            }
            if (!authorized) {
                if (!here && capacity>=MIN_STRIKE &&
                        muster.sample(frame,own.median(Sample::toRally),false)==AllyMarch.State.BLOCKED)
                    return "Can't reach the rally.";
                return null;
            }
            if (!here) return "The strike force isn't assembled.";
            String problem=schedule(frame);
            if (problem!=null) return problem;
        }
        int alive=0;
        for (var s:own.seen) if (own.selected.contains(s.handle)) alive++;
        if (alive<5 || alive>capacity) return "Too few fighters to hold home.";
        for (int i=0;i<3;i++) {
            var c=columns[i];
            if (c.travel==null || c.travel.arrivedAt()>=0) continue;
            int close=0;
            for (var s:c.seen) if (c.selected.contains(s.handle) && s.proximity<=AllyMarch.RADIUS) close++;
            // Use a majority of the surviving strike force. A lone scout cannot
            // claim an entire allied column has arrived.
            int need=(i==0 ? alive : c.selected.size())/2+1;
            if (i!=0 && close<need) continue;
            // People can depart before their suggested offset. Record what we
            // actually saw, even when it beats the departure estimate.
            var state=i==0 ? c.travel.sample(frame,c.median(Sample::route),close>=need)
                    : c.travel.observedArrival(frame);
            if (state==AllyMarch.State.ARRIVED) {
                System.out.printf("OP_ARRIVAL id=%d seat=%d frame=%d elapsed=%d near=%d%n",id,i,frame,frame-scheduled,close);
                if (i==0) notice="At the target "+target.tile()+" with "+close+" fighters.";
                if (spread()>=0) System.out.printf("OP_SPREAD id=%d frames=%d%n",id,spread());
            } else if (i==0 && state==AllyMarch.State.BLOCKED) return "No progress on our route.";
        }
        return null;
    }

    AllyMarch recall(int frame,String why) {
        System.out.printf("OP_END id=%d frame=%d reason=%s%n",id,frame,why);
        return (columns[0].travel==null ? muster : columns[0].travel).recall(frame);
    }
}
