import java.util.regex.Pattern;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** Binds a model's references to what the sender could refer to when the message arrived. */
final class AllyCoordination {
    private static final Pattern ACTION=Pattern.compile("(?:(?:plan|go)_(?:auto|current|ping|s[0-7])|wait_plan|scout_map)");
    static boolean action(String token) { return ACTION.matcher(token).matches(); }

    // Only sighted objectives and public actions go into team context. Player text stays in the worker.
    private AllyTargets sites;
    private AllyIntel.Threat recent;
    private int seenAt;
    private int lastOrder;

    record Snapshot(AllyTargets.Menu menu, AllyIntel.Threat current, int version, int identity, int epoch, AllyPings.Mark mark) {
        String context() {
            if (menu==null) return "";
            return ", "+menu.status()+(current==null ? "" : ", recent objective="+current.race()+" ("+current.tile()+")");
        }
    }

    void observe(AllyHost host,LiveGame live,Game sim,int frame) {
        if (host.style!=AllyStyle.DEFENSE) return;
        if (sites==null) sites=new AllyTargets(host.center);
        sites.scan(sim,live,frame);
        var target=host.leadTarget();
        if (target==null) target=host.proposedTarget();
        if (target!=null && target.owner()>=0) {
            recent=target;
            seenAt=frame;
        }
        if (recent!=null && (frame-seenAt>3*AllyIntel.MINUTE || !sites.valid(recent,frame))) recent=null;
    }

    Snapshot capture(AllyHost host,int frame,AllyPings.Mark mark) {
        var current=host.leadTarget();
        if (current==null) current=recent;
        return new Snapshot(sites==null ? null : sites.menu(frame,mark),current,host.leadVersion(),host.leadIdentity(),host.leadEpoch(),mark);
    }

    boolean outdated(AllyHost host,int id,Snapshot q) {
        return id<=lastOrder || host.leadVersion()!=q.version || host.leadEpoch()!=q.epoch;
    }

    void supersede(int id) {
        lastOrder=Math.max(id,lastOrder);
        recent=null;
    }

    static boolean sameSite(AllyIntel.Threat a,AllyIntel.Threat b) {
        return a!=null && b!=null && a.owner()>=0 && a.owner()==b.owner()
                && a.x()==b.x() && a.y()==b.y();
    }

    // A repeat may confirm the original objective but must never authorize a different one.
    static boolean confirmed(Snapshot q,AllyPings.Mark now) {
        if (q.menu==null || q.mark==null || now==null || now.ambiguous() || q.mark.ambiguous()
                || q.mark.net()!=now.net() || q.mark.slot()!=now.slot()) return false;
        var first=q.menu.near(q.mark);
        var latest=q.menu.near(now);
        if (first!=null && latest!=null) return sameSite(first,latest);
        return first==latest && AllyPings.same(q.mark,now);
    }

    String decide(AllyHost host,Game sim,int slot,int id,Snapshot q,String action,
                  AllyPings.Mark now,boolean interrupted) {
        int frame=sim.getCurrentFrame();
        if (q.menu==null) return "I'm on the full-strength setting. No separate squad.";
        if (id<=lastOrder) return "I'm sticking with the newer order.";
        if (outdated(host,id,q)) {
            // Pausing revises permission, not the mission. Keep a requested site
            // across a defense, but never carry the old launch through it.
            if (q.identity!=0 && q.identity==host.leadIdentity()) interrupted=true;
            // A scout can time out during inference. A fresh, independently
            // sighted objective in this request does not depend on that scout.
            else if (!(q.current!=null && q.current.owner()<0 && host.leadVersion()==0
                    && q.epoch==host.leadEpoch() && !action.endsWith("_current")))
                return "The objective changed. Please confirm the new plan.";
        }
        lastOrder=id;
        if (action.equals("wait_plan")) return host.leadOrder(sim,slot,"wait",null,frame);
        if (action.equals("scout_map")) {
            if (q.mark==null) return host.leadOrder(sim,slot,"scout",null,frame);
            if (!confirmed(q,now)) return "I need one clear mark from you. Which spot?";
            var point=new AllyIntel.Threat(-1,"unknown",q.mark.x(),q.mark.y(),"ally mark",0);
            return host.leadOrder(sim,slot,"scout",point,frame);
        }
        int split=action.indexOf('_');
        String verb=action.substring(0,split), ref=action.substring(split+1);
        AllyIntel.Threat t;
        // A scout's destination is not an attack target. With no active
        // attack, a new hostile mark supplies the current objective.
        if (ref.equals("current") && (q.version==0 || q.current!=null && q.current.owner()<0)
                && q.menu.near(q.mark)!=null) ref="ping";
        if (ref.equals("ping")) {
            if (!confirmed(q,now)) return "I need one clear mark from you. Which spot?";
            t=q.menu.near(q.mark);
            if (t==null) {
                var point=new AllyIntel.Threat(-1,"unknown",q.mark.x(),q.mark.y(),"ally mark",0);
                return host.leadOrder(sim,slot,"scout",point,frame);
            }
        } else if (ref.equals("current")) {
            t=q.current;
            if (t==null) return "No active target. Want me to pick one?";
            if (q.version==0) verb="plan";
        } else {
            t=q.menu.choose(ref);
            if (t==null) {
                if (ref.equals("auto")) return host.leadOrder(sim,slot,"scout",null,frame);
                return "I can't match that to a known base. Can you mark it?";
            }
            // A site chosen from the menu may itself have been resolved from a ping.
            if (q.mark!=null && sameSite(t,q.menu.near(q.mark)) && !confirmed(q,now))
                return "That mark changed. Which base should I take?";
        }
        if (t.owner()>=0 && !sites.valid(t,frame)) return "I've lost that target. Want me to scout again?";
        // Retain the objective even if cover began and ended while the worker was thinking.
        // Never delay an old launch across a change in battlefield commitments.
        if (interrupted && verb.equals("go")) verb="plan";
        return host.leadOrder(sim,slot,verb,t,frame);
    }
}
