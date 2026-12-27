import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** Match-local assignments to confirmed human pings. No chat parsing or orders here. */
final class AllyPosts {
    private static final int RESERVE=8, MIN_GUARD=3, MAX_GUARD=4;
    private static final int TRAVEL=2144, STATION=2858; // ~90s and 120s at Fastest
    record Notice(int net,boolean whisper,String line) {}
    private record Piece(int handle,int type,int x,int y) {
        boolean eye() { return type==PROTOSS_OBSERVER; }
        double distance(int px,int py) { return Math.hypot(x-px,y-py); }
    }

    static final class Post {
        final AllyPings.Mark mark;
        final boolean whisper,watch;
        final String label;
        final int x,y;
        final LinkedHashSet<Integer> handles=new LinkedHashSet<>();
        int deadline;
        boolean arrived;

        Post(AllyPings.Mark mark,boolean whisper,boolean watch,String label,int x,int y,int frame) {
            this.mark=mark;
            this.whisper=whisper;
            this.watch=watch;
            this.label=label;
            this.x=x;
            this.y=y;
            deadline=frame+TRAVEL;
        }

        String status() {
            return (watch ? "watch" : "post")+" at "+mark.x()/32+","+mark.y()/32
                    +(arrived ? " on site" : " en route")+" near "+label;
        }
    }

    private final AllyLocations map;
    private final AllyRecon recon;
    private final Map<Integer,Piece> available=new LinkedHashMap<>();
    private final Map<Integer,Post> tasks=new LinkedHashMap<>();
    private final ArrayDeque<Notice> notices=new ArrayDeque<>();
    private boolean emergency;

    AllyPosts(ChkFile scenario,AllyRecon recon) {
        map=new AllyLocations(scenario);
        this.recon=recon;
    }

    static boolean action(String guard) {
        return guard.equals("watch") || guard.equals("post") || guard.equals("release");
    }

    void beginScan() { available.clear(); }
    void observe(int handle,int type,int x,int y) {
        if (type==PROTOSS_OBSERVER || type==PROTOSS_ZEALOT || type==PROTOSS_DRAGOON || type==PROTOSS_SCOUT)
            available.put(handle,new Piece(handle,type,x,y));
    }

    Notice poll() { return notices.poll(); }
    boolean active() { return !tasks.isEmpty(); }
    Post assigned(int handle) {
        for (var t:tasks.values()) if (t.handles.contains(handle)) return t;
        return null;
    }

    String publicStatus() {
        String result="";
        for (var t:tasks.values()) if (!t.whisper) result+=", "+t.status();
        return result;
    }

    String context(AllyPings.Mark mark,int net,boolean whisper,int frame) {
        String pin=mark==null ? "none" : mark.ambiguous() ? "ambiguous, ask for a new ping"
                : map.describe(mark.x(),mark.y())+" "+(frame-mark.frame())/24+"s ago";
        var t=tasks.get(net);
        return ", your ping="+pin+", your assignment="+(t==null || t.whisper && !whisper ? "none" : t.status());
    }

    String release(int net,boolean whisper) {
        var t=tasks.get(net);
        if (t==null || t.whisper && !whisper) return "No active assignment for you in this chat.";
        tasks.remove(net);
        return "Standing down at "+t.label+".";
    }

    // At most one task per ally. A rejected change leaves the old assignment intact.
    String assign(Game sim,AllyPings.Mark mark,boolean whisper,String action) {
        int frame=sim.getCurrentFrame();
        if (emergency) return "Our bases need help. I can't spare anyone right now.";
        var own=tasks.get(mark.net());
        if (own!=null && own.whisper && !whisper) return "Please whisper to me about reassignment.";
        boolean watch=action.equals("watch");
        if (own!=null && own.mark==mark && own.watch==watch)
            return own.arrived ? "I'm already there." : "I'm already on my way.";
        String label=map.describe(mark.x(),mark.y());
        int x=mark.x(), y=mark.y();
        int free=0;
        List<Piece> choices=new ArrayList<>();
        for (var u:available.values()) {
            var other=assigned(u.handle);
            if (other!=null && other!=own || u.eye()!=watch) continue;
            free++;
            if (u.type!=PROTOSS_SCOUT) choices.add(u);
        }
        choices.sort(Comparator.comparingDouble(u -> u.distance(mark.x(),mark.y())));
        Post t;
        if (watch) {
            if (free<2) return "No spare Observer. I need one with the team.";
            var eye=choices.stream().filter(u -> recon.safeRoute(frame,u.x,u.y,mark.x(),mark.y()))
                    .findFirst().orElse(null);
            if (eye==null) return "I spotted detection on that route. Pick another lookout?";
            t=new Post(mark,whisper,true,label,x,y,frame);
            t.handles.add(eye.handle);
        } else {
            int count=Math.min(MAX_GUARD,free-RESERVE);
            if (count<MIN_GUARD || choices.size()<MIN_GUARD)
                return "I can't spare three ground troops and still cover home.";
            var lead=choices.getFirst();
            int[] goal=map.guardPost(sim,lead.x,lead.y,x,y);
            if (goal==null) return "No reachable guard post near "+label+". Try another spot?";
            t=new Post(mark,whisper,false,label,goal[0],goal[1],frame);
            var regions=sim.getPathSystem().requireTerrainContours().getRegions();
            for (var u:choices) {
                if (regions.sharesComponent(u.x,u.y,t.x,t.y)) t.handles.add(u.handle);
                if (t.handles.size()==count) break;
            }
            if (t.handles.size()<MIN_GUARD) return "Too few guards can reach that spot. Try another ping?";
        }
        tasks.put(mark.net(),t);
        return "Sending "+(watch ? "an Observer" : t.handles.size()+" guards")+" to "+label+".";
    }

    // A report follows actual unit movement. Never count dispatch as arrival.
    void refresh(LiveGame live,Game sim,int frame,boolean danger) {
        emergency=danger;
        if (tasks.isEmpty()) return;
        int eyes=0, fighters=0;
        for (var u:available.values()) if (u.eye()) eyes++; else fighters++;
        for (var it=tasks.values().iterator();it.hasNext();) {
            var t=it.next();
            if (!AllyRadio.ally(live,sim,t.mark.slot()) || live.getPlayerId(t.mark.slot())!=t.mark.net()) {
                it.remove();
                continue;
            }
            t.handles.retainAll(available.keySet());
            String reason=null;
            if (danger) reason="Recalling to defend our bases";
            else if (t.handles.isEmpty()) reason=t.watch ? "Observer lost or unavailable" : "Guard lost or unavailable";
            else if (frame>=t.deadline) reason=t.arrived ? "Patrol finished" : "Couldn't reach the post in time";
            else if (t.watch) {
                var eye=available.get(t.handles.getFirst());
                if (eyes<2) reason="Need the last Observer at home";
                else if (!recon.safeRoute(frame,eye.x,eye.y,t.x,t.y)) reason="Detector spotted, pulling back";
            } else if (fighters-t.handles.size()<RESERVE || t.handles.size()<2) reason="Too few defenders left";
            if (reason!=null) {
                it.remove();
                notices.add(new Notice(t.mark.net(),t.whisper,reason+". Leaving "+t.label+"."));
                continue;
            }
            if (t.watch) eyes--; else fighters-=t.handles.size();
            int here=0;
            for (int h:t.handles) if (available.get(h).distance(t.x,t.y)<=3*32) here++;
            if (!t.arrived && here==t.handles.size()) {
                t.arrived=true;
                t.deadline=frame+STATION;
                notices.add(new Notice(t.mark.net(),t.whisper,(t.watch ? "Observer" : here+" guards")
                        +" in position near "+t.label+"."));
            }
        }
    }
}
