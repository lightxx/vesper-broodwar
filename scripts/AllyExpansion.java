import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** One mine escort per match at a time. Only visible snapshots and our own troops enter here. */
final class AllyExpansion {
    private static final int T=32, SECOND=24, RESERVE=8;
    private record Piece(int owner,int id,int type,int x,int y,boolean ready) {
        double distance(int px,int py) { return Math.hypot(x-px,y-py); }
        boolean near(AllyMines.Site site,int tiles) { return distance(site.x(),site.y())<=tiles*T; }
    }

    private final AllyMines mines;
    private final int me;
    private final List<Piece> workers=new ArrayList<>(), depots=new ArrayList<>(), defenses=new ArrayList<>(),
            allies=new ArrayList<>(), enemies=new ArrayList<>();
    private final Map<Integer,Piece> available=new LinkedHashMap<>();
    private final ArrayDeque<AllyPosts.Notice> notices=new ArrayDeque<>();
    private int sampled=-1000, version;
    private Task task;

    private static final class Task {
        final AllyMines.Site site;
        final AllyMines.Route route;
        final int slot,net;
        final boolean whisper;
        final Set<Integer> guards=new LinkedHashSet<>();
        int observer,worker,depot,progress,seen,deadline,confirmed,homeX,homeY,x,y;
        double closest=Double.POSITIVE_INFINITY;
        boolean deployed,onSite,reported,ambush,returning,station;
        Task(AllyMines.Site site,AllyMines.Route route,int slot,int net,boolean whisper,int frame) {
            this.site=site;
            this.route=route;
            this.slot=slot;
            this.net=net;
            this.whisper=whisper;
            seen=progress=frame;
            deadline=frame+180*SECOND;
        }
    }

    AllyExpansion(ChkFile map,int me) { mines=new AllyMines(map); this.me=me; }
    boolean active() { return task!=null; }
    int version() { return version; }
    AllyPosts.Notice poll() { return notices.poll(); }
    int observer() { return task.observer; }
    int eyeX() { return task.returning ? task.homeX : task.site.x(); }
    int eyeY() { return task.returning ? task.homeY : task.site.y(); }
    int x() { return task.x; }
    int y() { return task.y; }
    boolean member(int id) { return task.guards.contains(id); }
    boolean returning() { return task.returning; }
    boolean stationed() { return task.station; }
    String status(boolean whisper,int net) {
        String prefix="your expansion=";
        if (task==null || task.net!=net || task.whisper && !whisper) return prefix+"none";
        String phase=task.returning ? "returning" : task.depot!=0 ? "guarding construction" :
                task.onSite ? "on site" : task.worker!=0 ? "following worker" : "scouting";
        return prefix+phase+" at "+task.site.label();
    }

    void begin(int frame) {
        sampled=frame;
        workers.clear(); depots.clear(); defenses.clear(); allies.clear(); enemies.clear(); available.clear();
    }
    void friendly(int p,int id,int type,int x,int y,boolean ready) {
        switch (type) {
            case TERRAN_SCV,PROTOSS_PROBE,ZERG_DRONE -> {
                if (ready && p!=me) workers.add(new Piece(p,id,type,x,y,true));
            }
            case TERRAN_COMMAND_CENTER,PROTOSS_NEXUS,ZERG_HATCHERY,ZERG_LAIR,ZERG_HIVE ->
                depots.add(new Piece(p,id,type,x,y,ready));
            // An empty bunker is not confirmation of a defense.
            case PROTOSS_PHOTON_CANNON,ZERG_SUNKEN_COLONY -> {
                if (ready && p!=me) defenses.add(new Piece(p,id,type,x,y,true));
            }
        }
    }
    void ally(int slot,int id,int type,int x,int y) { if (active()) allies.add(new Piece(slot,id,type,x,y,true)); }
    void enemy(int type,int x,int y) { enemies.add(new Piece(-1,0,type,x,y,true)); }
    void own(int id,int type,int x,int y) { available.put(id,new Piece(me,id,type,x,y,true)); }

    private void report(String text) {
        notices.add(new AllyPosts.Notice(task.net,task.whisper,text));
    }

    private static boolean danger(Piece e,AllyMines.Site site,AllyMines.Route route) {
        return e.near(site,11) || route.near(e.x,e.y,8);
    }

    String start(LiveGame live,Game sim,int slot,boolean whisper,String token,AllyPings.Mark mark,
                 AllyRecon recon,boolean emergency) {
        int f=sim.getCurrentFrame(), net=live.getPlayerId(slot);
        if (sampled>f || f-sampled>SECOND) return "I need a fresh view of the route.";
        if (mark!=null && (mark.net()!=net || f<mark.frame() || f-mark.frame()>20*SECOND))
            return "Please ping your mine again.";
        var site=mines.resolve(slot,token,mark);
        if (site==null) return "Which mine? Ping the minerals and ask me again.";
        if (depots.stream().anyMatch(p->p.near(site,6) && (p.owner!=slot || p.ready)))
            return "That mine already has a base.";
        var origin=workers.stream().filter(p->p.owner==slot)
                .min(Comparator.comparingDouble(p->p.distance(site.x(),site.y()))).orElse(null);
        if (origin==null) return "I can't see a worker to escort. Do we have shared vision?";
        var route=mines.plan(sim,origin.x,origin.y,site);
        if (route==null) return "I can't find a clear route and guard post at that mine.";
        if (enemies.stream().anyMatch(e->danger(e,site,route)))
            return "Enemies on the approach to "+site.label()+". Hold your worker back.";
        if (emergency) return "Our bases need help. I can't spare an escort.";
        var job=new Task(site,route,slot,net,whisper,f);
        var regions=sim.getPathSystem().requireTerrainContours().getRegions();
        int reserve=(int)available.values().stream().filter(u->u.type!=PROTOSS_OBSERVER).count()-RESERVE;
        if (reserve<3) return "I need three spare fighters and eight at home.";
        available.values().stream().filter(u->u.type==PROTOSS_DRAGOON || u.type==PROTOSS_ZEALOT)
                .filter(u->regions.sharesComponent(u.x,u.y,route.x(),route.y()))
                .sorted(Comparator.comparingDouble(u->u.distance(origin.x,origin.y)+(u.type==PROTOSS_DRAGOON ? 0 : 6*T)))
                .limit(Math.min(4,reserve)).forEach(u->job.guards.add(u.id));
        if (job.guards.size()<3) return "I can't get enough ground troops to that mine.";
        var eyes=available.values().stream().filter(p->p.type==PROTOSS_OBSERVER).toList();
        if (eyes.size()>=2) job.observer=eyes.stream().filter(p->recon.safeRoute(f,p.x,p.y,site.x(),site.y()))
                .min(Comparator.comparingDouble(p->p.distance(site.x(),site.y()))).map(Piece::id).orElse(0);
        job.x=origin.x; job.y=origin.y;
        task=job;
        version++;
        System.out.printf("ESCORT_START frame=%d slot=%d site=%d,%d guards=%d eye=%s fog=%s%n",
                f,slot,site.x()/T,site.y()/T,job.guards.size(),job.observer!=0,route.fog());
        return "Sending "+job.guards.size()+" guards to "+site.label()+". "+
                (route.fog() ? "Parts of the route are in fog." : "No enemies seen on the route.");
    }

    String release(int frame,int net,boolean whisper) {
        if (task==null || task.net!=net || task.whisper && !whisper) return "No escort for you in this chat.";
        if (task.returning) return "My escort is already coming home.";
        recall(frame,null);
        return "Calling my escort home.";
    }

    void yieldToRetreat(int frame,boolean whisper) {
        String why=whisper ? "Orders changed." : "A withdrawal needs support.";
        // Between dispatch and the first scan the rearguard can still select
        // these fighters. No escort orders have gone out, so stand them down.
        if (!task.deployed) {
            report(why+" Escort stood down.");
            task=null;
            version++;
        } else recall(frame,why);
    }

    void recall(int frame,String reason) {
        if (task==null || task.returning) return;
        task.returning=true;
        task.progress=frame;
        task.closest=Double.POSITIVE_INFINITY;
        task.deadline=frame+240*SECOND;
        task.station=false;
        version++;
        if (reason!=null) report(reason+" Calling my escort home.");
        System.out.printf("ESCORT_RECALL frame=%d reason=%s%n",frame,reason==null ? "release" : reason);
    }

    void update(LiveGame live,Game sim,int f,int homeX,int homeY,boolean raid,AllyRecon recon) {
        var m=task;
        m.deployed=true;
        m.homeX=homeX; m.homeY=homeY;
        m.guards.retainAll(available.keySet());
        var eye=available.get(m.observer);
        if (eye==null) m.observer=0;
        if (!m.returning) {
            if (!AllyRadio.ally(live,sim,m.slot) || live.getPlayerId(m.slot)!=m.net) recall(f,"Teammate unavailable.");
            else if (raid) recall(f,"Raid at home.");
            else if (m.guards.size()<2 || available.values().stream().filter(u->u.type!=PROTOSS_OBSERVER).count()
                    <m.guards.size()+RESERVE) recall(f,"Too few defenders left.");
            else if (eye!=null && (available.values().stream().filter(p->p.type==PROTOSS_OBSERVER).count()<2
                    || !recon.safeRoute(f,eye.x,eye.y,m.site.x(),m.site.y()))) recall(f,"I need my detector back.");
            else if (f>=m.deadline) recall(f,"Escort window ended.");
            else advance(sim,f);
        }
        if (!m.returning) return;
        m.x=homeX; m.y=homeY;
        double far=eye==null ? 0 : eye.distance(homeX,homeY);
        for (int id:m.guards) far=Math.max(far,available.get(id).distance(homeX,homeY));
        if (far<m.closest-T) { m.closest=far; m.progress=f; }
        if (far>9*T && f-m.progress<40*SECOND && f<m.deadline) return;
        String line=far>9*T ? "Escort delayed. Resuming local defense." :
                m.guards.isEmpty() ? "No guards made it home." : "Escort back home.";
        report(line);
        System.out.printf("ESCORT_END frame=%d guards=%d distance=%d %s%n",f,m.guards.size(),(int)far,line);
        task=null;
        version++;
    }

    private void advance(Game sim,int f) {
        var m=task;
        int threats=0;
        for (var e:enemies) {
            if (m.station ? !e.near(m.site,11) : !danger(e,m.site,m.route)) continue;
            if (++threats>2*m.guards.size()) { recall(f,"Outnumbered! Pull the worker back."); return; }
        }
        if (threats>0 && !m.ambush) {
            m.ambush=true;
            report("Enemy contact near "+m.site.label()+". Watch your worker.");
        }
        boolean visible=(sim.getMap().getTileFlagsAtPosition(m.site.x(),m.site.y())&(1<<me))==0;
        if (visible && !m.reported) {
            report("I can see "+m.site.label()+". "+(threats>0 ? "Enemies nearby." : "No nearby enemies seen."));
            m.reported=true;
        }
        var depot=depots.stream().filter(p->p.owner==m.slot && p.near(m.site,6)).findFirst().orElse(null);
        if (depot!=null) {
            if (m.depot==0) {
                m.deadline=f+180*SECOND;
                report("I see your new base. Guarding until defenses arrive.");
            }
            m.depot=depot.id;
            m.seen=f;
            boolean secure=depot.ready && threats==0 &&
                    (defenses.stream().anyMatch(p->p.owner==m.slot && p.near(m.site,10))
                    || allies.stream().filter(p->p.owner==m.slot && p.near(m.site,10)).count()>=3);
            m.confirmed=secure ? m.confirmed+1 : 0;
            if (m.confirmed>=2) { recall(f,"Defenses in place."); return; }
        } else if (m.depot!=0) {
            m.confirmed=0;
            if (visible) recall(f,"Construction gone.");
            else if (f-m.seen>12*SECOND) recall(f,"Lost sight of the base.");
            return;
        }

        // Do not read a worker's order or target. Commit only after it leaves
        // the mineral line or reaches the actual site. A Drone may become the depot.
        var worker=workers.stream().filter(p->p.owner==m.slot && (m.worker!=0 ? p.id==m.worker :
                        p.near(m.site,10) || m.route.near(p.x,p.y,10)))
                .min(Comparator.comparingDouble(p->p.distance(m.site.x(),m.site.y()))).orElse(null);
        if (m.depot==0) {
            if (worker!=null) {
                if (m.worker==0 && (worker.near(m.site,10) || depots.stream().noneMatch(p->p.owner==m.slot
                        && worker.distance(p.x,p.y)<9*T))) m.worker=worker.id;
                m.seen=f;
                double left=worker.distance(m.site.x(),m.site.y());
                if (left<m.closest-T) { m.closest=left; m.progress=f; }
            }
            if (f-m.seen>=10*SECOND) { recall(f,"Lost sight of your worker."); return; }
            if (f-m.progress>=65*SECOND) { recall(f,"No progress at the mine."); return; }
        }
        if (depot!=null || worker!=null && worker.near(m.site,10)) m.station=true;
        if (!m.station && worker!=null) {
            var next=mines.shoulder(sim,m.route,m.site,worker.x,worker.y);
            if (Math.hypot(next[0]-m.site.x(),next[1]-m.site.y())<9*T) m.station=true;
            else { m.x=next[0]; m.y=next[1]; }
        }
        if (m.station) {
            m.x=m.route.x(); m.y=m.route.y();
            if (!m.onSite && m.guards.stream().filter(id->available.get(id).distance(m.x,m.y)<=3*T).count()>=2) {
                m.onSite=true;
                report("Guards in position at "+m.site.label()+".");
            }
        }
    }
}
