import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.fogofwarlabs.sc4j.base.binary.LittleEndianUtils;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTypes;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.SPECIAL_START_LOCATION;

/** Offline signals only. A call, selection or order cannot establish that anybody arrived. */
final class DebriefSignals {
    record Event(int frame,String kind,int x,int y,String text) {}
    record Result(boolean matched,List<Event> events) {}
    private record Start(int x,int y,String sector) {}
    private final Start[] starts=new Start[6];
    private final Map<Integer,Integer> seats=new HashMap<>();
    private final int center;
    private final ReplayHeader header;
    private final boolean hosted;

    private DebriefSignals(ReplayFile file,ChkFile map,int center) {
        this.center=center;
        header=file.getHeader();
        var players=header.getPlayers();
        var me=players.get(center);
        hosted=me.getId()==0 && me.getName().equals("Vesper") && header.getHost().equals("Vesper");
        for (var marker:map.getUnits()) {
            int s=marker.getOwner();
            if (marker.getUnitId()!=SPECIAL_START_LOCATION || s<0 || s>=6) continue;
            var p=players.get(s);
            if (p.getTeam()!=me.getTeam() || p.getType()!=PlayerTypes.HUMAN || p.getId()<0) continue;
            int x=marker.getX(), y=marker.getY();
            String sector=(y<3200?"N":y>4992?"S":"")+(x<3200?"W":x>4992?"E":"");
            starts[s]=new Start(x,y,sector);
            seats.put(p.getId(),s);
        }
    }

    static Result read(Path replay,ReplayFile file,ChkFile map,int center) {
        return read(replay,file,map,center,file.getCommands());
    }

    // Package-visible overload allows synthetic command streams in the headless checks.
    static Result read(Path replay,ReplayFile file,ChkFile map,int center,List<ReplayCommand> commands) {
        var signals=new DebriefSignals(file,map,center);
        var events=new ArrayList<Event>();
        signals.turns(commands,events);
        var log=signals.hosted ? signals.match(replay) : null;
        if (log!=null) events.addAll(log);
        events.sort(Comparator.comparingInt(Event::frame));
        return new Result(log!=null,List.copyOf(events));
    }

    private void turns(List<ReplayCommand> commands,List<Event> events) {
        ReplayCommand previous=null;
        int[] last=new int[6];
        Arrays.fill(last,-10000);
        for (var c:commands) {
            var slot=seats.get(c.getPlayerId());
            if (slot==null || c.getFrame()<0 || c.getFrame()>header.getFrames() || c.getFrame()>Integer.MAX_VALUE) continue;
            int f=(int)c.getFrame();
            if (c.getTypeId()==ReplayCommandIds.MINIMAP_PING && c.getPayload().length==4) {
                int x=LittleEndianUtils.readInt(c.getPayload(),0,2), y=LittleEndianUtils.readInt(c.getPayload(),2,2);
                if (x<8192 && y<8192) events.add(new Event(f,"ping",x/32,y/32,
                        "Replay · "+(slot==center && hosted?"Vesper":starts[slot].sector+" player")+" pinged the map."));
            }
            if (!hosted || slot!=center) continue;
            var select=previous;
            previous=c;
            // Host issues a replace-selection immediately before the order on the same turn.
            if (select==null || select.getFrame()!=f || select.getTypeId()!=ReplayCommandIds.SELECT_121
                    || c.getTypeId()!=ReplayCommandIds.TARGETED_ORDER_121) continue;
            try {
                var t=ReplayTargetCommand.parse(c);
                if (t.getOrderId()!=ScrOrderIds.ATTACK_MOVE || t.getTargetHandle()!=0 || t.getQueueFlags()!=0
                        || t.getX()>=8192 || t.getY()>=8192) continue;
                int n=ReplaySelectionCommand.parse(select).getHandleCount();
                if (n<2 || n>12) continue;
                for (int s=0;s<6;s++) {
                    Start site=starts[s];
                    if (s==center || site==null || Math.hypot(site.x-t.getX(),site.y-t.getY())>18*32) continue;
                    // Show the first group order after a 30-second gap for this flank.
                    if (f-last[s]>=715) events.add(new Event(f,"order",t.getX()/32,t.getY()/32,
                            "Replay · Vesper ordered an attack-move near "+site.sector+" main ("+n+" selected IDs)."));
                    last[s]=f;
                }
            } catch (IOException ignored) { /* A malformed command supplies no evidence. */ }
        }
    }

    // The host names its own files. Do not search arbitrary folders or follow log symlinks.
    private List<Event> match(Path source) {
        try {
            Path replay=source.toRealPath(), dir=replay.getParent();
            if (dir==null || !dir.endsWith("build/sc4j/matches")
                    || !replay.getFileName().toString().matches("Vesper-[0-9]+-[0-9]+[.]rep")) return null;
            List<Event> found=null;
            try (var files=Files.newDirectoryStream(dir.getParent(),"host-*.log")) {
                for (Path path:files) {
                    if (!path.getFileName().toString().matches("host-[0-9]{8}-[0-9]{6}[.]log")
                            || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>8*1024*1024) continue;
                    List<Event> candidate=scan(path,replay);
                    if (candidate==null) continue;
                    if (found!=null) return null;
                    found=candidate;
                }
            }
            return found;
        } catch (IOException | DirectoryIteratorException | SecurityException ignored) { return null; }
    }

    private static final Pattern TIME=Pattern.compile("[0-9]{2}:[0-9]{2}(?::[0-9]{2})? (.+)");
    private static final Pattern END=Pattern.compile("(?:END|PASS) frame=([0-9]+) syncMismatches=0 elapsedSeconds=[0-9.]+");
    private List<Event> scan(Path path,Path replay) throws IOException {
        boolean seed=false, started=false, saved=false, ended=false;
        String setup="Selected neighboring starts for "+header.getMap()+" (seed "+header.getRandomSeed()+")";
        var out=new ArrayList<Event>();
        try (var in=Files.newBufferedReader(path)) {
            for (String line;(line=in.readLine())!=null;) {
                if (line.length()>8192) continue;
                Matcher time=TIME.matcher(line);
                boolean stamped=time.matches();
                String payload=stamped ? time.group(1) : line;
                if (stamped && payload.startsWith("Selected neighboring starts for ")) {
                    if (started) return null;
                    seed=payload.equals(setup);
                } else if (stamped && payload.startsWith("GAME: ")) {
                    if (started || !seed || !payload.equals("GAME: map byte match, local player=0 frame ms=42")) return null;
                    started=true;
                } else if (stamped && payload.startsWith("MATCH_REPLAY ")) {
                    if (!started || saved || !payload.equals("MATCH_REPLAY "+replay)) return null;
                    saved=true;
                } else if (started && !saved && !ended) {
                    if (stamped && (payload.startsWith("END frame=") || payload.startsWith("PASS frame="))) {
                        var m=END.matcher(payload);
                        if (!m.matches() || !m.group(1).equals(Long.toString(header.getFrames()))) return null;
                        ended=true;
                    } else {
                        Event event=decode(payload,stamped);
                        if (event!=null && event.frame<=header.getFrames()) out.add(event);
                    }
                }
            }
        }
        return saved ? out : null;
    }

    // Only controlled enums and numbers are emitted. Never copy log lines, names or chat.
    private static final String DIR="(north|south|east|west|northwest|northeast|southwest|southeast|the middle|enemy territory)";
    private static final String UNIT="(?:Zerglings|Hydralisks|Mutalisks|Ultralisks|Guardians|Lurkers|Zealots|Dragoons|"
            +"Scouts|Carriers|Dark Templars|Marines|Vultures|Wraiths|Goliaths|Battlecruisers|Tanks|air and ground units|air units|ground units)";
    private static final Pattern CALL=Pattern.compile("VESPER_(WARNING|HELP|PUSH) frame=([0-9]{1,9}) (.+)");
    private static final Pattern WARNING=Pattern.compile("ping=(?:true|false) ([0-9]{1,4}) "+UNIT+
            " (?:closing on|spotted near) (?:my )?(N|S|W|E|NW|SW|NE|SE|central) (main|expansion)(?: from (?:east|SE|south|SW|NE|north|NW|west))?!");
    private static final Pattern HELP=Pattern.compile("Help at (my main|my expansion|both bases)! I see [0-9]{1,4} units from [23] opponents[.]");
    private static final Pattern READY=Pattern.compile("Get ready! [0-9]+/[0-9]+ fighters[.] Planning a push toward "+DIR+"[.]");
    private static final Pattern PUSH=Pattern.compile("(?:Moving out! Pushing |Moving out toward |Joining your push toward )"+DIR+" with ([0-9]{1,3})[.]");
    private static final Pattern HIT=Pattern.compile("Hit ([0-9]{1,3}),([0-9]{1,3})[.] (?:(?:NW|NE|SW) [+][0-9]+s, ){1,2}me [+][0-9]+s[.] Meet in ~[0-9]+s[.]");
    private static final Pattern GUARD=Pattern.compile("Guard priority at frame ([0-9]{1,9}): (first|second|home)");
    private static final Pattern COVER=Pattern.compile("COVER_START frame=([0-9]{1,9}) slot=[0-5] requested=(?:true|false) post=([0-9]{1,3}),([0-9]{1,3}) guards=([3-6]) column=[0-9]+");
    private static final Pattern ESCORT=Pattern.compile("ESCORT_START frame=([0-9]{1,9}) slot=[0-5] site=([0-9]{1,3}),([0-9]{1,3}) guards=([34]) eye=(?:true|false) fog=(?:true|false)");

    private Event decode(String line,boolean stamped) {
        if (!stamped) {
            var m=COVER.matcher(line);
            if (m.matches()) return point(number(m,1),m,2,m.group(4)+" guards assigned to cover a retreat.");
            m=ESCORT.matcher(line);
            if (m.matches()) return point(number(m,1),m,2,m.group(4)+" guards assigned to an expansion.");
            return null;
        }
        var guard=GUARD.matcher(line);
        if (guard.matches()) {
            String side=guard.group(2);
            var main=starts[Math.floorMod(center+(side.equals("first")?-1:side.equals("second")?1:0),6)];
            if (main!=null) return new Event(number(guard,1),"order",main.x/32,main.y/32,
                    "Host · Guard priority changed to "+main.sector+".");
        }
        var call=CALL.matcher(line);
        if (!call.matches()) return null;
        int f=number(call,2);
        String msg=call.group(3);
        if (call.group(1).equals("WARNING")) {
            var m=WARNING.matcher(msg);
            if (!m.matches()) return null;
            Start pos=null;
            if (m.group(3).equals("main")) for (var home:starts)
                if (home!=null && home.sector.equals(m.group(2))) pos=home;
            return new Event(f,"warning",pos==null?-1:pos.x/32,pos==null?-1:pos.y/32,
                    "Host · Vesper warned of "+m.group(1)+" enemies near "+m.group(2)+" "+m.group(3)+".");
        }
        if (call.group(1).equals("HELP")) {
            var m=HELP.matcher(msg);
            if (!m.matches()) return null;
            var home=m.group(1).equals("my main") ? starts[center] : null;
            return new Event(f,"warning",home==null?-1:home.x/32,home==null?-1:home.y/32,
                    "Host · Vesper asked for help against multiple opponents.");
        }
        var m=READY.matcher(msg);
        if (m.matches()) return new Event(f,"order",-1,-1,"Host · Vesper announced plans to push toward "+m.group(1)+".");
        m=PUSH.matcher(msg);
        if (m.matches()) return new Event(f,"order",-1,-1,"Host · Vesper announced a push toward "+m.group(1)+" with "+m.group(2)+".");
        m=HIT.matcher(msg);
        if (m.matches()) return point(f,m,1,"Vesper called departure times for a joint attack.");
        if (msg.equals("Falling back to cover our bases.")) return new Event(f,"order",-1,-1,"Host · Vesper called a fallback.");
        return null;
    }

    private static int number(Matcher m,int i) { return Integer.parseInt(m.group(i)); }
    private static Event point(int f,Matcher m,int start,String text) {
        int x=number(m,start), y=number(m,start+1);
        return x<256 && y<256 ? new Event(f,"order",x,y,"Host · "+text) : null;
    }
}
