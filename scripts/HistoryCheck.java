import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Uses a disposable ledger even when a real match history exists. */
final class HistoryCheck implements ScrGameChat {
    private static void check(boolean ok,String why) { CheckAlly.check(ok,why); }
    private static final String ONE=AllyHistory.player("Seat1"), TWO=AllyHistory.player("Seat2");
    private static final AllyHistory.Profile NORTH=new AllyHistory.Profile("road",ONE,-1);

    static void run(GameData data,boolean model) throws Exception {
        Path scratch=Files.createTempDirectory("vesper-history-");
        String before=System.setProperty("vesper.history",scratch.toString());
        try {
            history(scratch);
            for (int i=1;i<=3;i++) AllyHistory.record(match(i,"road",1,15000,true),null,i);
            SupportCheck.quietGame(new AllyHost("road",2),data,(h,live,rt)->
                    new HistoryCheck().conversation(h,live,rt,scratch,model));
            AllyHistory.command("reset");
            check(AllyHistory.load().report().equals("No saved matches."),"reset incomplete");
        } finally {
            if (before==null) System.clearProperty("vesper.history"); else System.setProperty("vesper.history",before);
            try (var files=Files.list(scratch)) { for (Path file:files.toList()) Files.delete(file); }
            Files.delete(scratch);
        }
    }

    private static AllyHistory.Match match(int id,String map,int order,int length,boolean raid) {
        return new AllyHistory.Match("%08x".formatted(id)+"0".repeat(56),map,length,id!=1,List.of(
                new AllyHistory.Sample(ONE,-order,1,7000,raid ? 8100 : -1,9000,id==1 ? 12 : 1,0),
                new AllyHistory.Sample(TWO,order,2,-1,-1,-1,0,0)));
    }
    private static void history(Path folder) throws Exception {
        check(AllyHistory.player("  SEAT1 ").equals(ONE),"inconsistent player key");
        var first=match(1,"road",1,15000,true);
        AllyHistory.record(first,null,1);
        for (int i=0;i<4;i++) check(AllyHistory.record(first,null,1).contains("duplicate"),"duplicate accepted");
        AllyHistory.record(match(2,"road",1,15000,true),null,2);
        AllyHistory.record(match(3,"road",-1,15000,true),null,3);
        AllyHistory.record(match(4,"crown",1,15000,true),null,4);
        AllyHistory.record(match(5,"road",1,11000,true),null,5);
        check(AllyHistory.load().suggest(NORTH)==null,"learned from swapped seat, short game, wrong map or duplicate");
        AllyHistory.record(match(6,"road",1,15000,false),null,6);
        AllyHistory.record(match(7,"road",1,15000,true),null,7);
        var plan=AllyHistory.load().suggest(NORTH);
        check(plan!=null && plan.raids()==3 && plan.evidence().size()==4 && plan.reasons().contains("000000070000")
                && !plan.reasons().contains("000000030000"),"evidence selection");
        check(AllyHistory.load().suggest(new AllyHistory.Profile("road",TWO,-1))==null,"transferred profile");
        var ledger=Files.readString(folder.resolve("matches.tsv"));
        check(!ledger.toLowerCase(Locale.ROOT).contains("seat"),"raw aliases persisted");
        var trial=folder.resolve("receipt");
        new AllyHistory.Trial(NORTH,8,1800).write(trial);
        try {
            AllyHistory.record(match(8,"road",1,15000,true),trial,7);
            throw new AssertionError("wrong receipt accepted");
        } catch (java.io.IOException expected) {}
        AllyHistory.record(match(8,"road",1,15000,true),trial,8);
        var report=AllyHistory.command("show");
        check(report.contains("Usual · games 4") && report.contains("Extra · games 1")
                && report.contains("1:15") && report.contains("short, excluded"),"comparison missing "+report);
        Path html=AllyHistory.writeReport(HistoryReport::render);
        String view=Files.readString(html);
        check(view.contains("Offer extra cover") && view.contains("000000070000") && !view.contains("Seat1"),"HTML view");
        AllyHistory.pause(NORTH);
        check(!Files.exists(html),"stale report");
        check(AllyHistory.load().suggest(NORTH)==null,"paused suggestion");
        AllyHistory.command("resume",NORTH.key());
        check(AllyHistory.load().suggest(NORTH)!=null,"resume");
        for (int i=9;i<=11;i++) AllyHistory.record(match(i,"road",1,15000,false),null,i);
        check(AllyHistory.load().suggest(NORTH)==null,"old pattern survived recent quiet games");
        AllyHistory.command("forget",NORTH.key());
        report=AllyHistory.command("show");
        check(!report.contains(NORTH.key()) && report.contains("road-NE-") && report.contains("crown-NW-"),"scoped forget");
        AllyHistory.command("reset");
        check(AllyHistory.load().suggest(NORTH)==null,"reset");
        System.out.println("PASS history persistence, identity and seat isolation, deduplication, comparison, recency, pause and reset");
    }

    private final List<Message> inbox=new ArrayList<>();
    private final List<String> sent=new ArrayList<>(),prompts=new ArrayList<>();
    private final AllyRadio radio=new AllyRadio(this,null);
    private int expected=1;
    public int getPlayerCount() { return 3; }
    public List<Message> receive() { var batch=List.copyOf(inbox); inbox.clear(); return batch; }
    public boolean sendToAll(byte[] data) { throw new AssertionError("public history"); }
    public boolean send(byte[] data,int[] recipients) {
        check(data[0]==1 && Arrays.equals(recipients,new int[]{expected}),"leaked private history");
        sent.add(AllyRadio.decode(data));
        return true;
    }

    private void conversation(AllyHost h,LiveGame live,ReplayRuntime rt,Path folder,boolean model) throws Exception {
        var sim=rt.getGame();
        h.attachRadio(radio,true);
        radio.connect(prompts::add);
        h.learning=new AllyLearning(AllyHistory.load());
        var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,h.center)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<12;i++)
                Objects.requireNonNull(sim.getTriggerUnitActions().createUnit(PROTOSS_DRAGOON,
                        home.getX()+160+i%4*64,home.getY()+i/4*64,h.center,100000));
        } finally { scope.endFramePhase(); }
        for (int f=0;f<=480;f++) {
            check(h.tick(live,sim),"match ended");
            live.exchangeTurn(sim.getCurrentFrame());
            rt.step(GameSpeed.FASTEST_DURATION);
        }
        check(sent.size()==1 && sent.getFirst().contains("3/3") && h.patrolTicket(1,true)==1
                && h.patrolTicket(1,false)==0 && h.patrolTicket(2,true)==0,"wrong patrol recipient "+sent);
        expected=2;
        inbox.add(new Message(2,AllyRadio.encode("Yes please",true)));
        radio.tick(live,sim,h);
        check(!prompts.getFirst().contains("early_patrol") && !radio.decision("decide 1 patrol_accept air attack Yes.")
                && radio.decision("decide 1 patrol_accept keep keep Yes."),"untrusted intent");
        radio.tick(live,sim,h);
        check(sent.getLast().startsWith("No current") && h.patrolTicket(1,true)==1,"someone else's approval");
        expected=1;
        check(h.patrolOrder(1,true,1,300,"patrol_accept").startsWith("No current"),"late acceptance");
        try (var mind=model ? new AllyMind(radio) : null) {
            request(h,live,rt,"Would the extra guards leave your own base exposed?",2,"patrol_reserve",model);
            check(sent.getLast().contains("six at home"),"incorrect reserve answer "+sent);
            check(h.patrolTicket(1,true)==1,"accepted a question");
            request(h,live,rt,"Which previous games made you suggest this patrol?",3,"patrol_why",model);
            check(sent.getLast().contains("00000003@5:40") && h.patrolTicket(1,true)==1,"missing patrol evidence "+sent);
            request(h,live,rt,"Yes, let's try those extra guards at my main this game.",4,"patrol_accept",model);
            check(h.patrolTicket(1,true)==2,"offer ignored "+sent);
            for (int i=0;i<100;i++) {
                check(h.tick(live,sim),"match ended");
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
            }
            request(h,live,rt,"Doch lieber nicht, lass die extra Patrouille diesmal weg.",5,"patrol_skip",model);
            check(h.patrolTicket(1,true)==0 && sent.getLast().startsWith("Skipping"),"cancellation "+sent);
            check(h.patrolOrder(1,true,1,8,"patrol_accept").startsWith("No current"),"resurrected patrol");
        }
        var path=folder.resolve("assignment");
        h.learning.finish(path);
        var trial=AllyHistory.Trial.read(path,match(12,"road",1,15000,false),(int)live.getReplay().getHeader().getRandomSeed());
        check(trial.duration()>0 && trial.duration()<=100 && trial.profile().equals(NORTH),"allocation receipt "+trial);
        System.out.println("PASS "+(model?"live ":"")+"private patrol suggestion, question, acceptance, assignment, cancellation and stale responses");
    }

    private void request(AllyHost h,LiveGame live,ReplayRuntime rt,String text,int id,String action,boolean model) throws Exception {
        int count=sent.size();
        inbox.add(new Message(1,AllyRadio.encode(text,true)));
        radio.tick(live,rt.getGame(),h);
        if (!model) check(radio.decision("decide "+id+" "+action+" keep keep OK."),"intent format");
        long deadline=System.nanoTime()+16_000_000_000L;
        while (sent.size()==count && System.nanoTime()<deadline) {
            radio.tick(live,rt.getGame(),h);
            Thread.sleep(25);
        }
        check(sent.size()==count+1,"missing patrol reply");
        if (model) System.out.println("TEST MODEL "+text+" -> "+sent.getLast());
    }
}
