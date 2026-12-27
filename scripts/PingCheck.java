import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Offline ping and conversation checks. Only the two synthetic humans supply requests. */
final class PingCheck implements ScrGameChat {
    private record Bridge(int x,int y) {
        String tile() { return x+","+y; }
        boolean near(Unit u) {
            var s=u.getSpriteOrNull();
            return s!=null && Math.hypot(s.getX()-x*32,s.getY()-y*32)<=9*32;
        }
    }
    private static void check(boolean pass,String message) { CheckAlly.check(pass,message); }
    private final AllyHost host;
    private final LiveGame live;
    private final ReplayRuntime rt;
    private final Game sim;
    private final AllyRadio radio=new AllyRadio(this,null);
    private final List<Message> inbox=new ArrayList<>();
    private final List<String> sent=new ArrayList<>(), prompts=new ArrayList<>();
    private final List<Unit> eyes=new ArrayList<>(), fighters=new ArrayList<>();
    private final Bridge watch, post;
    private boolean expectWhisper;
    private int serial;

    public int getPlayerCount() { return 3; }
    public List<Message> receive() { var batch=List.copyOf(inbox); inbox.clear(); return batch; }
    public boolean sendToAll(byte[] packet) { throw new AssertionError("public ping reply"); }
    public boolean send(byte[] data,int[] recipients) {
        Arrays.sort(recipients);
        check(Arrays.equals(recipients,expectWhisper ? new int[]{1} : new int[]{1,2})
                && data[0]==(expectWhisper ? 1 : 0),"wrong ping audience "+AllyRadio.decode(data));
        String line=AllyRadio.decode(data);
        check(line!=null && data.length<=81,"invalid ping reply");
        sent.add(line);
        return true;
    }

    static void run(GameData data,boolean model) throws Exception {
        for (String key:List.of("crown","road")) {
            var h=new AllyHost(key,2);
            var table=CheckAlly.seats(h,false);
            var opts=LobbyTable.createResolutionOptions(AllyHost.TVB);
            int seed=AllyStarts.choose(table,opts,h.center,CheckAlly.FIXTURE_SEED);
            var mpq=MpqArchive.open(h.map);
            var setup=MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY),"Seat0",table,opts,
                    AllyHost.TVB.createTemplate(),GameSpeed.FASTEST,true);
            setup.setMapArchive(mpq);
            setup.setNetworkGameInformation("Neighbors",24);
            var live=new LiveGame(setup,seed,0);
            try (var rt=ReplayRuntime.createLiveGame(live.getReplay(),h.scenario,data,live.getLocalPlayer(),
                    live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000)) {
                rt.setSourceFile(GameSourceFile.read(h.map));
                live.startSession(rt.getGame(),rt.getFrameTiming());
                rt.start(0);
                if (rt.getFailure()!=null) throw rt.getFailure();
                live.attachReplaySession(rt.getSession());
                new PingCheck(h,live,rt).exercise(model && key.equals("road"));
            }
        }
    }

    private PingCheck(AllyHost host,LiveGame live,ReplayRuntime rt) {
        this.host=host;
        this.live=live;
        this.rt=rt;
        sim=rt.getGame();
        watch=host.center==0 ? new Bridge(32,33) : new Bridge(53,162);
        post=host.center==0 ? new Bridge(102,80) : new Bridge(47,76);
        host.attachRadio(radio,true);
        radio.connect(prompts::add);
    }

    private void advance(int frames) throws Exception {
        for (int i=0;i<frames;i++) {
            check(host.tick(live,sim),"ping fixture ended early");
            live.exchangeTurn(sim.getCurrentFrame());
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
        }
    }

    private void reinforce(int total) {
        var units=sim.getTriggerUnitActions();
        var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,host.center)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            eyes.add(Objects.requireNonNull(units.createUnit(PROTOSS_OBSERVER,
                    home.getX()+160,home.getY(),host.center,100000)));
            for (int i=fighters.size();i<total;i++)
                fighters.add(Objects.requireNonNull(units.createUnit(PROTOSS_ZEALOT,
                        home.getX()+140+48*(i%4),home.getY()+48*(i/4),host.center,100000)));
        } finally { scope.endFramePhase(); }
    }

    private void ping(int net,Bridge b) {
        live.recordTurnStep(List.of(PingInputCheck.ping(net,b.x*32,b.y*32)),sim.getCurrentFrame());
        radio.tick(live,sim,host);
    }

    private int ask(int net,String question) {
        inbox.add(new Message(net,AllyRadio.encode(question,expectWhisper)));
        radio.tick(live,sim,host);
        return ++serial;
    }

    private String answer(int id,String action) {
        int before=sent.size();
        check(radio.decision("decide "+id+" "+action+" keep keep Acknowledged."),"invalid decision "+action);
        radio.tick(live,sim,host);
        check(sent.size()==before+1,"missing reply "+id+" "+sent);
        return sent.getLast();
    }

    private void converse(int net,String question) throws Exception {
        int before=sent.size();
        ask(net,question);
        long start=System.nanoTime();
        while (sent.size()==before && System.nanoTime()-start<16_000_000_000L) {
            Thread.sleep(25);
            radio.tick(live,sim,host);
        }
        check(sent.size()==before+1,"missing model reply "+question+" "+sent);
        System.out.println("TEST MODEL "+question+" -> "+sent.getLast());
    }

    private void idle() {
        String s=host.situation();
        check(!s.contains("watch at ") && !s.contains("post at "),"unexpected dispatch "+s);
    }

    private void exercise(boolean model) throws Exception {
        String see="Vesper, can you keep an eye on that bridge?";
        String hold="Vesper, could you send a few troops to guard the spot I pinged?";
        reinforce(7);
        advance(24);
        ping(1,watch);
        ping(2,post);
        idle();
        String noEye=answer(ask(1,see),"watch");
        String noGuard=answer(ask(2,hold),"post");
        idle();
        check(!noEye.equals("Acknowledged.") && !noGuard.equals("Acknowledged."),"false promises on shortages");
        reinforce(12);
        advance(24);
        int stale=ask(1,see);
        ping(1,post);
        check(!answer(stale,"watch").equals("Acknowledged."),"delayed decision was accepted");
        int unclear=ask(1,see);
        check(prompts.getLast().contains("your ping=ambiguous") && prompts.getLast().contains("\tambiguous\t"),"missing ambiguity context");
        check(!answer(unclear,"watch").equals("Acknowledged."),"ambiguous destination accepted");
        idle();
        ping(1,post);
        int expired=ask(1,see);
        advance(504); // Between the map reference lifetime and the chat response deadline.
        check(!answer(expired,"watch").equals("Acknowledged."),"expired target accepted");
        idle();
        // The guest confirms one spot, Vesper sends a warning ping, then the other guest pings.
        ping(1,watch);
        advance(24);
        ping(0,new Bridge(64,40));
        advance(24);
        ping(2,post);
        idle();
        String w="watch at "+watch.tile(), p="post at "+post.tile();
        if (model) {
            try (var mind=new AllyMind(radio)) {
                converse(1,"Vesper, which bridge did I just ping?");
                idle();
                converse(1,see);
                converse(2,hold);
            } finally { radio.connect(prompts::add); }
        } else {
            int first=ask(1,see), second=ask(2,hold);
            check(prompts.get(first-1).contains("\tconfirmed\t") && prompts.get(second-1).contains("\tconfirmed\t")
                    && prompts.get(first-1).contains("bridge ("+watch.tile()+")")
                    && prompts.get(second-1).contains("bridge ("+post.tile()+")")
                    && !prompts.get(first-1).contains(post.tile()) && !prompts.get(second-1).contains(watch.tile()),
                    "wrong player context "+prompts);
            answer(second,"post");
            answer(first,"watch");
        }
        String status=host.situation();
        check(status.contains(w) && status.contains(p) && !status.contains("on site"),"wrong assignments "+status+" "+sent);
        int sentBefore=sent.size();
        int start=sim.getCurrentFrame(),eyeArrival=-1,guardArrival=-1;
        while (sim.getCurrentFrame()-start<2160 && (eyeArrival<0 || guardArrival<0)) {
            advance(24);
            status=host.situation();
            if (eyeArrival<0 && status.contains(w+" on site")) eyeArrival=sim.getCurrentFrame()-start;
            if (guardArrival<0 && status.contains(p+" on site")) guardArrival=sim.getCurrentFrame()-start;
        }
        check(status.contains(w+" on site") && status.contains(p+" on site"),"arrival timeout "+status+" "+sent);
        long near=fighters.stream().filter(post::near).count();
        check(eyes.stream().filter(watch::near).count()==1 && near>=3 && near<=4,"physical arrivals "+near);
        check(sent.size()>=sentBefore+2,"missing arrival reports "+sent);
        System.out.println("PASS "+host.name+" watch "+watch.tile()+" by "+eyeArrival+" frames, guard "+
                post.tile()+" by "+guardArrival+" frames. "+sent.subList(sentBefore,sent.size()));
        if (model) {
            try (var mind=new AllyMind(radio)) {
                converse(1,"Vesper, you can bring the Observer back from my bridge.");
            } finally { radio.connect(prompts::add); }
        } else answer(ask(1,"Vesper, you can recall my Observer."),"release");
        check(!host.situation().contains(w) && host.situation().contains(p),"cancel affected the other player");
        answer(ask(2,"Vesper, stand down the guard at my ping."),"release");
        idle();
        advance(192);
        check(fighters.stream().noneMatch(post::near),"posted guards never left after cancellation");
        ping(2,post);
        int late=ask(2,hold);
        answer(ask(2,"Vesper, forget the guard."),"release");
        int messages=sent.size();
        check(radio.decision("decide "+late+" post keep keep Too late."),"delayed dispatch");
        radio.tick(live,sim,host);
        check(messages==sent.size(),"delayed dispatch overrode cancellation");
        idle();
        System.out.println("PASS "+host.name+" shortages, superseded, ambiguous and expired pings, self ping, separate cancellation");

        // A private assignment and arrival must stay out of public chat and the other player's context.
        ping(1,watch);
        expectWhisper=true;
        answer(ask(1,see),"watch");
        int dispatched=sent.size();
        int deadline=sim.getCurrentFrame()+2160;
        while (sent.size()==dispatched && sim.getCurrentFrame()<deadline) advance(24);
        check(sent.size()==dispatched+1,"missing private arrival "+sent);
        idle();
        int release=ask(1,"Vesper, bring the Observer back.");
        check(prompts.getLast().contains(w),"missing owner's private assignment");
        expectWhisper=false;
        ask(2,"Vesper, what's happening?");
        check(!prompts.getLast().contains(w),"private watch visible to second player");
        expectWhisper=true;
        answer(release,"release");
        ask(1,"Vesper, do I have an active watch?");
        check(!prompts.getLast().contains(w),"private watch still active after release");
        System.out.println("PASS "+host.name+" private assignment, arrival, follow-up and cancellation");

        expectWhisper=false;
        ping(2,post);
        answer(ask(2,hold),"post");
        check(host.situation().contains(p),"missing emergency test guard");
        int beforeRaid=sent.size();
        // A visible raid at the Nexus must release the posted squad on the next scan.
        var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,host.center)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            var attacker=sim.getTriggerUnitActions().createUnit(TERRAN_MARINE,
                    home.getX()+160,home.getY(),(host.center+2)%6,100000);
            attacker.getSpriteOrNull().setVisibilityFlags(1<<host.center);
        } finally { scope.endFramePhase(); }
        advance(24);
        idle();
        check(sent.size()>beforeRaid && sent.getLast().contains(post.tile())
                && sent.getLast().contains("defend"),"missing recall report");
        System.out.println("PASS "+host.name+" emergency recall. "+sent.getLast());
    }
}
