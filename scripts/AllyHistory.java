import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Function;
import static java.nio.file.StandardOpenOption.*;

/** Local replay measurements. No names, chat, logs, paths or model responses in the ledger. */
final class AllyHistory {
    static final int WINDOW=10*1429;
    private static final String HEADER="vesper-history-v1";
    private static final int MAX_MATCHES=120;
    private static Path directory() {
        return Path.of(System.getProperty("vesper.history","build/sc4j/history"));
    }

    static String player(String alias) {
        String key=alias.strip().toLowerCase(Locale.ROOT);
        if (key.isBlank()) throw new IllegalArgumentException("Empty player alias");
        try {
            var bytes=MessageDigest.getInstance("SHA-256").digest(("Vesper player v1\n"+key).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes,0,16);
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    record Sample(String player,int side,int race,int secondBase,int raid,int backup,int workerLosses,int buildingLosses) {
        Sample {
            if (!player.matches("[a-f0-9]{32}") || side!=1 && side!=-1 || race<0 || race>2
                    || secondBase< -1 || raid< -1 || raid>WINDOW || backup< -1 || backup>WINDOW
                    || workerLosses<0 || buildingLosses<0) throw new IllegalArgumentException("Invalid guest sample");
        }
    }
    record Match(String id,String map,int frames,boolean won,List<Sample> allies) {
        Match {
            allies=List.copyOf(allies);
            if (!id.matches("[a-f0-9]{64}") || !Set.of("road","crown").contains(map)
                    || frames<1 || allies.isEmpty() || allies.size()>2
                    || allies.stream().map(Sample::side).distinct().count()!=allies.size()
                    || allies.stream().map(Sample::player).distinct().count()!=allies.size()
                    || allies.stream().anyMatch(a->Math.max(a.secondBase,Math.max(a.raid,a.backup))>frames))
                throw new IllegalArgumentException("Invalid match summary");
        }
    }
    // A profile describes one physical flank. Never transfer an observation to its next occupant.
    record Profile(String map,String player,int side) {
        String label() { return side==-1 ? "NW" : map.equals("road") ? "NE" : "SW"; }
        String key() { return map+"-"+label()+"-"+player.substring(0,12); }
    }

    // Zero = usual patrol. -1 = accepted but no spare patrol ever assigned.
    record Row(Match match,Sample guest,int extraFrames) {
        Profile profile() { return new Profile(match.map,guest.player,guest.side); }
        String ref() { return match.id.substring(0,12); }
        boolean completeWindow() { return match.frames>=WINDOW; }
    }

    record Suggestion(Profile profile,int raids,List<Row> evidence) {
        String question() {
            return "Early raids at "+profile.label()+" in "+raids+"/"+evidence.size()+" games. Try up to 2 more guards until 10 min?";
        }
        String examples() {
            return "Raids here (match@time) "+evidence.stream().filter(r->r.guest.raid>=0).limit(3)
                    .map(r->r.ref().substring(0,8)+"@"+clock(r.guest.raid)).reduce((x,y)->x+" "+y).orElse("");
        }
        String reasons() {
            return evidence.stream().filter(r->r.guest.raid>=0)
                    .map(r->r.ref()+"@"+clock(r.guest.raid)).reduce((x,y)->x+" "+y).orElse("");
        }
    }

    private final List<Row> rows=new ArrayList<>();
    private final Set<String> paused=new TreeSet<>();

    List<Row> entries() { return List.copyOf(rows); }
    boolean paused(Profile p) { return paused.contains(p.key()); }
    Suggestion suggest(Profile p) {
        if (paused(p)) return null;
        var last=rows.reversed().stream().filter(r->r.profile().equals(p) && r.completeWindow()).limit(5).toList();
        int hits=(int)last.stream().filter(r->r.guest.raid>=0).count();
        return hits<3 ? null : new Suggestion(p,hits,last);
    }

    static AllyHistory load() throws IOException {
        var path=directory().resolve("matches.tsv");
        var data=new AllyHistory();
        if (Files.notExists(path)) return data;
        var lines=Files.readAllLines(path);
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) throw new IOException("Unrecognized local history");
        Set<String> unique=new HashSet<>();
        for (String line:lines.subList(1,lines.size())) {
            var a=line.split("\t",-1);
            if (a.length==2 && a[0].equals("pause") && a[1].matches("(road|crown)-N[EW]-[a-f0-9]{12}|crown-SW-[a-f0-9]{12}")) {
                data.paused.add(a[1]);
                continue;
            }
            if (a.length!=13 || !a[3].matches("[01]") || !unique.add(a[0]+"/"+a[5]))
                throw new IOException("Invalid history row");
            var s=new Sample(a[4],n(a,5),n(a,6),n(a,7),n(a,8),n(a,9),n(a,10),n(a,11));
            var m=new Match(a[0],a[1],n(a,2),a[3].equals("1"),List.of(s));
            int duration=n(a,12);
            if (duration< -1 || duration>Math.min(WINDOW,m.frames)) throw new IOException("Invalid patrol duration");
            data.rows.add(new Row(m,s,duration));
        }
        return data;
    }
    private static int n(String[] a,int i) { return Integer.parseInt(a[i]); }

    private void save(Path folder) throws IOException {
        var out=new StringBuilder(HEADER+"\n");
        for (String key:paused) out.append("pause\t").append(key).append('\n');
        for (var r:rows) {
            var m=r.match;
            var s=r.guest;
            out.append(String.join("\t",m.id,m.map,""+m.frames,m.won?"1":"0",s.player,""+s.side,""+s.race,
                    ""+s.secondBase,""+s.raid,""+s.backup,""+s.workerLosses,""+s.buildingLosses,""+r.extraFrames)).append('\n');
        }
        Path tmp=Files.createTempFile(folder,".history-",".tmp");
        try {
            Files.writeString(tmp,out);
            Files.move(tmp,folder.resolve("matches.tsv"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    private static String change(Function<AllyHistory,String> action) throws IOException {
        return update(false,action);
    }

    private static synchronized String update(boolean reset,Function<AllyHistory,String> action) throws IOException {
        Path folder=Files.createDirectories(directory());
        try (var channel=FileChannel.open(folder.resolve(".lock"),CREATE,WRITE); var lock=channel.lock()) {
            AllyHistory data=reset ? new AllyHistory() : load();
            String result=action.apply(data);
            Files.deleteIfExists(folder.resolve("patrols.html"));
            data.save(folder);
            return result;
        }
    }
    static void pause(Profile profile) throws IOException {
        change(data->{data.paused.add(profile.key()); return "";});
    }

    // Temporary, per-host receipt, written after play. Never infer a decision from replay chat.
    record Trial(Profile profile,int seed,int duration) {
        void write(Path path) throws IOException {
            Files.writeString(path,profile.map+" "+profile.player+" "+profile.side+" "+seed+" "+duration,CREATE_NEW);
        }
        static Trial read(Path path,Match m,int seed) throws IOException {
            String[] a=Files.readString(path).split(" ");
            if (a.length!=5 || !a[0].equals(m.map) || n(a,3)!=seed || n(a,4)< -1 || n(a,4)==0
                    || n(a,4)>Math.min(WINDOW,m.frames)
                    || m.allies.stream().noneMatch(s->s.player.equals(a[1]) && s.side==n(a,2)))
                throw new IOException("Wrong patrol receipt for match");
            return new Trial(new Profile(a[0],a[1],n(a,2)),seed,n(a,4));
        }
    }
    static String record(Match m,Path receipt,int seed) throws IOException {
        Trial trial=receipt==null ? null : Trial.read(receipt,m,seed);
        return change(data->{
            if (data.rows.stream().anyMatch(r->r.match.id.equals(m.id))) return "History skipped duplicate match.";
            for (var s:m.allies) {
                int extra=trial!=null && trial.profile.side==s.side ? trial.duration : 0;
                data.rows.add(new Row(m,s,extra));
            }
            while (data.rows.stream().map(r->r.match.id).distinct().count()>MAX_MATCHES) {
                String oldest=data.rows.getFirst().match.id;
                data.rows.removeIf(r->r.match.id.equals(oldest));
            }
            return "History saved "+m.id.substring(0,12)+" ("+m.map+", "+(m.won?"win":"loss")+
                    (m.frames<WINDOW?", short game excluded from comparison":"")+").";
        });
    }

    static synchronized Path writeReport(Function<AllyHistory,String> render) throws IOException {
        Path folder=Files.createDirectories(directory());
        try (var channel=FileChannel.open(folder.resolve(".lock"),CREATE,WRITE); var lock=channel.lock()) {
            Path tmp=Files.createTempFile(folder,".report-",".tmp");
            try {
                Files.writeString(tmp,render.apply(load()));
                return Files.move(tmp,folder.resolve("patrols.html"),StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING).toAbsolutePath();
            } finally { Files.deleteIfExists(tmp); }
        }
    }

    static String clock(int frame) {
        if (frame<0) return "-";
        long sec=42L*frame/1000;
        return "%d:%02d".formatted(sec/60,sec%60);
    }

    private static String comparison(List<Row> group) {
        if (group.isEmpty()) return "no full ten-minute windows";
        int wins=0,raids=0,backup=0,workers=0,buildings=0;
        for (var r:group) {
            if (r.match.won) wins++;
            if (r.guest.raid>=0) raids++;
            if (r.guest.backup>=0) backup++;
            workers+=r.guest.workerLosses; buildings+=r.guest.buildingLosses;
        }
        return String.format(Locale.ROOT,"games %d, wins %d, raids %d, with backup %d, average losses %.1f workers and %.1f buildings",
                group.size(),wins,raids,backup,(double)workers/group.size(),(double)buildings/group.size());
    }

    String report() {
        if (rows.isEmpty() && paused.isEmpty()) return "No saved matches.";
        var out=new StringBuilder("First ten minutes at Fastest. Times are first sightings. Backup means presence, not a confirmed rescue.\n");
        for (var p:rows.stream().map(Row::profile).distinct().toList()) {
            out.append("\n").append(p.key()).append(paused.contains(p.key())?" (paused)":"").append("\n");
            out.append("Match         Result  Length  Race     Base 2  Raid   Backup  Worker/building losses  Extra patrol\n");
            var games=rows.stream().filter(r->r.profile().equals(p)).toList();
            for (var r:games) {
                var s=r.guest;
                out.append("%s  %-6s  %-6s  %-7s  %-6s  %-5s  %-6s  %3d / %-3d                %s%s%n".formatted(
                        r.ref(),r.match.won?"win":"loss",clock(r.match.frames),List.of("Zerg","Terran","Protoss").get(s.race),
                        clock(s.secondBase),clock(s.raid),clock(s.backup),s.workerLosses,s.buildingLosses,
                        r.extraFrames==0?"usual":r.extraFrames<0?"accepted, unavailable":clock(r.extraFrames),
                        r.completeWindow()?"":" (short, excluded)"));
            }
            var plan=suggest(p);
            if (plan!=null) out.append("Suggestion · ").append(plan.question()).append("\nSupporting matches · ").append(plan.reasons()).append('\n');
            out.append("Usual · ").append(comparison(games.stream().filter(r->r.completeWindow() && r.extraFrames==0).toList())).append('\n');
            out.append("Extra · ").append(comparison(games.stream().filter(r->r.completeWindow() && r.extraFrames>0).toList())).append('\n');
        }
        for (String key:paused) out.append("Paused · ").append(key).append('\n');
        return out+"These groups describe past games. Differences do not prove an effect.";
    }

    static String command(String... args) throws IOException {
        if (args.length==0 || Arrays.equals(args,new String[]{"show"})) return load().report();
        if (Arrays.equals(args,new String[]{"reset"}))
            return update(true,data->"Cleared local learning history. Replays and reviews kept.");
        if (args.length==2 && Set.of("resume","forget").contains(args[0])) return change(data->{
            boolean found=data.paused.remove(args[1]);
            if (args[0].equals("forget")) found|=data.rows.removeIf(r->r.profile().key().equals(args[1]));
            return found ? "Updated "+args[1] : "No matching profile to change.";
        });
        throw new IllegalArgumentException("Use show, resume PROFILE, forget PROFILE or reset");
    }
    public static void main(String[] args) throws IOException { System.out.println(command(args)); }
}
