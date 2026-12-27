import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.*;

/** Public map features. All caller coordinates are pixels, chat coordinates are build tiles. */
final class AllyLocations {
    private static final int TILE=32, SEARCH=5;
    private record Landmark(int x,int y,String kind,boolean crossing) {}
    private final List<Landmark> features=new ArrayList<>();
    private final int width,height,sight;

    AllyLocations(ChkFile map) {
        int center=AllyStarts.center(map);
        sight=1<<center;
        width=map.getWidth();
        height=map.getHeight();
        // DD2 holds 8-byte editor doodad records. IDs differ between Desert and Jungle.
        byte[] raw=map.getSection("DD2 ");
        if (raw!=null) {
            var data=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            while (data.remaining()>=8) {
                int id=data.getChar(), x=data.getChar(), y=data.getChar();
                data.getShort(); // owner and flags
                String kind=center==0 ? switch (id) {
                    case 83,84 -> "bridge";
                    case 230,231 -> "ramp";
                    case 190,191 -> "stairs";
                    default -> null;
                } : switch (id) {
                    case 268,269 -> "bridge";
                    case 12,13 -> "ramp";
                    case 222,223 -> "stairs";
                    default -> null;
                };
                if (kind!=null) features.add(new Landmark(x,y,kind,true));
            }
        }
        for (var marker:map.getUnits()) {
            if (marker.getUnitId()==SPECIAL_START_LOCATION || marker.getUnitId()==RESOURCE_VESPENE_GEYSER)
                features.add(new Landmark(marker.getX(),marker.getY(),
                        marker.getUnitId()==SPECIAL_START_LOCATION ? "start" : "gas",false));
        }
    }

    private boolean inside(int x,int y) { return x>=0 && y>=0 && x<width*TILE && y<height*TILE; }

    private Landmark nearest(int x,int y) {
        Landmark best=null;
        double closest=Double.POSITIVE_INFINITY;
        for (var feature:features) {
            double d=Math.hypot(feature.x-x,feature.y-y);
            if (d<closest && d<=(feature.kind.equals("bridge") ? 8 : 6)*TILE) {
                closest=d;
                best=feature;
            }
        }
        return best;
    }

    String describe(int x,int y) {
        if (!inside(x,y)) return "off map";
        var feature=nearest(x,y);
        String ns=y<100*TILE ? "N" : y>156*TILE ? "S" : "";
        String ew=x<100*TILE ? "W" : x>156*TILE ? "E" : "";
        String area=ns.isEmpty() && ew.isEmpty() ? "central" : ns+ew;
        return area+(feature==null ? "" : " "+feature.kind)+" ("+x/TILE+","+y/TILE+")";
    }

    // Choose a reachable 2x2 patch. Prefer a wider shoulder on our side of a crossing.
    // The controller can still meet temporary blockers en route and must confirm arrival.
    int[] guardPost(Game sim,int fromX,int fromY,int x,int y) {
        if (!inside(fromX,fromY) || !inside(x,y)) return null;
        var regions=sim.getPathSystem().requireTerrainContours().getRegions();
        var feature=nearest(x,y);
        double best=Double.POSITIVE_INFINITY;
        int[] point=null;
        for (int tx=x/TILE-SEARCH;tx<=x/TILE+SEARCH;tx++) {
            for (int ty=y/TILE-SEARCH;ty<=y/TILE+SEARCH;ty++) {
                int px=tx*TILE, py=ty*TILE;
                double distance=Math.hypot(px-x,py-y);
                if (distance>SEARCH*TILE || !open(sim,tx,ty,1) || !regions.sharesComponent(fromX,fromY,px,py)) continue;
                double score=distance+Math.hypot(px-fromX,py-fromY)*0.25;
                if (!open(sim,tx,ty,2)) score+=3*TILE;
                if (feature!=null && feature.crossing && Math.hypot(px-feature.x,py-feature.y)<4*TILE)
                    score+=6*TILE;
                if (score<best) {
                    best=score;
                    point=new int[]{px,py};
                }
            }
        }
        return point;
    }

    private boolean open(Game sim,int tx,int ty,int radius) {
        if (tx<radius || ty<radius || tx+radius>width || ty+radius>height) return false;
        for (int x=tx-radius;x<tx+radius;x++) for (int y=ty-radius;y<ty+radius;y++) {
            int flags=sim.getMap().getTileFlags(x,y);
            if ((flags & (WALKABLE|PARTIALLY_WALKABLE|UNWALKABLE))!=WALKABLE) return false;
            // Read occupancy only under Vesper's current local or shared sight.
            if ((flags & sight)==0 && (flags & OCCUPIED)!=0) return false;
        }
        return true;
    }
}
