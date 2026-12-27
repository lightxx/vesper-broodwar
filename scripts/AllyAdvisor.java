import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Match-local strategy. The worker gets only an aggregate snapshot and never touches the game. */
final class AllyAdvisor {
    static final int FIRST=6*AllyIntel.MINUTE, INTERVAL=2*AllyIntel.MINUTE, TTL=INTERVAL+24*24;
    private static final int STALE=20*24;
    private record Sight(int frame,int[] counts) {}
    private record Plan(int id,String focus,String posture,String why) {}
    private final ArrayDeque<Sight> history=new ArrayDeque<>();
    private final ArrayBlockingQueue<Plan> answers=new ArrayBlockingQueue<>(2);
    private final int[] seen=new int[12]; // ground and air fighters for each visible opponent
    private Consumer<String> worker;
    private static final Set<String> FOCUS=Set.of("auto","air","research","detection","antiair");
    private static final Set<String> POSTURE=Set.of("balanced","protect","support");
    private final java.util.concurrent.atomic.AtomicReference<Plan> direct=new java.util.concurrent.atomic.AtomicReference<>();

    // Only the trusted host console calls this, never the chat parser.
    boolean guide(String command) {
        String[] parts=command.strip().split(" +");
        if (parts.length!=3 || !parts[0].equals("guide") || !FOCUS.contains(parts[1])
                || !POSTURE.contains(parts[2])) return false;
        direct.set(new Plan(0,parts[1],parts[2],"Temporary host guidance."));
        return true;
    }
    private int serial, pending, asked, next=FIRST, expires, lastNote=-INTERVAL;
    private long askedAt;
    private Plan active;
    private String previous="auto balanced";
    private int allies, previousLosses, previousMinerals;

    void connect(Consumer<String> send) { worker=send; }

    void fighter(int owner,boolean flying) {
        if (owner>=0 && owner<6) seen[2*owner+(flying ? 1 : 0)]++;
    }

    void scan(int frame,int visibleAlliedFighters) {
        allies=visibleAlliedFighters;
        while (!history.isEmpty() && frame-history.getFirst().frame>=INTERVAL) history.removeFirst();
        if (Arrays.stream(seen).sum()!=0) {
            history.addLast(new Sight(frame,seen.clone()));
            Arrays.fill(seen,0);
        }
    }

    String sightings() {
        int[] peak=new int[seen.length];
        for (var s:history) for (int i=0;i<peak.length;i++) peak[i]=Math.max(peak[i],s.counts[i]);
        var text=new StringBuilder("Recent enemy fighter peaks over 120 seconds");
        for (int i=0;i<peak.length;i+=2)
            if (peak[i]+peak[i+1]>0) text.append(", opponent ").append(i/2+1).append(" ground ")
                    .append(peak[i]).append(" air ").append(peak[i+1]);
        return text.toString();
    }

    // Only this method runs on the background thread. A response cannot carry orders.
    boolean decision(String line) {
        var p=line.split(" ",5);
        if (p.length!=5 || !p[0].equals("decide") || !p[1].matches("[1-9][0-9]{0,7}")
                || !FOCUS.contains(p[2])
                || !POSTURE.contains(p[3])
                || !p[4].matches("[A-Za-z0-9][A-Za-z0-9 .,!?'-]{2,108}[.!]")) return false;
        return answers.offer(new Plan(Integer.parseInt(p[1]),p[2],p[3],p[4]));
    }

    int supportLimit() {
        return active==null ? 8 : switch (active.posture) {
            case "protect" -> 4;
            case "support" -> 12;
            default -> 8;
        };
    }

    String context() {
        return active==null ? "" : ", current strategy="+active.focus+", voluntary support limit="
                +supportLimit()+", reason="+active.why;
    }

    void clear(AllyEconomy e) {
        direct.set(null);
        pending=0;
        active=null;
        e.advise("auto");
    }

    // Called on the turn thread. Model latency and disk access are confined to AllyMind.
    String tick(int frame,boolean safe,AllyEconomy e,int gathered,int losses,Supplier<String> own) {
        if (!safe || !e.priority().equals("auto") || e.defending() || e.preparing()) {
            clear(e);
            return null;
        }
        if (active!=null && frame>=expires) {
            active=null;
            e.advise("auto");
        }
        if (pending!=0 && (frame-asked>STALE || System.nanoTime()-askedAt>20_000_000_000L)) {
            pending=0;
            System.out.println("VESPER_ADVISOR frame="+frame+" expired");
        }
        Plan guidance=direct.getAndSet(null);
        if (guidance!=null) {
            pending=0;
            next=frame+INTERVAL;
        }
        for (Plan plan=guidance!=null ? guidance : answers.poll(); plan!=null; plan=answers.poll()) {
            if (plan.id!=pending) continue;
            pending=0;
            String selection=plan.focus+" "+plan.posture;
            boolean changed=active==null || !selection.equals(previous);
            active=plan;
            previous=selection;
            expires=(plan.id==0 ? frame : asked)+TTL;
            e.advise(plan.focus);
            System.out.println("VESPER_ADVISOR frame="+frame+" "+selection+" limit="+supportLimit()+" "+plan.why);
            if (!changed || frame-lastNote<INTERVAL || selection.equals("auto balanced")) return null;
            lastNote=frame;
            String goal=switch (plan.focus) {
                case "detection" -> "Observers";
                case "research" -> "research";
                case "antiair" -> "Dragoons";
                case "air" -> "Scouts";
                default -> "a mixed army";
            };
            return "I'll favor "+goal+switch (plan.posture) {
                case "protect" -> " and keep more defenders home.";
                case "support" -> " and send more support if you push.";
                default -> " for now.";
            };
        }
        if (worker!=null && pending==0 && frame>=next) {
            String trend=serial==0 ? "" : ". Since last review "+(frame-asked)/24+"s ago: minerals mined "
                    +(gathered-previousMinerals)+", combat losses "+(losses-previousLosses);
            previousLosses=losses;
            previousMinerals=gathered;
            asked=frame;
            askedAt=System.nanoTime();
            next=frame+INTERVAL;
            pending=++serial;
            worker.accept(pending+"\tMinute "+frame/AllyIntel.MINUTE+". Own "+own.get()
                    +". Allied fighters in sight "+allies+". "+sightings()+trend
                    +". Previous advice "+previous+".");
        }
        return null;
    }
}
