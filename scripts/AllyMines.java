import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** Locations are depot centers in map pixels. No enemy or depletion data from fog. */
final class AllyMines {
    private static final int T=32;
    record Site(int x,int y,String label) {}
    private record Point(int x,int y) {
        double distance(int px,int py) { return Math.hypot(x-px,y-py); }
    }

    private final int width,height,sight;
    private final AllyEscape terrain;
    private final Site[] natural=new Site[6];
    private final List<Site> mines=new ArrayList<>();
    private final List<Point> resources=new ArrayList<>();

    AllyMines(ChkFile map) {
        int center=AllyStarts.center(map);
        terrain=new AllyEscape(map);
        width=map.getWidth();
        height=map.getHeight();
        sight=1<<center;
        // Exact depot footprints from the Crown and Road editors. Never associate
        // a mine with a player solely because a starting marker is nearby.
        for (var marker:map.getUnits()) {
            int id=marker.getUnitId(), x=marker.getX(), y=marker.getY();
            if (id==SPECIAL_START_LOCATION)
                natural[marker.getOwner()]=add(x+(x<128*T?28:-28)*T,y+(center==0?22:20)*T,"natural");
            else if (id==RESOURCE_VESPENE_GEYSER || id>=RESOURCE_MINERAL_FIELD && id<=RESOURCE_MINERAL_FIELD_TYPE_3)
                resources.add(new Point(x,y));
        }
        if (center==0) {
            for (var p:new int[][]{{62,25},{194,25},{52,121},{204,121},{62,218},{194,218}})
                add(p[0]*T,p[1]*T+T/2,"mesa");
            for (var p:new int[][]{{16,16},{240,16},{14,124},{242,124},{17,223},{239,223}})
                add(p[0]*T,p[1]*T+T/2,"frontier");
            for (int x:new int[]{88,168}) add(x*T,126*T+T/2,"gas");
        }
    }

    private static String sector(int x,int y) {
        return (y<100*T ? "n" : y>156*T ? "s" : "")+(x<100*T ? "w" : x>156*T ? "e" : "");
    }

    private Site add(int x,int y,String kind) {
        Site site=new Site(x,y,sector(x,y).toUpperCase(Locale.ROOT)+" "+kind);
        mines.add(site);
        return site;
    }

    // Only the radio can validate freshness and sender. Never take coordinates from the model.
    Site resolve(int slot,String token,AllyPings.Mark mark) {
        if (slot<0 || slot>=6 || token==null || mark!=null && (mark.ambiguous() || mark.slot()!=slot)) return null;
        String key=switch (token) {
            case "north" -> "n"; case "northeast" -> "ne"; case "east" -> "e"; case "southeast" -> "se";
            case "south" -> "s"; case "southwest" -> "sw"; case "west" -> "w"; case "northwest" -> "nw";
            default -> token;
        };
        if (key.equals("ping") && mark==null) return null;
        Site selected=null;
        for (var site:mines) {
            if (mark!=null && Math.hypot(site.x-mark.x(),site.y-mark.y())>10*T) continue;
            String dir=sector(site.x,site.y);
            boolean match=switch (key) {
                case "ping" -> true;
                case "natural" -> site==natural[slot];
                case "wgas","egas" -> site.label.endsWith(" gas") && key.equals(dir+"gas");
                default -> !dir.isEmpty() && dir.equals(key);
            };
            if (!match) continue;
            if (selected!=null) return null;
            selected=site;
        }
        return selected;
    }

    static final class Route {
        private final List<Point> path;
        private final boolean fog;
        Route(List<Point> path,boolean fog) { this.path=path; this.fog=fog; }
        int x() { return path.getLast().x; }
        int y() { return path.getLast().y; }
        boolean fog() { return fog; }

        boolean near(int x,int y,int tiles) {
            int radius=tiles*T;
            for (var p:path) {
                int dx=x-p.x,dy=y-p.y;
                if (dx*dx+dy*dy<=radius*radius) return true;
            }
            return false;
        }

        int[] waypoint(int x,int y,int leadTiles) {
            int best=0;
            for (int i=1;i<path.size();i++) if (path.get(i).distance(x,y)<path.get(best).distance(x,y)) best=i;
            double lead=leadTiles*T;
            while (lead>0 && best+1<path.size()) {
                Point p=path.get(best++);
                lead-=path.get(best).distance(p.x,p.y);
            }
            Point p=path.get(best);
            return new int[]{p.x,p.y};
        }
    }

    // Approach on the guard side of the builder's path. Slip back to the
    // path at a tight crossing rather than trying to walk through a wall.
    int[] shoulder(Game sim,Route route,Site site,int x,int y) {
        int[] next=route.waypoint(x,y,4);
        Point start=route.path.getFirst();
        double dx=site.x-start.x,dy=site.y-start.y,len=Math.hypot(dx,dy);
        if (len<10*T || Math.hypot(next[0]-site.x,next[1]-site.y)<11*T)
            return next;
        double side=Math.copySign(1,dx*(route.y()-site.y)-dy*(route.x()-site.x));
        int[] best=next;
        for (int step=1;step<=5;step++) {
            int tx=(int)(next[0]-side*dy*step*T/len)/T,ty=(int)(next[1]+side*dx*step*T/len)/T;
            if (!terrain.open(sim,tx,ty)) break;
            if (step>=2 && terrain.open(sim,tx+1,ty) && terrain.open(sim,tx-1,ty)
                    && terrain.open(sim,tx,ty+1) && terrain.open(sim,tx,ty-1))
                best=new int[]{tx*T+T/2,ty*T+T/2};
        }
        return best;
    }

    // Favor the near bank, offset from the builder's line of approach. Keep
    // the whole group outside the 4x3 hall and off the routes to each patch.
    private Point guard(Game sim,int fromX,int fromY,Site site) {
        var regions=sim.getPathSystem().requireTerrainContours().getRegions();
        var fields=resources.stream().filter(p->p.distance(site.x,site.y)<10*T).toList();
        if (fields.isEmpty()) return null;
        Point best=null;
        double score=Double.MAX_VALUE;
        double approach=Math.hypot(fromX-site.x,fromY-site.y);
        for (int tx=site.x/T-8;tx<site.x/T+8;tx++) {
            candidate: for (int ty=site.y/T-8;ty<=site.y/T+8;ty++) {
                int x=tx*T+T/2,y=ty*T+T/2,dx=x-site.x,dy=y-site.y;
                double d=Math.hypot(dx,dy);
                if (d<6.5*T || d>8*T) continue;
                double offset=approach==0 ? d : Math.abs(dx*(fromY-site.y)-dy*(fromX-site.x))/approach;
                double cost=Math.hypot(fromX-x,fromY-y)+Math.max(0,5*T-offset)*2+Math.abs(d-7*T);
                if (cost>=score) continue;
                for (Point r:fields) if (r.distance(x,y)<6*T) continue candidate;
                for (int i=tx-2;i<=tx+2;i++) for (int j=ty-2;j<=ty+2;j++)
                    if (!terrain.open(sim,i,j)) continue candidate;
                if (!regions.sharesComponent(fromX,fromY,x,y)) continue;
                // Don't defend a mine from the wrong side of a cliff.
                for (int i=3;i<8;i++)
                    if (!terrain.open(sim,(site.x+dx*i/8)/T,(site.y+dy*i/8)/T)) continue candidate;
                best=new Point(x,y);
                score=cost;
            }
        }
        return best;
    }

    // Search only at dispatch. The source may be an occupied friendly depot.
    Route plan(Game sim,int fromX,int fromY,Site site) {
        if (fromX<0 || fromY<0 || fromX>=width*T || fromY>=height*T || !mines.contains(site)) return null;
        Point post=guard(sim,fromX,fromY,site);
        if (post==null) return null;
        int sx=fromX/T,sy=fromY/T;
        if (!terrain.open(sim,sx,sy)) {
            int best=Integer.MAX_VALUE;
            for (int x=fromX/T-3;x<=fromX/T+3;x++) for (int y=fromY/T-3;y<=fromY/T+3;y++) {
                if (!terrain.open(sim,x,y)) continue;
                int d=(int)(2*Math.hypot(x*T+T/2-fromX,y*T+T/2-fromY)+post.distance(x*T+T/2,y*T+T/2));
                if (d<best) { best=d; sx=x; sy=y; }
            }
            if (best==Integer.MAX_VALUE) return null;
        }
        var tiles=terrain.path(sim,sx,sy,post.x/T,post.y/T,0);
        if (tiles.isEmpty()) return null;
        var path=new ArrayList<Point>();
        boolean fog=(sim.getMap().getTileFlagsAtPosition(site.x,site.y)&sight)!=0;
        for (int tile:tiles) {
            path.add(new Point(tile%width*T+T/2,tile/width*T+T/2));
            if ((sim.getMap().getTileFlags(tile)&sight)!=0) fog=true;
        }
        return new Route(path,fog);
    }
}
