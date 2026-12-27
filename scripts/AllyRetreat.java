import java.util.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** One short, bounded rearguard assignment. Takes observations, never commands a guest. */
final class AllyRetreat {
    static final int SECOND=24, RESERVE=8, MIN=3, MAX=6;
    private static final int TILE=32;
    final AllyWithdrawal sight=new AllyWithdrawal();
    private final AllyEscape route;
    private final int center;
    private final Map<Integer,AllyWithdrawal.Position> fighters=new LinkedHashMap<>();
    private final Set<Integer> ranged=new LinkedHashSet<>();
    private final int[] players=new int[6];
    private final ArrayDeque<AllyPosts.Notice> notices=new ArrayDeque<>();
    private int sampled=-1000, cooldown, version;
    private boolean emergency;
    private Game game;
    private Screen mission;
    private record Candidate(int id,double distance) {}
    static final class Screen {
        final AllyWithdrawal.Group column;
        final AllyEscape.Post post;
        final Set<Integer> guards;
        final AllyMarch leg;
        final int sender;
        final boolean whisper;
        int seen, clearSince=-1;
        Screen(AllyWithdrawal.Group group,AllyEscape.Post post,Set<Integer> guards,int sender,boolean whisper,int frame) {
            this.column=group;
            this.post=post;
            this.guards=guards;
            this.sender=sender;
            this.whisper=whisper;
            leg=new AllyMarch(frame);
            seen=frame;
        }
        boolean passed(AllyWithdrawal.Position pos) {
            int dx=post.laneX()-column.from().x(),dy=post.laneY()-column.from().y();
            double len=Math.hypot(dx,dy);
            return len>0 && (long)(pos.x()-post.laneX())*dx+(long)(pos.y()-post.laneY())*dy>=3*TILE*len;
        }
        boolean onPost(int x,int y) {
            return Math.hypot(x-post.x(),y-post.y())<=2*TILE && Math.hypot(x-post.laneX(),y-post.laneY())>=2*TILE;
        }
    }

    AllyRetreat(ChkFile map,int center) {
        this.center=center;
        route=new AllyEscape(map);
        Arrays.fill(players,-1);
    }
    void begin(Game sim,int frame) {
        game=sim;
        sampled=frame;
        sight.begin(frame);
        Arrays.fill(players,-1);
        fighters.clear();
        ranged.clear();
    }
    void player(int slot,int net) { players[slot]=net; }
    boolean hasGuest() { return guest((center+5)%6) || guest((center+1)%6); }
    boolean sampling(int frame) { return sampled==frame && hasGuest(); }
    boolean guest(int slot) { return slot>=0 && slot<6 && players[slot]>=0; }
    void own(int handle,int x,int y,boolean shoots) {
        fighters.put(handle,new AllyWithdrawal.Position(x,y));
        if (shoots) ranged.add(handle);
    }
    void finish(boolean danger) {
        emergency=danger;
        int bit=1<<center;
        sight.finish((x,y)->(game.getMap().getTileFlagsAtPosition(x,y)&bit)==0);
    }
    Screen active() { return mission; }
    int version() { return version; }
    AllyPosts.Notice poll() { return notices.poll(); }
    String status(boolean privateChannel,int sender) {
        if (mission==null || mission.whisper && (!privateChannel || sender!=mission.sender)) return "retreat cover=none";
        return "retreat cover="+(mission.column.slot()==(center+5)%6?"first":"second")
                +" at "+mission.post.label()+", "+mission.guards.size()+" guards"
                +(mission.leg.arrivedAt()<0?" moving":" on site");
    }

    private void report(String text) {
        notices.add(new AllyPosts.Notice(mission.sender,mission.whisper,text));
    }

    String start(int slot,int frame,boolean request,boolean whisper) {
        if (!guest(slot) || frame-sampled>SECOND) return "I need a fresh view of your army.";
        if (mission!=null) return mission.column.slot()==slot ? "I'm already covering you." : "My rearguard is busy.";
        if (emergency) return "Our base needs help. I can't spare a rearguard.";
        if (!request && frame<cooldown) return null;
        int count=Math.min(MAX,fighters.size()-RESERVE);
        if (count<MIN || ranged.size()<MIN) return "I need at least three spare ranged fighters to cover you.";
        var group=sight.choose(slot,request);
        if (group==null) return "I can't see a ground force away from your base to cover.";
        var home=group.home();
        var from=group.from();
        var post=route.choose(game,from.x(),from.y(),home.x(),home.y());
        if (post==null) return "I can't find a safe place along your route.";
        var choices=new ArrayList<Candidate>();
        for (int id:ranged) {
            var p=fighters.get(id);
            double distance=Math.hypot(p.x()-post.x(),p.y()-post.y());
            if (distance<=52*TILE) choices.add(new Candidate(id,distance));
        }
        choices.sort(Comparator.comparingDouble(Candidate::distance));
        Set<Integer> defenders=new LinkedHashSet<>();
        for (var c:choices) if (defenders.size()<count) defenders.add(c.id);
        if (defenders.size()<MIN) return "My ranged troops are too far away to cover you.";
        mission=new Screen(group,post,defenders,players[slot],whisper,frame);
        version++;
        System.out.printf("COVER_START frame=%d slot=%d requested=%s post=%d,%d guards=%d column=%d%n",
                frame,slot,request,post.x()/32,post.y()/32,defenders.size(),group.handles().size());
        String line="Sending "+defenders.size()+" to cover your retreat at "+post.label()+".";
        if (!request) report(line);
        return line;
    }

    // Only observed units can confirm a crossing. Losing sight is a separate outcome.
    String update(int frame) {
        var m=mission;
        if (m==null) return null;
        if (players[m.column.slot()]!=m.sender) return "Teammate unavailable.";
        if (emergency) return "Raid at home.";
        m.guards.retainAll(fighters.keySet());
        int n=m.guards.size();
        if (n<MIN || fighters.size()-n<RESERVE) return "Too few defenders left.";
        var post=new AllyWithdrawal.Position(m.post.x(),m.post.y());
        if (sight.enemies(post,10)>n*2) return "We're outnumbered here.";
        if (frame-m.leg.start>=45*SECOND) return "Cover window ended.";
        int visible=0,passed=0;
        for (int handle:m.column.handles()) {
            var pos=sight.current(m.column.slot(),handle);
            if (pos==null) continue;
            visible++;
            if (m.passed(pos)) passed++;
        }
        if (visible>0) m.seen=frame;
        if (frame-m.seen>=5*SECOND) return "Lost sight of the column.";
        if (visible>0 && passed==visible) {
            if (m.clearSince<0) m.clearSince=frame;
            if (frame-m.clearSince>=2*SECOND)
                return visible==m.column.handles().size() ? "Column through." : "Visible troops through.";
        } else m.clearSince=-1;
        int at=0,distance=0;
        for (int id:m.guards) {
            var p=fighters.get(id);
            if (m.onPost(p.x(),p.y())) at++;
            distance+=(int)p.distance(post);
        }
        if (m.leg.arrivedAt()<0) {
            var state=m.leg.sample(frame,distance/n,at>n/2);
            if (state==AllyMarch.State.BLOCKED) return "Can't reach the crossing.";
            if (state==AllyMarch.State.ARRIVED) report("In position at "+m.post.label()+". The lane is yours.");
        }
        return null;
    }

    AllyMarch end(int frame,String why,boolean notify) {
        if (notify) report(why+" Pulling my guards back.");
        System.out.printf("COVER_END frame=%d reason=%s survivors=%d%n",frame,why,mission.guards.size());
        var back=mission.leg.recall(frame);
        mission=null;
        cooldown=frame+20*SECOND;
        version++;
        return back;
    }
}
