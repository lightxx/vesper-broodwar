import java.nio.file.Path;
import java.io.IOException;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** One opt-in, private suggestion for the current game. No storage or inference in tick(). */
final class AllyLearning {
    private final AllyHistory history;
    private AllyHistory.Suggestion pick;
    private int net,slot,seed,assigned;
    private boolean offered,accepted,closed,pause;
    private static final int ASK=20*24, DEADLINE=3*AllyIntel.MINUTE;

    AllyLearning(AllyHistory history) { this.history=history; }

    int ticket(int sender,boolean whisper) {
        return !closed && offered && sender==net && whisper ? accepted ? 2 : 1 : 0;
    }
    String context(int sender,boolean whisper) {
        return switch(ticket(sender,whisper)) {
            case 1 -> ", early_patrol=offered (private offer of up to two extra guards at your main until minute ten)";
            case 2 -> ", early_patrol=accepted (up to two spare guards at your main until minute ten)";
            default -> "";
        };
    }

    private void choose(LiveGame live,Game sim) {
        int center=live.getLocalPlayer();
        String map=center==0 ? "road" : "crown";
        var header=live.getReplay().getHeader();
        seed=(int)header.getRandomSeed();
        String first=null;
        for (int side:new int[]{-1,1}) {
            int s=Math.floorMod(center+side,6);
            if (!AllyRadio.ally(live,sim,s)) continue;
            String name=header.getPlayers().get(s).getName();
            if (name.isBlank()) { pick=null; return; }
            String key=AllyHistory.player(name);
            if (key.equals(first)) { pick=null; return; }
            first=key;
            var plan=history.suggest(new AllyHistory.Profile(map,key,side));
            if (plan==null || pick!=null && plan.raids()*pick.evidence().size()<=pick.raids()*plan.evidence().size()) continue;
            pick=plan;
            slot=s;
            net=live.getPlayerId(s);
        }
    }

    void stop(AllyTactics tactics) {
        closed=true;
        tactics.learnedPatrol(0);
    }

    void tick(LiveGame live,Game sim,AllyTactics tactics,AllyRadio radio) {
        if (closed) return;
        int f=sim.getCurrentFrame();
        if (f==0) choose(live,sim);
        if (pick==null || f>=AllyHistory.WINDOW || !accepted && f>=DEADLINE ||
                live.getPlayerId(slot)!=net || !AllyRadio.ally(live,sim,slot)) {
            stop(tactics);
            return;
        }
        if (!offered && f>=ASK && f%24==0 && tactics.canAdvise()) {
            offered=radio.whisper(net,pick.question());
            if (!offered) { stop(tactics); return; }
            System.out.println("PATROL_OFFER "+pick.profile().key()+" evidence="+pick.reasons());
        }
        if (accepted && tactics.extraPatrol()) assigned++;
    }

    String reply(int sender,boolean whisper,int request,int age,String action,AllyTactics tactics) {
        int current=ticket(sender,whisper);
        if (current==0 || request==0 || age<0 || age>12*24)
            return "No current patrol offer here.";
        if (action.equals("patrol_why")) return pick.examples();
        if (action.equals("patrol_reserve"))
            return "Only spares go. I keep six at home and both normal patrols.";
        if (action.equals("patrol_accept")) {
            if (current!=1 || request!=1) return "The extra patrol was already accepted.";
            if (!tactics.canAdvise()) return "Busy defending. Ask me again once things settle.";
            accepted=true;
            tactics.learnedPatrol(pick.profile().side());
            return "I'll spare up to two more guards for your main until minute ten.";
        }
        // An immediate follow-up declining a just-accepted offer is safe. There
        // is only one possible suggestion for one recipient per game.
        stop(tactics);
        pause=action.equals("patrol_pause");
        return pause ? "I'll stop proposing this patrol. Saved matches stay on the host."
                     : "Skipping the extra patrol this game.";
    }

    void finish(Path receipt) throws IOException {
        if (pause) AllyHistory.pause(pick.profile());
        if (accepted && receipt!=null) new AllyHistory.Trial(pick.profile(),seed,assigned==0 ? -1 : assigned).write(receipt);
    }
}
