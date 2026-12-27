import java.io.*;
import java.nio.file.Path;
import java.security.*;
import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.content.ScrRaceIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.*;
import org.fogofwarlabs.sc4j.scr.game.session.setup.GameTemplate;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags.*;

/** Opt-in measurements from an offline replay. Only a fully resolved game can reach history. */
final class MatchEvidence {
    private static final int RADIUS=18*32;
    private static final class Flank {
        int x,y,workers,buildings,previous=-1,raid=-1,backup=-1,second=-1;
    }
    private final Flank[] allies=new Flank[6];
    private final int[] outcomes=new int[6];
    private final ReplayFile file;
    private final int center;
    private final String key;

    static final class Skip extends Exception {
        Skip(String reason) { super(reason); }
    }

    MatchEvidence(ReplayFile file,ChkFile map) throws Exception {
        this.file=file;
        var header=file.getHeader();
        if (header.getType()!=GameTemplate.TYPE_TOP_VS_BOTTOM || header.getSpeed()!=GameSpeed.FASTEST
                || !header.getHost().equals("Vesper") || file.isSavedGameStart() || file.getUnknownTypeCount()!=0)
            throw new Skip("Expected a Vesper Top vs Bottom game at Fastest");
        for (var c:file.getCommands()) {
            if (c.getTypeId()==ReplayCommandIds.LEAVE_GAME) throw new Skip("A player left");
            if (c.getTypeId()==ReplayCommandIds.CHEAT) throw new Skip("Modified game");
        }
        center=AllyStarts.center(map);
        key=center==0 ? "road" : "crown";
        String name=center==0 ? "The Glass Road" : "The Sunken Crown";
        if (!header.getMap().equals(name) || !Arrays.equals(file.getMapData(),
                MpqArchive.open(Path.of("maps","(6)"+name+".scx")).readFile(ChkFile.ARCHIVE_ENTRY)))
            throw new Skip("Unrecognized map version");
        var seats=header.getPlayers();
        Set<Integer> ids=new HashSet<>();
        for (int i=0;i<8;i++) {
            var p=seats.get(i);
            int side=Math.floorMod(i-center,6);
            if (i>=6 || (side==1 && p.getType()==PlayerTypes.NONE)) {
                if (p.getType()!=PlayerTypes.NONE) throw new Skip("Unexpected extra player");
            } else if (side>=2 && side<=4) {
                if (p.getType()!=PlayerTypes.COMPUTER || p.getTeam()!=2)
                    throw new Skip("Expected three computer opponents");
            } else {
                if (p.getType()!=PlayerTypes.HUMAN || p.getTeam()!=1 || p.getId()<0 || !ids.add(p.getId())
                        || p.getName().isBlank()) throw new Skip("Invalid allied seats");
                if (i==center) {
                    if (p.getId()!=0 || p.getRace()!=ScrRaceIds.PROTOSS || !p.getName().equals("Vesper"))
                        throw new Skip("Unexpected host seat");
                } else allies[i]=new Flank();
            }
        }
        for (var u:map.getUnits()) if (u.getUnitId()==SPECIAL_START_LOCATION) {
            Flank a=allies[u.getOwner()];
            if (a!=null) { a.x=u.getX(); a.y=u.getY(); }
        }
    }

    // Hash the game, independent of filenames, aliases, metadata and conversation.
    static String id(ReplayFile file) throws Exception {
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update(file.getMapData());
        try (var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),hash))) {
            var h=file.getHeader();
            out.writeLong(h.getRandomSeed());
            for (var p:h.getPlayers().subList(0,6)) {
                out.writeInt(p.getType());
                out.writeInt(p.getRace());
            }
            for (var c:file.getCommands()) {
                if (c.getTypeId()==ReplayCommandIds.CHAT || c.getTypeId()==ReplayCommandIds.MINIMAP_PING) continue;
                out.writeLong(c.getFrame());
                out.writeInt(c.getPlayerId());
                out.writeInt(c.getTypeId());
                out.writeInt(c.getPayload().length);
                out.write(c.getPayload());
            }
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    void sample(Game sim,int slot,int f,int state,int second,int workerLosses,int buildingLosses) {
        outcomes[slot]=state;
        Flank a=allies[slot];
        if (a==null) return;
        a.second=second;
        if (f>AllyHistory.WINDOW) return;
        a.workers=workerLosses;
        a.buildings=buildingLosses;
        if (state!=Player.VICTORY_STATE_NONE || (a.raid>=0 && a.backup>=0)) return;
        var pool=sim.getUnitSystem().getUnitPool();
        var types=sim.requireGameData().getUnitTypes();
        int bit=1<<center, threats=0, backup=0;
        for (int owner=0;owner<6;owner++) {
            if (allies[owner]!=null) continue;
            for (int i=pool.getFirstOwnerIndex(owner);i!=0;i=pool.getNextOwnerIndex(i)) {
                var u=pool.getUnit(i);
                var s=u.getSpriteOrNull();
                int type=u.getUnitId(), status=u.getStatus();
                if (s==null || (s.getFlags()&Sprite.FLAG_HIDDEN)!=0 || u.getPrimaryOrder()==ScrOrderIds.DIE
                        || (status&(LOADED|COMPLETED|INVINCIBLE))!=COMPLETED) continue;
                // Vesper's visibility bit includes shared sight.
                if (owner!=center && ((s.getVisibilityFlags()&bit)==0
                        || ((status&(CLOAKED|REQUIRES_DETECTOR))!=0 && (u.getDetectionFlags()&bit)==0))) continue;
                int dx=s.getX()-a.x, dy=s.getY()-a.y;
                if (dx*dx+dy*dy>RADIUS*RADIUS) continue;
                if (owner==center) {
                    if (type==PROTOSS_ZEALOT || type==PROTOSS_DRAGOON || type==PROTOSS_SCOUT) backup++;
                    continue;
                }
                if ((types.getFlags(type)&(UnitTypeFlags.BUILDING|UnitTypeFlags.SUBUNIT))!=0
                        || type==ZERG_DRONE || type==TERRAN_SCV || type==PROTOSS_PROBE || type==PROTOSS_INTERCEPTOR) continue;
                // canAttack would inspect hidden hangar counts for these types.
                if (types.isCarrier(type) || types.isReaver(type) || sim.getUnitQueries().canAttack(u)) threats++;
            }
        }
        if (backup>=2 && a.backup<0) a.backup=f;
        if (threats>=3 && a.previous>=0 && f-a.previous==24 && a.raid<0) a.raid=a.previous;
        a.previous=threats>=3 ? f : -1;
    }

    String save(int frames,Path trial) throws Exception {
        var h=file.getHeader();
        if (frames!=h.getFrames()) throw new Skip("Incomplete playback");
        Set<Integer> winners=new HashSet<>();
        for (int i=0;i<6;i++) {
            var p=h.getPlayers().get(i);
            if (p.getType()==PlayerTypes.NONE) continue;
            if (outcomes[i]==Player.VICTORY_STATE_VICTORY) winners.add(p.getTeam());
            else if (outcomes[i]!=Player.VICTORY_STATE_DEFEATED) throw new Skip("Incomplete or unresolved result");
        }
        if (winners.size()!=1) throw new Skip("No unambiguous team victory");
        var rows=new ArrayList<AllyHistory.Sample>();
        for (int side:new int[]{-1,1}) {
            int slot=Math.floorMod(center+side,6);
            Flank a=allies[slot];
            if (a==null) continue;
            var p=h.getPlayers().get(slot);
            rows.add(new AllyHistory.Sample(AllyHistory.player(p.getName()),side,p.getRace(),a.second,
                    a.raid,a.backup,a.workers,a.buildings));
        }
        if (rows.size()==2 && rows.getFirst().player().equals(rows.getLast().player()))
            throw new Skip("Allied aliases are indistinguishable");
        var match=new AllyHistory.Match(id(file),key,frames,winners.contains(1),rows);
        return AllyHistory.record(match,trial,(int)h.getRandomSeed());
    }
}
