import java.util.List;
import org.fogofwarlabs.sc4j.base.work.*;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerColorRows;
import org.fogofwarlabs.sc4j.scr.game.session.setup.LobbyResolution;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;

/** Synthetic map references and local sight in two in-memory network games. */
final class TargetCheck {
    private static void check(boolean test,String message) {
        if (!test) throw new AssertionError(message);
    }

    private static AllyPings.Mark pin(int x,int y,int frame) {
        return new AllyPings.Mark(1,2,frame,x*32,y*32,false,frame+1);
    }

    private static void references() {
        var a=pin(48,42,1);
        var b=pin(52,45,240);
        check(AllyPings.same(a,b),"repeat replaced sender's nearby objective");
        check(!AllyPings.same(a,pin(55,42,240)) && !AllyPings.same(a,pin(48,42,482)),"moved or expired");
        check(!AllyPings.same(a,new AllyPings.Mark(2,2,40,a.x(),a.y(),false,9))
                && !AllyPings.same(a,new AllyPings.Mark(1,3,44,a.x(),a.y(),false,10))
                && !AllyPings.same(a,new AllyPings.Mark(1,2,52,a.x(),a.y(),true,11)),"wrong sender or ambiguous");

        var targets=new AllyTargets(0);
        targets.observe(3,44*32,42*32,"Terran","Red",true,1);
        targets.observe(3,46*32,42*32,"Terran","Red",false,1);
        targets.observe(4,66*32,94*32,"Zerg","Orange",true,2);
        var old=targets.menu(10,a);
        var depot=old.choose("s0");
        check(depot!=null && depot.x()==44*32 && depot.equals(old.near(a)) && depot.equals(old.near(b))
                && old.status().contains("your ping matches s0"),"prefer a marked depot to an outbuilding");
        check(old.choose("s2")==null && old.choose("s-1")==null && old.choose("s00")==null
                && old.choose("s8")==null && old.choose(null)==null,"invalid menu reference");
        targets.finish(24,24,(x,y)->false);
        var revised=targets.menu(24,null);
        check(revised.choose("auto").owner()==4 && old.choose("s0")==depot && targets.valid(depot,24),
                "old request was rebound to a different menu");
        targets.observe(4,52*32,43*32,"Zerg","Orange",true,25);
        check(targets.menu(25,a).near(a)==null,"two owners at a mark require clarification");
        targets.finish(48,24,(x,y)->x<50*32);
        check(!targets.valid(depot,48),"rechecked empty site still accepted");
        targets.finish(72,8,(x,y)->false);
        check(targets.menu(72,a).choose("auto")==null,"alliance change retained target");
        for (int i=0;i<10;i++) targets.observe(3,i*20*32,80*32,"Protoss","Purple",true,90);
        var many=targets.menu(120,null);
        check(many.choose("s7")!=null && many.choose("s8")==null,"menu bound");
        int late=90+8*AllyIntel.MINUTE;
        check(!targets.valid(many.choose("auto"),late) && targets.menu(late,a).choose("auto")==null,"stale intel");
        check(AllyTargets.color(LobbyResolution.getColorRgb(1)<<8|255,3).equals("Blue")
                && AllyTargets.color(LobbyResolution.getColorRgb(11)<<8|255,3).equals("Azure-blue")
                && AllyTargets.color(0x182736FF,4).isEmpty(),"network and unknown custom colors");
    }

    static void run(GameData data) throws Exception {
        references();
        for (String key:List.of("crown","road")) SupportCheck.quietGame(new AllyHost(key,2),data,(h,live,rt)->{
            var sim=rt.getGame();
            var book=new AllyTargets(h.center);
            var pool=sim.getUnitSystem().getUnitPool();
            var types=sim.requireGameData().getUnitTypes();
            int enemy=(h.center+3)%6, bit=1<<h.center;
            int index=pool.getFirstOwnerIndex(enemy);
            while (index!=0 && (types.getFlags(pool.getUnit(index).getUnitId())&UnitTypeFlags.RESOURCE_DEPOT)==0)
                index=pool.getNextOwnerIndex(index);
            check(index!=0,"fixture missing an enemy depot");
            var depot=pool.getUnit(index);
            var sprite=depot.requireSprite();
            int tile=sprite.getX()/32+sim.getMap().getWidth()*(sprite.getY()/32);
            sim.getMap().setTileFlags(tile,sim.getMap().getTileFlags(tile)|bit);
            sprite.setVisibilityFlags(0);
            book.scan(sim,live,0);
            check(book.menu(0,null).choose("auto")==null,"read an unseen building");
            sprite.setVisibilityFlags(bit);
            int status=depot.getStatus();
            depot.setStatus(status|UnitStatusFlags.CLOAKED);
            depot.setDetectionFlags(0);
            book.scan(sim,live,24);
            check(book.menu(24,null).choose("auto")==null,"read an undetected building");
            depot.setStatus(status);
            book.scan(sim,live,48);
            var mark=pin(sprite.getX()/32,sprite.getY()/32,48);
            var site=book.menu(48,mark).near(mark);
            check(site!=null && site.owner()==enemy && book.valid(site,48),"missed visible depot");
            int rgba=PlayerColorRows.decodeCustomColor(live.getReplay().getCustomColors(),enemy);
            String label=AllyTargets.color(rgba,-1);
            check(!label.isEmpty() && site.evidence().startsWith(label+" "),"lost network color");
            sprite.setVisibilityFlags(0);
            book.scan(sim,live,72);
            check(book.valid(site,72),"forgot a site in fog");
            sim.getMap().setTileFlags(tile,sim.getMap().getTileFlags(tile)&~bit);
            book.scan(sim,live,96);
            check(!book.valid(site,96),"kept a site after checking it");

            var marks=new AllyPings();
            live.recordTurnStep(List.of(PingInputCheck.ping(1,32*40,32*80),PingInputCheck.ping(1,32*43,32*84)),0);
            marks.tick(live,sim);
            var repeat=marks.recent(1,0);
            check(repeat!=null && !repeat.ambiguous() && repeat.x()==32*43,"slight change marked ambiguous");
            System.out.println("PASS "+h.name+" target selection, sight, colors, expiry, repeated pings");
        });
    }

    public static void main(String[] args) throws Exception {
        try (var work=WorkService.create(WorkSettings.createDefault());
             var data=GameData.loadFrom(LocalLanGuest.INSTALL,work.getRoot().getCompute())) {
            run(data);
        }
    }
}
