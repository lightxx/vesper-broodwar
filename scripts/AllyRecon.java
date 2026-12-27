import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.SPECIAL_START_LOCATION;

/** One spare Observer. Uses public map geometry and caller-supplied sightings only. */
final class AllyRecon {
    private record Point(int x,int y) {
        double distance(Point p) { return Math.hypot(x-p.x,y-p.y); }
        Point shift(int dx,int dy) { return new Point(x+32*dx,y+32*dy); }
    }

    private final ArrayList<Point> sites=new ArrayList<>();
    private final Map<Point,Integer> hazards=new HashMap<>();
    private final Point home;
    private Point leg;
    private int index, handle, lastScan, lastProgress;
    private double remaining;

    AllyRecon(ChkFile map) {
        int center=AllyStarts.center(map);
        Point[] starts=new Point[6];
        for (var marker:map.getUnits()) if (marker.getUnitId()==SPECIAL_START_LOCATION)
            starts[marker.getOwner()]=new Point(marker.getX(),marker.getY());
        home=starts[center];
        // These are possible locations, irrespective of how many seats are occupied.
        // Coordinates mirror the map generators in crown.mjs and desert/road.mjs.
        if (center==1) {
            for (int i=3;i<=5;i++) sites.add(starts[i].shift(-28,20));
            for (int i=5;i>=3;i--) sites.add(starts[i]);
        } else {
            // Trade routes and outer mines on the south side of The Glass Road.
            mine(88,126); mine(52,121); mine(14,124);
            sites.add(starts[4]); sites.add(starts[4].shift(28,22));
            mine(17,223); mine(62,218);
            sites.add(starts[3].shift(-28,22)); sites.add(starts[3]);
            mine(194,218); mine(239,223);
            sites.add(starts[2].shift(-28,22)); sites.add(starts[2]);
            mine(242,124); mine(204,121); mine(168,126);
        }
        for (int i=1;i<sites.size();i++)
            if (home.distance(sites.get(i))<home.distance(sites.get(index))) index=i;
    }

    private void mine(int x,int y) { sites.add(new Point(32*x,32*y+16)); }

    /** Refresh a visible static detector. Forget unconfirmed sightings after two minutes. */
    void avoid(int frame,int pixelX,int pixelY) {
        hazards.put(new Point(pixelX,pixelY),frame+2880);
    }

    /** Return a stable world-pixel destination until arrival, interruption or danger. */
    int[] waypoint(int frame,int observerHandle,int obsPixelX,int obsPixelY) {
        Point here=new Point(obsPixelX,obsPixelY);
        hazards.values().removeIf(until -> until<=frame);
        if (observerHandle!=handle || frame-lastScan>120) leg=null;
        handle=observerHandle;
        lastScan=frame;
        if (leg!=null) {
            double distance=here.distance(leg);
            if (distance<remaining-32) { remaining=distance; lastProgress=frame; }
            if (distance<=80 || frame-lastProgress>=192) {
                index=(index+1)%sites.size();
                leg=null;
            } else if (!clear(here,leg)) leg=null;
        }
        if (leg==null) {
            for (int i=0;i<sites.size();i++) {
                Point site=sites.get(index);
                if (here.distance(site)>8*32) leg=approach(here,site,sites.get((index+1)%sites.size()));
                if (leg!=null) break;
                index=(index+1)%sites.size();
            }
            // No safe view. Withdraw if possible, otherwise stay out of the known firing lanes.
            if (leg==null) leg=clear(here,home) ? home : here;
            remaining=here.distance(leg);
            lastProgress=frame;
        }
        return new int[]{leg.x,leg.y};
    }

    private Point approach(Point here,Point site,Point next) {
        Point best=null;
        double shortest=Double.MAX_VALUE;
        // Prefer a fly-by on the near side of the site over flying across a mineral line.
        for (int i=0;i<16;i++) {
            double angle=i*Math.PI/8;
            Point p=new Point(site.x+(int)(240*Math.cos(angle)),site.y+(int)(240*Math.sin(angle)));
            double cost=here.distance(p)+0.75*p.distance(next);
            if (cost<shortest && clear(here,p)) { shortest=cost; best=p; }
        }
        return best;
    }

    // Test the whole flight segment, including the destination. When a detector
    // appears inside the safety margin, allow an immediate move away from it.
    boolean safeRoute(int frame,int x,int y,int toX,int toY) {
        hazards.values().removeIf(until -> until<=frame);
        return clear(new Point(x,y),new Point(toX,toY));
    }

    private boolean clear(Point from,Point to) {
        double dx=to.x-from.x,dy=to.y-from.y;
        for (Point h:hazards.keySet()) {
            double dot=(h.x-from.x)*dx+(h.y-from.y)*dy;
            if (to.distance(h)<320) return false;
            if (dot<=0) continue;
            double t=Math.min(1,dot/(dx*dx+dy*dy));
            if (Math.hypot(from.x+t*dx-h.x,from.y+t*dy-h.y)<320) return false;
        }
        return true;
    }
}
