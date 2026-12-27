import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Exercise automatic evidence, human attribution and emergency recall independently of combat RNG. */
final class RetreatCheck implements ScrGameChat {
    private static void check(boolean yes,String message) { CheckAlly.check(yes,message); }
    private final List<Message> incoming=new ArrayList<>();
    private final List<String> sent=new ArrayList<>(),prompts=new ArrayList<>();
    private final AllyRadio radio=new AllyRadio(this,null);
    private final AllyHost host;
    private final LiveGame live;
    private final Game sim;
    private int expected;

    public int getPlayerCount() { return 3; }
    public List<Message> receive() { var batch=List.copyOf(incoming); incoming.clear(); return batch; }
    public boolean sendToAll(byte[] packet) { throw new AssertionError("public retreat chat"); }
    public boolean send(byte[] data,int[] recipients) {
        String line=AllyRadio.decode(data);
        check(line!=null && data.length<=81,"invalid reply");
        if (data[0]==1) check(Arrays.equals(recipients,new int[]{expected}),"wrong private recipient");
        else check(recipients.length==2 && expected==0,"leaked retreat chat "+line);
        sent.add(line);
        return true;
    }

    private RetreatCheck(AllyHost h,LiveGame game,Game sim) {
        host=h; live=game; this.sim=sim;
        host.attachRadio(radio,true);
        radio.connect(prompts::add);
    }

    static void sensor() {
        for (String variant:List.of("pursuit","rally","fog","parallel","stationary","loaded","gap","other loss")) {
            var watch=new AllyWithdrawal();
            for (int step=0;step<2;step++) {
                watch.begin(step*(variant.equals("gap") ? 48 : 24));
                watch.base(1,1000,1000);
                for (int id=1;id<=4;id++) watch.ally(1,id,2500-80*step,1000+12*id);
                watch.ally(1,7,2480,980); // stationary garrison
                if (step==0 || variant.equals("rally"))
                    watch.ally(variant.equals("other loss")?2:1,5,2510,980);
                if (step!=0 && variant.equals("loaded")) watch.unavailable(5,false);
                for (int id=10;id<=12;id++) {
                    int advance=variant.equals("stationary")?0:80*step;
                    watch.pursuer(id,2600-advance,variant.equals("parallel") ? 1180+100*step : 1030);
                }
                watch.finish((x,y)->!variant.equals("fog"));
            }
            var group=watch.choose(1,false);
            check((group!=null)==variant.equals("pursuit"),"withdrawal classification "+variant);
            if (group!=null) check(!group.handles().contains(7),"stationary reinforcements included");
            if (variant.equals("rally")) check(watch.choose(1,true)!=null,"direct cover required a casualty");
        }
        System.out.println("PASS retreat, ordinary rally, fog, loaded unit, parallel movement, lost sight and unrelated losses");
    }

    private void ask(int sender,String text) {
        expected=sender;
        incoming.add(new Message(sender,AllyRadio.encode(text,true)));
        radio.tick(live,sim,host);
    }
    private void answer(int id,String action) {
        check(radio.decision("decide "+id+" "+action+" keep keep Speculative."),"invalid guard response");
        radio.tick(live,sim,host);
        check(!sent.contains("Speculative."),"model supplied a deployment claim");
    }
    private void converse(String text) throws Exception {
        int n=sent.size();
        ask(1,text);
        long deadline=System.nanoTime()+16_000_000_000L;
        while (sent.size()==n && System.nanoTime()<deadline) {
            radio.tick(live,sim,host);
            Thread.sleep(25);
        }
        check(sent.size()==n+1,"missing live retreat reply");
        System.out.println("TEST MODEL "+text+" -> "+sent.getLast());
    }

    static void exercise(AllyHost h,LiveGame live,Game sim,boolean model) throws Exception {
        EscapeCheck.check(h,sim);
        var fixture=new RetreatCheck(h,live,sim);
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            int me=h.center, ally=live.findSlot(1);
            int bx=(me==1?47:102)*32,by=(me==1?76:80)*32,dir=me==1 ? 1 : -1;
            var actions=sim.getTriggerUnitActions();
            var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
            for (int i=0;i<8;i++) {
                int dx=(i%3-1)*40,dy=(i/3-1)*40;
                var friend=actions.createUnit(TERRAN_MARINE,bx-dir*352+dx,by+192+dy,ally,100000);
                friend.getSpriteOrNull().setVisibilityFlags(1<<me);
                check(actions.createUnit(PROTOSS_ZEALOT,home.getX()+190+dx,home.getY()+dy,me,100000)!=null,"reserve");
                if (i<6) check(actions.createUnit(PROTOSS_DRAGOON,bx+dir*416+dx,by-416+dy,me,100000)!=null,"guards");
            }
            for (int f:new int[]{0,24}) {
                sim.setCurrentFrame(f);
                h.tick(live,sim);
            }
            check(!h.covering(),"guard sent on ordinary rally");
            if (model) {
                try (var mind=new AllyMind(fixture.radio)) {
                    fixture.converse("My army is retreating across the bridge, cover us on the way out!");
                    check(h.covering(),"model missed retreat");
                    fixture.converse("Wir sind jetzt alle durch. Hol deine Deckungstruppen zurueck.");
                    check(!h.covering(),"model missed all-clear");
                }
            } else {
                fixture.requestAndRaid();
                var hostile=actions.createUnit(PROTOSS_SCOUT,home.getX()-120,home.getY(),(me+2)%6,100000);
                hostile.getSpriteOrNull().setVisibilityFlags(1<<me);
                sim.setCurrentFrame(72);
                h.tick(live,sim);
                check(!h.covering() && fixture.sent.getLast().contains("Raid at home"),"missed emergency recall");
                fixture.answer(4,"unscreen");
                check(fixture.sent.getLast().contains("situation changed"),"accepted late recall");
                check(!h.covering(),"retreat restarted after recall");
            }
            System.out.println("PASS "+h.name+(model ? " live retreat conversation" :
                    " private screen, wrong sender, raid at home and late cancellation"));
        } finally { scope.endFramePhase(); }
    }

    private void requestAndRaid() {
        check(!radio.decision("decide 1 screen keep attack Attack.") &&
                !radio.decision("decide 2 unscreen air keep Attack."),"mixed orders");
        ask(1,"Cover my escape!");
        answer(1,"screen");
        check(host.covering() && sent.getLast().contains("Sending 6"),"missing rearguard "+sent);
        ask(2,"Bring them back!");
        check(prompts.getLast().contains("retreat cover=none"),"private mission leaked");
        answer(2,"unscreen");
        check(host.covering(),"other player canceled");
        ask(1,"Launch the attack!");
        check(radio.decision("decide 3 keep keep attack Launch."),"attack decision");
        radio.tick(live,sim,host);
        check(sent.getLast().contains("Hold the attack") && host.covering(),"conflicting orders");
        ask(1,"We're clear.");
        check(prompts.getLast().contains("retreat cover=first"),"missing own cover");
        sim.setCurrentFrame(48);
        host.tick(live,sim);
        check(host.covering(),"premature recall");
    }
}
