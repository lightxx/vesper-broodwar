import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import static org.fogofwarlabs.sc4j.scr.game.terrain.MapTileFlags.OCCUPIED;

/** Verify the site register against actual mineral fields in both scenario files. */
final class MineCheck {
    private static final int T=32;
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }

    static void check(AllyHost h,Game sim) {
        var mines=new AllyMines(h.scenario);
        int first=(h.center+5)%6,second=(h.center+1)%6;
        var starts=h.scenario.getUnits().stream().filter(u->u.getUnitId()==SPECIAL_START_LOCATION).toList();
        var sites=new LinkedHashSet<AllyMines.Site>();
        int patches=0;
        for (var field:h.scenario.getUnits()) {
            int id=field.getUnitId(),x=field.getX(),y=field.getY();
            if (id<RESOURCE_MINERAL_FIELD || id>RESOURCE_MINERAL_FIELD_TYPE_3) continue;
            boolean main=starts.stream().anyMatch(m->Math.hypot(m.getX()-x,m.getY()-y)<10*T);
            var pin=new AllyPings.Mark(1,first,24,x,y,false,1);
            var site=mines.resolve(first,"ping",pin);
            check((site==null)==main,"misclassified patch "+x+","+y);
            if (!main) { sites.add(site); patches++; }
        }
        check(sites.size()==(h.center==0?20:6) && patches==(h.center==0?142:42),"missing mineral fields");
        var home=mines.resolve(first,"natural",null);
        check(home!=null && sites.contains(home) && home!=mines.resolve(second,"natural",null),"wrong natural");
        var pin=new AllyPings.Mark(1,first,24,home.x(),home.y(),false,2);
        check(home==mines.resolve(first,"nw",pin) && mines.resolve(second,"ping",pin)==null &&
                mines.resolve(first,"se",pin)==null && mines.resolve(first,"ping",null)==null &&
                mines.resolve(first,"ping",new AllyPings.Mark(1,first,24,home.x(),home.y(),true,3))==null,
                "conflicting, foreign or missing marker");
        if (h.center==0) check(mines.resolve(first,"west",null)==null && mines.resolve(first,"nw",null)==null &&
                mines.resolve(first,"wgas",null).x()==88*T && mines.resolve(first,"egas",null).x()==168*T,
                "ambiguous sector or unique gas exchange");
        else check(mines.resolve(first,"west",null).x()==47*T && mines.resolve(first,"nw",null)==home &&
                mines.resolve(first,"wgas",null)==null,"wrong compass direction");

        for (var start:starts) {
            if (start.getOwner()!=first && start.getOwner()!=second) continue;
            int x=start.getX(),y=start.getY();
            for (var site:sites) {
                var route=mines.plan(sim,x,y,site);
                check(route!=null && route.fog() && route.near(x,y,5),"missing route or fog "+site);
                int[] next=route.waypoint(x,y,4);
                check(route.near(next[0],next[1],0) && Math.hypot(next[0]-x,next[1]-y)<=10*T,"bad escort waypoint");
                check(Math.hypot(route.x()-site.x(),route.y()-site.y())>=6.5*T,"standing on depot "+site);
                for (var field:h.scenario.getUnits()) {
                    int id=field.getUnitId();
                    if (id==RESOURCE_VESPENE_GEYSER || id>=RESOURCE_MINERAL_FIELD && id<=RESOURCE_MINERAL_FIELD_TYPE_3)
                        check(Math.hypot(field.getX()-route.x(),field.getY()-route.y())>=6*T,"mining lane "+site);
                }
            }
            if (start.getOwner()==first) blockers(h,sim,mines,x,y,home);
        }
        System.out.println("PASS "+h.name+" "+patches+" expansion patches, "+sites.size()+
                " mines from both flanks, marker conflicts, fog and clearance");
    }

    private static void blockers(AllyHost h,Game sim,AllyMines mines,int x,int y,AllyMines.Site site) {
        var map=sim.getMap();
        var route=mines.plan(sim,x,y,site);
        int at=route.x()/T+route.y()/T*map.getWidth();
        int flags=map.getTileFlags(at), fog=1<<h.center;
        try {
            map.setTileFlags(at,flags | OCCUPIED | fog);
            var hidden=mines.plan(sim,x,y,site);
            check(hidden!=null && hidden.x()==route.x() && hidden.y()==route.y(),"read occupancy in fog");
            map.setTileFlags(at,(flags | OCCUPIED) & ~fog);
            var visible=mines.plan(sim,x,y,site);
            check(visible==null || visible.x()!=route.x() || visible.y()!=route.y(),"ignored visible obstruction");
        } finally { map.setTileFlags(at,flags); }

        // A worker already at the site should get a clear local assessment.
        // Restore the exact previous sight bits before the next fixture.
        var old=new HashMap<Integer,Integer>();
        try {
            for (int i=site.x()/T-10;i<=site.x()/T+10;i++) for (int j=site.y()/T-10;j<=site.y()/T+10;j++) {
                int tile=i+j*map.getWidth();
                old.put(tile,map.getTileFlags(tile));
                map.setTileFlags(tile,old.get(tile)&~fog);
            }
            var lit=mines.plan(sim,site.x(),site.y(),site);
            check(lit!=null && !lit.fog(),"visible route reported as fogged");
            for (int tile:old.keySet()) map.setTileFlags(tile,map.getTileFlags(tile)|OCCUPIED);
            check(mines.plan(sim,x,y,site)==null,"no guard space at occupied mine");
        } finally { old.forEach((tile,f)->map.setTileFlags(tile,f)); }
    }
}
