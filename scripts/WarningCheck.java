import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;

/** Synthetic sightings through the host's real observation and chat paths, with no network or model. */
final class WarningCheck {
    private static final class Channel implements ScrGameChat {
        final List<String> sent=new ArrayList<>(), buildNotes=new ArrayList<>();
        final List<Message> incoming=new ArrayList<>();
        public int getPlayerCount() { return 3; }
        public List<Message> receive() {
            var batch=List.copyOf(incoming);
            incoming.clear();
            return batch;
        }
        public boolean sendToAll(byte[] packet) { throw new AssertionError("public warning"); }
        public boolean send(byte[] data,int[] recipients) {
            Arrays.sort(recipients);
            CheckAlly.check(Arrays.equals(recipients,new int[]{1,2}) && data[0]==0,"warning audience");
            String text=AllyRadio.decode(data);
            CheckAlly.check(text!=null && data.length<=81,"invalid warning");
            if (text.equals("Mutalisk pack. Prioritizing Dragoons.")) buildNotes.add(text);
            else sent.add(text);
            return true;
        }
    }

    static void run(GameData data,boolean model) throws Exception {
        movement();
        for (String key:List.of("crown","road")) exercise(new AllyHost(key,2),data,model && key.equals("road"));
    }

    private static AllyWatch.Warning sample(AllyWatch watch,int second,int dx,int dy,int count) {
        watch.base(1,6400,3136,false);
        for (int i=0;i<count;i++) watch.fighter(10+i,3,TERRAN_MARINE,
                6400+dx*32+(i-2)*12,3136+dy*32,false);
        return watch.finish(second*24,false);
    }

    private static void movement() {
        var watch=new AllyWatch(0);
        // A column crossing the approach, stopping and leaving must not trigger a prediction.
        for (int i=0;i<8;i++)
            CheckAlly.check(sample(watch,i,12-3*i,17,5)==null,"lateral movement");
        CheckAlly.check(sample(watch,8,-9,17,5)==null && sample(watch,9,-9,19,5)==null,
                "stationary or retreating troops");
        CheckAlly.check(sample(watch,10,0,22,5)==null && sample(watch,11,0,0,0)==null
                && sample(watch,12,0,17,5)==null,"projected through a gap in vision");
        var surprise=sample(watch,13,0,11,3);
        CheckAlly.check(surprise!=null && !surprise.incoming() && surprise.text().contains("NE expansion")
                && surprise.text().contains("3 Marines"),"surprise raid mistaken for forecast");
        CheckAlly.check(surprise.addressed("B\nara").equals(surprise.text()),"invalid name in chat");
        for (int i=14;i<62;i++) {
            if (i==16) {
                watch.base(5,832,2416,true);
                for (int k=0;k<4;k++) watch.fighter(100+k,4,ZERG_HYDRALISK,832+15*k,2600,false);
            }
            var other=sample(watch,i,0,10,5);
            CheckAlly.check(i==16 ? other!=null && other.slot()==5 : other==null,
                    "repeated call or second flank muted");
        }
        for (int i=62;i<=80;i++) sample(watch,i,0,0,0);
        CheckAlly.check(sample(watch,81,0,23,5)==null,"one distant sighting");
        var fresh=sample(watch,82,0,20,5);
        CheckAlly.check(fresh!=null && fresh.incoming() && fresh.text().contains("from south"),
                "missed a new wave after the site cleared");
        var empty=new AllyWatch(0);
        for (int i=0;i<8;i++) empty.fighter(i,2,TERRAN_MARINE,832,2416+i*20,false);
        CheckAlly.check(empty.finish(0,false)==null,"warning at an empty start");
        System.out.println("PASS passing troops, retreats, fog gap, close contact, cooldown, other flank and rearming");
    }

    static void collectPings(LiveGame live,List<byte[]> pings) {
        // Drain this offline turn each scan so synthetic economy orders cannot fill the buffer.
        byte[] turn=live.getOutgoingTurn().send();
        int walked=ReplayCommandUtils.walk(turn,0,turn.length,(bytes,offset,length) -> {
            if (Byte.toUnsignedInt(bytes[offset])==ReplayCommandIds.MINIMAP_PING)
                pings.add(Arrays.copyOfRange(bytes,offset+1,offset+length));
        });
        CheckAlly.check(walked==turn.length,"invalid turn");
    }

    private static void exercise(AllyHost host,GameData data,boolean model) throws Exception {
        var channel=new Channel();
        var pings=new ArrayList<byte[]>();
        var radio=new AllyRadio(channel,null);
        host.attachRadio(radio,model);
        var table=CheckAlly.seats(host,false);
        var opts=LobbyTable.createResolutionOptions(AllyHost.TVB);
        int seed=AllyStarts.choose(table,opts,host.center,CheckAlly.FIXTURE_SEED);
        var mpq=MpqArchive.open(host.map);
        var setup=MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY),"Seat0",table,opts,
                AllyHost.TVB.createTemplate(),GameSpeed.FASTEST,true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Neighbors",24);
        var live=new LiveGame(setup,seed,0);
        var rt=ReplayRuntime.createLiveGame(live.getReplay(),host.scenario,data,live.getLocalPlayer(),
                live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000);
        rt.setSourceFile(GameSourceFile.read(host.map));
        try (var sim=rt.getGame()) {
            live.startSession(sim,rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            int ally=live.findSlot(1), enemy=(host.center+2)%6, seen=1<<host.center;
            var pool=sim.getUnitSystem().getUnitPool();
            var actions=sim.getTriggerUnitActions();
            var scope=sim.getExecutionScope();
            scope.beginFramePhase(0);
            try {
                Unit depot=null;
                for (int i=pool.getFirstOwnerIndex(ally);i!=0;i=pool.getNextOwnerIndex(i)) {
                    var u=pool.getUnit(i);
                    if (u.getUnitId()==TERRAN_COMMAND_CENTER) depot=u;
                }
                CheckAlly.check(depot!=null,"missing first guest's command center");
                var base=depot.getSpriteOrNull();
                base.setVisibilityFlags(seen);
                int x=base.getX(), y=base.getY();
                var wave=new ArrayList<Unit>();
                for (int i=0;i<6;i++) {
                    int dx=(i-3)*32;
                    var friendly=actions.createUnit(ZERG_MUTALISK,x+dx,y+6*32,ally,100000);
                    friendly.getSpriteOrNull().setVisibilityFlags(seen);
                    var hostile=actions.createUnit(ZERG_MUTALISK,x+dx,y+9*32,enemy,100000);
                    hostile.getSpriteOrNull().setVisibilityFlags(0);
                    wave.add(hostile);
                }
                // Close contacts in fog, then one scout with the rest undetected.
                for (int scan=0;scan<4;scan++) {
                    for (Unit u:wave) {
                        u.getSpriteOrNull().setY(y+32*(16-3*scan));
                        if (scan==2) {
                            u.getSpriteOrNull().setVisibilityFlags(seen);
                            if (u!=wave.getFirst()) {
                                u.setStatus(u.getStatus() | UnitStatusFlags.REQUIRES_DETECTOR);
                                u.setDetectionFlags(0);
                            }
                        }
                    }
                    sim.setCurrentFrame(24*scan);
                    host.tick(live,sim);
                    collectPings(live,pings);
                    CheckAlly.check(channel.sent.isEmpty() && pings.isEmpty(),"false warning "+channel.sent);
                }
                // Feed just the new sighting each scan, with no enemy target orders to read.
                for (int scan=0;scan<12;scan++) {
                    int distance=Math.max(6,28-3*scan);
                    for (Unit u:wave) {
                        u.setStatus(u.getStatus() & ~UnitStatusFlags.REQUIRES_DETECTOR);
                        u.getSpriteOrNull().setY(y+32*distance);
                    }
                    sim.setCurrentFrame(24*(4+scan));
                    host.tick(live,sim);
                    collectPings(live,pings);
                    CheckAlly.check(channel.sent.size()==pings.size(),"unpaired warning and ping");
                    if (scan==0) CheckAlly.check(channel.sent.isEmpty(),"predicted movement on a single sighting");
                    if (scan==5) CheckAlly.check(channel.sent.size()==1,"missing pre-contact warning "+channel.sent);
                }
                CheckAlly.check(channel.sent.size()==1,"repeated warning "+channel.sent);
                CheckAlly.check(channel.buildNotes.size()==1,"missing or repeated production change "+channel.buildNotes);
                String line=channel.sent.getFirst();
                CheckAlly.check(line.contains("Seat1") && line.contains("6 ") && line.contains("NW") &&
                        line.contains("main") && line.matches("(?i).*\\b(south|s)\\b.*"),"wrong warning "+line);
                byte[] expected=ReplayCommandCodecs.encode(ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(x,y));
                CheckAlly.check(pings.size()==1 && Arrays.equals(pings.getFirst(),expected),
                        "expected one native ping at the threatened base");
                System.out.println("PASS "+host.name+" one early team warning and one ping at "+x/32+","+y/32+" — "+line);
                CheckAlly.check(host.situation().contains("recent sighting at first base")
                        && host.situation().contains("6 Mutalisks"),"missing follow-up context");
                if (model) try (var mind=new AllyMind(radio)) {
                    String question="Vesper, what was coming my way and from where?";
                    channel.incoming.add(new ScrGameChat.Message(1,AllyRadio.encode(question,false)));
                    long start=System.nanoTime();
                    while (channel.sent.size()==1 && System.nanoTime()-start<16_000_000_000L) {
                        radio.tick(live,sim,host);
                        Thread.sleep(25);
                    }
                    CheckAlly.check(channel.sent.size()==2 && host.situation().contains("order=auto")
                            && host.situation().contains("guard=0"),"absent reply or changed orders");
                    System.out.println("TEST MODEL "+question+" -> "+channel.sent.getLast());
                }
            } finally { scope.endFramePhase(); }
        }
    }
}
