import java.util.*;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Exercise the real chat and order paths using a synthetic, deliberately delayed worker. */
final class CoordinationCheck implements ScrGameChat {
    private final AllyRadio radio=new AllyRadio(this,null);
    private final List<Message> inbox=new ArrayList<>();
    private final List<String> sent=new ArrayList<>(), feedback=new ArrayList<>(), prompts=new ArrayList<>();
    private final AllyHost host;
    private final LiveGame live;
    private final Game sim;
    private boolean whisper;

    public static void main(String[] args) throws Exception {
        try (var work=WorkService.create(WorkSettings.createDefault());
             var data=GameData.loadFrom(LocalLanGuest.INSTALL,work.getRoot().getCompute())) {
            for (String key:List.of("road","crown"))
                SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->
                        new CoordinationCheck(h,live,rt.getGame()).exercise());
            if (List.of(args).contains("--model-chat"))
                SupportCheck.quietGame(new AllyHost("road",2),data,(h,live,rt)->
                        new CoordinationCheck(h,live,rt.getGame()).conversation());
        }
    }

    private CoordinationCheck(AllyHost h,LiveGame game,Game sim) {
        host=h;
        live=game;
        this.sim=sim;
        h.attachRadio(radio,true);
        radio.connect(prompts::add);
        radio.feedback(feedback::add);
    }

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    public int getPlayerCount() { return 3; }
    public List<Message> receive() { var batch=List.copyOf(inbox); inbox.clear(); return batch; }
    public boolean sendToAll(byte[] packet) { throw new AssertionError("public reply"); }
    public boolean send(byte[] data,int[] recipients) {
        Arrays.sort(recipients);
        check(Arrays.equals(recipients,whisper ? new int[]{1} : new int[]{1,2}) && data[0]==(whisper ? 1 : 0),"audience");
        check(data.length<=81,"oversize");
        sent.add(AllyRadio.decode(data));
        return true;
    }

    private void mark(int net,int x,int y) {
        live.recordTurnStep(List.of(PingInputCheck.ping(net,x,y)),sim.getCurrentFrame());
        radio.tick(live,sim,host);
    }
    private int ask(String question) {
        int id=prompts.size()+1;
        inbox.add(new Message(1,AllyRadio.encode(question,whisper)));
        radio.tick(live,sim,host);
        check(prompts.size()==id && radio.awaitingReply(sim.getCurrentFrame()),"missing request");
        return id;
    }
    private void answer(int id,String action) {
        check(radio.decision("decide "+id+" keep keep "+action+" Unverified wording."),"invalid decision");
        radio.tick(live,sim,host);
    }
    private int revealDepot() {
        var pool=sim.getUnitSystem().getUnitPool();
        var types=sim.requireGameData().getUnitTypes();
        int enemy=(host.center+3)%6;
        int index=pool.getFirstOwnerIndex(enemy);
        while (index!=0 && (types.getFlags(pool.getUnit(index).getUnitId())&UnitTypeFlags.RESOURCE_DEPOT)==0)
            index=pool.getNextOwnerIndex(index);
        var depot=pool.getUnit(index).requireSprite();
        depot.setVisibilityFlags(1<<host.center);
        return index;
    }

    private void turn(String text) throws Exception {
        int count=sent.size();
        inbox.add(new Message(1,AllyRadio.encode(text,false)));
        long start=System.nanoTime();
        while (count==sent.size() && System.nanoTime()-start<16_000_000_000L) {
            radio.tick(live,sim,host);
            Thread.sleep(20);
        }
        check(sent.size()==count+1,"missing live reply");
        System.out.println("MODEL "+(System.nanoTime()-start)/1000000+" ms "+sent.getLast());
    }

    private void conversation() throws Exception {
        var depot=sim.getUnitSystem().getUnitPool().getUnit(revealDepot()).requireSprite();
        radio.enableBanter();
        try (var worker=new AllyMind(radio)) {
            turn("Vesper, choose a base and organize a push. Wait for us.");
            check(host.leadTarget()!=null && host.teamState().contains("permission=waiting"),"delegation");
            int id=host.leadIdentity();
            turn("Vesper, are we moving yet?");
            check(host.leadIdentity()==id && host.teamState().contains("permission=waiting"),"question launched troops");
            mark(1,depot.getX(),depot.getY());
            turn("Vesper, geh jetzt dort voran. Ich folge dir.");
            check(host.leadIdentity()==id && host.teamState().contains("permission=go"),"marked launch");
            turn("Vesper, stop the attack and regroup at home.");
            check(host.leadTarget()==null,"recall failed");
        }
        System.out.println("PASS live worker, delegation, follow-up, marked launch and recall");
    }

    private void exercise() {
        var depot=sim.getUnitSystem().getUnitPool().getUnit(revealDepot()).requireSprite();
        int x=depot.getX(), y=depot.getY(), enemy=(host.center+3)%6;
        mark(1,x,y);
        check(host.leadVersion()==0 && sent.isEmpty(),"ping alone issued orders");
        int old=ask("Vesper, move out!");
        int plan=ask("Vesper, can you organize a push here?");
        check(prompts.getLast().contains("your ping matches s0"),"missing sighting");
        check(!radio.decision("decide "+plan+" keep keep go_s9 Bad.")
                && !radio.decision("decide "+plan+" keep air go_ping Bad."),"mixed or unbound decision");
        mark(2,x+(x>4096 ? -40 : 40)*32,y);
        mark(1,x+32,y-3*32);
        answer(plan,"plan_ping");
        var target=host.leadTarget();
        check(target!=null && target.owner()==enemy && sent.getLast().contains("Rally"),"no rally "+sent);
        check(feedback.getLast().equals("0\tfeedback\t"+plan+"\t"+sent.getLast()),"worker got imaginary reply");
        answer(old,"attack");
        check(sent.size()==1 && host.teamState().contains("permission=waiting"),"late launch");
        int go=ask("Vesper, take us in!");
        mark(1,x-2*32,y);
        answer(go,"go_ping");
        check(host.teamState().contains("permission=go") && host.leadTarget()==target,"lost objective");
        whisper=true;
        answer(ask("Please wait for my tanks."),"wait_plan");
        check(host.teamState().contains("permission=waiting"),"hold failed");
        int changed=ask("Move to that outpost now.");
        mark(1,x+(x>4096 ? -40 : 40)*32,y);
        answer(changed,"go_ping");
        check(host.leadTarget()==target && host.teamState().contains("permission=waiting")
                && sent.getLast().contains("clear mark"),"silently redirected");
        int previous=ask("Lead us in.");
        answer(ask("Pull back."),"regroup");
        answer(previous,"go_current");
        check(host.leadTarget()==null && !radio.awaitingReply(0),"canceled push revived");
        // Confirm the other spot to scout it. A new hostile mark should
        // subsequently outrank the scout destination for a move-out call.
        int far=x+(x>4096 ? -40 : 40)*32;
        mark(1,far,y);
        answer(ask("Could you scout over there?"),"scout_map");
        check(host.leadTarget()!=null && host.leadTarget().owner()<0 && host.leadTarget().x()==far,"lost scout mark");
        mark(1,x,y);
        mark(1,x,y);
        answer(ask("Move in now!"),"go_current");
        check(host.leadTarget()!=null && host.leadTarget().owner()==enemy && host.teamState().contains("permission=go"),
                "scouting point mistaken for attack target");
        check(feedback.size()==sent.size(),"spurious worker history");
        System.out.println("PASS "+host.name+" chat, feedback, rally, repeated marks, veto and stale launch");
    }
}
