import java.util.Arrays;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.SPECIAL_START_LOCATION;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.OCCUPIED;

/** Offline checks against all bridge coordinates in the two published map layouts. */
final class PingMapCheck {
    static void run(GameData data) throws Exception {
        check(new AllyHost("crown",2),data,new int[][]{
                {47,76},{209,76},{53,162},{203,162},{113,45},{143,45},{113,212},{143,212}});
        check(new AllyHost("road",2),data,new int[][]{
                {32,33},{224,33},{26,102},{230,102},{30,196},{226,196},{102,80},{154,80},{102,168},{154,168}});
    }

    private static void check(AllyHost h,GameData data,int[][] bridges) throws Exception {
        var locations=new AllyLocations(h.scenario);
        var setup=MeleeGameSetup.load(h.map,"Vesper","protoss","terran",0,GameSpeed.FASTEST);
        var live=new LiveGame(setup,h.center==1 ? 1005 : 1035);
        var rt=ReplayRuntime.createLiveGame(live.getReplay(),h.scenario,data,live.getLocalPlayer(),
                live.getLocalSlot(),false,live.getTeamSlotRaces(),640,480,100000);
        try (var sim=rt.getGame()) {
            live.startSession(sim,rt.getFrameTiming());
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            var home=h.scenario.getUnits().stream().filter(u -> u.getUnitId()==SPECIAL_START_LOCATION && u.getOwner()==h.center)
                    .findFirst().orElseThrow();
            int sx=home.getX(),sy=home.getY(), bit=1<<h.center;
            var regions=sim.getPathSystem().requireTerrainContours().getRegions();
            if (locations.guardPost(sim,sx,sy,-1,20)!=null || locations.guardPost(sim,sx,sy,8192,0)!=null)
                throw new AssertionError("Off-map target accepted");
            if (locations.guardPost(sim,sx,sy,8*32,36*32)!=null)
                throw new AssertionError("Post on impassable terrain");
            int rx=h.center==1 ? 35 : 133, ry=h.center==1 ? 125 : 42;
            if (!locations.describe(rx*32,ry*32).contains("ramp") || !locations.describe(sx,sy).contains("start"))
                throw new AssertionError("Missing ramp or start label");
            for (int[] bridge:bridges) {
                int x=bridge[0]*32, y=bridge[1]*32;
                var name=locations.describe(x,y);
                var post=locations.guardPost(sim,sx,sy,x,y);
                if (!name.contains("bridge ("+bridge[0]+","+bridge[1]+")") || post==null
                        || Math.hypot(post[0]-x,post[1]-y)>5*32 || !regions.sharesComponent(sx,sy,post[0],post[1]))
                    throw new AssertionError("No accessible post for "+name+" "+Arrays.toString(post));
                for (int wx=post[0]/8-4;wx<post[0]/8+4;wx++)
                    for (int wy=post[1]/8-4;wy<post[1]/8+4;wy++)
                        if (!sim.getTerrain().isWalkable(wx,wy)) throw new AssertionError("Obstructed post for "+name);

                int tile=post[0]/32+post[1]/32*sim.getMap().getWidth();
                int flags=sim.getMap().getTileFlags(tile);
                try {
                    sim.getMap().setTileFlags(tile,flags | bit | OCCUPIED);
                    if (!Arrays.equals(post,locations.guardPost(sim,sx,sy,x,y)))
                        throw new AssertionError("Hidden occupancy changed route at "+name);
                    sim.getMap().setTileFlags(tile,(flags | OCCUPIED) & ~bit);
                    if (Arrays.equals(post,locations.guardPost(sim,sx,sy,x,y)))
                        throw new AssertionError("Visible obstruction ignored at "+name);
                } finally { sim.getMap().setTileFlags(tile,flags); }
            }
            System.out.println("PASS "+h.name+" "+bridges.length+" bridge labels, connected guard posts and fog checks");
        }
    }
}
