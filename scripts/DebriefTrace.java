import java.util.Arrays;
import java.util.Base64;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.*;
import static org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags.*;

/** Offline replay samples only. Includes unobserved units for the retrospective view. */
final class DebriefTrace {
    private static final int T=32, RADIUS=18*T;
    private static final Base64.Encoder ENCODE=Base64.getEncoder();
    private final String terrain;
    private final int center;
    private final int[] sx=new int[6],sy=new int[6];
    private final boolean[] friendly=new boolean[6];
    private final byte[] buffer;
    private int[] nearby=new int[24];

    DebriefTrace(Game sim,ChkFile map,int center) {
        this.center=center;
        int w=map.getWidth(),h=map.getHeight();
        if (w!=256 || h!=256 || center<0 || center>=6) throw new IllegalArgumentException("Expected six starts on a 256-tile map");
        var players=sim.getPlayerTable();
        int home=players.requirePlayer(center).getTeam();
        for (int i=0;i<6;i++) {
            var p=players.getPlayer(i);
            friendly[i]=p!=null && p.getTeam()==home;
        }
        buffer=new byte[3*sim.getUnitSystem().getUnitPool().getCapacity()];
        byte[] field=new byte[w*h];
        // Physical terrain at the start, excluding visibility, creep and occupancy bits.
        // 0 blocked, 1 partial edge, 2 low, 3 middle, 4 high, 7 open but unbuildable.
        for (int i=0;i<field.length;i++) {
            int flags=sim.getMap().getTileFlags(i);
            field[i]=(byte)((flags&PARTIALLY_WALKABLE)!=0 ? 1 :
                    (flags&(WALKABLE|UNWALKABLE))!=WALKABLE ? 0 :
                    (flags&UNBUILDABLE)!=0 ? 7 : (flags&HIGH)!=0 ? 4 : (flags&MIDDLE)!=0 ? 3 : 2);
        }
        for (var marker:map.getUnits()) {
            int id=marker.getUnitId(),x=marker.getX(),y=marker.getY();
            if (id==SPECIAL_START_LOCATION) {
                int slot=marker.getOwner();
                if (slot>=0 && slot<6) { sx[slot]=x; sy[slot]=y; }
                continue;
            }
            boolean gas=id==RESOURCE_VESPENE_GEYSER;
            if (!gas && (id<RESOURCE_MINERAL_FIELD || id>RESOURCE_MINERAL_FIELD_TYPE_3)) continue;
            // Initial footprints only. Mineral fields occupy 2x1, geysers 4x2.
            int size=gas ? 2 : 1;
            for (int j=0;j<size;j++) for (int i=0;i<size*2;i++) {
                int tx=x/T-size+i,ty=y/T-size/2+j;
                if (tx>=0 && ty>=0 && tx<w && ty<h) field[ty*w+tx]=(byte)(gas ? 6 : 5);
            }
        }
        terrain=ENCODE.encodeToString(field);
    }

    String terrain() { return terrain; }

    // Snapshot in start-marker order, four fighter counts each. Team membership
    // is relative to Vesper even when the marker belongs to an opponent.
    int[] nearby() { return nearby.clone(); }

    private void count(int owner,int type,int x,int y,boolean seen) {
        if (owner==center && type!=PROTOSS_ZEALOT && type!=PROTOSS_DRAGOON && type!=PROTOSS_SCOUT) return;
        for (int slot=0;slot<6;slot++) {
            int dx=x-sx[slot],dy=y-sy[slot];
            if (dx*dx+dy*dy>RADIUS*RADIUS) continue;
            int k=4*slot;
            if (!friendly[owner]) {
                nearby[k]++;
                if (seen) nearby[k+1]++;
            } else nearby[k+(owner==center ? 2 : 3)]++;
        }
    }

    // Triples of tile X, tile Y and flags. Bits 0..2 owner, 3..5 kind, 6 in sight.
    String units(Game sim) {
        Arrays.fill(nearby,0);
        int bit=1<<center,n=0;
        var pool=sim.getUnitSystem().getUnitPool();
        var types=sim.requireGameData().getUnitTypes();
        for (int owner=0;owner<6;owner++) {
            for (int i=pool.getFirstOwnerIndex(owner);i!=0;i=pool.getNextOwnerIndex(i)) {
                var u=pool.getUnit(i);
                var s=u.getSpriteOrNull();
                int type=u.getUnitId(),status=u.getStatus();
                if (s==null || (s.getFlags()&Sprite.FLAG_HIDDEN)!=0 || u.getPrimaryOrder()==ScrOrderIds.DIE
                        || (status&(LOADED|IN_BUNKER))!=0 || type==PROTOSS_INTERCEPTOR
                        || type==PROTOSS_SCARAB || type==TERRAN_NUCLEAR_MISSILE) continue;
                int flags=types.getFlags(type),x=s.getX(),y=s.getY(),kind;
                if ((flags&UnitTypeFlags.SUBUNIT)!=0 || x<0 || y<0 || x>=256*T || y>=256*T) continue;
                boolean seen=owner==center || ((s.getVisibilityFlags()&bit)!=0 &&
                        ((status&(CLOAKED|REQUIRES_DETECTOR))==0 || (u.getDetectionFlags()&bit)!=0));
                if ((flags&UnitTypeFlags.BUILDING)!=0) {
                    if ((status&COMPLETED)==0) kind=6;
                    else if ((flags&UnitTypeFlags.RESOURCE_DEPOT)!=0) kind=4;
                    else kind=switch (type) {
                        // Defense structure by type. Never infer a bunker's contents.
                        case TERRAN_BUNKER,TERRAN_MISSILE_TURRET,PROTOSS_PHOTON_CANNON,
                                ZERG_SUNKEN_COLONY,ZERG_SPORE_COLONY -> 7;
                        default -> 5;
                    };
                } else if ((status&COMPLETED)==0) continue;
                else if ((flags&UnitTypeFlags.WORKER)!=0) kind=0;
                // Classify carriers and reavers without inspecting their hangars.
                else if ((status&INVINCIBLE)==0 && (types.isCarrier(type) || types.isReaver(type)
                        || sim.getUnitQueries().canAttack(u))) {
                    kind=(status&FLYING)==0 ? 1 : 2;
                    count(owner,type,x,y,seen);
                } else kind=3;
                buffer[n++]=(byte)(x/T);
                buffer[n++]=(byte)(y/T);
                buffer[n++]=(byte)(owner | kind<<3 | (seen ? 64 : 0));
            }
        }
        return ENCODE.encodeToString(Arrays.copyOf(buffer,n));
    }
}
