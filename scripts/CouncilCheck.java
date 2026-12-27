import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Offline fixtures. No network game, and only synthetic text when --model-chat is selected. */
final class CouncilCheck {
    private static void check(boolean pass,String message) { CheckAlly.check(pass,message); }
    private static final int T=20000;

    static void intel() {
        var intel=new AllyIntel();
        intel.sighting(3,ZERG_HATCHERY,1,1000,1000,T);
        intel.sighting(3,ZERG_LAIR,2,1192,1000,T);
        intel.sighting(3,ZERG_HIVE,3,2000,2000,T);
        intel.sighting(4,PROTOSS_NEXUS,4,3000,3000,T);
        for (int w=0;w<11;w++) intel.sighting(3,ZERG_DRONE,w,1000,1000,T);
        intel.finish(T,(x,y)->false);
        check(intel.strongest(T,0,0)==null,"cluster, normal economy or mixed players counted");
        intel.sighting(3,ZERG_HATCHERY,5,3000,3000,T);
        var best=intel.strongest(T,0,0);
        check(best!=null && best.owner()==3 && best.x()==1000 && best.evidence().equals("3 Zerg bases"),"wrong economic target");
        intel.announced(best,T);
        check(intel.strongest(T+240,0,0)==null,"duplicate offer");
        intel.finish(T+24,(x,y)->x==1000);
        check(!intel.stillKnown(best),"vanished base retained");
        var factories=new AllyIntel();
        factories.sighting(2,TERRAN_COMMAND_CENTER,10,2000,1500,T);
        for (int i=0;i<5;i++) factories.sighting(2,TERRAN_FACTORY,i,2200+i*160,1500,T);
        factories.finish(T,(x,y)->false);
        check(factories.strongest(T,0,0).evidence().contains("5 Terran"),"missed military production");
        factories.finish(T+8*AllyIntel.MINUTE,(x,y)->false);
        check(factories.strongest(T+8*AllyIntel.MINUTE,0,0)==null,"stale scouting");
        System.out.println("PASS distinct sites, production, owners, cooldown, loss of confirmation and fog expiry");
    }

    private static final class Channel implements ScrGameChat {
        final List<Message> incoming=new ArrayList<>();
        final List<String> sent=new ArrayList<>();
        public int getPlayerCount() { return 3; }
        public List<Message> receive() { var batch=List.copyOf(incoming); incoming.clear(); return batch; }
        public boolean sendToAll(byte[] packet) { throw new AssertionError("public strategy call"); }
        public boolean send(byte[] data,int[] recipients) {
            Arrays.sort(recipients);
            check(Arrays.equals(recipients,new int[]{1,2}) && data[0]==0,"wrong audience");
            String text=AllyRadio.decode(data);
            check(text!=null && data.length<=81,"invalid proposal");
            sent.add(text);
            return true;
        }
        void ask(int player,String line) { incoming.add(new Message(player,AllyRadio.encode(line,false))); }
    }

    static void exercise(AllyHost host,LiveGame live,Game sim,boolean model) throws Exception {
        var channel=new Channel();
        var radio=new AllyRadio(channel,null);
        var prompts=new ArrayList<String>();
        host.attachRadio(radio,true);
        radio.connect(prompts::add);
        int me=host.center, enemy=(me+2)%6;
        var pool=sim.getUnitSystem().getUnitPool();
        var home=pool.getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
        Unit depot=null;
        for (int i=pool.getFirstOwnerIndex(enemy);i!=0;i=pool.getNextOwnerIndex(i)) {
            var u=pool.getUnit(i);
            if (Set.of(PROTOSS_NEXUS,TERRAN_COMMAND_CENTER,ZERG_HATCHERY).contains(u.getUnitId())) depot=u;
        }
        check(depot!=null,"missing fixture depot");
        var target=depot.getSpriteOrNull();
        var actions=sim.getTriggerUnitActions();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<24;i++) {
                int dx=i%6*48,dy=i/6*48;
                check(actions.createUnit(PROTOSS_SCOUT,home.getX()+120+dx,home.getY()+dy,me,100000)!=null,"our fighter");
                if (i<17) {
                    var hostile=actions.createUnit(PROTOSS_SCOUT,target.getX()-200+dx,target.getY()+dy,enemy,100000);
                    hostile.getSpriteOrNull().setVisibilityFlags(1<<me);
                }
            }
            target.setVisibilityFlags(0);
            for (int f=T; f<=T+144; f+=24) { sim.setCurrentFrame(f); host.tick(live,sim); }
            check(host.proposalId()==0,"attacked a hidden target");
            target.setVisibilityFlags(1<<me);
            int f=T+288;
            sim.setCurrentFrame(f);
            host.tick(live,sim);
            String tile=target.getX()/32+","+target.getY()/32;
            check(host.proposalId()==f && channel.sent.getLast().contains(tile) && channel.sent.getLast().contains("17 "),
                    "missing offer "+channel.sent+" "+host.situation());
            System.out.println("TEST OFFER "+channel.sent.getLast());
            int count=channel.sent.size();
            sim.setCurrentFrame(f+480);
            host.tick(live,sim);
            check(channel.sent.size()==count && host.situation().contains("counterplan=offered"),"silence was consent or duplicate offer");
            if (model) {
                try (var mind=new AllyMind(radio)) {
                    String[][] dialogue={
                        {"Vesper, why them?", "offered"},
                        {"Vesper, sounds good to me.", "staging"},
                        {"Are we ready yet, Vesper?", "staging"},
                        {"Vesper, let's hit them now!", "committed"}
                    };
                    for (int i=0;i<dialogue.length;i++) {
                        int before=channel.sent.size();
                        channel.ask(1+i%2,dialogue[i][0]);
                        long start=System.nanoTime();
                        while (channel.sent.size()==before && System.nanoTime()-start<16_000_000_000L) {
                            radio.tick(live,sim,host);
                            Thread.sleep(25);
                        }
                        check(channel.sent.size()==before+1 && host.situation().contains("counterplan="+dialogue[i][1]),
                                "unexpected model response "+channel.sent+" "+host.situation());
                        System.out.println("TEST MODEL "+dialogue[i][0]+" -> "+channel.sent.getLast());
                    }
                }
            } else {
                channel.ask(1,"Vesper, sounds good.");
                channel.ask(2,"Wait, Vesper!");
                channel.ask(1,"Vesper, go!");
                radio.tick(live,sim,host);
                check(prompts.size()==3 && prompts.getFirst().contains("counterplan=offered") &&
                        prompts.getFirst().contains(tile),"missing proposal context");
                check(radio.decision("decide 1 keep keep prepare I'll wait for your signal."),"stage");
                radio.tick(live,sim,host);
                sim.setCurrentFrame(f+504);
                host.tick(live,sim);
                check(host.situation().contains("counterplan=staging") && channel.sent.getLast().contains("Waiting"),"early release");
                check(radio.decision("decide 2 keep keep regroup Holding.") &&
                        radio.decision("decide 3 keep keep attack Stale launch."),"queue decisions");
                radio.tick(live,sim,host);
                check(host.situation().contains("order=regroup") && host.proposalId()==0
                        && channel.sent.getLast().equals("Holding."),"veto overridden by stale launch");
                System.out.println("PASS "+host.name+" ally-only proposal, staging, veto and stale launch");
                host.applyDecision("keep","keep","auto");
                // Revisit after the cooldown. Leave the offer unanswered until it lapses.
                int next=f+11*AllyIntel.MINUTE;
                for (int step=0;step<12 && host.proposalId()==0;step++) {
                    sim.setCurrentFrame(next+24*step);
                    host.tick(live,sim);
                }
                check(host.proposalId()>=next,"missing second offer "+host.situation());
                int expires=host.proposalId()+2*AllyIntel.MINUTE;
                sim.setCurrentFrame(expires-1);
                host.tick(live,sim);
                check(host.situation().contains("counterplan=offered"),"premature expiry");
                sim.setCurrentFrame(expires);
                host.tick(live,sim);
                check(host.proposalId()==0 && host.situation().contains("order=auto")
                        && channel.sent.stream().noneMatch(s -> s.contains("Moving out")),"silence triggered a launch");
                System.out.println("PASS "+host.name+" unanswered offer expired after two minutes without launch");
                return;
            }
            sim.setCurrentFrame(f+528);
            host.tick(live,sim);
            check(channel.sent.getLast().contains("Moving out") && channel.sent.getLast().contains(tile)
                    && host.situation().contains("attacking at "+tile),"wrong target "+host.situation());
            System.out.println("PASS explicit launch to proposed base "+tile);
        } finally { scope.endFramePhase(); }
    }
}
