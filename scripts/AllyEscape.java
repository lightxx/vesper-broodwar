import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.*;

/** Choose a shoulder on the retreating column's own path to safety. Pixel coordinates. */
final class AllyEscape {
    record Post(int x,int y,int laneX,int laneY,String label) {}
    private record Crossing(int x,int y,int exit,String label) {}
    private record Step(int tile,int cost,int score) {}
    private static final int T=32;
    private final int width,height,sight;
    private final List<Crossing> crossings=new ArrayList<>();

    AllyEscape(ChkFile map) {
        width=map.getWidth();
        height=map.getHeight();
        int center=AllyStarts.center(map);
        sight=1<<center;
        var places=new AllyLocations(map);
        byte[] raw=map.getSection("DD2 ");
        if (raw==null) return;
        var data=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        while (data.remaining()>=8) {
            int id=data.getChar(),x=data.getChar(),y=data.getChar();
            data.getShort();
            // The maps use diagonal bridge decks and shorter ramps and stairs.
            int exit=center==0 ? switch (id) {
                case 83,84 -> 8;
                case 230,231,190,191 -> 5;
                default -> 0;
            } : switch (id) {
                case 268,269 -> 8;
                case 12,13,222,223 -> 5;
                default -> 0;
            };
            if (exit>0) {
                String name=places.describe(x,y);
                crossings.add(new Crossing(x,y,exit,name.substring(0,name.indexOf(" ("))));
            }
        }
    }

    boolean open(Game sim,int x,int y) {
        if (x<0 || y<0 || x>=width || y>=height) return false;
        int flags=sim.getMap().getTileFlags(x,y);
        return (flags & (WALKABLE|PARTIALLY_WALKABLE|UNWALKABLE))==WALKABLE
                && ((flags & sight)!=0 || (flags & OCCUPIED)==0);
    }

    private int x(int tile) { return tile%width*T+T/2; }
    private int y(int tile) { return tile/width*T+T/2; }
    private static int distance(int x,int y) {
        int a=Math.abs(x), b=Math.abs(y);
        return 10*Math.max(a,b)+4*Math.min(a,b);
    }

    // A* over public terrain and visible occupancy. End on an exact guard tile
    // or short of an occupied depot. Costs are 10 per straight step, 14 diagonal.
    List<Integer> path(Game sim,int sx,int sy,int hx,int hy,int stopDistance) {
        int start=sx+sy*width;
        int[] cost=new int[width*height], prev=new int[cost.length];
        var queue=new PriorityQueue<>(Comparator.comparingInt(Step::score)
                .thenComparingInt(s->-s.cost).thenComparingInt(Step::tile));
        queue.add(new Step(start,1,1));
        cost[start]=1;
        while (!queue.isEmpty()) {
            Step step=queue.remove();
            if (step.cost!=cost[step.tile]) continue;
            int x=step.tile%width,y=step.tile/width;
            if (distance(x-hx,y-hy)<=stopDistance) {
                var out=new ArrayList<Integer>();
                for (int i=step.tile;i!=start;i=prev[i]) out.add(i);
                out.add(start);
                Collections.reverse(out);
                return out;
            }
            for (int dx=-1;dx<=1;dx++) for (int dy=-1;dy<=1;dy++) {
                if (dx==0 && dy==0) continue;
                int u=x+dx,v=y+dy;
                if (!open(sim,u,v)) continue;
                int next=u+v*width;
                boolean diagonal=dx!=0 && dy!=0;
                int c=step.cost+(diagonal ? 14 : 10);
                if (cost[next]!=0 && cost[next]<=c) continue;
                if (diagonal && (!open(sim,x,v) || !open(sim,u,y))) continue;
                cost[next]=c;
                prev[next]=step.tile;
                queue.add(new Step(next,c,c+distance(u-hx,v-hy)));
            }
        }
        return List.of();
    }

    Post choose(Game sim,int fromX,int fromY,int homeX,int homeY) {
        if (fromX<0 || fromY<0 || homeX<0 || homeY<0 || fromX>=width*T || fromY>=height*T
                || homeX>=width*T || homeY>=height*T) return null;
        var regions=sim.getPathSystem().requireTerrainContours().getRegions();
        if (!regions.sharesComponent(fromX,fromY,homeX,homeY)) return null;
        var road=path(sim,fromX/T,fromY/T,homeX/T,homeY/T,35);
        if (road.size()<7) return null;
        // Only use a crossing that the withdrawal actually traverses. The nearest
        // bridge as the crow flies can be on the wrong side of a cliff.
        for (int i=0;i<Math.min(road.size(),32);i++) {
            int p=road.get(i);
            for (var c:crossings) {
                if (Math.hypot(x(p)-c.x,y(p)-c.y)>2*T) continue;
                Post post=shoulder(sim,road,i+c.exit,c);
                if (post!=null) return post;
            }
        }
        return shoulder(sim,road,Math.min(12,road.size()/2),null);
    }

    private Post shoulder(Game sim,List<Integer> road,int bank,Crossing crossing) {
        Post best=null;
        double score=Double.MAX_VALUE;
        for (int i=Math.max(3,bank-2);i<Math.min(road.size()-2,bank+4);i++) {
            int p=road.get(i), lx=x(p),ly=y(p);
            if (crossing!=null && Math.hypot(lx-crossing.x,ly-crossing.y)<(crossing.exit-1)*T) continue;
            for (int tx=lx/T-4;tx<=lx/T+5;tx++) for (int ty=ly/T-4;ty<=ly/T+5;ty++) {
                int px=tx*T,py=ty*T;
                double d=Math.hypot(px-lx,py-ly)/T;
                if (d<2.5 || d>4.5) continue;
                if (crossing!=null && Math.hypot(px-crossing.x,py-crossing.y)<crossing.exit*T) continue;
                boolean clear=true;
                for (int a=tx-1;a<=tx;a++) for (int b=ty-1;b<=ty;b++) clear&=open(sim,a,b);
                if (!clear) continue;
                // Keep the entire turn through the choke clear. Check that the
                // pause point is directly connected to the lane, across no walls.
                for (int f=1;f<8;f++) if (!open(sim,(lx+(px-lx)*f/8)/T,(ly+(py-ly)*f/8)/T)) clear=false;
                if (!clear) continue;
                double gap=d;
                for (int t:road) gap=Math.min(gap,Math.hypot(px-x(t),py-y(t))/T);
                if (gap<2.5) continue;
                double value=Math.abs(i-bank)+Math.abs(d-3)+2*(d-gap);
                if (value<score) {
                    score=value;
                    best=new Post(px,py,lx,ly,crossing==null?"escape route":crossing.label);
                }
            }
        }
        return best;
    }
}
