import java.util.ArrayDeque;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** One match, two adjacent minutes. No player totals except Vesper's own. */
final class AllyProgress {
    static final int SCAN=24, WINDOW=60*SCAN;
    record Sample(int frame,int gathered,int bank,int fighters,int deaths,int bases,int allies,boolean pressure) {}
    private final ArrayDeque<Sample> samples=new ArrayDeque<>();
    private boolean hold;
    private int nextNote;
    private String context="", note;
    boolean holdRaids() { return hold; }
    String context() { return context; }

    void observe(Game game,int me,int visibleAllies,boolean pressure) {
        var table=game.getPlayerTable();
        var us=table.requirePlayer(me);
        var units=table.getUnitAccounting();
        var scores=units.getScores();
        int army=0,dead=0;
        for (int type:new int[]{PROTOSS_ZEALOT,PROTOSS_DRAGOON,PROTOSS_SCOUT}) {
            army+=units.getCompletedTypeCount(type,me);
            dead+=scores.getDeaths(me,type);
        }
        sample(new Sample(game.getCurrentFrame(),us.getGatheredMinerals(),us.getMinerals(),army,dead,
                units.getCompletedTypeCount(PROTOSS_NEXUS,me),visibleAllies,pressure));
    }

    void sample(Sample now) {
        // Do not turn pauses, discontinuous fixtures or a second call into a false trend.
        if (!samples.isEmpty()) {
            int elapsed=now.frame-samples.getLast().frame;
            if (elapsed==0) return;
            if (elapsed!=SCAN) {
                samples.clear();
                context="";
                hold=false;
                note=null;
            }
        }
        samples.addLast(now);
        while (now.frame-samples.getFirst().frame>2*WINDOW) samples.removeFirst();
        if (now.frame-samples.getFirst().frame<WINDOW) return;
        Sample start=null;
        int alerts=0;
        for (var s:samples) {
            if (s.frame==now.frame-WINDOW) start=s;
            if (s.frame>now.frame-WINDOW && s.pressure) alerts++;
        }
        var prior=samples.getFirst();
        int income=now.gathered-start.gathered, delta=now.fighters-start.fighters;
        int lost=now.deaths-start.deaths;
        boolean thin=income<100 && now.bank<600;
        boolean attrition=delta<=-6 && lost>=8;
        boolean strained=thin || attrition || now.bases<start.bases;
        if (strained && !hold) {
            note=thin ? "Low reserves and little mining. I'll pause new raids."
                    : attrition ? "Down "+(-delta)+" fighters in a minute. Pausing new raids to rebuild."
                    : "I lost a base. I'll hold off on new raids.";
        }
        if (!strained) note=null;
        hold=strained;
        String posture=thin ? "low reserves" : attrition ? "losses outpacing replacements"
                : now.bases<start.bases ? "lost a base" : alerts>=20 ? "sustained pressure"
                : delta>=6 && lost>=4 ? "rebuilding" : delta>=6 ? "army growing" : "mixed";
        String comparison=now.frame-prior.frame==2*WINDOW ? " vs "+(start.gathered-prior.gathered)+" previous minute" : "";
        context=", last minute: Vesper fighters "+start.fighters+" to "+now.fighters+" ("+lost+" lost), mined "
                +income+comparison+", bases "+start.bases+" to "+now.bases+", home pressure "+alerts
                +"s, allied fighters in sight "+start.allies+" to "+now.allies+", assessment="+posture
                +(hold ? ", new economic raids on hold" : "");
    }

    String notice(int frame) {
        if (note==null || frame<nextNote) return null;
        var line=note;
        note=null;
        nextNote=frame+3*WINDOW;
        return line;
    }
}
