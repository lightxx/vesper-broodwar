import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.content.ScrTechIds;
import org.fogofwarlabs.sc4j.scr.content.ScrWeaponIds;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerRelations;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTable;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;

/** One instance per match. Uses public map geometry and local sight, including shared vision. */
public final class AllyTactics {
    private record Point(int x, int y) {
        int distance(Point p) { return (x-p.x)*(x-p.x) + (y-p.y)*(y-p.y); }
        boolean near(Point p, int tiles) { return distance(p) <= tiles*tiles*1024; }
        Point shift(int dx, int dy) { return new Point(x+32*dx,y+32*dy); }
    }
    private record Fighter(Unit unit, int handle, Point pos, boolean ranged) {}
    private record Contact(Point pos, int frame, boolean air, boolean building, boolean worker, int handle, int owner, int type) {}
    private record Mission(Point pos, int handle, boolean guard, boolean withdraw) {
        Mission(Point pos,int handle,boolean guard) { this(pos,handle,guard,false); }
    }
    private record Sent(Mission mission, int frame) {}
    private final AllyStyle style;
    private final List<Point> alliedColumn = new ArrayList<>();
    private Point sortie;
    private int lastAction, previousScore, breakAt, lastMining, previousMinerals;
    private boolean breakingStalemate, countering;
    private int sortieAt, lastSupport, nextSortie;
    private final Point[] starts = new Point[6];
    private final Point[] rallies;
    private final int center;
    private final Map<Point,Integer> visited = new LinkedHashMap<>();
    private final Map<Integer,Contact> buildings = new LinkedHashMap<>();
    private final Set<Point> enemySites = new LinkedHashSet<>();
    private final Set<Point> perimeter = new LinkedHashSet<>();
    private int lastBuilding, nextSweep;
    private Point sweepTarget;
    private int sweepSince;
    private final Map<Integer,Sent> sent = new HashMap<>();
    private record Raider(Point pos, int owner) {}
    private final List<Raider> raiders = new ArrayList<>();
    private final List<Point> nexuses = new ArrayList<>();
    private boolean called;
    private int lastJointAttack, canCall;
    private String distress;
    private final AllyWatch watch;
    private AllyWatch.Warning warning, lastWarning;
    private int warningFrame;

    AllyWatch.Warning takeWarning() {
        var message=warning;
        warning=null;
        return message;
    }

    private boolean recentWarning(int frame) {
        return lastWarning!=null && frame-warningFrame<24*20;
    }

    private String warningContext() {
        int frame=nextScan-24;
        if (!recentWarning(frame)) return "";
        int side=Math.floorMod(lastWarning.slot()-center,6);
        String who=switch (side) { case 0 -> "Vesper"; case 5 -> "first"; default -> "second"; };
        return ", recent sighting at "+who+" base "+(frame-warningFrame)/24+"s ago: "+lastWarning.text();
    }

    String takeDistress() {
        String line = distress;
        distress = null;
        return line;
    }

    private final List<Point> homes = new ArrayList<>();
    private final List<Fighter> army = new ArrayList<>();
    private final List<Fighter> observers = new ArrayList<>(), templars = new ArrayList<>();
    private final List<Unit> friendlies = new ArrayList<>();
    private final List<Contact> contacts = new ArrayList<>();
    private int flank, nextScan, scout, pressure, nextReport;
    private int learnedSide;
    private final Set<Integer> patrolGuards=new HashSet<>();
    private boolean attacking;
    private String directive = "auto";
    private static final int PUSH_SIZE = 18;
    private boolean warned, launched;
    private int nextCall;
    private String pushCall;
    private boolean majorPush;
    private boolean detectionRequested;
    final AllyCounter counters=new AllyCounter();
    private final AllyFlank flankPlan=new AllyFlank();
    private String detourReport;
    AllyAdvisor advisor;

    boolean scanned(int frame) { return frame==nextScan-24; }

    boolean calm(int frame,AllyBanter banter) {
        return !underAttack() && !recentWarning(frame) && alarm==null && pressure==0 && !called
                && joint==null && sortie==null && !attacking && !reserved() && !posts.active()
                && directive.equals("auto") && !breakingStalemate && breakAt==0 && !launched
                && army.stream().noneMatch(AllyTactics::engaged)
                && raiders.stream().noneMatch(r->banter.nearLoss(r.pos.x,r.pos.y,frame)
                        || homes.stream().anyMatch(p->p.near(r.pos,24)));
    }

    boolean canAdvise() {
        return style==AllyStyle.DEFENSE && directive.equals("auto") && flank==0 && joint==null
                && !reserved() && !posts.active() && !underAttack() && alarm==null && distress==null
                && !counters.antiAir() && !counters.detection() && !breakingStalemate && breakAt==0;
    }

    String counterReport(int frame,String focus) {
        if (style!=AllyStyle.DEFENSE || frame!=nextScan-24) return null;
        if (detourReport!=null) return detourReport;
        return counters.report(frame,focus);
    }
    private final AllyIntel intel=new AllyIntel();
    private final AllyRecon recon;
    final AllyPosts posts;
    private boolean listenForPosts;
    private final AllyExpansion expansion;
    boolean escorting() { return expansion!=null && expansion.active(); }
    int expansionVersion() { return expansion==null ? 0 : expansion.version(); }
    String expansionStatus(boolean whisper,int net) {
        return expansion==null ? "your expansion=none" : expansion.status(whisper,net);
    }
    AllyPosts.Notice expansionNotice() { return expansion==null ? null : expansion.poll(); }
    String expansionOrder(LiveGame live,Game sim,int slot,boolean whisper,String site,AllyPings.Mark mark,boolean stop) {
        if (expansion==null) return "Expansion cover needs defensive play.";
        if (!AllyRadio.ally(live,sim,slot)) return "I need a current teammate to request that.";
        if (stop) return expansion.release(sim.getCurrentFrame(),live.getPlayerId(slot),whisper);
        if (reserved() || posts.active() || joint!=null || sortie!=null || attacking || !directive.equals("auto")
                || breakAt!=0 || breakingStalemate) return "My troops are committed. Ask me again after we regroup.";
        return expansion.start(live,sim,slot,whisper,site,mark,recon,underAttack() || alarm!=null || distress!=null);
    }

    private final AllyRetreat retreat;
    boolean covering() { return retreat!=null && retreat.active()!=null; }
    int coverVersion() { return retreat==null ? 0 : retreat.version(); }
    String coverStatus() { return coverStatus(false,-1); }
    String coverStatus(boolean whisper,int net) {
        return retreat==null ? "retreat cover=none" : retreat.status(whisper,net);
    }
    AllyPosts.Notice coverNotice() { return retreat==null ? null : retreat.poll(); }
    String requestCover(int slot,int frame) { return startCover(slot,frame,true,false); }

    String coverOrder(int slot,int frame,boolean whisper,boolean stop) {
        if (retreat==null) return "Retreat cover needs defensive play.";
        if (covering()) {
            var task=retreat.active();
            if (task.column.slot()!=slot || task.whisper && !whisper) return "That rearguard isn't available in this chat.";
        }
        if (!stop) return startCover(slot,frame,true,whisper);
        if (!covering()) return "No active cover to recall.";
        stopCover(frame,"Called off.",false);
        return "Understood. I'm bringing the guards home.";
    }

    private String startCover(int slot,int frame,boolean requested,boolean whisper) {
        if (retreat==null) return "Retreat cover needs defensive play.";
        if (covering()) return "My rearguard is already deployed.";
        if (returning!=null) return "My troops are still regrouping.";
        String line=retreat.start(slot,frame,requested,whisper);
        if (!covering()) return line;
        if (escorting()) expansion.yieldToRetreat(frame,whisper);
        if (joint!=null) {
            cancelPlan(frame,whisper ? "Change of plan." : "Covering a withdrawal.",false);
            returningHandles.removeAll(retreat.active().guards);
            if (returningHandles.isEmpty()) returning=null;
        } else if (sortie!=null) endSortie(frame);
        if (!directive.equals("regroup")) directive="auto";
        breakAt=0;
        launched=attacking=majorPush=breakingStalemate=false;
        return line;
    }

    private void stopCover(int frame,String why,boolean notify) {
        returningHandles.addAll(retreat.active().guards);
        returning=retreat.end(frame,why,notify);
        nextSortie=frame+720;
    }

    private void updateRetreat(int frame) {
        if (!covering() && !retreat.hasGuest()) return;
        for (var f:army) if (raid==null || !raid.squad().contains(f.handle))
            retreat.own(f.handle,f.pos.x,f.pos.y,f.ranged);
        boolean homeRaid=distress!=null || raiders.stream().anyMatch(e->
                nexuses.stream().anyMatch(n->n.near(e.pos,18)));
        retreat.finish(homeRaid);
        if (covering()) {
            String reason=retreat.update(frame);
            if (reason!=null) stopCover(frame,reason,true);
        } else if (!homeRaid && !directive.equals("regroup") && returning==null) {
            for (int seat:new int[]{(center+5)%6,(center+1)%6}) {
                if (retreat.guest(seat)) startCover(seat,frame,false,false);
                if (covering()) break;
            }
        }
    }

    private final ChkFile scenario;
    private AllyContainment containment;
    private final AllyProgress progress=new AllyProgress();
    private AllyRaid raid;
    private final List<Miner> miners=new ArrayList<>();
    private record Miner(int owner,Point pos,int handle) {}
    private String raidCall;
    private int nextRaid=12*AllyIntel.MINUTE, nextEconomyNote;
    private int lastEconomyOwner=-1;
    private AllyContainment.Level lastLevel;
    private boolean lastRecovery;
    private int lastSites;

    void enableContainment() {
        if (style==AllyStyle.DEFENSE && containment==null) containment=new AllyContainment(scenario);
    }
    AllyContainment containment() { return containment; }
    AllyRaid raid() { return raid; }
    String takeRaidCall() {
        String line=raidCall;
        raidCall=null;
        return line;
    }
    String economyContext() {
        if (containment==null) return "";
        var threat=containment.threat();
        String status=(threat==null ? "no fresh mining evidence" : threat.context())+progress.context();
        if (raid==null) return ", enemy economy estimate="+status+", no active economic raid";
        var t=raid.target();
        return ", enemy economy estimate="+status+", limited worker raid at "+t.x()/32+","+t.y()/32+
                (raid.returning() ? " returning ("+raid.reason()+")" : raid.arrived() ? " on site" : " en route");
    }

    private void economyReport(int frame) {
        var threat=containment.threat();
        int owner=threat==null ? -1 : threat.owner();
        var level=threat==null ? AllyContainment.Level.BALANCED : threat.level();
        int sites=threat==null ? 0 : threat.sites();
        boolean recovery=threat!=null && threat.recovery();
        if (owner==lastEconomyOwner && level==lastLevel && sites==lastSites && recovery==lastRecovery) return;
        System.out.printf("CONTAINMENT frame=%d owner=%d level=%s sites=%d recovery=%s%n",frame,owner,level,sites,recovery);
        // A newly critical opponent gets a review even if the last quiet scan
        // found no candidate. The per-team and per-opponent offer limits still apply.
        if (discuss && level==AllyContainment.Level.CRITICAL && (level!=lastLevel || owner!=lastEconomyOwner))
            nextDiscussion=frame;
        if (level!=AllyContainment.Level.BALANCED && frame>=nextEconomyNote && raid==null && !progress.holdRaids()
                && !breakingStalemate && directive.equals("auto") && !attacking
                && alarm==null && !underAttack() && joint==null && lead==null && !recentWarning(frame)
                && (owner!=lastEconomyOwner || level!=lastLevel)) {
            raidCall="Scouted "+threat.evidence()+". "+(threat.critical() ? "We should hit together."
                    : level==AllyContainment.Level.GROWING ? "Watching their mining." : "Looking for an open mine.");
            nextEconomyNote=frame+3*AllyIntel.MINUTE;
        }
        lastEconomyOwner=owner;
        lastLevel=level;
        lastSites=sites;
        lastRecovery=recovery;
    }

    private String interruptRaid(int frame) {
        if (underAttack() || alarm!=null || pressure>0 || recentWarning(frame) || called || distress!=null) return "pressure";
        if (!directive.equals("auto") || flank!=0 || detectionRequested || joint!=null || lead!=null && raid==null || returning!=null
                || covering() || escorting() || posts.active() || sortie!=null || attacking || breakAt!=0 || breakingStalemate)
            return "orders";
        return null;
    }

    private boolean councilDue(int frame) {
        if (!discuss || lead!=null || participants==0 || frame<nextDiscussion || containment==null
                || !directive.equals("auto") || frame<10*AllyIntel.MINUTE) return false;
        var enemy=containment.threat();
        return enemy!=null && enemy.critical() && intel.mayOffer(enemy.owner(),frame);
    }

    private void tryRaid(int frame,AllyContainment.Target t) {
        if (t==null || army.size()<18 || frame<nextRaid || progress.holdRaids() || interruptRaid(frame)!=null) return;
        // A fresh critical sighting gets the first chance at a coordinated response.
        if (councilDue(frame)) return;
        Point goal=new Point(t.x(),t.y());
        var available=army.stream().filter(f->!engaged(f))
                .sorted(Comparator.comparingInt(f->f.pos.distance(goal))).toList();
        var squad=new LinkedHashSet<Integer>();
        if (t.airSafe()) for (var f:available) {
            if (f.unit.getUnitId()==PROTOSS_SCOUT && recon.safeRoute(frame,f.pos.x,f.pos.y,t.x(),t.y()))
                squad.add(f.handle);
            if (squad.size()==4) break;
        }
        boolean air=squad.size()==4;
        if (!air) {
            // A ground crossing of more than two thirds of the map exposes the
            // column to unsighted armies for too long. Leave distant lines to Scouts.
            if (!t.groundSafe() || !goal.near(rallies[1],170)) return;
            squad.clear();
            for (var f:available) {
                if (f.unit.getUnitId()!=PROTOSS_SCOUT) squad.add(f.handle);
                if (squad.size()==6) break;
            }
            if (squad.size()<6) return;
        }
        raid=new AllyRaid(t,squad,air,frame,army.size()-squad.size());
        raidCall="Sending "+squad.size()+" to the mine at "+t.x()/32+","+t.y()/32+". Quick raid, then home.";
    }

    private void updateRaid(Game sim,int frame) {
        progress.observe(sim,center,alliedColumn.size(),underAttack() || alarm!=null);
        economyReport(frame);
        if (raid==null && interruptRaid(frame)==null) {
            String note=progress.notice(frame);
            if (note!=null) raidCall=note;
            tryRaid(frame,containment.target());
        }
        if (raid==null) return;
        var t=raid.target();
        Point goal=new Point(t.x(),t.y());
        int count=0, near=0, closest=Integer.MAX_VALUE;
        for (var f:army) if (raid.squad().contains(f.handle)) {
            count++;
            if (f.pos.near(goal,10)) near++;
            closest=Math.min(closest,f.pos.distance(goal));
        }
        if (!raid.returning()) {
            String interrupt=interruptRaid(frame);
            if (interrupt==null && army.size()-count<12) interrupt="reserve";
            // Only keep an attack order if the same worker is still visible inside the objective.
            int worker=0, best=Integer.MAX_VALUE;
            for (var m:miners) if (m.owner==t.owner() && m.pos.near(goal,8)) {
                if (m.handle==raid.focus()) { worker=m.handle; break; }
                int d=m.pos.distance(goal);
                if (d<best) { best=d; worker=m.handle; }
            }
            boolean clear=(sim.getMap().getTileFlagsAtPosition(t.x(),t.y()) & (1<<center))==0;
            raid.update(frame,count,near,(int)Math.sqrt(closest),interrupt,
                    containment.target(t.owner(),t.x(),t.y()),clear,worker);
            if (raid.returning() && interrupt==null && count>0)
                raidCall="Pulling back from "+t.x()/32+","+t.y()/32+". "+count+" still with me.";
        }
        if (!raid.returning()) return;
        int back=0;
        for (var f:army) if (raid.squad().contains(f.handle)) {
            if (f.pos.near(rallies[1],10)) raid.release(f.handle);
            if (raid.released(f.handle)) back++;
        }
        if (raid.finished(frame,count,back)) {
            raid=null;
            nextRaid=frame+3*AllyIntel.MINUTE;
        }
    }

    private void raidOrders(int frame,List<Fighter> free,Map<Mission,ArrayList<Fighter>> orders) {
        var t=raid.target();
        Point goal=new Point(t.x(),t.y());
        Mission move=new Mission(raid.returning() ? rallies[1] : goal,0,true,true);
        Mission focus=null;
        if (!raid.returning() && raid.arrived()) for (var m:miners) if (m.handle==raid.focus())
            focus=new Mission(m.pos,m.handle,false);
        for (var it=free.iterator();it.hasNext();) {
            var f=it.next();
            if (!raid.squad().contains(f.handle)) continue;
            if (raid.released(f.handle)) continue;
            it.remove();
            var task=focus!=null && f.pos.near(goal,12) ? focus : move;
            var last=sent.get(f.handle);
            if (last==null || task.handle!=last.mission.handle || frame-last.frame>=120
                    || task.withdraw && (!last.mission.withdraw || !task.pos.equals(last.mission.pos)))
                orders.computeIfAbsent(task,k->new ArrayList<>()).add(f);
        }
    }

    private boolean discuss, offeredLead;
    private AllyOperation joint;
    private int nextDiscussion, participants;
    private boolean simulatedTeam;
    private AllyMarch returning;
    private ReplayPositionCommand operationPing;
    ReplayPositionCommand takeOperationPing() {
        var point=operationPing;
        operationPing=null;
        return point;
    }
    private final Set<Integer> returningHandles=new HashSet<>();

    void enableDiscussion() { listenForPosts=true; discuss=style==AllyStyle.DEFENSE; }
    void simulateDiscussion() { enableDiscussion(); simulatedTeam=true; }
    int proposalId() { return joint==null ? 0 : joint.id; }
    int launchTicket() { return joint==null ? 0 : joint.ticket(); }
    boolean reserved() { return lead!=null || raid!=null || escorting() || covering() || returning!=null || joint!=null && (preparing() || joint.committed()); }
    void timingSent(int frame,boolean sent) {
        if (lead!=null && lead.needsTiming()) {
            lead.timingSent(sent);
            if (sent) operationPing=new ReplayPositionCommand(lead.target.x(),lead.target.y());
            return;
        }
        if (joint==null || !joint.needsTiming()) return;
        if (sent) {
            joint.timingSent();
            operationPing=new ReplayPositionCommand(joint.target.x(),joint.target.y());
        }
        else cancelPlan(frame,"Couldn't send the timing.",false);
    }
    boolean preparing() { return directive.equals("prepare") || lead!=null && !lead.paused() && !lead.scout() && !lead.committed(); }

    private int flankMask(LiveGame live,Game sim) {
        if (simulatedTeam) return 6; // Benchmarks replace the two human seats with computers.
        return (AllyRadio.ally(live,sim,(center+5)%6) ? 2 : 0)
                | (AllyRadio.ally(live,sim,(center+1)%6) ? 4 : 0);
    }

    private String location(AllyIntel.Threat t) {
        return sector(new Point(t.x(),t.y()))+" ("+t.tile()+")";
    }

    // Called after the scan. A failed send must not silently put the team on hold.
    boolean propose(Game sim,int frame,java.util.function.Predicate<String> send) {
        if (!discuss || lead!=null || raid!=null || participants==0 || escorting() || covering() || returning!=null || frame!=nextScan-24 || recentWarning(frame) || frame<nextDiscussion || joint!=null || frame<10*AllyIntel.MINUTE
                || !directive.equals("auto") || attacking || sortie!=null || breakingStalemate || breakAt!=0
                || underAttack() || alarm!=null || distress!=null || pushCall!=null || army.size()<14) return false;
        nextDiscussion=frame+120;
        var target=intel.strongest(frame,starts[center].x,starts[center].y);
        var economy=containment==null ? null : containment.threat();
        if (economy!=null && economy.critical() && intel.mayOffer(economy.owner(),frame)) {
            var urgent=new AllyIntel.Threat(economy.owner(),economy.race(),economy.x(),economy.y(),economy.evidence(),0);
            if (intel.stillKnown(urgent)) target=urgent;
        }
        if (target==null) return false;
        int defenders=nearbyEnemies(target);
        if (defenders>army.size()) return false;
        var route=new AllyRoutes(center);
        if (!route.plan(sim,starts[center].x,starts[center].y,target.x(),target.y())) return false;
        Point rendezvous=new Point(route.rallyX(),route.rallyY());
        if (rendezvous.near(new Point(target.x(),target.y()),16)
                || raiders.stream().anyMatch(r->r.pos.near(rendezvous,14))) return false;
        var offer=new AllyOperation(frame,target,route,center,participants);
        String question="Saw "+target.evidence()+". Hit "+location(target)+" together?";
        if (question.length()>78) question="Saw "+target.evidence()+". Team up at "+target.tile()+"?";
        if (!send.test(question) || !send.test(offer.roles())) return false;
        joint=offer;
        raidCall=null;
        intel.announced(target,frame);
        return true;
    }

    private int nearbyEnemies(AllyIntel.Threat target) {
        Point p=new Point(target.x(),target.y());
        int count=0;
        for (var r:raiders) if (r.pos.near(p,22)) count++;
        return count;
    }

    private static int strikeSize(int n,int limit) {
        return Math.min(limit,n-Math.min(8,n/2));
    }

    private String discussion() {
        if (joint==null) return "counterplan=none";
        var t=joint.target;
        return joint.status()+", target "+t.race()+" base at "+location(t)
                +", reason for proposing this opponent=we saw "+t.evidence()+" across the map"
                +", "+nearbyEnemies(t)+" visible enemy fighters within 22 tiles"
                +", "+army.size()+" total fighters, "+joint.squad().size()+" assigned";
    }

    // Only the radio knows the actual sender's flank and the ticket at message time.
    // Agreement, individual readiness and a launch order are separate actions.
    String operationOrder(int seat,String action,int frame,int ticket) {
        if (joint==null || !joint.includes(seat)) return null;
        switch (action) {
            case "attack" -> {
                String answer=joint.go(ticket);
                if (joint.committed()) directive="attack";
                return answer;
            }
            case "delay","ready","prepare" -> {
                if (joint.committed()) {
                    if (!action.equals("delay")) return "We're already committed.";
                    cancelPlan(frame,"A flank needs time.",true);
                    return "Holding. I'll bring the strike force back.";
                }
                if (!preparing()) prepareOffensive();
                if (action.equals("prepare")) return "Rally at "+joint.rally()+". Tell me when each flank is ready.";
                return joint.signal(seat,action.equals("ready"),frame);
            }
            default -> { return null; }
        }
    }

    void expirePlan(int frame) {
        if (lead!=null && frame>=lead.expires)
            cancelLead(frame,lead.scout() ? "No scout confirmation in time." : "Plan timed out.");
        if (joint!=null && joint.expired(frame))
            cancelPlan(frame,"Plan timed out.",false);
    }

    private void cancelPlan(int frame,String why,boolean veto) {
        boolean active=preparing() || joint.committed();
        if (active && !joint.squad().isEmpty()) {
            returning=joint.recall(frame,why);
            returningHandles.addAll(joint.squad());
        }
        joint=null;
        operationPing=null;
        directive=veto ? "regroup" : "auto";
        attacking=launched=warned=majorPush=breakingStalemate=false;
        sortie=front=null;
        nextSortie=frame+720;
        breakAt=0;
        pushCall=active ? why+" Regrouping at home." : null;
    }

    private void updatePlan(int frame,Game sim) {
        if (joint==null) return;
        expirePlan(frame);
        if (joint==null) return;
        String reason=null;
        if (!intel.stillKnown(joint.target)) reason="Target no longer confirmed.";
        else if (joint.mask!=participants) reason="Team changed.";
        else if (underAttack() || alarm!=null || distress!=null) reason="Our bases need help.";
        else {
            for (var f:army) joint.observe(0,f.handle,f.pos.x,f.pos.y,
                    f.unit.getUnitId()==PROTOSS_SCOUT,AllyRoutes.speed(sim,f.unit));
            reason=joint.update(frame);
        }
        if (reason!=null) { cancelPlan(frame,reason,false); return; }
        if (joint.notice!=null) {
            pushCall=joint.notice;
            joint.notice=null;
        }
    }

    // A teammate follows our column voluntarily. This is separate from the
    // all-flank agreement and never fakes a readiness vote on either flank.
    private AllyLead lead;
    private int leadSerial;
    int leadIdentity() { return lead==null ? 0 : lead.identity; }
    int leadEpoch() { return leadSerial; }
    int leadVersion() { return lead==null ? 0 : lead.id; }
    AllyIntel.Threat leadTarget() { return lead==null ? null : lead.target; }
    AllyIntel.Threat proposedTarget() { return joint==null ? null : joint.target; }
    String leadStatus() { return lead==null ? "lead=none" : lead.status(); }
    boolean needsScout() { return lead!=null && lead.scout() && !lead.paused() && lead.observer==0; }

    private AllyIntel.Threat unexploredStart() {
        Point choice=null;
        for (int offset:new int[]{3,2,4}) {
            Point point=starts[(center+offset)%6];
            if (choice==null || visited.get(point)<visited.get(choice)) choice=point;
        }
        return new AllyIntel.Threat(-1,"unknown",choice.x,choice.y,"scout",0);
    }

    private String leadHold() {
        if (covering()) return "Covering a retreat.";
        if (escorting()) return "On escort duty.";
        if (returning!=null) return "Regrouping.";
        if (raid!=null) return "Finishing a raid.";
        if (underAttack() || alarm!=null || distress!=null || warning!=null) return "Defending our bases.";
        if (!lead.scout() && !lead.moving()) {
            var rally=new Point(lead.route.rallyX(),lead.route.rallyY());
            if (raiders.stream().anyMatch(r->r.pos.near(rally,14))) return "Rally under threat.";
        }
        return null;
    }

    String leadOrder(Game sim,int seat,String action,AllyIntel.Threat target,int frame) {
        if (!discuss || seat<1 || seat>2) return "No separate squad available.";
        if (joint!=null && (joint.committed() || preparing())) return "We're on a joint plan. Regroup first?";
        boolean scout=action.equals("scout"), wait=action.equals("wait"), go=action.equals("go");
        if (!scout && !wait && !go && !action.equals("plan")) throw new IllegalArgumentException(action);
        expirePlan(frame);
        if (wait && lead==null) return "No active push to hold.";
        if (scout && target==null) target=unexploredStart();
        if (wait || target==null) target=leadTarget();
        if (target==null) return "Which target? Mark it and I'll check.";
        if (target.x()<0 || target.y()<0 || target.x()>=sim.getMap().getWidth()*32
                || target.y()>=sim.getMap().getHeight()*32) return "That mark is off the map.";
        scout|=target.owner()<0;
        if (!scout && !enemy(sim,target.owner())) return "I need an enemy target.";
        boolean change=lead==null || lead.scout()!=scout || lead.target.owner()!=target.owner()
                || lead.target.x()!=target.x() || lead.target.y()!=target.y();
        if (change) {
            if (lead!=null && lead.committed()) return "I'm already leading a push. Regroup first?";
            AllyRoutes route=null;
            if (!scout) {
                route=new AllyRoutes(center);
                if (!route.plan(sim,starts[center].x,starts[center].y,target.x(),target.y())
                        || new Point(route.rallyX(),route.rallyY()).near(new Point(target.x(),target.y()),16))
                    return "I can't find a safe ground rally for "+target.tile()+".";
            }
            if (joint!=null) cancelPlan(frame,"Taking the lead.",false);
            sortie=front=null;
            attacking=launched=warned=majorPush=breakingStalemate=false;
            breakAt=0;
            directive="auto";
            operationPing=null;
            pushCall=null;
            lead=new AllyLead(++leadSerial,seat,frame,target,route);
        } else if (!go && lead.moving()) {
            recallLead(frame);
        }
        String hold=leadHold();
        if (hold!=null) {
            pauseLead(frame,hold);
            var note=lead.takeNotice();
            return note!=null ? note : hold+" Keeping "+target.tile()+" on hold.";
        }
        if (lead.paused()) return "Still regrouping. I'll call when clear.";
        if (scout) {
            if (lead.observer!=0) return "Already scouting "+target.tile()+".";
            return "I'll check "+target.tile()+" when an Observer is free. Holding fire.";
        }
        if (!lead.committed()) operationPing=new ReplayPositionCommand(lead.route.rallyX(),lead.route.rallyY());
        String reply=lead.order(frame,go);
        if (go && !lead.committed() && army.size()<AllyLead.MIN+AllyLead.RESERVE)
            return "I'll lead on "+target.tile()+" once I can spare "+AllyLead.MIN+". Wait for my call.";
        return reply;
    }

    private boolean enemy(Game sim,int owner) {
        var players=sim.getPlayerTable();
        return owner>=0 && owner<6 && players.getPlayer(owner)!=null && !players.requirePlayer(owner).isFinished()
                && players.requirePlayer(owner).getTeam()!=players.requirePlayer(center).getTeam()
                && players.requirePlayerRelations().getAlliance(center,owner)==PlayerRelations.ENEMY;
    }

    private void recallLead(int frame) {
        if (lead.squad().isEmpty()) return;
        returningHandles.addAll(lead.squad());
        if (covering()) returningHandles.removeAll(retreat.active().guards);
        if (!returningHandles.isEmpty() && returning==null) returning=new AllyMarch(frame);
    }

    private void pauseLead(int frame,String why) {
        if (lead.moving()) recallLead(frame);
        // A delayed reply to the former plan cannot launch the resumed one.
        if (!lead.paused()) lead.id=++leadSerial;
        lead.pause(frame,why);
        operationPing=null;
        attacking=false;
        front=null;
    }

    private void cancelLead(int frame,String reason) {
        recallLead(frame);
        lead=null;
        operationPing=null;
        attacking=false;
        front=null;
        nextSortie=frame+720;
        pushCall=reason==null || returning==null ? reason : reason+" Regrouping at home.";
    }

    // Only the current scan can invalidate a site by sight. Never consult a
    // remembered unit through the pool to find out what happened under fog.
    private void updateLead(LiveGame live,Game sim,int frame) {
        expirePlan(frame);
        if (lead==null) return;
        var t=lead.target;
        Point goal=new Point(t.x(),t.y());
        boolean visible=(sim.getMap().getTileFlagsAtPosition(goal.x,goal.y)&(1<<center))==0;
        if ((participants&(1<<lead.seat))==0) { cancelLead(frame,"Teammate left."); return; }
        if (!lead.scout() && (!enemy(sim,t.owner()) || visible && contacts.stream().noneMatch(c->
                c.owner==t.owner() && c.building && !c.air && c.pos.near(goal,1)))) {
            cancelLead(frame,"Target gone at "+t.tile()+".");
            return;
        }
        String hold=leadHold();
        boolean paused=lead.paused();
        if (hold!=null) pauseLead(frame,hold);
        else if (lead.resume(frame)) {
            if (paused) lead.id=++leadSerial;
            if (lead.scout()) {
                if (scoutLead(live,sim,frame,goal,visible)) return;
            } else {
                for (var f:army) lead.observe(f.handle,f.pos.x,f.pos.y,
                        f.unit.getUnitId()==PROTOSS_SCOUT,AllyRoutes.speed(sim,f.unit));
                String reason=lead.update(frame);
                if (reason!=null) { cancelLead(frame,reason); return; }
            }
        }
        String note=lead.takeNotice();
        if (note!=null) pushCall=note;
    }

    // A bare map mark is only a reconnaissance request. A sighted depot can
    // become a proposal, but a fresh launch decision must follow the report.
    private boolean scoutLead(LiveGame live,Game sim,int frame,Point goal,boolean visible) {
        for (var c:contacts) {
            if (!c.building || c.air || !c.pos.near(goal,12)) continue;
            String race=switch (c.type) {
                case PROTOSS_NEXUS -> "Protoss";
                case TERRAN_COMMAND_CENTER -> "Terran";
                case ZERG_HATCHERY,ZERG_LAIR,ZERG_HIVE -> "Zerg";
                default -> null;
            };
            if (race==null) continue;
            var found=new AllyIntel.Threat(c.owner,race,c.pos.x,c.pos.y,"scouted depot",2);
            int seat=lead.seat;
            cancelLead(frame,null);
            String reply=leadOrder(sim,seat,"plan",found,frame);
            pushCall=lead==null ? reply : "Found "+race+" at "+found.tile()+". Rally "+lead.rally()+". Waiting for your go.";
            return true;
        }
        if (visible) {
            cancelLead(frame,"No confirmed depot at "+lead.target.tile()+". Holding fire.");
            return true;
        }
        if (observers.size()<=((detectionRequested || counters.detection()) ? 1 : 0)) {
            lead.observer=0;
            return false;
        }
        observers.sort(Comparator.comparingInt(f->f.handle==lead.observer ? -1 : f.pos.distance(goal)));
        for (var it=observers.iterator();it.hasNext();) {
            var eye=it.next();
            var post=toward(goal,eye.pos,6);
            if (!recon.safeRoute(frame,eye.pos.x,eye.pos.y,post.x,post.y)) continue;
            it.remove();
            if (moveSupport(live,sim,eye,post,frame)) {
                observations++;
                if (lead.observer!=eye.handle) pushCall="Observer en route to "+lead.target.tile()+".";
                lead.observer=eye.handle;
            }
            return false;
        }
        cancelLead(frame,"Known detectors block my scout route. Holding fire.");
        return true;
    }

    private int dangerUntil, storms, observations, nextStorm;

    boolean underAttack() { return dangerUntil>0 && nextScan-24 < dangerUntil; }
    int stormsOrdered() { return storms; }
    int observerMoves() { return observations; }
    void prioritizeDetection(boolean requested) { detectionRequested=requested; }

    /** Stage a reserve, but leave the decision to launch to our teammates. */
    void prepareOffensive() {
        if (lead!=null) {
            if (!lead.committed()) lead.order(nextScan-24,false);
            return;
        }
        if (joint!=null && (joint.committed() || preparing())) return;
        attacking=launched=breakingStalemate=majorPush=false;
        breakAt=0;
        front=sortie=null;
        directive = "prepare";
        if (joint!=null) {
            joint.stage(nextScan-24);
            operationPing=new ReplayPositionCommand(joint.route.rallyX(),joint.route.rallyY());
        }
        warned = false;
        pushCall = null;
    }

    String takePushCall() {
        String text = pushCall;
        pushCall = null;
        return text;
    }

    private String sector(Point p) {
        if (p == null) return "enemy territory";
        String ns = p.y < 2920 ? "north" : p.y > 4270 ? "south" : "";
        String ew = p.x < 2800 ? "west" : p.x > 5392 ? "east" : "";
        return ns.isEmpty() && ew.isEmpty() ? "the middle" : ns+ew;
    }

    // Tell the team before crossing the normal threshold, then confirm the actual destination.
    private void coordinate(int frame, int n, int reserve, Point destination) {
        if (n <= 8 || directive.equals("regroup")) { warned = launched = false; return; }
        if (launched || frame < nextCall || distress != null) return;
        if (attacking && reserve < n && destination != null) {
            pushCall = "Moving out! Pushing " + sector(destination) + " with " + (n-reserve) + ".";
            launched = true;
            nextCall = frame + 24*60;
        } else if (!warned && !attacking && n >= PUSH_SIZE-4 && n < PUSH_SIZE) {
            pushCall = "Get ready! " + n + "/" + PUSH_SIZE + " fighters. Planning a push toward " + sector(destination) + ".";
            warned = true;
        }
    }

    /** Optional team decisions. Real-time threat detection stays active in every mode. */
    void direct(String action) {
        if (!Set.of("attack","regroup","auto").contains(action)) throw new IllegalArgumentException(action);
        if (lead!=null) {
            if (action.equals("attack")) {
                pushCall=lead.order(nextScan-24,true);
                return;
            }
            cancelLead(nextScan-24,null);
        }
        if (joint!=null) {
            if (action.equals("attack")) {
                pushCall=joint.go(launchTicket());
                if (joint.committed()) directive="attack";
            } else cancelPlan(nextScan-24,"Push called off.",action.equals("regroup"));
            return;
        }
        majorPush = action.equals("attack") && (directive.equals("prepare") || majorPush);
        if (directive.equals("prepare")) { warned=false; pushCall=null; }
        directive = action;
        if (!action.equals("attack")) { attacking = false; sortie = front = null; launched=false; }
        if (action.equals("regroup")) { breakingStalemate=false; breakAt=0; }
    }

    String situation() {
        String mode = alarm != null ? "responding" : attacking ? "attacking" : directive.equals("prepare") ? "staging" : scout!=0 ? "scouting" :
                style==AllyStyle.DEFENSE ? "covering bases" : "assembling";
        Point target = alarm != null ? alarm.pos : attacking ? front : null;
        return mode + (target==null ? "" : " at " + target.x/32 + "," + target.y/32)
                + ", pressure=" + pressure + ", known structures=" + buildings.size()
                + ", guard=" + flank + ", order=" + directive + ", " + discussion()+", "+leadStatus()+warningContext()+counters.context()+economyContext();
    }
    private Point search, front;
    private int searchSince;
    private Contact alarm;

    public AllyTactics(ChkFile map) { this(map,AllyStyle.FULL); }

    AllyTactics(ChkFile map, AllyStyle style) { this(map,style,true); }

    // The comparison fixture disables only the rearguard, with the same defensive policy.
    AllyTactics(ChkFile map, AllyStyle style,boolean enablesRetreats) {
        scenario=map;
        this.style = style;
        recon=new AllyRecon(map);
        posts=new AllyPosts(map,recon);
        center = AllyStarts.center(map);
        watch=new AllyWatch(center);
        expansion=style==AllyStyle.DEFENSE ? new AllyExpansion(map,center) : null;
        retreat=enablesRetreats && style==AllyStyle.DEFENSE ? new AllyRetreat(map,center) : null;
        rallies = center == 1
                ? new Point[]{tile(74,46),tile(32,121),tile(74,198)}
                : new Point[]{tile(38,86),tile(130,38),tile(218,86)};
        for (var marker : map.getUnits()) {
            if (marker.getUnitId() == SPECIAL_START_LOCATION)
                starts[marker.getOwner()] = new Point(marker.getX(), marker.getY());
        }
        // Public start markers and mineral sites only. Never associate enemy players with markers.
        for (var start : starts) if (!start.equals(starts[center])) visited.put(start, -1);
        for (var start : starts) visited.put(natural(start), 0);
        if (center == 0) {
            for (int[] xy : new int[][]{{62,25},{194,25},{52,121},{204,121},{62,218},{194,218},
                    {16,16},{240,16},{14,124},{242,124},{17,223},{239,223},{88,126},{168,126}})
                visited.put(tile(xy[0],xy[1]),0);
        }
    }

    private static Point tile(int x, int y) { return new Point(32*x,32*y); }
    private Point natural(Point start) {
        return start.shift(start.x < 128*32 ? 28 : -28, center == 1 ? 20 : 22);
    }

    /** -1 and +1 request the first or second human flank. Zero restores our main rally. */
    public void guard(int flank) {
        if (flank < -1 || flank > 1) throw new IllegalArgumentException("Expected -1, 0 or 1");
        this.flank = flank;
    }

    // The host resolves the accepted suggestion to the current ally's seat.
    // This counts assignments only. The replay measures physical arrivals.
    void learnedPatrol(int side) {
        if (side < -1 || side > 1) throw new IllegalArgumentException("Expected -1, 0 or 1");
        if (side!=learnedSide) patrolGuards.clear();
        learnedSide=side;
    }

    boolean extraPatrol() { return !patrolGuards.isEmpty(); }

    // The replay evaluator uses this same read-only observation pass, without issuing any orders.
    void scan(Game sim,int frame) {
        observe(sim,frame);
        checkDistress(frame);
        warning=watch.finish(frame,distress!=null);
        if (warning!=null) {
            lastWarning=warning;
            warningFrame=frame;
        }
    }

    public void tick(LiveGame live, Game sim) {
        int frame = sim.getCurrentFrame();
        if (frame < nextScan || live.isPaused() || live.isLocalObserver() || live.getLocalPlayer() != center) return;
        nextScan = frame + 24;
        if (discuss) participants=flankMask(live,sim);
        if (joint!=null) joint.beginScan();
        if (retreat!=null) {
            retreat.begin(sim,frame);
            for (int slot:new int[]{(center+5)%6,(center+1)%6})
                if (AllyRadio.ally(live,sim,slot)) retreat.player(slot,live.getPlayerId(slot));
        }
        scan(sim,frame);
        boolean ranged = army.stream().anyMatch(Fighter::ranged);
        if (lead!=null || !army.isEmpty() || !observers.isEmpty() || !templars.isEmpty()) assessThreats(frame,ranged);
        // Even a force with no ground troops or no anti-air still needs emergency production.
        for (var enemy:raiders) for (Point home:homes)
            if (home.near(enemy.pos,18)) dangerUntil=frame+120;
        if (listenForPosts) {
            posts.refresh(live,sim,frame,underAttack() || alarm!=null && pressure>=4);
            if (posts.active()) deployPosts(live,sim,frame);
        }
        if (expansion!=null) updateExpansion(live,sim,frame);
        if (retreat!=null) updateRetreat(frame);
        updatePlan(frame,sim);
        if (containment!=null) updateRaid(sim,frame);
        if (lead!=null) updateLead(live,sim,frame);
        if (army.isEmpty()) { returning=null; returningHandles.clear(); }
        Point requested = starts[Math.floorMod(center+flank,6)];
        boolean forward = flank != 0 && homes.contains(requested);
        Point rally = forward ? rallies[flank+1] : frame < 5300 ? rallies[1] : natural(starts[center]).shift(0,4);
        if (!observers.isEmpty() || !templars.isEmpty()) support(live,sim,frame,rally);
        if (army.isEmpty()) {
            patrolGuards.clear();
            attacking = warned = launched = false;
            if (sortie!=null) endSortie(frame);
            scout = 0;
            return;
        }
        boolean reviewFirst=councilDue(frame) && !breakingStalemate && breakAt==0;
        if (lead!=null || raid!=null || reviewFirst || escorting() || covering() || joint!=null || returning!=null
                || directive.equals("prepare") || majorPush || style==AllyStyle.DEFENSE && !breakStalemate(sim,frame)) {
            defendTeam(frame,ranged,rally,forward,live,sim);
            return;
        }
        Contact goal = objective(ranged);
        patrolGuards.clear();
        int n = army.size();
        if (!attacking && n >= PUSH_SIZE && pressure <= n/4) attacking = true;
        if (n <= 8) attacking = false;
        // Once replacements are unaffordable, keep the last group to cover
        // the team. A teammate can still request a final push.
        boolean depleted = breakingStalemate && frame-lastMining>=1440
                && sim.getPlayerTable().requirePlayer(center).getMinerals()<600;
        if (depleted && pressure==0) attacking=n>=12;
        if (directive.equals("regroup")) attacking = false;
        if (directive.equals("attack") && pressure==0) attacking = true;
        int reserve = attacking ? Math.min(4, n/5) : n;
        if (attacking && countering && n>=12) reserve=Math.max(6,n/4);
        if (attacking && depleted && !directive.equals("attack")) reserve=Math.max(reserve,8);
        if (alarm != null) {
            reserve = Math.max(reserve, Math.min(n, 2+pressure*2));
            if (!attacking || pressure >= n/2) reserve = n;
        }

        // Send a single early scout. A requested human guard takes the first Zealot instead.
        Fighter explorer = null;
        if (!attacking && !depleted && !directive.equals("regroup") && alarm == null && goal == null && n > (forward ? 1 : 0)) {
            for (var u : army) if (u.handle == scout) explorer = u;
            if (explorer == null) explorer = army.getFirst();
            scout = explorer.handle;
        } else scout = 0;
        if (goal == null && (attacking || explorer != null)) {
            Point origin = explorer == null ? (front == null ? rally : front) : explorer.pos;
            if (search == null || visited.get(search) == frame || frame-searchSince > 3800) {
                if (search != null) visited.put(search,frame);
                search = nextSite(origin,frame);
                searchSince = frame;
            }
        }
        Point destination = goal == null ? search : goal.pos;
        coordinate(frame,n,reserve,destination);
        if (goal != null) { front = goal.pos; search = null; }
        if (attacking && destination != null) front = destination;

        Point sweep = null;
        // Retain two complete combat groups plus four defenders after detaching ten.
        if (attacking && goal == null && alarm == null && n >= 38 && frame-lastBuilding >= 1440)
            sweep = sweepSite(sim,frame);
        Point defend = alarm == null ? rally : alarm.pos;
        // Keep the closest replacements near home. Leave committed units on their objective.
        army.sort(Comparator.comparingInt(u -> u.pos.distance(defend)
                + (alarm != null && alarm.air && !u.ranged ? 200_000_000 : 0)
                + (alarm == null && goal != null && goal.air && u.ranged ? 200_000_000 : 0)));
        var orders = new LinkedHashMap<Mission,ArrayList<Fighter>>();
        int searchParty = 10;
        for (var u : army) {
            Mission task;
            if (u == explorer) task = new Mission(search,0,false);
            else if (reserve-- > 0) {
                task = alarm != null && (!alarm.air || u.ranged)
                        ? attack(alarm,frame) : new Mission(rally,0,true);
            } else if (sweep != null && searchParty-- > 0) task = new Mission(sweep,0,false);
            else if (goal != null && (!goal.air || u.ranged)) task = attack(goal,frame);
            else task = new Mission(destination,0,false);
            if (task.pos != null && needsOrder(u,task,frame))
                orders.computeIfAbsent(task,k -> new ArrayList<>()).add(u);
        }
        submit(live,orders,frame);
        if (frame >= nextReport) {
            System.out.printf("Tactics frame=%d army=%d guard=%d pressure=%d remembered=%d %s target=%s%n",
                    frame,n,flank,pressure,buildings.size(),attacking?"attack":explorer!=null?"scout":"assemble",
                    alarm != null ? defend : destination);
            nextReport = frame + 1200;
        }
    }

    static boolean readyToBreak(int quietFrames, int army) {
        return quietFrames >= 7143 && army>=12; // five quiet minutes at Fastest
    }

    // Measure income rather than assuming sole ownership of a line. Shared or
    // partially mined expansions need not add up to the nominal map total.
    // An ally can veto the change with regroup.
    private boolean breakStalemate(Game sim,int frame) {
        if (breakingStalemate) return true;
        var pt=sim.getPlayerTable();
        var scores=pt.getUnitAccounting().getScores();
        int combat=scores.getUnitsLost(center)+scores.getUnitsKilled(center)
                  +scores.getBuildingsLost(center)+scores.getBuildingsRazed(center);
        int gathered=pt.requirePlayer(center).getGatheredMinerals()-50;
        if (gathered!=previousMinerals) { previousMinerals=gathered; lastMining=frame; }
        if (combat!=previousScore || alarm!=null || pressure>0 || sortie!=null) lastAction=frame;
        previousScore=combat;
        if (!directive.equals("auto") || gathered<20000) {
            breakAt=0;
            countering=false;
            return false;
        }
        // Losing three entire reserve forces is a reason to challenge production
        // while we still have an army, even when the map has minerals left.
        int losses=scores.getDeaths(center,PROTOSS_ZEALOT)+scores.getDeaths(center,PROTOSS_DRAGOON)
                +scores.getDeaths(center,PROTOSS_SCOUT);
        int quiet=frame-Math.max(lastAction,lastMining);
        if (breakAt>0 && !countering && quiet<7143) breakAt=0;
        if (breakAt==0) {
            if (sortie!=null || pressure>=army.size()/2 || distress!=null) return false;
            countering=losses>=72 && army.size()>=PUSH_SIZE;
            if (!countering && !readyToBreak(quiet,army.size())) return false;
            breakAt=frame+720;
            pushCall=countering ? "Heavy losses. Counterpush in 30s if clear. Tell me if I should hold."
                    : "Mined out and quiet. Pushing in 30s unless you ask me to hold.";
            return false;
        }
        if (frame<breakAt || alarm!=null || pressure>0 || army.size()<12) return false;
        breakingStalemate=true;
        attacking=true;
        warned=true;
        launched=false;
        nextCall=0;
        return true;
    }

    // A real allied force engaging a visible enemy base can request support by moving out.
    // Count the local group, never scattered scouts or workers on their way to an expansion.
    private boolean alliedPush(Point target) {
        int near=0;
        for (Point ally:alliedColumn) if (ally.near(target,containment==null ? 22 : 12) && ++near>=6) return true;
        return false;
    }

    private void endSortie(int frame) {
        if (launched && distress==null) pushCall="Falling back to cover our bases.";
        sortie=null;
        front=null;
        attacking=launched=false;
        majorPush=false;
        directive="auto";
        nextSortie=frame+(containment==null ? 720 : 90*24);
    }

    private void defendTeam(int frame,boolean ranged,Point rally,boolean forward,LiveGame live,Game sim) {
        int n=army.size();
        boolean manual=directive.equals("attack");
        boolean staging=directive.equals("prepare");
        boolean holding=lead!=null || raid!=null || councilDue(frame) || escorting() || covering() || directive.equals("regroup") || staging || joint!=null || returning!=null;
        if (joint==null && staging && !warned && n>=PUSH_SIZE && !underAttack() && alarm==null && distress==null) {
            pushCall="Ready with "+n+" fighters. Waiting for your go-ahead.";
            warned=true;
        }
        if (pushCall==null && !offeredLead && !warned && !manual && !holding && breakAt==0 && n>=14 && alarm==null && distress==null) {
            pushCall="Covering our bases. I'll join a push or you can ask me to lead.";
            offeredLead=true;
            warned=true;
        }
        if (sortie==null && breakAt==0 && !holding && alarm==null && n>=(manual ? 5 : 14)
                && (manual || frame>=nextSortie)) {
            Contact goal=manual ? objective(ranged) : null;
            if (!manual) {
                for (Contact c:buildings.values()) {
                    if ((!c.air || ranged) && c.frame==frame && alliedPush(c.pos)) { goal=c; break; }
                }
            }
            if (manual || goal!=null) {
                sortie=goal!=null ? goal.pos : nextSite(rally,frame);
                sortieAt=lastSupport=frame;
            }
        }
        Contact target=null;
        if (sortie!=null) {
            if (alliedPush(sortie)) lastSupport=frame;
            for (Contact c:buildings.values()) {
                if ((c.air && !ranged) || !c.pos.near(sortie,26)) continue;
                if (target==null || c.pos.distance(sortie)<target.pos.distance(sortie)) target=c;
            }
            boolean reached=false;
            for (Fighter f:army) if (f.pos.near(sortie,8)) { reached=true; break; }
            // One objective per sortie. Stop when allies disengage, the site clears,
            // a serious threat appears at home, or units cannot make progress.
            if (n<5 || pressure>=4 || (target==null && reached) || frame-sortieAt>=4320
                    || (!manual && frame-lastSupport>480)) {
                endSortie(frame);
                target=null;
            }
        }
        front=target!=null ? target.pos : sortie;
        attacking=front!=null && alarm==null;
        int supportLimit=advisor==null || !canAdvise() ? 8 : advisor.supportLimit();
        // A scouting pass can reveal an entire production line. Only reinforce close allies,
        // keep the same minimum reserve as a raid and avoid chaining full support waves.
        if (containment!=null && !manual) {
            var threat=containment.threat();
            if (threat==null || threat.level().compareTo(AllyContainment.Level.SUPERIOR)<0)
                supportLimit=Math.min(supportLimit,4);
            supportLimit=Math.min(supportLimit,Math.max(0,n-12));
        }
        int leave=attacking ? strikeSize(n,majorPush ? 24 : manual ? 12 : supportLimit) : 0;
        var orders=new LinkedHashMap<Mission,ArrayList<Fighter>>();
        var free=new ArrayList<>(army);
        if (raid!=null) raidOrders(frame,free,orders);
        if (returning!=null) recall(frame,free,orders);
        if (covering()) {
            screen(live,frame,free);
            // Keep the remaining force close to the economy until the column is safe.
            forward=true;
            rally=rallies[1];
        }
        if (style==AllyStyle.DEFENSE && !holding && !forward && breakAt==0 && distress==null) {
            for (var f:free) {
                if (!engaged(f))
                    flankPlan.available(f.handle,f.unit.getUnitId(),f.pos.x,f.pos.y);
            }
            Point fight=alarm!=null ? alarm.pos : front;
            var detour=flankPlan.plan(fight!=null,fight==null ? 0 : fight.x,fight==null ? 0 : fight.y);
            if (detour!=null) {
                var goal=new Mission(new Point(detour.x(),detour.y()),0,false);
                for (var it=free.iterator();it.hasNext();) {
                    var f=it.next();
                    if (!detour.guards().contains(f.handle)) continue;
                    it.remove();
                    if (needsOrder(f,goal,frame)) orders.computeIfAbsent(goal,k->new ArrayList<>()).add(f);
                }
                if (attacking) leave=Math.max(0,leave-detour.guards().size());
                detourReport=detour.message();
            }
        }
        if (lead!=null && !lead.squad().isEmpty() || joint!=null && !joint.squad().isEmpty()) {
            var objective=lead!=null ? lead.target : joint.target;
            var route=lead!=null ? lead.route : joint.route;
            var squad=lead!=null ? lead.squad() : joint.squad();
            attacking=lead!=null ? lead.moving() : joint.moving(frame);
            front=attacking ? new Point(objective.x(),objective.y()) : null;
            var goal=attacking ? front : new Point(route.rallyX(),route.rallyY());
            var task=new Mission(goal,0,!attacking);
            for (var it=free.iterator();it.hasNext();) {
                var f=it.next();
                if (!squad.contains(f.handle)) continue;
                it.remove();
                if (needsOrder(f,task,frame)) orders.computeIfAbsent(task,k->new ArrayList<>()).add(f);
            }
        } else if (alarm!=null) {
            int send=Math.min(n,Math.max(6,pressure*2+2));
            if (alarm.pos.near(starts[center],24) || pressure>=8) send=n;
            assign(free,orders,attack(alarm,frame),send,alarm.air,frame);
        } else if (attacking) {
            if (!launched && distress==null) {
                pushCall=(manual ? "Moving out toward " : "Joining your push toward ")+sector(front)+" with "+leave+".";
                launched=true;
            }
            assign(free,orders,target==null ? new Mission(front,0,false) : attack(target,frame),
                    leave,target!=null && target.air,frame);
        }
        // Keep a mobile core near our economy. Cover both flanks before the next alarm.
        // The operation's home reserve cannot be reassigned to the two flanks.
        if (lead!=null && !lead.scout() && !lead.paused() || joint!=null && (staging || manual)) {
            rally=rallies[1];
            forward=true;
        }
        int flankSize=forward ? 0 : Math.min(staging ? 2 : 10,Math.max(0,(free.size()-6)/3));
        // Keep both normal patrols (which may move to the naturals) and six at home.
        // Reserve the same two units on successive scans. A detour around terrain
        // can make a guard farther from its post than another unit still at home.
        int extra=Math.min(2,free.size()-6-2*flankSize);
        int slot=Math.floorMod(center+learnedSide,6);
        if (learnedSide!=0 && extra>0 && frame<10*AllyIntel.MINUTE && canAdvise()
                && !attacking && !holding && !recentWarning(frame) && free.size()==n
                && homes.contains(starts[slot]) && AllyRadio.ally(live,sim,slot)
                && free.stream().noneMatch(AllyTactics::engaged)) {
            var post=toward(starts[slot],rallies[learnedSide+1],8);
            free.sort(Comparator.comparingInt(f -> patrolGuards.contains(f.handle) ? -1 : f.pos.distance(post)));
            patrolGuards.clear();
            for (int i=0;i<extra;i++) patrolGuards.add(free.get(i).handle);
            assignInOrder(free,orders,new Mission(post,0,true),extra,false,frame);
        } else patrolGuards.clear();
        if (flankSize>0) for (int side : new int[]{-1,1}) {
            Point base=starts[Math.floorMod(center+side,6)];
            if (!homes.contains(base)) continue;
            Point point=rallies[side+1];
            for (Point home:homes) if (home.near(natural(base),6)) { point=home.shift(0,4); break; }
            assign(free,orders,new Mission(point,0,true),flankSize,false,frame);
        }
        assign(free,orders,new Mission(rally,0,true),free.size(),false,frame);
        submit(live,orders,frame);
        if (frame>=nextReport) {
            System.out.printf("Tactics frame=%d army=%d guard=%d pressure=%d remembered=%d %s target=%s%n",
                    frame,n,flank,pressure,buildings.size(),alarm!=null?"defend":attacking?"support":"patrol",
                    alarm!=null?alarm.pos:attacking?front:rally);
            nextReport=frame+1200;
        }
    }

    // Withdraw the same survivors even when they are already fighting. A plain
    // attack-move back home can keep re-engaging and never leave the objective.
    private void recall(int frame,List<Fighter> free,Map<Mission,ArrayList<Fighter>> orders) {
        Point home=rallies[1];
        Mission retreat=new Mission(home,0,true,true);
        int farthest=0;
        int back=0;
        for (var it=free.iterator();it.hasNext();) {
            var f=it.next();
            if (!returningHandles.contains(f.handle)) continue;
            if (f.pos.near(home,8)) { back++; continue; }
            farthest=Math.max(farthest,(int)Math.sqrt(f.pos.distance(home)));
            it.remove();
            var last=sent.get(f.handle);
            if (last==null || !last.mission.withdraw || !last.mission.pos.equals(home) || frame-last.frame>=120)
                orders.computeIfAbsent(retreat,k->new ArrayList<>()).add(f);
        }
        var state=returning.sample(frame,farthest,farthest==0);
        if (state!=AllyMarch.State.MOVING) {
            System.out.printf("OP_RETURN frame=%d state=%s back=%d%n",frame,
                    state==AllyMarch.State.ARRIVED && back==0 ? "NO_SURVIVORS" : state,back);
            returning=null;
            returningHandles.clear();
        }
    }

    private void assign(List<Fighter> free,Map<Mission,ArrayList<Fighter>> orders,Mission task,
                        int limit,boolean air,int frame) {
        free.sort(Comparator.comparingInt(f -> f.pos.distance(task.pos)));
        assignInOrder(free,orders,task,limit,air,frame);
    }

    private void assignInOrder(List<Fighter> free,Map<Mission,ArrayList<Fighter>> orders,Mission task,
                               int limit,boolean air,int frame) {
        for (var it=free.iterator(); it.hasNext() && limit>0;) {
            var f=it.next();
            if (air && !f.ranged) continue;
            it.remove();
            limit--;
            if (needsOrder(f,task,frame)) orders.computeIfAbsent(task,k->new ArrayList<>()).add(f);
        }
    }

    private static Mission attack(Contact c, int frame) {
        // Only a currently visible lifted structure needs a direct target. Ground orders allow local combat.
        return new Mission(c.pos, c.air && c.building && c.frame == frame ? c.handle : 0, false);
    }

    private void observe(Game sim, int frame) {
        detourReport=null;
        if (style==AllyStyle.DEFENSE) flankPlan.begin(frame);
        if (expansion!=null) expansion.begin(frame);
        if (listenForPosts) posts.beginScan();
        army.clear();
        observers.clear();
        templars.clear();
        friendlies.clear();
        alliedColumn.clear();
        contacts.clear();
        raiders.clear();
        nexuses.clear();
        homes.clear();
        homes.add(starts[center]);
        var pool = sim.getUnitSystem().getUnitPool();
        var relations = sim.getPlayerTable().requirePlayerRelations();
        var types = sim.requireGameData().getUnitTypes();
        int bit = 1 << center;
        if (containment!=null) {
            containment.begin(frame);
            miners.clear();
            for (int i=pool.getFirstOwnerIndex(PlayerTable.NEUTRAL_PLAYER_ID);i!=0;i=pool.getNextOwnerIndex(i)) {
                Unit u=pool.getUnit(i);
                var s=u.getSpriteOrNull();
                if (s==null || (s.getFlags()&Sprite.FLAG_HIDDEN)!=0 || (s.getVisibilityFlags()&bit)==0
                        || (sim.getMap().getTileFlagsAtPosition(s.getX(),s.getY())&bit)!=0) continue;
                if (u.getUnitId()>=RESOURCE_MINERAL_FIELD && u.getUnitId()<=RESOURCE_MINERAL_FIELD_TYPE_3)
                    containment.mineral(s.getX(),s.getY(),u.getResources());
            }
        }
        for (int p=0; p<PlayerTable.PLAYABLE_PLAYER_SLOTS; p++) {
            for (int i=pool.getFirstOwnerIndex(p); i!=0; i=pool.getNextOwnerIndex(i)) {
                Unit u = pool.getUnit(i);
                var s = u.getSpriteOrNull();
                if (s == null || (s.getFlags() & Sprite.FLAG_HIDDEN) != 0) continue;
                if (p != center && ((s.getVisibilityFlags() & bit) == 0
                        || ((u.getStatus() & AllyCounter.HIDDEN) != 0 && (u.getDetectionFlags() & bit) == 0))) continue;
                if ((u.getStatus() & UnitStatusFlags.LOADED) != 0 || u.getPrimaryOrder() == ScrOrderIds.DIE) {
                    if (containment!=null && u.getPrimaryOrder()==ScrOrderIds.DIE
                            && p!=center && relations.getAlliance(center,p)==PlayerRelations.ENEMY)
                        containment.fallen(p,pool.getHandle(i));
                    if (retreat!=null && retreat.guest(p))
                        retreat.sight.unavailable(pool.getHandle(i),u.getPrimaryOrder()==ScrOrderIds.DIE);
                    continue;
                }
                int type = u.getUnitId();
                Point pos = new Point(s.getX(),s.getY());
                if (p == center || relations.getAlliance(center,p) != PlayerRelations.ENEMY) {
                    if ((types.getFlags(type) & (UnitTypeFlags.BUILDING | UnitTypeFlags.SUBUNIT))==0)
                        friendlies.add(u);
                    if (expansion!=null && (u.getStatus() & UnitStatusFlags.FLYING)==0)
                        expansion.friendly(p,pool.getHandle(i),type,pos.x,pos.y,
                                (u.getStatus() & (UnitStatusFlags.COMPLETED | UnitStatusFlags.DISABLED))==UnitStatusFlags.COMPLETED);
                    if (style == AllyStyle.DEFENSE && p != center && p < 6
                            && sim.getPlayerTable().requirePlayer(p).getTeam()==sim.getPlayerTable().requirePlayer(center).getTeam()
                            && (types.getFlags(type) & (UnitTypeFlags.BUILDING | UnitTypeFlags.SUBUNIT))==0
                            && type!=PROTOSS_PROBE && type!=ZERG_DRONE && type!=TERRAN_SCV
                            && (u.getStatus() & UnitStatusFlags.COMPLETED)!=0
                            // canAttack would inspect hidden hangar counts for these types.
                            && (types.isCarrier(type) || types.isReaver(type) || sim.getUnitQueries().canAttack(u)))
                    {
                        alliedColumn.add(pos);
                        expansion.ally(p,pool.getHandle(i),type,pos.x,pos.y);
                        if (retreat!=null && retreat.guest(p) && (u.getStatus() & UnitStatusFlags.FLYING)==0)
                            retreat.sight.ally(p,pool.getHandle(i),pos.x,pos.y);
                        if (joint!=null) joint.observe(p==(center+5)%6 ? 1 : 2,pool.getHandle(i),pos.x,pos.y,
                                (u.getStatus() & UnitStatusFlags.FLYING)!=0,AllyRoutes.speed(sim,u));
                    }
                    if (p == center && type == PROTOSS_NEXUS) nexuses.add(pos);
                    if (p == center && (u.getStatus() & (UnitStatusFlags.COMPLETED | UnitStatusFlags.DISABLED)) == UnitStatusFlags.COMPLETED) {
                        if (listenForPosts) posts.observe(pool.getHandle(i),type,pos.x,pos.y);
                        switch (type) {
                            case PROTOSS_ZEALOT, PROTOSS_DRAGOON, PROTOSS_SCOUT ->
                                army.add(new Fighter(u,pool.getHandle(i),pos,type != PROTOSS_ZEALOT));
                            case PROTOSS_OBSERVER -> observers.add(new Fighter(u,pool.getHandle(i),pos,false));
                            case PROTOSS_HIGH_TEMPLAR -> templars.add(new Fighter(u,pool.getHandle(i),pos,false));
                        }
                    }
                    if (type == PROTOSS_NEXUS || type == TERRAN_COMMAND_CENTER || type == ZERG_HATCHERY || type == ZERG_LAIR || type == ZERG_HIVE) {
                        if (!homes.contains(pos)) homes.add(pos);
                        if (retreat!=null && retreat.guest(p) && (u.getStatus() &
                                (UnitStatusFlags.FLYING|UnitStatusFlags.COMPLETED))==UnitStatusFlags.COMPLETED)
                            retreat.sight.base(p,pos.x,pos.y);
                        if (p<6 && (u.getStatus() & UnitStatusFlags.FLYING)==0
                                && sim.getPlayerTable().requirePlayer(p).getTeam()==sim.getPlayerTable().requirePlayer(center).getTeam())
                            watch.base(p,pos.x,pos.y,pos.near(starts[p],5));
                    }
                    continue;
                }
                if ((u.getStatus() & UnitStatusFlags.INVINCIBLE) != 0 || type == ZERG_LARVA || type == ZERG_EGG
                        || type == ZERG_COCOON || type == ZERG_OVERLORD || type == PROTOSS_OBSERVER) continue;
                if (style==AllyStyle.DEFENSE && (u.getStatus() & UnitStatusFlags.COMPLETED)!=0
                        && (types.getFlags(type) & UnitTypeFlags.SUBUNIT)==0)
                    flankPlan.see(p,type,pool.getHandle(i),pos.x,pos.y);
                boolean building = (types.getFlags(type) & UnitTypeFlags.BUILDING) != 0;
                boolean air = (u.getStatus() & UnitStatusFlags.FLYING) != 0;
                boolean worker = type == PROTOSS_PROBE || type == TERRAN_SCV || type == ZERG_DRONE;
                if (!building && !worker && (types.getFlags(type) & UnitTypeFlags.SUBUNIT)==0
                        && (u.getStatus() & UnitStatusFlags.COMPLETED)!=0
                        && (types.isCarrier(type) || types.isReaver(type) || sim.getUnitQueries().canAttack(u))) {
                    if (advisor!=null && type!=PROTOSS_INTERCEPTOR) advisor.fighter(p,air);
                    if (style==AllyStyle.DEFENSE) counters.fighter(p,type,u.getStatus(),pos.x,pos.y);
                    if (expansion!=null) expansion.enemy(type,pos.x,pos.y);
                    raiders.add(new Raider(pos,p));
                    if (retreat!=null && retreat.sampling(frame)) retreat.sight.pursuer(pool.getHandle(i),pos.x,pos.y);
                    watch.fighter(pool.getHandle(i),p,type,pos.x,pos.y,air);
                    if (discuss) intel.fighter(p,type);
                    if (containment!=null) containment.fighter(p,type,pool.getHandle(i),pos.x,pos.y);
                }
                if (expansion!=null && building && (type==PROTOSS_PHOTON_CANNON || type==ZERG_SUNKEN_COLONY
                        || type==TERRAN_BUNKER || type==TERRAN_MISSILE_TURRET || type==ZERG_SPORE_COLONY
                        || type==PROTOSS_NEXUS || type==TERRAN_COMMAND_CENTER || type==ZERG_HATCHERY || type==ZERG_LAIR
                        || type==ZERG_HIVE)) expansion.enemy(type,pos.x,pos.y);
                if ((listenForPosts || containment!=null) && (building || worker) && !air && (u.getStatus() & UnitStatusFlags.COMPLETED)!=0) {
                    if (containment!=null) {
                        containment.see(p,type,pool.getHandle(i),pos.x,pos.y);
                        if (worker) miners.add(new Miner(p,pos,pool.getHandle(i)));
                    }
                    if (discuss) intel.sighting(p,type,pool.getHandle(i),pos.x,pos.y,frame);
                    if (type==TERRAN_MISSILE_TURRET || type==PROTOSS_PHOTON_CANNON || type==ZERG_SPORE_COLONY)
                        recon.avoid(frame,pos.x,pos.y);
                }
                var c = new Contact(pos,frame,air,building,worker,pool.getHandle(i),p,type);
                contacts.add(c);
                if (building) {
                    buildings.put(c.handle,c);
                    lastBuilding = frame;
                    for (var start : starts) if (start.near(pos,12)) enemySites.add(start);
                }
            }
        }
        // Rechecking a site uses the local fog bit. Never dereference a remembered unit through the pool.
        if (style==AllyStyle.DEFENSE) {
            for (var home:homes) {
                counters.base(home.x,home.y);
                flankPlan.base(home.x,home.y);
            }
            flankPlan.finish(sim,center);
            counters.finish(frame);
            if (advisor!=null) advisor.scan(frame,alliedColumn.size());
        }
        if (containment!=null) containment.finish((x,y)->(sim.getMap().getTileFlagsAtPosition(x,y)&bit)==0);
        if (discuss) intel.finish(frame,(x,y) -> (sim.getMap().getTileFlagsAtPosition(x,y)&bit)==0);
        buildings.values().removeIf(c -> c.frame < frame &&
                ((sim.getMap().getTileFlagsAtPosition(c.pos.x,c.pos.y) & bit) == 0 || frame-c.frame > 6000));
        visited.replaceAll((point,last) -> (sim.getMap().getTileFlagsAtPosition(point.x,point.y) & bit) == 0 ? frame : last);
        sent.values().removeIf(s -> frame-s.frame > 500);
    }

    // Step part of the way along a segment. Never send a fragile escort to the
    // far end of an attack order before our own fighters have arrived.
    private static Point toward(Point from, Point to, int tiles) {
        double d=Math.sqrt(from.distance(to));
        if (d<=32*tiles) return to;
        double t=32*tiles/d;
        return new Point(from.x+(int)((to.x-from.x)*t),from.y+(int)((to.y-from.y)*t));
    }

    // Reserve fixed unit handles for one scan before allocating the remaining army.
    // observe() rebuilds both lists on every scan, including after a recall or casualty.
    private void deployPosts(LiveGame live,Game sim,int frame) {
        for (var it=observers.iterator();it.hasNext();) {
            var eye=it.next();
            var post=posts.assigned(eye.handle);
            if (post==null) continue;
            it.remove();
            if (moveSupport(live,sim,eye,new Point(post.x,post.y),frame)) observations++;
        }
        var orders=new LinkedHashMap<Mission,ArrayList<Fighter>>();
        var hold=new ArrayList<Fighter>();
        for (var it=army.iterator();it.hasNext();) {
            var unit=it.next();
            var post=posts.assigned(unit.handle);
            if (post==null) continue;
            it.remove();
            var goal=new Point(post.x,post.y);
            var task=new Mission(goal,0,false);
            if (unit.pos.near(goal,3)) {
                if (unit.unit.getPrimaryOrder()!=ScrOrderIds.HOLD_POSITION) hold.add(unit);
            } else if (needsOrder(unit,task,frame)) orders.computeIfAbsent(task,k->new ArrayList<>()).add(unit);
        }
        submit(live,orders,frame);
        holdPosition(live,hold);
    }

    // Remove this detachment before the ordinary patrol and retreat allocators.
    // Wait for observed positions on both legs, including urgent recalls.
    private void updateExpansion(LiveGame live,Game sim,int frame) {
        for (var f:army) expansion.own(f.handle,f.unit.getUnitId(),f.pos.x,f.pos.y);
        for (var f:observers) expansion.own(f.handle,PROTOSS_OBSERVER,f.pos.x,f.pos.y);
        if (!escorting()) return;
        if (!directive.equals("auto")) expansion.recall(frame,"Orders changed.");
        boolean homeRaid=distress!=null || raiders.stream().anyMatch(e->
                nexuses.stream().anyMatch(n->n.near(e.pos,18)));
        Point home=starts[center];
        if (!nexuses.isEmpty()) home=Collections.min(nexuses,Comparator.comparingInt(starts[center]::distance));
        expansion.update(live,sim,frame,home.x,home.y,homeRaid,recon);
        if (!escorting()) return;
        for (var it=observers.iterator();it.hasNext();) {
            var eye=it.next();
            if (eye.handle!=expansion.observer()) continue;
            it.remove();
            if (moveSupport(live,sim,eye,new Point(expansion.eyeX(),expansion.eyeY()),frame)) observations++;
        }
        var goal=new Point(expansion.x(),expansion.y());
        boolean returning=expansion.returning();
        boolean hold=expansion.stationed();
        var mission=new Mission(goal,0,false,returning || hold);
        var move=new ArrayList<Fighter>();
        var here=new ArrayList<Fighter>();
        for (var it=army.iterator();it.hasNext();) {
            var f=it.next();
            if (!expansion.member(f.handle)) continue;
            it.remove();
            if (returning && f.pos.near(goal,8)) continue;
            if (f.pos.near(goal,2)) {
                if (f.unit.getPrimaryOrder()!=ScrOrderIds.HOLD_POSITION) here.add(f);
            } else if (mission.withdraw) {
                var old=sent.get(f.handle);
                if (old==null || !old.mission.equals(mission) || frame-old.frame>=72) move.add(f);
            } else if (needsOrder(f,mission,frame)) move.add(f);
        }
        if (!move.isEmpty()) submit(live,Map.of(mission,move),frame);
        holdPosition(live,here);
    }

    private void screen(LiveGame live,int frame,List<Fighter> free) {
        var mission=retreat.active();
        var destination=new Point(mission.post.x(),mission.post.y());
        var hold=new ArrayList<Fighter>();
        var moving=new ArrayList<Fighter>();
        for (var it=free.iterator();it.hasNext();) {
            var f=it.next();
            if (!mission.guards.contains(f.handle)) continue;
            it.remove();
            if (mission.onPost(f.pos.x,f.pos.y)) {
                if (f.unit.getPrimaryOrder()!=ScrOrderIds.HOLD_POSITION) hold.add(f);
            } else {
                var last=sent.get(f.handle);
                if (last==null || !last.mission.withdraw || !last.mission.pos.equals(destination)
                        || frame-last.frame>=72) moving.add(f);
            }
        }
        // Move to the shoulder before firing. Attack-move can send guards chasing
        // down the bridge into the very units we want to let through.
        if (!moving.isEmpty()) submit(live,Map.of(new Mission(destination,0,true,true),moving),frame);
        holdPosition(live,hold);
    }

    private void holdPosition(LiveGame live,List<Fighter> hold) {
        if (!hold.isEmpty()) {
            long[] handles=hold.stream().mapToLong(u->Integer.toUnsignedLong(u.handle)).toArray();
            var selection=ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE,Integer.BYTES,handles);
            if (live.submit(ReplayCommandIds.SELECT_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121,selection)))
                live.submit(ReplayCommandIds.HOLD_POSITION,ReplayCommandCodecs.encode(
                        ReplayCommandCodecs.HOLD_POSITION,ReplayValueCommand.BYTE.create(0)));
        }
    }

    private void support(LiveGame live,Game sim,int frame,Point rally) {
        Point screen=toward(rally,tile(128,112),6);
        if (alarm!=null) screen=toward(alarm.pos,rally,3);
        else if (attacking && front!=null && !army.isEmpty()) {
            Fighter lead=Collections.min(army,Comparator.comparingInt(f -> f.pos.distance(front)));
            screen=toward(lead.pos,rally,3);
        }
        // Keep one detector with our response group, the rest on the approaches
        // to occupied flanks. Assign stable posts across successive scans.
        observers.sort(Comparator.comparingInt(Fighter::handle));
        for (int i=0;i<observers.size();i++) {
            Point post=screen;
            if (detectionRequested && i==0 && flank!=0) {
                // Cloaked raiders do not appear in contacts before detection.
                // Go to the player's base even when the approach looks clear.
                Point base=starts[Math.floorMod(center+flank,6)];
                post=homes.contains(base) ? base : screen;
            } else if (i==0 && !detectionRequested && counters.threatenedBase()!=null) {
                var base=counters.threatenedBase();
                post=new Point(base.x(),base.y());
            } else if ((discuss || containment!=null) && i>0 && i==observers.size()-1 && !detectionRequested
                    && (!counters.detection() || containment!=null && i>=2 && counters.threatenedBase()==null)
                    && !attacking && alarm==null && !underAttack() && !recentWarning(frame)) {
                var eye=observers.get(i);
                int[] next=recon.waypoint(frame,eye.handle,eye.pos.x,eye.pos.y);
                post=new Point(next[0],next[1]);
            } else if (i>0) {
                int side=i%2==1?-1:1;
                Point base=starts[Math.floorMod(center+side,6)];
                post=homes.contains(base) ? toward(rallies[side+1],tile(128,112),6) : starts[center];
            }
            if (moveSupport(live,sim,observers.get(i),post,frame)) observations++;
        }
        // Templars stay on defense. Approach a raid from the friendly side and
        // cast only while already in range. A long pursuit makes a poor spell.
        for (int i=0;i<templars.size();i++) {
            Fighter t=templars.get(i);
            if (t.unit.getPrimaryOrder()==ScrOrderIds.CAST_PSIONIC_STORM) continue;
            Point post=i%2==0 ? rally : starts[center];
            if (alarm!=null) {
                if (storm(live,sim,t,frame)) continue;
                Point fallback=Collections.min(homes,Comparator.comparingInt(alarm.pos::distance));
                if (fallback.near(alarm.pos,3)) fallback=post;
                post=toward(alarm.pos,fallback,6);
            }
            moveSupport(live,sim,t,post,frame);
        }
    }

    private boolean moveSupport(LiveGame live,Game sim,Fighter u,Point post,int frame) {
        Sent last=sent.get(u.handle);
        if (u.pos.near(post,2) || last!=null && (frame-last.frame<48 ||
                last.mission.pos.near(post,3) && frame-last.frame<240)) return false;
        if (u.unit.getPrimaryOrder()==ScrOrderIds.MOVE &&
                new Point(u.unit.getOrderTargetX(),u.unit.getOrderTargetY()).near(post,2)) return false;
        var click=ReplayTargetCommand.createRightClick(post.x,post.y,0,Integer.BYTES,NONE,0);
        if (!AllyEconomy.select(live,sim.getUnitSystem().getUnitPool(),u.unit) ||
                !live.submit(ReplayCommandIds.RIGHT_CLICK_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.RIGHT_CLICK_121,click)))
            return false;
        sent.put(u.handle,new Sent(new Mission(post,0,true),frame));
        return true;
    }

    private boolean storm(LiveGame live,Game sim,Fighter t,int frame) {
        int tech=ScrTechIds.PSIONIC_STORM, weapon=ScrWeaponIds.PSIONIC_STORM;
        if (frame<nextStorm || raiders.size()<2 ||
                !sim.getPlayerTable().requirePlayerTechnology().isResearched(center,tech) ||
                t.unit.getEnergy()<256*sim.requireGameData().getTechTypes().getEnergyCost(tech)) return false;
        var targeting=sim.getUnitTargeting();
        int range=targeting.getWeaponMaximumRange(t.unit,weapon);
        int radius=sim.requireGameData().getWeaponTypes().getOuterSplashRadius(weapon);
        Point best=null;
        int most=1;
        candidates: for (Raider raider:raiders) {
            Point p=raider.pos;
            if (p.distance(t.pos)>range*range || !p.near(alarm.pos,16)) continue;
            int hit=0;
            for (Raider other:raiders) if (other.pos.distance(p)<=radius*radius) hit++;
            if (hit<=most) continue;
            // Check the actual collision boxes, including workers, and allow an
            // extra tile for friendly movement between targeting and impact.
            for (Unit ally:friendlies)
                if (targeting.getDistanceTo(ally,p.x,p.y)<=radius+32) continue candidates;
            most=hit;
            best=p;
        }
        if (best==null) return false;
        var cast=ReplayTargetCommand.createTargetedOrder(best.x,best.y,0,Integer.BYTES,NONE,ScrOrderIds.CAST_PSIONIC_STORM,0);
        if (!AllyEconomy.select(live,sim.getUnitSystem().getUnitPool(),t.unit) ||
                !live.submit(ReplayCommandIds.TARGETED_ORDER_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.TARGETED_ORDER_121,cast)))
            return false;
        storms++;
        nextStorm=frame+72;
        sent.put(t.handle,new Sent(new Mission(best,0,false),frame));
        return true;
    }

    // Two enemy owners, not two unit types. Count only armed, visible mobiles near an
    // actual Nexus. Call even with no surviving troops, before the combat early return.
    private void checkDistress(int frame) {
        int mask=0, main=0, expansion=0;
        for (Raider enemy : raiders) {
            for (Point base : nexuses) {
                if (!base.near(enemy.pos,18)) continue;
                mask |= 1 << enemy.owner;
                if (base.near(starts[center],5)) main++; else expansion++;
                break;
            }
        }
        int players = Integer.bitCount(mask);
        if (players<2) {
            if (frame-lastJointAttack >= 360) called=false;
            return;
        }
        lastJointAttack = frame;
        if (called || frame<canCall) return;
        called = true;
        canCall = frame+1440;
        String where = main==0 ? "my expansion" : expansion==0 ? "my main" : "both bases";
        distress = "Help at "+where+"! I see "+(main+expansion)+" units from "+players+" opponents.";
    }

    // Clearing the town center can leave an outlying defense behind in fog. Search the
    // perimeter of previously sighted bases with a detachment while the main army scouts.
    private Point sweepSite(Game sim, int frame) {
        if (enemySites.isEmpty()) return null;
        if (perimeter.isEmpty() && frame >= nextSweep) {
            for (Point site : enemySites) {
                for (int dx=-18; dx<=18; dx+=9) for (int dy=-18; dy<=18; dy+=9) {
                    Point p = site.shift(dx,dy);
                    if (p.x>=0 && p.y>=0 && p.x<32*sim.getMap().getWidth() && p.y<32*sim.getMap().getHeight())
                        perimeter.add(p);
                }
            }
            nextSweep = frame + 9600;
            System.out.printf("Searching perimeter of %d known bases on frame %d%n",enemySites.size(),frame);
        }
        perimeter.removeIf(p -> (sim.getMap().getTileFlagsAtPosition(p.x,p.y) & (1<<center)) == 0);
        if (frame-sweepSince > 1200) perimeter.remove(sweepTarget); // Skip blocked terrain.
        if (!perimeter.contains(sweepTarget)) {
            Point origin = sweepTarget==null ? enemySites.iterator().next() : sweepTarget;
            sweepTarget = perimeter.stream().min(Comparator.comparingInt(origin::distance)).orElse(null);
            sweepSince = frame;
        }
        return sweepTarget;
    }

    private void assessThreats(int frame, boolean ranged) {
        if (alarm != null && frame-alarm.frame > 168) alarm = null;
        int best = Integer.MAX_VALUE;
        pressure = 0;
        for (var c : contacts) {
            if (c.air && !ranged) continue;
            int closest = Integer.MAX_VALUE;
            for (var home : homes) {
                closest = Math.min(closest,c.pos.distance(home));
                if (Arrays.asList(starts).contains(home)) closest = Math.min(closest,c.pos.distance(natural(home)));
            }
            if (closest > (c.worker ? 9*9 : 23*23)*1024) continue;
            pressure++;
            int score = closest + (c.worker ? 400_000 : 0);
            if (score < best) { best = score; alarm = c; }
        }
    }

    private Contact objective(boolean ranged) {
        Point anchor = front == null ? starts[center] : front;
        int best = Integer.MAX_VALUE;
        Contact chosen = null;
        for (var c : buildings.values()) {
            if (c.air && !ranged) continue;
            int score = c.pos.distance(anchor) + (c.air ? 8_000_000 : 0);
            if (score < best) { best = score; chosen = c; }
        }
        return chosen;
    }

    private Point nextSite(Point origin, int frame) {
        Point choice = null;
        int best = Integer.MAX_VALUE;
        for (var entry : visited.entrySet()) {
            Point point = entry.getKey();
            if (homes.contains(point)) continue;
            int last = entry.getValue();
            // Check every unvisited start first, then expansions. A recent visit outweighs travel distance.
            int recent = Math.max(0,6000-(frame-last));
            int score = origin.distance(point) + (last < 0 ? -150_000_000 : last == 0 ? 0 : 150_000_000 + recent*24000);
            if (score < best) { best = score; choice = point; }
        }
        return choice;
    }

    private static boolean engaged(Fighter fighter) {
        int order=fighter.unit.getPrimaryOrder();
        return order==ScrOrderIds.ATTACK_UNIT || order==ScrOrderIds.MOVE_TO_ATTACK;
    }

    private boolean needsOrder(Fighter fighter, Mission task, int frame) {
        if (engaged(fighter)) return false;
        Unit u = fighter.unit;
        int order = u.getPrimaryOrder();
        Sent last = sent.get(fighter.handle);
        if (last != null && frame-last.frame < 48) return false;
        if (last != null && task.pos.near(last.mission.pos,4) && task.handle == last.mission.handle
                && frame-last.frame < (order == ScrOrderIds.ATTACK_MOVE ? 360 : 96)) return false;
        if (order == ScrOrderIds.ATTACK_MOVE && task.handle == 0
                && new Point(u.getOrderTargetX(),u.getOrderTargetY()).near(task.pos,4)) return false;
        return task.handle != 0 || !fighter.pos.near(task.pos,task.guard ? 5 : 1);
    }

    private void submit(LiveGame live, Map<Mission,ArrayList<Fighter>> orders, int frame) {
        int groups = 0;
        for (var entry : orders.entrySet()) {
            var task = entry.getKey();
            var group = entry.getValue();
            for (int first=0; first<group.size(); first+=12) {
                if (++groups > 3) return;
                long[] handles = new long[Math.min(12,group.size()-first)];
                for (int j=0; j<handles.length; j++) handles[j] = Integer.toUnsignedLong(group.get(first+j).handle);
                var selection = ReplaySelectionCommand.create(SelectionRequest.Operation.REPLACE,Integer.BYTES,handles);
                if (!live.submit(ReplayCommandIds.SELECT_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.SELECT_121,selection))) return;
                if (task.withdraw) {
                    var click=ReplayTargetCommand.createRightClick(task.pos.x,task.pos.y,0,Integer.BYTES,NONE,0);
                    if (!live.submit(ReplayCommandIds.RIGHT_CLICK_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.RIGHT_CLICK_121,click))) return;
                } else {
                    int type = task.handle == 0 ? ScrOrderIds.ATTACK_MOVE : ScrOrderIds.ATTACK_DEFAULT;
                    var attack = ReplayTargetCommand.createTargetedOrder(task.pos.x,task.pos.y,Integer.toUnsignedLong(task.handle),
                            Integer.BYTES,NONE,type,0);
                    if (!live.submit(ReplayCommandIds.TARGETED_ORDER_121,ReplayCommandCodecs.encode(ReplayCommandCodecs.TARGETED_ORDER_121,attack))) return;
                }
                for (int j=0; j<handles.length; j++) sent.put(group.get(first+j).handle,new Sent(task,frame));
            }
        }
    }
}
