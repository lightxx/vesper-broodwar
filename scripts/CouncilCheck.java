import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandCodecs;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayPositionCommand;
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
        boolean failTiming;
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
            if (failTiming && text.startsWith("Hit ")) return false;
            sent.add(text);
            return true;
        }
        void ask(int player,String line) { incoming.add(new Message(player,AllyRadio.encode(line,false))); }
    }

    // Sample one guest and twenty of our units without advancing a game. The
    // real simultaneous vs timed movement comparison is in ArrivalCheck.
    private static void oneGuest(int center,AllyRoutes route,int tx,int ty) {
        var t=new AllyIntel.Threat((center+2)%6,"Terran",tx,ty,"fixture",0);
        var plan=new AllyOperation(1,t,route,center,2);
        plan.signal(1,true,1);
        for (int frame:new int[]{24,48,72,168,240,960,1032}) {
            plan.beginScan();
            for (int i=0;i<20;i++) {
                boolean atTarget=frame>=960 && i<8;
                plan.observe(0,i,atTarget?tx:route.rallyX(),atTarget?ty:route.rallyY(),true,6);
            }
            if (frame>=48) for (int i=0;i<3;i++) {
                boolean arrived=i==0 || frame>=1032;
                plan.observe(1,100+i,arrived?tx:route.rallyX(),arrived?ty:route.rallyY(),true,6);
            }
            check(plan.update(frame)==null,"unexpected cancellation at "+frame);
            if (frame==24) check(plan.ticket()==0,"no sight of teammate");
            if (frame==48) {
                check(plan.squad().size()==12 && plan.ticket()!=0,"single ally needs no second signal");
                plan.go(plan.ticket());
            }
            if (frame==72) {
                check(plan.needsTiming() && !plan.moving(frame),"moving before announcement");
                plan.timingSent();
            }
            if (frame<1032) check(plan.spread()==-1,"counted a lone allied scout");
        }
        check(plan.spread()==72,"missing late arrival");
        var back=plan.recall(1100,"fixture ended");
        check(back.sample(1124,800,false)==AllyMarch.State.MOVING &&
                back.sample(1292,100,true)==AllyMarch.State.ARRIVED && plan.spread()==72,"lost return history");
        System.out.println("PASS solo ally, no sight, reserve, late arrival, spread and return");
    }

    enum Test { ORDER, SILENCE, RAID, LOST, BLOCKED, VETO, UNSENT, MODEL }
    static void exercise(AllyHost host,LiveGame live,Game sim,Test test) throws Exception {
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
        var route=new AllyRoutes(me);
        check(route.plan(sim,home.getX(),home.getY(),target.getX(),target.getY()),"rally route");
        if (test==Test.ORDER) oneGuest(me,route,target.getX(),target.getY());
        var actions=sim.getTriggerUnitActions();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            for (int i=0;i<24;i++) {
                int dx=i%6*48,dy=i/6*48;
                check(actions.createUnit(PROTOSS_SCOUT,route.rallyX()-120+dx,route.rallyY()-72+dy,me,100000)!=null,"our fighter");
                if (i<17) {
                    var hostile=actions.createUnit(PROTOSS_SCOUT,target.getX()-200+dx,target.getY()+dy,enemy,100000);
                    hostile.getSpriteOrNull().setVisibilityFlags(1<<me);
                }
            }
            for (int side:new int[]{(me+5)%6,(me+1)%6}) {
                for (int i=0;i<3;i++) {
                    var escort=actions.createUnit(PROTOSS_SCOUT,route.rallyX()-32+48*i,route.rallyY()+145,side,100000);
                    escort.getSpriteOrNull().setVisibilityFlags(1<<me);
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
            String question=channel.sent.get(channel.sent.size()-2), roles=channel.sent.getLast();
            check(host.proposalId()==f && question.contains(tile) && question.contains("17 ") &&
                    roles.contains("Rally") && roles.contains("NW lead") && roles.contains("8 home")
                    && roles.contains(me==0?"NE flank":"SW flank"),"missing offer "+channel.sent+" "+host.situation());
            int count=channel.sent.size();
            sim.setCurrentFrame(f+480);
            host.tick(live,sim);
            check(channel.sent.size()==count && host.situation().contains("counterplan=offered"),"silence was consent");
            if (test==Test.SILENCE) {
                int expires=f+2*AllyIntel.MINUTE;
                sim.setCurrentFrame(expires-1);
                host.tick(live,sim);
                check(host.proposalId()==f,"premature expiry");
                sim.setCurrentFrame(expires);
                host.tick(live,sim);
                check(host.proposalId()==0 && host.situation().contains("order=auto") && channel.sent.size()==count,
                        "silence triggered a launch");
                System.out.println("PASS "+host.name+" unanswered offer expired after two minutes without launch");
                return;
            }
            var markers=new ArrayList<byte[]>();
            WarningCheck.collectPings(live,markers);
            check(markers.isEmpty(),"ping before agreement");
            if (test==Test.MODEL) {
                try (var mind=new AllyMind(radio)) {
                    int[] speakers={1,2,1,1,1,2,2};
                    String[][] dialogue={
                        {"Vesper, why them?", "offered"},
                        {"Vesper, sounds good to me.", "staging"},
                        {"Are we ready yet, Vesper?", "staging"},
                        {"Vesper, I'm in position and ready.", "staging"},
                        {"Vesper, go now!", "staging"},
                        {"Vesper, ich bin jetzt auch bereit.", "staging"},
                        {"Vesper, let's hit them now!", "committed"}
                    };
                    for (int i=0;i<dialogue.length;i++) {
                        int before=channel.sent.size();
                        channel.ask(speakers[i],dialogue[i][0]);
                        long start=System.nanoTime();
                        while (channel.sent.size()==before && System.nanoTime()-start<16_000_000_000L) {
                            radio.tick(live,sim,host);
                            Thread.sleep(25);
                        }
                        check(channel.sent.size()==before+1 && host.situation().contains("counterplan="+dialogue[i][1]),
                                "unexpected model response "+channel.sent+" "+host.situation());
                        System.out.println("TEST MODEL seat="+speakers[i]+" "+dialogue[i][0]+" -> "+channel.sent.getLast());
                        if (i==0) check(channel.sent.getLast().matches("(?i).*\\b(17|seventeen)\\b.*")
                                && channel.sent.getLast().matches("(?i).*(fighters|units|troops|forces|combatants|soldiers).*"),
                                "missing evidence for this opponent "+channel.sent.getLast());
                        if (i==3) check(host.situation().contains("first=NW lead ready") && host.launchTicket()==0,
                                "wrong flank marked ready");
                        if (i==5) check(host.launchTicket()!=0,"second readiness ignored "+host.situation());
                        if (i==1) {
                            sim.setCurrentFrame(f+504);
                            host.tick(live,sim);
                        }
                    }
                }
            } else {
                // Script only the model's structured output. Identity, tickets, orders,
                // audience and timing use the ordinary host and radio code paths.
                class Turn {
                    int ask(int who,String line) {
                        channel.ask(who,line);
                        radio.tick(live,sim,host);
                        return prompts.size();
                    }
                    void decide(int id,String action) {
                        check(radio.decision("decide "+id+" keep keep "+action+" Acknowledged."),"invalid decision");
                        radio.tick(live,sim,host);
                    }
                    void say(int who,String action) { decide(ask(who,"Vesper, team update."),action); }
                }
                var turn=new Turn();
                turn.say(1,"prepare");
                check(prompts.getFirst().contains("counterplan=offered") && prompts.getFirst().contains(tile)
                        && prompts.getFirst().contains("rally ") && host.launchTicket()==0,"missing context");
                sim.setCurrentFrame(f+504);
                host.tick(live,sim);
                check(host.situation().contains("counterplan=staging") && host.situation().contains("ready=true")
                        && host.situation().contains("16 assigned") && host.launchTicket()==0,"mustering "+host.situation());
                turn.say(1,"ready");
                turn.say(1,"ready");
                turn.say(1,"attack");
                check(host.launchTicket()==0 && channel.sent.getLast().startsWith("Holding.") &&
                        host.situation().contains("counterplan=staging"),"one player spoke for both");
                turn.say(2,"ready");
                check(host.launchTicket()!=0,"two ready players");
                int old=turn.ask(1,"Vesper, launch now.");
                turn.say(2,"delay");
                check(host.launchTicket()==0,"late player still marked ready");
                turn.say(2,"ready");
                turn.decide(old,"attack");
                check(host.launchTicket()!=0 && channel.sent.getLast().contains("fresh go"),"stale launch after delay");
                if (test==Test.VETO) {
                    int pending=turn.ask(1,"Vesper, go!");
                    turn.say(2,"regroup");
                    turn.decide(pending,"attack");
                    check(host.situation().contains("order=regroup") && host.proposalId()==0,"veto overridden");
                    System.out.println("PASS "+host.name+" ally-only plan, independent readiness, late ally, veto and stale launch");
                    return;
                }
                turn.say(1,"attack");
            }
            WarningCheck.collectPings(live,markers);
            check(markers.size()==1 && Arrays.equals(markers.getFirst(),ReplayCommandCodecs.encode(
                    ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(route.rallyX(),route.rallyY()))),
                    "missing rally ping");
            channel.failTiming=test==Test.UNSENT;
            sim.setCurrentFrame(f+528);
            host.tick(live,sim);
            WarningCheck.collectPings(live,markers);
            if (test==Test.UNSENT) {
                check(markers.size()==1,"pinged unsent operation");
                check(host.proposalId()==0 && !host.situation().contains("attacking"),"silent launch");
                System.out.println("PASS "+host.name+" no departure after failed timing call");
                return;
            }
            check(markers.size()==2 && Arrays.equals(markers.getLast(),ReplayCommandCodecs.encode(
                    ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(target.getX(),target.getY()))),
                    "missing target ping");
            check(channel.sent.getLast().contains("Hit "+tile) && !host.situation().contains("attacking at ")
                    && channel.sent.getLast().contains("NW +"),"no departure countdown "+channel.sent);
            sim.setCurrentFrame(f+696);
            host.tick(live,sim);
            check(host.situation().contains("attacking at "+tile),"wrong target "+channel.sent+" "+host.situation());
            if (test==Test.BLOCKED) {
                // Time advances but the fixture's units cannot move.
                sim.setCurrentFrame(f+696+AllyMarch.STALL);
                host.tick(live,sim);
                check(host.proposalId()==0 && channel.sent.getLast().contains("No progress"),"blocked route ignored");
            } else if (test==Test.LOST) {
                target.setVisibilityFlags(0);
                var map=sim.getMap();
                int index=target.getX()/32+map.getWidth()*(target.getY()/32);
                map.setTileFlags(index,map.getTileFlags(index)&~(1<<me));
                sim.setCurrentFrame(f+720);
                host.tick(live,sim);
                check(host.proposalId()==0 && channel.sent.getLast().contains("no longer confirmed"),"missing base ignored");
            } else if (test==Test.RAID) {
                var attacker=actions.createUnit(PROTOSS_SCOUT,home.getX()+96,home.getY()+64,enemy,100000);
                attacker.getSpriteOrNull().setVisibilityFlags(1<<me);
                sim.setCurrentFrame(f+720);
                host.tick(live,sim);
                check(host.proposalId()==0 && channel.sent.getLast().contains("bases need help"),"raid ignored");
            } else {
                channel.ask(2,"Vesper, abort!");
                radio.connect(prompts::add);
                radio.tick(live,sim,host);
                int id=Integer.parseInt(prompts.getLast().split("\t")[0]);
                check(radio.decision("decide "+id+" keep keep regroup Calling it off."),"veto");
                radio.tick(live,sim,host);
                check(host.proposalId()==0 && host.situation().contains("order=regroup"),"committed veto ignored");
            }
            System.out.println("PASS "+host.name+" operation "+test+" launched and recalled");
        } finally { scope.endFramePhase(); }
    }
}
