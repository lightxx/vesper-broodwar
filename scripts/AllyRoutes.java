import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.terrain.TerrainRegions;
import org.fogofwarlabs.sc4j.scr.game.unit.Unit;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.*;

/** One terrain estimate per operation. All positions and distances are map pixels. */
final class AllyRoutes {
    private static final int TILE=32;
    private final int sight;
    private TerrainRegions regions;
    private int width,height,goalX,goalY,goal,rallyX,rallyY;
    private int[] costs,next;
    private record Step(int region,int cost) {}

    AllyRoutes(int center) { sight=1<<center; }

    int rallyX() { return rallyX; }
    int rallyY() { return rallyY; }

    // SC4J maintains the current rate in 8-bit fixed point, including speed upgrades
    // and the sampled Walking animation rate of units with scripted movement.
    static double speed(Game sim,Unit u) { return u.getTopSpeed()/256.0; }

    private boolean inside(int x,int y) { return x>=0 && y>=0 && x<width*TILE && y<height*TILE; }
    private int x(int r) { return r==goal ? goalX : regions.getCenterX(r); }
    private int y(int r) { return r==goal ? goalY : regions.getCenterY(r); }
    private static int length(int dx,int dy) { return (int)Math.round(Math.sqrt(dx*dx+dy*dy)); }

    boolean plan(Game sim,int homeX,int homeY,int targetX,int targetY) {
        goal=-1;
        rallyX=rallyY=-1;
        width=sim.getMap().getWidth();
        height=sim.getMap().getHeight();
        if (!inside(homeX,homeY) || !inside(targetX,targetY)) return false;
        regions=sim.getPathSystem().requireTerrainContours().getRegions();
        if (!regions.sharesComponent(homeX,homeY,targetX,targetY)) return false;
        int source=regions.findRegion(homeX,homeY);
        int target=regions.findRegion(targetX,targetY);
        if (regions.getTerrainType(target)==TerrainRegions.BLOCKED_TERRAIN) return false;
        goal=target;
        goalX=targetX;
        goalY=targetY;
        buildTree();
        int travel=distance(homeX,homeY,false);
        if (travel<=0 || !rally(sim,homeX,homeY,source,Math.min(30*TILE,travel/3))) {
            goal=-1;
            return false;
        }
        return true;
    }

    // Run Dijkstra once, backwards through the map's walkable region graph. This
    // gives all observed columns constant-time queries as their positions change.
    private void buildTree() {
        int count=regions.getRegionCount();
        costs=new int[count];
        next=new int[count];
        Arrays.fill(costs,Integer.MAX_VALUE);
        var pending=new PriorityQueue<>(Comparator.comparingInt(Step::cost).thenComparingInt(Step::region));
        costs[goal]=0;
        pending.add(new Step(goal,0));
        while (!pending.isEmpty()) {
            var step=pending.remove();
            int r=step.region;
            if (costs[r]!=step.cost) continue;
            for (int i=0;i<regions.getWalkableNeighborCount(r);i++) {
                int n=regions.getNeighborRegion(r,i);
                int cost=step.cost+length(x(n)-x(r),y(n)-y(r));
                if (cost>=costs[n]) continue;
                costs[n]=cost;
                next[n]=r;
                pending.add(new Step(n,cost));
            }
        }
    }

    int distance(int px,int py,boolean air) {
        if (goal<0 || !inside(px,py)) return -1;
        int direct=length(px-goalX,py-goalY);
        if (air) return direct;
        int r=regions.findRegion(px,py);
        if (costs[r]==Integer.MAX_VALUE) return -1;
        if (r==goal) return direct;
        int n=next[r];
        return Math.max(direct,length(px-x(n),py-y(n))+costs[n]);
    }

    // Follow the estimated route before choosing an open shoulder. A straight
    // projection from home could put the rally across a cliff or in the water.
    private boolean rally(Game sim,int px,int py,int r,int remaining) {
        while (r!=goal) {
            r=next[r];
            int dx=x(r)-px,dy=y(r)-py;
            int len=length(dx,dy);
            if (len>remaining) {
                px+=remaining*dx/len;
                py+=remaining*dy/len;
                break;
            }
            remaining-=len;
            px=x(r);
            py=y(r);
        }
        int best=Integer.MAX_VALUE;
        for (int tx=px/TILE-7;tx<=px/TILE+7;tx++) {
            for (int ty=py/TILE-7;ty<=py/TILE+7;ty++) {
                int sx=tx*TILE,sy=ty*TILE;
                int score=length(sx-px,sy-py);
                if (score>=best || !open(sim,tx,ty,2) || distance(sx,sy,false)<0) continue;
                if (!open(sim,tx,ty,3)) score+=3*TILE;
                if (score<best) {
                    best=score;
                    rallyX=sx;
                    rallyY=sy;
                }
            }
        }
        return rallyX>=0;
    }

    // Occupied tiles matter at the staging area only when visible. Both the
    // origin and objective may legitimately be the centers of occupied depots.
    private boolean open(Game sim,int tx,int ty,int radius) {
        if (tx<radius || ty<radius || tx+radius>width || ty+radius>height) return false;
        for (int x=tx-radius;x<tx+radius;x++) for (int y=ty-radius;y<ty+radius;y++) {
            int flags=sim.getMap().getTileFlags(x,y);
            if ((flags & (WALKABLE|PARTIALLY_WALKABLE|UNWALKABLE))!=WALKABLE) return false;
            if ((flags & sight)==0 && (flags & OCCUPIED)!=0) return false;
        }
        return true;
    }
}
