import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.SPECIAL_START_LOCATION;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.OCCUPIED;

/** Route and rally checks in a fresh local fixture with real terrain contours. */
final class RouteCheck {
    static void check(AllyHost h,Game sim) {
        var route=new AllyRoutes(h.center);
        var home=h.scenario.getUnits().stream()
                .filter(u -> u.getUnitId()==SPECIAL_START_LOCATION && u.getOwner()==h.center)
                .findFirst().orElseThrow();
        int sx=home.getX(),sy=home.getY(),count=0;
        var map=sim.getMap();
        for (var marker:h.scenario.getUnits()) {
            if (marker.getUnitId()!=SPECIAL_START_LOCATION || marker.getOwner()==h.center) continue;
            int x=marker.getX(),y=marker.getY();
            if (!route.plan(sim,sx,sy,x,y)) throw new AssertionError("Missing route to start "+marker.getOwner());
            int rx=route.rallyX(),ry=route.rallyY();
            int ground=route.distance(sx,sy,false),air=route.distance(sx,sy,true);
            int remaining=route.distance(rx,ry,false);
            if (air!=Math.round(Math.hypot(sx-x,sy-y)) || ground<=air || route.distance(x,y,false)!=0
                    || remaining<=0 || remaining>=ground || Math.hypot(rx-sx,ry-sy)>38*32)
                throw new AssertionError("Invalid route distance or rally for start "+marker.getOwner());
            for (int wx=rx/8-8;wx<rx/8+8;wx++) for (int wy=ry/8-8;wy<ry/8+8;wy++)
                if (!sim.getTerrain().isWalkable(wx,wy)) throw new AssertionError("Narrow or blocked rally");
            int tile=rx/32+ry/32*map.getWidth();
            int flags=map.getTileFlags(tile),sight=1<<h.center;
            try {
                map.setTileFlags(tile,flags | OCCUPIED | sight);
                if (!route.plan(sim,sx,sy,x,y) || route.rallyX()!=rx || route.rallyY()!=ry)
                    throw new AssertionError("Unseen building changed rally");
                map.setTileFlags(tile,(flags | OCCUPIED) & ~sight);
                if (!route.plan(sim,sx,sy,x,y) || route.rallyX()==rx && route.rallyY()==ry)
                    throw new AssertionError("Visible building ignored at rally");
            } finally { map.setTileFlags(tile,flags); }
            count++;
        }
        if (count!=5 || route.plan(sim,sx,sy,8*32,36*32) || route.plan(sim,sx,sy,-1,0)
                || route.distance(sx,sy,true)!=-1 || route.distance(sx,sy,false)!=-1)
            throw new AssertionError("Invalid destination retained a route");
        System.out.println("PASS "+h.name+" five ground and air routes, rally clearance, visible and hidden blockers");
    }
}
