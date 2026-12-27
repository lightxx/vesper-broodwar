import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;
import static java.lang.System.nanoTime;

/** Opt-in model check. Only synthetic messages leave this offline game. */
final class VoiceCheck implements ScrGameChat {
    private final List<Message> inbox=new ArrayList<>();
    private final List<String> sent=new ArrayList<>();
    private final AllyRadio radio=new AllyRadio(this,null);
    private boolean whisper;

    public int getPlayerCount() { return 3; }
    public List<Message> receive() {
        var batch=List.copyOf(inbox);
        inbox.clear();
        return batch;
    }
    public boolean sendToAll(byte[] packet) { throw new AssertionError("public banter"); }
    public boolean send(byte[] data,int[] recipients) {
        String text=AllyRadio.decode(data);
        CheckAlly.check(text!=null && data.length<=81 && !text.startsWith("@"),"invalid voice reply");
        Arrays.sort(recipients);
        CheckAlly.check(data[0]==(whisper?1:0) && Arrays.equals(recipients,whisper?new int[]{1}:new int[]{1,2}),
                "wrong voice audience");
        sent.add(text);
        return true;
    }

    static void run(GameData data) throws Exception {
        SupportCheck.quietGame(new AllyHost("road",2),data,new VoiceCheck()::conversation);
    }

    private void conversation(AllyHost h,LiveGame live,ReplayRuntime rt) throws Exception {
        h.attachRadio(radio,true);
        radio.enableBanter();
        try (var mind=new AllyMind(radio)) {
            ask(h,live,rt,false,"Vesper, mach mal einen Witz auf deine eigenen Kosten :D",false,"auto");
            var initial=radio.banter().teamVoice();
            CheckAlly.check(initial.kind().equals("quip") && initial.language().equals("de"),"German social intent");
            ask(h,live,rt,true,"Could we skip the jokes for now? I need to concentrate.",true,"auto");
            ask(h,live,rt,true,"You can joke around again. Please bring the banter back!",false,"auto");
            CheckAlly.check(radio.banter().teamVoice()==initial,"whisper changed public tone");
            ask(h,live,rt,false,"Vesper, my glasses failed me again :D Please prioritize detection.",false,"detection");
            CheckAlly.check(sent.getLast().startsWith("Detection first. "),"missing confirmation or punchline");
            var last=radio.banter().teamVoice();
            CheckAlly.check(last.kind().equals("answer") && last.language().equals("en"),"English tactical intent");
        }
        System.out.println("PASS live German banter, private quiet and resume, tactical request with a joke");
    }

    private void ask(AllyHost h,LiveGame live,ReplayRuntime rt,boolean privateLine,String text,
                     boolean quiet,String focus) throws Exception {
        int before=sent.size();
        whisper=privateLine;
        inbox.add(new Message(1,AllyRadio.encode(text,whisper)));
        var sim=rt.getGame();
        long start=nanoTime();
        while (before==sent.size() && nanoTime()-start<14_000_000_000L) {
            CheckAlly.check(h.tick(live,sim),"voice game ended");
            live.exchangeTurn(sim.getCurrentFrame());
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
            if (before==sent.size()) Thread.sleep(GameSpeed.FASTEST_DURATION);
        }
        CheckAlly.check(sent.size()==before+1,"missing or duplicate voice reply for "+text);
        System.out.println("TEST MODEL "+text+" -> "+sent.getLast());
        CheckAlly.check(radio.banter().quiet()==quiet,"wrong quiet preference for "+text);
        String state=h.teamState();
        CheckAlly.check(state.contains("guard=0, order=auto,") && state.contains("priority="+focus+",")
                && !h.reserved() && !h.posts.active(),"unexpected tactical state "+state);
    }
}
