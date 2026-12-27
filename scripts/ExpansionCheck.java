import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Offline allied chat with two senders, real ping history and synthetic units. */
final class ExpansionCheck implements ScrGameChat {
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }
    private final List<Message> incoming=new ArrayList<>();
    private final List<String> sent=new ArrayList<>(),prompts=new ArrayList<>();
    private final AllyRadio radio=new AllyRadio(this,null);
    private final AllyHost host;
    private final LiveGame live;
    private final Game sim;
    private int expected;

    public int getPlayerCount() { return 3; }
    public List<Message> receive() { var batch=List.copyOf(incoming); incoming.clear(); return batch; }
    public boolean sendToAll(byte[] packet) { throw new AssertionError("public escort reply"); }
    public boolean send(byte[] data,int[] recipients) {
        String line=AllyRadio.decode(data);
        check(line!=null && data.length<=81,"invalid message");
        if (expected==0)
            check(data[0]==0 && recipients.length==2,"wrong team audience");
        else check(data[0]==1 && Arrays.equals(recipients,new int[]{expected}),"leaked escort reply "+line);
        sent.add(line);
        return true;
    }

    private ExpansionCheck(AllyHost h,LiveGame live,Game sim) {
        host=h; this.live=live; this.sim=sim;
        host.attachRadio(radio,true);
        radio.connect(prompts::add);
    }

    private void ping(int net,AllyMines.Site site) {
        live.recordTurnStep(List.of(PingInputCheck.ping(net,site.x(),site.y())),sim.getCurrentFrame());
        radio.tick(live,sim,host);
    }
    private void ask(int net,boolean whisper,String text) {
        expected=whisper ? net : 0;
        incoming.add(new Message(net,AllyRadio.encode(text,whisper)));
        radio.tick(live,sim,host);
    }
    private String answer(int id,String decision) {
        int count=sent.size();
        check(radio.decision("decide "+id+" "+decision+" keep keep Speculative."),"invalid action "+decision);
        radio.tick(live,sim,host);
        check(sent.size()==count+1 && !sent.contains("Speculative."),"unexpected acknowledgement "+sent);
        return sent.getLast();
    }
    private void converse(String text) throws Exception {
        int n=sent.size();
        ask(1,true,text);
        long limit=System.nanoTime()+16_000_000_000L;
        while (sent.size()==n && System.nanoTime()<limit) {
            radio.tick(live,sim,host);
            Thread.sleep(25);
        }
        check(sent.size()==n+1,"missing live reply");
        System.out.println("TEST MODEL "+text+" -> "+sent.getLast());
    }

    static void run(AllyHost h,LiveGame live,ReplayRuntime rt,boolean model) throws Exception {
        var sim=rt.getGame();
        MineCheck.check(h,sim);
        var t=new ExpansionCheck(h,live,sim);
        var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,h.center)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<12;i++)
                Objects.requireNonNull(sim.getTriggerUnitActions().createUnit(PROTOSS_DRAGOON,
                        home.getX()+160+i%4*64,home.getY()+i/4*64,h.center,100000));
        } finally { scope.endFramePhase(); }
        for (int i=0;i<49;i++) {
            check(h.tick(live,sim),"match ended");
            live.exchangeTurn(sim.getCurrentFrame());
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
        }
        var sites=new AllyMines(h.scenario);
        var first=sites.resolve(live.findSlot(1),"natural",null);
        var second=sites.resolve(live.findSlot(2),"natural",null);
        String request="Vesper, can you guard my builder while I take this mine?";
        boolean crown=h.name.contains("Crown");
        t.ping(2,second);
        t.ask(1,true,request);
        check(!t.radio.decision("decide 1 expand_ping air attack Yes.") &&
                !t.radio.decision("decide 1 expand_12,55 keep keep Yes."),"untrusted coordinates or mixed actions");
        check(t.answer(1,"expand_ping").contains("Which mine") && !h.escorting(),"borrowed ping");
        if (!model || !crown) {
            t.ask(1,true,request);
            t.ping(1,first);
            check(t.answer(2,"expand_ping").contains("changed") && !h.escorting(),"retargeted late answer");
        }
        if (model) try (var mind=new AllyMind(t.radio)) {
            t.converse(crown ? "I'm expanding to my natural. Could you protect my SCV on the way?" : request);
            check(h.escorting(),"no escort "+t.sent);
            t.converse("Wie laeuft es mit dem Geleitschutz fuer meine Expansion?");
            check(!h.expansionStatus(true,1).contains("returning"),"status changed assignment");
            t.converse("Ich breche die Expansion ab. Hol deine Eskorte nach Hause.");
        } else if (crown) {
            t.ask(1,true,request);
            t.ask(1,true,"Never mind, cancel my escort.");
            check(t.answer(3,"expand_ping").contains("Sending") && h.escorting(),"failed dispatch");
            check(t.answer(4,"expand_cancel").contains("Calling"),"missed immediate cancellation");
        } else {
            t.ask(1,true,request);
            check(t.answer(3,"expand_ping").contains("Sending") && h.escorting(),"failed dispatch "+t.sent);
            t.ask(2,true,"Vesper, cancel my escort.");
            check(t.prompts.getLast().contains("your expansion=none") && t.answer(4,"expand_cancel").contains("No escort"),
                    "cross-player cancellation");
            t.ask(1,false,"Vesper, release my escort.");
            check(t.prompts.getLast().contains("your expansion=none") && t.answer(5,"expand_cancel").contains("No escort"),
                    "private escort leaked to team");
            t.ask(1,true,"Bring them home.");
            t.ask(1,true,"Cancel the escort.");
            check(t.answer(6,"expand_cancel").contains("Calling"),"missed cancellation");
            check(t.answer(7,"expand_cancel").contains("changed"),"delayed cancellation");
        }
        check(h.expansionStatus(true,1).contains("returning"),"no return "+t.sent);
        System.out.println("PASS "+h.name+(model?" live":"")+" escort requests, sender, ping validity and release");
    }
}
