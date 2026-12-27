import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.OCCUPIED;

/** Confirm a clear post beyond the exit in both directions on every mapped bridge. */
final class EscapeCheck {
    private static final int T=32;
    static void check(AllyHost h,Game sim) {
        var escape=new AllyEscape(h.scenario);
        var map=sim.getMap();
        var regions=sim.getPathSystem().requireTerrainContours().getRegions();
        var data=ByteBuffer.wrap(h.scenario.getSection("DD2 ")).order(ByteOrder.LITTLE_ENDIAN);
        int checked=0;
        while (data.remaining()>=8) {
            int id=data.getChar(),bx=data.getChar(),by=data.getChar();
            data.getShort();
            if (id!=83 && id!=84 && id!=268 && id!=269) continue;
            int slope=(id==83 || id==268) ? 1 : -1;
            for (int direction:new int[]{1,-1}) {
                int dx=direction*slope,dy=-direction;
                int x=bx-10*T*dx,y=by-5*T*dy,hx=bx+14*T*dx,hy=by+7*T*dy;
                var post=escape.choose(sim,x,y,hx,hy);
                if (post==null || !post.label().endsWith("bridge")
                        || (post.laneX()-bx)*dx<3*T || (post.laneY()-by)*dy<2*T
                        || Math.hypot(post.x()-post.laneX(),post.y()-post.laneY())<2.5*T
                        || !regions.sharesComponent(hx,hy,post.x(),post.y()))
                    throw new AssertionError("Wrong bank or blocked lane at "+bx/T+","+by/T+" "+post);
                for (int i=post.x()/8-4;i<post.x()/8+4;i++)
                    for (int j=post.y()/8-4;j<post.y()/8+4;j++)
                        if (!sim.getTerrain().isWalkable(i,j)) throw new AssertionError("Blocked post "+post);
                if (checked++==0) {
                    int tile=post.x()/T+post.y()/T*map.getWidth();
                    int flags=map.getTileFlags(tile),sight=1<<h.center;
                    try {
                        map.setTileFlags(tile,flags | OCCUPIED | sight);
                        if (!post.equals(escape.choose(sim,x,y,hx,hy))) throw new AssertionError("Saw through fog");
                        map.setTileFlags(tile,(flags | OCCUPIED) & ~sight);
                        if (post.equals(escape.choose(sim,x,y,hx,hy))) throw new AssertionError("Used occupied post");
                    } finally { map.setTileFlags(tile,flags); }
                }
            }
        }
        int hx=h.center==1 ? 60*T : 26*T,hy=(h.center==1 ? 36 : 75)*T+16;
        int from=h.center==1 ? 96 : 60;
        var fallback=escape.choose(sim,from*T,(h.center==1 ? 96 : 63)*T,hx,hy);
        var ramp=escape.choose(sim,(h.center==1 ? 70 : 48)*T,(h.center==1 ? 63 : 96)*T,hx,hy);
        if (checked!=(h.center==1 ? 16 : 20) || fallback==null || !fallback.label().equals("escape route")
                || ramp==null || !ramp.label().endsWith("ramp") || escape.choose(sim,-1,50,hx,hy)!=null
                || escape.choose(sim,8*T,36*T,hx,hy)!=null || escape.choose(sim,hx,hy,hx,hy)!=null)
            throw new AssertionError("Retreat terrain checks "+checked+" "+fallback+" "+ramp);
        System.out.println("PASS "+h.name+" retreat screens across "+checked+" bridge directions, ramp, open lane and fog");
    }
}
