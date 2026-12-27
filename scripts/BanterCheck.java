import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.*;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Offline allied chat, real host scans and native ping packets. No model or LAN required. */
final class BanterCheck implements ScrGameChat {
    private enum Trial { CALM, WHISPER, STALE, RAID, SETTING, LATE, DISTRESS, LAUNCH }
    private static final String QUIP="My pylons have opinions.";
    private final List<Message> inbox=new ArrayList<>();
    private final List<String> sent=new ArrayList<>(), prompts=new ArrayList<>();
    private final List<byte[]> pings=new ArrayList<>();
    private final AllyRadio radio=new AllyRadio(this,null);
    private final AllyHost host;
    private final LiveGame live;
    private final Game sim;
    private boolean whisper;

    private static void controls() {
        var radio=new AllyRadio(null,null);
        CheckAlly.check(radio.decision("decide 1 keep keep keep @teammate, hello!"),"ordinary mention");
        String playful=" @quip.en.playful "+QUIP;
        CheckAlly.check(!radio.decision("decide 1 keep keep keep"+playful),"disabled personality accepted");
        radio.enableBanter();
        CheckAlly.check(!radio.decision("decide 1 first keep keep"+playful)
                && !radio.decision("decide 1 keep research keep"+playful)
                && !radio.decision("decide 1 keep keep attack"+playful)
                && !radio.decision("decide 1 keep keep keep @quip.en.other No.")
                && !radio.decision("decide 1 keep keep keep @quiet.en.dry Bad\nline."),"invalid social decision");
        var b=radio.banter();
        var quiet=AllyBanter.Voice.parse("@quiet.en.serious");
        var resume=AllyBanter.Voice.parse("@resume.de.playful");
        b.preference(2,1,quiet);
        b.preference(3,2,resume);
        CheckAlly.check(b.preference(1,1,resume)==null && b.quiet(),"another player or stale resume unmuted chat");
        b.preference(4,2,quiet);
        b.preference(5,1,resume);
        CheckAlly.check(b.quiet(),"second player's quiet setting overridden");
        b.preference(6,2,resume);
        CheckAlly.check(!b.quiet(),"quiet settings not released");
        System.out.println("PASS banter opt-in, social action isolation and independent quiet requests");
    }

    static void run(GameData data) throws Exception {
        controls();
        for (String key:List.of("crown","road")) {
            for (Trial trial:Trial.values()) {
                SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->
                        new BanterCheck(h,live,rt.getGame()).exercise(trial));
            }
            SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->
                    new BanterCheck(h,live,rt.getGame()).milestones());
            SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->
                    new BanterCheck(h,live,rt.getGame()).mixed());
            for (String mode:List.of("calm","raid","quiet","stale")) {
                SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->
                        new BanterCheck(h,live,rt.getGame()).production(mode));
            }
            for (String mode:List.of("calm","renewed","ongoing","occupied","quiet","hidden")) {
                SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->
                        new BanterCheck(h,live,rt.getGame()).setback(mode));
            }
            System.out.println("PASS "+key+" lost base, recovery, new raid, continuing pressure, quiet and unseen base");
            System.out.println("PASS "+key+" banter timing, private delivery, event language, expiry, "
                    +"same-scan warning and ping, late reply, distress and launch");
        }
    }

    private BanterCheck(AllyHost h,LiveGame game,Game state) {
        host=h; live=game; sim=state;
        host.attachRadio(radio,true);
        radio.connect(prompts::add);
        radio.enableBanter();
    }

    public int getPlayerCount() { return 6; }
    public List<Message> receive() {
        var batch=List.copyOf(inbox);
        inbox.clear();
        return batch;
    }
    public boolean sendToAll(byte[] packet) { throw new AssertionError("public banter"); }
    public boolean send(byte[] data,int[] recipients) {
        Arrays.sort(recipients);
        CheckAlly.check(Arrays.equals(recipients,whisper ? new int[]{1} : new int[]{1,2})
                && data[0]==(whisper ? 1 : 0),"wrong audience");
        String text=AllyRadio.decode(data);
        CheckAlly.check(text!=null && !text.startsWith("@") && data.length<=81,"invalid banter packet");
        sent.add(text);
        return true;
    }

    private void tick(int frame) {
        sim.setCurrentFrame(frame);
        CheckAlly.check(host.tick(live,sim),"banter fixture ended");
        WarningCheck.collectPings(live,pings);
    }

    private Unit add(int type,int owner,int x,int y) {
        Unit u=sim.getTriggerUnitActions().createUnit(type,x,y,owner,100000);
        CheckAlly.check(u!=null,"fixture placement");
        u.getSpriteOrNull().setVisibilityFlags(1<<host.center);
        return u;
    }

    private void production(String mode) {
        int me=host.center;
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            if (mode.equals("quiet")) radio.banter().preference(1,2,AllyBanter.Voice.parse("@quiet.en.serious"));
            inbox.add(new Message(1,AllyRadio.encode("Vesper, my glasses failed again. Get detection please :D",false)));
            tick(0);
            String quip="I'll bill your optician.";
            CheckAlly.check(radio.decision("decide 1 keep detection keep @answer.en.playful "+quip),"production intent");
            tick(23);
            CheckAlly.check(host.teamState().contains("priority=detection") && sent.isEmpty(),"decision delayed");
            if (mode.equals("raid")) {
                var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
                for (int i=0;i<4;i++) add(ZERG_MUTALISK,(me+2)%6,home.getX()+160+i*32,home.getY()+9*32);
            }
            tick(mode.equals("stale")?264:24);
            String expected="Detection first."+(mode.equals("calm")?" "+quip:"");
            CheckAlly.check(sent.getLast().equals(expected),"wrong production reply "+sent);
            if (mode.equals("raid")) CheckAlly.check(sent.size()==2 && sent.getFirst().contains("Mutalisks")
                    && pings.size()==1,"urgent warning did not precede confirmation");
            tick(500);
            CheckAlly.check(Collections.frequency(sent,expected)==1,"repeated production reply");
        } finally { scope.endFramePhase(); }
    }

    private void mixed() {
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            inbox.add(new Message(1,AllyRadio.encode("Vesper, unsichtbar wie mein Talent. Deck mich!",false)));
            tick(0);
            CheckAlly.check(radio.decision("decide 1 first detection keep @answer.de.playful A joke."),"mixed intent");
            tick(24);
            CheckAlly.check(sent.equals(List.of("Ich decke NW. Detektion zuerst.")) &&
                    host.teamState().contains("priority=detection"),"order confirmation "+sent);
        } finally { scope.endFramePhase(); }
    }

    private void milestones() {
        var cues=new ArrayList<String>();
        var banter=radio.banter();
        banter.connect(cues::add);
        int me=host.center;
        var home=sim.getUnitSystem().getUnitPool().getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            // An English whisper must not change the team's German tone or reach the event worker.
            inbox.add(new Message(1,AllyRadio.encode("Vesper, wie geht es deinen Pylonen? :D",false)));
            tick(0);
            CheckAlly.check(radio.decision("decide 1 keep keep keep @quip.de.playful Mein Pylon hat Humor."),"team tone");
            tick(24);
            whisper=true;
            inbox.add(new Message(1,AllyRadio.encode("Have you seen my base?",true)));
            tick(48);
            CheckAlly.check(radio.decision("decide 2 keep keep keep @answer.en.dry Yes, I can see it."),"private tone");
            tick(72);
            whisper=false;
            CheckAlly.check(sent.size()==2 && cues.isEmpty(),"unexpected early event "+sent);
            sent.clear();
            int x=home.getX()+160, y=home.getY();
            add(PROTOSS_DRAGOON,me,x,y);
            tick(2400);
            CheckAlly.check(cues.equals(List.of("1\tDRAGOON\tde\tplayful")),"event data or language leaked "+cues);
            String quip="Mein erster Dragoon sucht schon die Treppe.";
            CheckAlly.check(banter.decision("decide 1 "+quip),"event reply rejected");
            tick(2424);
            CheckAlly.check(sent.equals(List.of(quip)),"missing milestone quip "+sent);
            add(PROTOSS_OBSERVER,me,x+64,y);
            tick(2448);
            tick(6744); // Three minutes since the last event request, plus one scan.
            CheckAlly.check(cues.size()==1,"cooldown replayed an old milestone "+cues);
            add(PROTOSS_SCOUT,me,x+128,y);
            tick(6768);
            CheckAlly.check(cues.size()==2 && cues.getLast().equals("2\tSCOUT\tde\tplayful"),"missing Scout event "+cues);
            CheckAlly.check(banter.decision("decide 2 Too late."),"mock event reply");
            tick(6768+264); // First scan after the ten-second answer deadline.
            tick(6768+288);
            CheckAlly.check(sent.equals(List.of(quip)),"expired milestone delivered "+sent);
        } finally { scope.endFramePhase(); }
    }

    static void liveSetback(GameData data) throws Exception {
        SupportCheck.quietGame(new AllyHost("crown",2),data,(h,live,rt)->{
            var test=new BanterCheck(h,live,rt.getGame());
            try (var worker=new AllyMind(test.radio.banter())) {
                test.setback("live");
            }
        });
    }

    private void setback(String mode) throws Exception {
        var cues=new ArrayList<String>();
        var banter=radio.banter();
        if (!mode.equals("live")) banter.connect(cues::add);
        int me=host.center, ally=live.findSlot(1), enemy=(me+2)%6;
        var pool=sim.getUnitSystem().getUnitPool();
        Unit depot=null;
        for (int i=pool.getFirstOwnerIndex(ally);i!=0;i=pool.getNextOwnerIndex(i))
            if (pool.getUnit(i).getUnitId()==TERRAN_COMMAND_CENTER) depot=pool.getUnit(i);
        CheckAlly.check(depot!=null,"missing test depot");
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            depot.getSpriteOrNull().setVisibilityFlags(mode.equals("hidden")?0:1<<me);
            tick(0);
            tick(2376);
            if (mode.equals("quiet")) banter.preference(1,1,AllyBanter.Voice.parse("@quiet.en.serious"));
            // True combat loss, as opposed to a building lifting or disappearing under fog.
            int x=depot.getSpriteOrNull().getX(), y=depot.getSpriteOrNull().getY();
            sim.getUnitDamage().dealUnitDamage(depot,2000000,null,enemy,false,100000);
            CheckAlly.check(sim.getPlayerTable().getUnitAccounting().getScores().getDeaths(ally,TERRAN_COMMAND_CENTER)==1,
                    "test damage did not destroy the base");
            tick(2400);
            var home=pool.getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
            if (mode.equals("occupied")) add(ZERG_MUTALISK,enemy,x+120,y);
            if (mode.equals("ongoing")) add(ZERG_MUTALISK,enemy,home.getX()+160,home.getY());
            for (int f=2424;f<3120;f+=24) tick(f);
            CheckAlly.check(cues.isEmpty() && sent.isEmpty(),"joke during recovery");
            tick(3120);
            if (mode.equals("live")) {
                for (int i=1;i<=10 && sent.isEmpty();i++) {
                    Thread.sleep(1000);
                    tick(3120+24*i);
                }
                CheckAlly.check(sent.size()==1,"missing live team quip");
                System.out.println("PASS live team response after a simulated Command Center loss. "+sent.getFirst());
                return;
            }
            if (!mode.equals("calm") && !mode.equals("renewed")) {
                tick(4608);
                CheckAlly.check(cues.isEmpty(),"unverified or suppressed tease "+cues);
                return;
            }
            CheckAlly.check(cues.equals(List.of("1\tLOST_COMMAND\ten\tdry")),"wrong loss signal "+cues);
            String line="Bold choice going for the open floor plan.";
            CheckAlly.check(banter.decision("decide 1 "+line),"test reply");
            if (mode.equals("renewed")) for (int i=0;i<4;i++)
                add(ZERG_MUTALISK,enemy,home.getX()+160+i*32,home.getY()+9*32);
            tick(3144);
            tick(4800);
            if (mode.equals("renewed"))
                CheckAlly.check(!pings.isEmpty() && sent.stream().noneMatch(t->t.contains(line)),"tease survived new raid");
            else CheckAlly.check(sent.size()==1 && sent.getFirst().endsWith(line),"missing team tease "+sent);
        } finally { scope.endFramePhase(); }
    }

    private void exercise(Trial trial) {
        var pool=sim.getUnitSystem().getUnitPool();
        int me=host.center, ally=live.findSlot(1), enemy=(me+2)%6;
        var home=pool.getUnit(AllyBenchmark.initialNexus(sim,me)).getSpriteOrNull();
        var scope=sim.getExecutionScope();
        scope.beginFramePhase(0);
        try {
            whisper=trial==Trial.WHISPER;
            inbox.add(new Message(1,AllyRadio.encode("Vesper, do your pylons ever complain?",whisper)));
            tick(0);
            CheckAlly.check(prompts.size()==1 && sent.isEmpty(),"missing chat request");
            String id=prompts.getFirst().split("\t",2)[0];
            String reply="decide "+id+" keep keep keep @quip.en.playful "+QUIP;
            var wave=new ArrayList<Unit>();
            byte[] expected=null;
            if (trial==Trial.RAID || trial==Trial.SETTING || trial==Trial.LATE) {
                Unit depot=null;
                for (int i=pool.getFirstOwnerIndex(ally);i!=0;i=pool.getNextOwnerIndex(i))
                    if (pool.getUnit(i).getUnitId()==TERRAN_COMMAND_CENTER) depot=pool.getUnit(i);
                CheckAlly.check(depot!=null,"missing allied base");
                var base=depot.getSpriteOrNull();
                base.setVisibilityFlags(1<<me);
                int x=base.getX(), y=base.getY();
                expected=ReplayCommandCodecs.encode(ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(x,y));
                for (int i=0;i<4;i++) wave.add(add(ZERG_MUTALISK,enemy,x+32*i,y+9*32));
            } else if (trial==Trial.DISTRESS) {
                for (int i=0;i<2;i++) wave.add(add(ZERG_MUTALISK,(enemy+i)%6,home.getX()+160,home.getY()+32*i));
            } else if (trial==Trial.LAUNCH) {
                for (int i=0;i<7;i++) add(PROTOSS_SCOUT,me,home.getX()+160+i*40,home.getY());
                CheckAlly.check(host.plan("attack"),"test launch refused");
            }
            // Deliver the answer immediately before the scan that discovers the raid,
            // or just after that scan to simulate a worker still generating the line.
            if (trial==Trial.SETTING) reply="decide "+id+" keep keep keep @quiet.en.serious Quiet.";
            if (trial!=Trial.LATE && trial!=Trial.STALE)
                CheckAlly.check(radio.decision(reply),"invalid test reply");
            if (trial==Trial.RAID) {
                tick(23);
                CheckAlly.check(sent.isEmpty() && pings.isEmpty(),"quip sent before the tactical scan");
            }
            tick(24);
            switch (trial) {
                case CALM, WHISPER -> CheckAlly.check(sent.equals(List.of(QUIP)),"quiet quip missing "+sent);
                case RAID, SETTING, LATE -> {
                    if (trial==Trial.SETTING) CheckAlly.check(radio.banter().quiet(),"quiet during raid");
                    CheckAlly.check(sent.size()==1 && sent.getFirst().contains("4 Mutalisks spotted near NW main"),
                            "warning interrupted "+sent);
                    CheckAlly.check(pings.size()==1 && Arrays.equals(pings.getFirst(),expected),"missing same-frame ping");
                }
                case DISTRESS -> CheckAlly.check(sent.size()==1 && sent.getFirst().startsWith("Help at my main!"),
                        "distress interrupted "+sent);
                case LAUNCH -> CheckAlly.check(sent.size()==1 && sent.getFirst().startsWith("Moving out toward "),
                        "launch interrupted "+sent);
                case STALE -> tick(240);
            }
            if (trial==Trial.LATE || trial==Trial.STALE) CheckAlly.check(radio.decision(reply),"late mock answer");
            for (Unit u:wave) u.getSpriteOrNull().setVisibilityFlags(0);
            tick(sim.getCurrentFrame()+24);
            tick(2400);
            CheckAlly.check(Collections.frequency(sent,QUIP)==(trial==Trial.CALM || whisper ? 1 : 0),"stale or repeated quip "+sent);
        } finally { scope.endFramePhase(); }
    }
}
