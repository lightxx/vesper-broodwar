import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Match-local evidence, chat attribution and actual SC4J visibility checks. */
final class CounterCheck {
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }

    private static void flock(AllyCounter c,int owner,int count) {
        for (int i=0;i<count;i++) c.fighter(owner,ZERG_MUTALISK,FLYING,1100+i*24,1000);
    }

    static void evidence() {
        for (String test:List.of("split","single","gap","scattered","lingering","stale","repeat")) {
            var c=new AllyCounter();
            for (int i=0;i<=72;i++) {
                c.base(1000,1000);
                switch (test) {
                    case "split" -> { flock(c,3,2); flock(c,4,2); }
                    case "single" -> flock(c,3,1);
                    case "gap" -> { if (i%3!=0) flock(c,3,6); }
                    case "scattered" -> {
                        for (int j=0;j<5;j++) c.fighter(3,ZERG_MUTALISK,FLYING,1024+1000*j,1024);
                    }
                    case "lingering" -> { if (i!=10) flock(c,3,3); }
                    case "stale" -> { if (i<3 || i>=70) flock(c,3,2); }
                    case "repeat" -> { if (i<3 || i>=20) flock(c,3,2); }
                }
                c.fighter(4,ZERG_ZERGLING,BURROWED|REQUIRES_DETECTOR,1100,1000);
                c.finish(i*24);
                check(c.antiAir()==(test.equals("repeat") && i>=21) && !c.detection(),test+" "+i);
            }
        }
        System.out.println("PASS distinct raids, owners, harmless burrows, gaps, stale and scattered aircraft");
    }

    static void check(AllyHost h,LiveGame live,Game sim,boolean model) throws Exception {
        var tactics=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        var economy=new AllyEconomy(AllyStyle.DEFENSE);
        economy.adapt(tactics);
        var c=tactics.counters;
        for (int i=0;i<=3;i++) {
            c.base(1000,1000);
            flock(c,4,5);
            if (i>=2) c.fighter(5,ZERG_LURKER,BURROWED|REQUIRES_DETECTOR,1100,1000);
            c.finish(i*24);
            check(economy.antiAir()==(i>=2) && economy.detection()==(i>=3),"early or late counter");
        }
        check(c.threatenedBase()!=null,"missed home detection");
        for (String focus:List.of("research","air","detection","antiair")) {
            economy.prioritize(focus);
            check(economy.priority().equals(focus) && economy.antiAir()==focus.equals("antiair")
                    && economy.detection()==focus.equals("detection"),"overrode "+focus);
        }
        String report=c.report(72,"research");
        check(report.contains("Orders stand") && !report.contains("research") && AllyRadio.encode(report,false).length<=81,
                "conflict note "+report);
        economy.prioritize("auto");
        check(economy.antiAir() && economy.detection() && c.report(96,"auto")==null,"focus reset or spam");
        c.finish(24*24);
        check(c.report(24*24,"auto").contains("Prioritizing") && c.report(45*24,"auto")==null,"duplicate response");
        c.finish(94*24);
        check(!economy.antiAir() && economy.detection() && c.threatenedBase()==null,"expiry across owners");
        c.finish(124*24);
        check(!economy.detection() && c.context().isEmpty(),"old evidence retained");
        System.out.println("PASS "+h.name+" mixed counters, human priorities, resumption, cooldown and expiry");

        // A visible sprite with no detection bit must not become evidence.
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            int me=h.center, bit=1<<me, foe=(me+3)%6;
            var base=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
            var unit=sim.getTriggerUnitActions().createUnit(TERRAN_WRAITH,base.getX()+240,base.getY(),foe,100000);
            unit.setStatus((unit.getStatus() & ~REQUIRES_DETECTOR)|CLOAKED);
            unit.getSpriteOrNull().setVisibilityFlags(bit);
            var rush=new AllyTactics(h.scenario,AllyStyle.FULL);
            for (int i=0;i<6;i++) {
                unit.setDetectionFlags(i>=2 ? bit : 0);
                unit.getSpriteOrNull().setVisibilityFlags(i==2 || i==3 ? 0 : bit);
                tactics.scan(sim,4000+24*i);
                rush.scan(sim,4000+24*i);
                check(c.detection()==(i==5) && !rush.counters.detection(),"cloak or fog leak "+i);
            }
            check(c.threatenedBase()!=null,"unrecognized detected raid");
        } finally { scope.endFramePhase(); }
        System.out.println("PASS "+h.name+" detection bit, local visibility, chat off and legacy rush");

        class Channel implements ScrGameChat {
            final List<Message> incoming=new ArrayList<>();
            final List<String> sent=new ArrayList<>();
            public int getPlayerCount() { return 3; }
            public boolean sendToAll(byte[] packet) { throw new AssertionError("public reply"); }
            public boolean send(byte[] data,int[] recipients) {
                check(Arrays.equals(recipients,new int[]{2}) && data[0]==1,"private priority leaked");
                sent.add(AllyRadio.decode(data));
                return true;
            }
            public List<Message> receive() { var batch=List.copyOf(incoming); incoming.clear(); return batch; }
        }
        var channel=new Channel();
        var radio=new AllyRadio(channel,null);
        radio.connect(x->{});
        channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode("Vesper, build planes",false)));
        channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode("Please focus on research",true)));
        radio.tick(live,sim,h);
        check(radio.decision("decide 2 keep research keep Research it is.") &&
                radio.decision("decide 1 keep air keep Late."),"priority replies");
        radio.tick(live,sim,h);
        check(h.teamState().contains("priority=research") && channel.sent.size()==1,"stale priority");
        System.out.println("PASS "+h.name+" latest production decision wins across channels");
        if (model) try (var mind=new AllyMind(radio)) {
            for (var pair:List.of(
                    List.of("Could you shift production to Dragoons to fight their flyers?","antiair"),
                    List.of("Why are we building Dragoons?","antiair"),
                    List.of("Passe deine Produktion wieder selbst an die Gegner an.","auto"))) {
                int n=channel.sent.size();
                channel.incoming.add(new ScrGameChat.Message(2,AllyRadio.encode(pair.getFirst(),true)));
                long until=System.nanoTime()+18_000_000_000L;
                while (channel.sent.size()==n && System.nanoTime()<until) {
                    radio.tick(live,sim,h);
                    Thread.sleep(25);
                }
                check(channel.sent.size()==n+1 && h.teamState().contains("priority="+pair.getLast()),"model focus "+pair);
                System.out.println("TEST MODEL "+pair.getFirst()+" -> "+channel.sent.getLast());
            }
            System.out.println("PASS "+h.name+" live counter conversation");
        }
    }
}
