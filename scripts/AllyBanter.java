import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrTechIds.PSIONIC_STORM;

/** One match. Social messages can only produce a line of chat, never a game decision. */
final class AllyBanter {
    record Voice(String kind,String language,String tone) {
        static Voice parse(String tag) {
            var fields=tag.split("[.]",-1);
            if (fields.length!=3 || !Set.of("@answer","@quip","@quiet","@resume").contains(fields[0])
                    || !Set.of("en","de").contains(fields[1])
                    || !Set.of("playful","dry","serious").contains(fields[2])) return null;
            return new Voice(fields[0].substring(1),fields[1],fields[2]);
        }
    }

    private static final int SECOND=24, LIFE=10*SECOND, GAP=180*SECOND, LIMIT=4;
    private static final Pattern LINE=Pattern.compile("[A-Za-z0-9][A-Za-z0-9 .,!?'-]{0,76}[.!?]");
    private record Pending(int id,int frame,long started,int net,boolean whisper,String text,Milestone event) {
        boolean expired(int now) {
            return now-frame>LIFE || System.nanoTime()-started>10_000_000_000L;
        }
    }
    private record Depot(int type,int x,int y) {}
    private record Setback(int net,int frame,String event) {}
    private final Map<Depot,Integer> ruins=new HashMap<>();

    boolean nearLoss(int x,int y,int frame) {
        for (var entry:ruins.entrySet()) {
            var site=entry.getKey();
            if (frame<entry.getValue() && Math.hypot(site.x-x,site.y-y)<=24*32) return true;
        }
        return false;
    }
    private record Answer(int id,String text) {}
    private final AtomicReference<Answer> response=new AtomicReference<>();
    private Consumer<String> worker;
    private Pending pending;
    private final Set<Integer> muted=new HashSet<>();
    private final int[] preference=new int[8];
    private int serial, lastTeam, lastMention, nextAuto, nextDirect, attempts, kills, losses;
    private long askedAt;
    private boolean priority, teased;
    private Setback setback;
    private final Map<Integer,Map<Integer,Depot>> bases=new HashMap<>();
    private final int[][] deaths=new int[6][5];
    private static final int[] TYPES={TERRAN_COMMAND_CENTER,PROTOSS_NEXUS,ZERG_HATCHERY,ZERG_LAIR,ZERG_HIVE};
    private Voice teamVoice=new Voice("answer","en","dry");
    Voice teamVoice() { return teamVoice; }

    enum Milestone {
        STORM, OBSERVER, NEXUS, SCOUT, PYLONS, DRAGOON;

        boolean reached(Game sim,int me) {
            var table=sim.getPlayerTable();
            var counts=table.getUnitAccounting();
            return switch (this) {
                case STORM -> table.requirePlayerTechnology().isResearched(me,PSIONIC_STORM);
                case OBSERVER -> counts.getCompletedTypeCount(PROTOSS_OBSERVER,me)>0;
                case NEXUS -> counts.getCompletedTypeCount(PROTOSS_NEXUS,me)>=2;
                case SCOUT -> counts.getCompletedTypeCount(PROTOSS_SCOUT,me)>0;
                case PYLONS -> counts.getCompletedTypeCount(PROTOSS_PYLON,me)>=8;
                case DRAGOON -> counts.getCompletedTypeCount(PROTOSS_DRAGOON,me)>0;
            };
        }
    }
    private final EnumSet<Milestone> seen=EnumSet.noneOf(Milestone.class);

    // A shutdown, lifted Command Center, Zerg morph, sight gap or newly discovered
    // absence alone is insufficient. Require shared sight, a previously completed
    // depot disappearing and the matching death counter rising in the same scan.
    private void checkBases(LiveGame live,Game sim,int me,int frame) {
        var table=sim.getPlayerTable();
        var relations=table.requirePlayerRelations();
        var scores=table.getUnitAccounting().getScores();
        var pool=sim.getUnitSystem().getUnitPool();
        for (int p=0;p<6;p++) {
            if (!AllyRadio.ally(live,sim,p) || (relations.getSharedVision(me)&(1<<p))==0
                    || (relations.getSharedVision(p)&(1<<me))==0) {
                bases.remove(p);
                continue;
            }
            var visible=new HashMap<Integer,Depot>();
            for (int i=pool.getFirstOwnerIndex(p);i!=0;i=pool.getNextOwnerIndex(i)) {
                var u=pool.getUnit(i);
                if (u.getPrimaryOrder()==ScrOrderIds.DIE || (u.getStatus()&UnitStatusFlags.COMPLETED)==0) continue;
                var sprite=u.getSpriteOrNull();
                if (sprite==null || (sprite.getFlags()&Sprite.FLAG_HIDDEN)!=0
                        || (sprite.getVisibilityFlags()&(1<<me))==0) continue;
                for (int type:TYPES) if (type==u.getUnitId()) visible.put(pool.getHandle(i),
                        new Depot(type,sprite.getX(),sprite.getY()));
            }
            var previous=bases.put(p,visible);
            for (int i=0;i<TYPES.length;i++) {
                int type=TYPES[i], count=scores.getDeaths(p,type), before=deaths[p][i];
                deaths[p][i]=count;
                if (count<=before || previous==null) continue;
                boolean missing=false;
                for (var e:previous.entrySet()) if (e.getValue().type==type && !visible.containsKey(e.getKey())) {
                    // The tactical list of friendly bases no longer includes this site.
                    ruins.put(e.getValue(),frame+90*SECOND);
                    missing=true;
                }
                if (!missing) continue;
                // Start a new observation, never write or queue a joke during the fight.
                priority();
                if (!quiet() && !teased) setback=new Setback(live.getPlayerId(p),frame,switch(type) {
                    case TERRAN_COMMAND_CENTER -> "LOST_COMMAND";
                    case PROTOSS_NEXUS -> "LOST_NEXUS";
                    default -> "LOST_HATCHERY";
                });
            }
        }
    }

    void connect(Consumer<String> send) { worker=send; }
    boolean quiet() { return !muted.isEmpty(); }

    // Worker thread. This pipe has no access to the decision parser or chat transport.
    boolean decision(String raw) {
        var fields=raw.split(" ",3);
        if (fields.length!=3 || !fields[0].equals("decide") || !fields[1].matches("[1-9][0-9]{0,7}")
                || !LINE.matcher(fields[2]).matches()) return false;
        response.set(new Answer(Integer.parseInt(fields[1]),fields[2]));
        return true;
    }

    // A warning or tactical reply wins even on a failed send. Invalidate in-flight work too.
    void priority() {
        priority=true;
        pending=null;
        lastMention=0;
    }

    void incoming(int id,int frame) {
        pending=null;
        lastMention=id;
        askedAt=System.nanoTime();
        nextAuto=Math.max(nextAuto,frame+30*SECOND);
    }

    /** Called only after the radio has checked the original sender and request. */
    void observe(int id,boolean whisper,int frame,Voice voice) {
        if (!whisper && id>lastTeam) {
            lastTeam=id;
            teamVoice=voice;
            if (voice.tone.equals("serious")) nextAuto=Math.max(nextAuto,frame+90*SECOND);
        }
    }

    String preference(int id,int net,Voice voice) {
        if (id<=preference[net]) return null;
        preference[net]=id;
        pending=null;
        lastMention=0;
        boolean de=voice.language.equals("de");
        if (voice.kind.equals("quiet")) {
            muted.add(net);
            setback=null;
            return de ? "Alles klar. Nur noch Spielinfos." : "Got it. Game talk only.";
        }
        muted.remove(net);
        if (quiet()) return de ? "Verstanden. Es bleibt vorerst ruhig." : "Understood. Still keeping it quiet for now.";
        return de ? "Alles klar. Witze wieder an." : "Got it. Banter is on again.";
    }

    // The production order is already applied. Wait at most one tactical scan
    // to decide whether there is room for the punchline alongside the receipt.
    private record Receipt(int id,int net,boolean whisper,String plain,String extra,int frame,long started) {}
    private Receipt receipt;

    void production(int id,int net,boolean whisper,int frame,String plain,String extra) {
        receipt=new Receipt(id,net,whisper,plain,extra,frame,askedAt);
        pending=null;
    }

    private record Confirmation(boolean whisper,String text) {}
    private final Map<Integer,Confirmation> confirmations=new LinkedHashMap<>();

    void change(int id,int net,boolean whisper,Voice voice) {
        String line=preference(id,net,voice);
        if (line!=null) confirmations.put(net,new Confirmation(whisper,line));
    }

    void direct(int id,int net,boolean whisper,int frame,String text) {
        if (id!=lastMention || quiet() || frame<nextDirect || !LINE.matcher(text).matches()) return;
        pending=new Pending(id,frame,askedAt,net,whisper,text,null);
    }

    // Called last, after all tactical notices, and only on a fresh observation scan.
    void finish(AllyRadio radio,LiveGame live,Game sim,boolean safe,boolean waiting) {
        int f=sim.getCurrentFrame(), me=live.getLocalPlayer();
        var scores=sim.getPlayerTable().getUnitAccounting().getScores();
        ruins.values().removeIf(until->until<=f);
        checkBases(live,sim,me,f);
        if (setback!=null && (f-setback.frame>75*SECOND || !AllyRadio.ally(live,sim,live.findSlot(setback.net))))
            setback=null;
        int k=scores.getUnitsKilled(me)+scores.getBuildingsRazed(me);
        int l=scores.getUnitsLost(me)+scores.getBuildingsLost(me);
        for (int slot=0;slot<6;slot++) if (AllyRadio.ally(live,sim,slot)
                && (sim.getPlayerTable().requirePlayerRelations().getSharedVision(me)&(1<<slot))!=0)
            l+=scores.getUnitsLost(slot)+scores.getBuildingsLost(slot);
        if (k!=kills || l!=losses) safe=false;
        kills=k; losses=l;
        // Consume even suppressed milestones. Never congratulate a player after a battle
        // for an event that happened before the alarm. Choose one if several coincide.
        Milestone event=null;
        for (var cue:Milestone.values()) if (!seen.contains(cue) && cue.reached(sim,me)) {
            seen.add(cue);
            if (event==null) event=cue;
        }
        var result=response.getAndSet(null);
        if (receipt!=null) {
            var order=receipt;
            receipt=null;
            if (order.id==radio.lastFocus()) {
                boolean add=safe && !priority && !quiet() && confirmations.isEmpty() && order.id==lastMention
                        && f-order.frame<=LIFE && System.nanoTime()-order.started<=10_000_000_000L
                        && LINE.matcher(order.extra).matches() && order.plain.length()+1+order.extra.length()<=78;
                String line=add ? order.plain+" "+order.extra : order.plain;
                radio.social(live,sim,order.net,order.whisper,line);
                priority();
            }
        }
        // Change preferences immediately. Acknowledge only after a quiet scan.
        if (!confirmations.isEmpty()) {
            if (safe && !priority) confirmations.forEach((net,ack)->radio.social(live,sim,net,ack.whisper,ack.text));
            confirmations.clear();
            priority();
        }
        if (!safe || priority || quiet()) {
            pending=null;
            lastMention=0;
            nextAuto=Math.max(nextAuto,f+30*SECOND);
            if (!safe) nextDirect=Math.max(nextDirect,f+12*SECOND);
            priority=false;
            return;
        }
        if (pending!=null) {
            var q=pending;
            boolean automatic=q.text==null;
            if (q.expired(f) || (automatic && waiting) || (q.event!=null && !q.event.reached(sim,me))) {
                pending=null;
                return;
            }
            String text=!automatic ? q.text : result!=null && result.id==q.id ? result.text : null;
            if (text==null) return;
            pending=null;
            if (automatic && q.net>=0) {
                int slot=live.findSlot(q.net);
                if (!AllyRadio.ally(live,sim,slot)) return;
                String name=live.getReplay().getHeader().getPlayers().get(slot).getName();
                if (name.matches("[a-zA-Z0-9_.-]{1,20}") && name.length()+2+text.length()<=78)
                    text=name+", "+text;
            }
            if (!radio.social(live,sim,q.net,q.whisper,text)) return;
            nextDirect=f+12*SECOND;
            nextAuto=Math.max(nextAuto,f+45*SECOND);
            return;
        }
        if (worker==null || waiting || f<nextAuto || attempts>=LIMIT || f<90*SECOND) return;
        // At most one friendly roast, generated in the first quiet spell after the loss.
        int net=-1;
        String fact;
        if (setback!=null && f-setback.frame>=30*SECOND) {
            net=setback.net;
            fact=setback.event;
            event=null;
            teased=true;
            setback=null;
        } else if (event!=null) fact=event.name();
        else return;
        nextAuto=f+GAP;
        attempts++;
        pending=new Pending(++serial,f,System.nanoTime(),net,false,null,event);
        // No names, chat excerpts, whispers, order fields, map positions or unseen state.
        worker.accept(serial+"\t"+fact+"\t"+teamVoice.language+"\t"+teamVoice.tone);
    }
}
