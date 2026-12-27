import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** Synthetic sightings on the actual maps. Does not read a running game's enemy state. */
final class ContainmentCheck {
    private static final int T=32, ENEMY=3, STEP=24;
    private static final AllyIntel.Visible CLEAR=(x,y)->true, FOG=(x,y)->false;
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }

    private record Site(int x,int y) {
        void show(AllyContainment intel,int workers) {
            int id=x*10000+y;
            intel.see(ENEMY,PROTOSS_NEXUS,id,x,y);
            for (int i=1;i<=workers;i++) intel.see(ENEMY,PROTOSS_PROBE,id+i,x+2*T,i+y);
        }
    }

    private static void progress() {
        var p=new AllyProgress();
        for (int i=0;i<=120;i++) {
            int army=i<60 ? 32 : i<120 ? 21 : 31;
            p.sample(new AllyProgress.Sample(i*STEP,10*Math.min(i,60)+5*Math.max(i-60,0),
                    900,army,i<60 ? 0 : 14,2,i<60 ? 27 : 8,i>=30 && i<60));
            if (i<60) check(p.context().isEmpty() && !p.holdRaids(),"short trend");
            if (i==60) {
                check(p.context().contains("32 to 21 (14 lost)") && p.context().contains("pressure 30s")
                        && p.holdRaids(),"missed attrition");
                String line=p.notice(i*STEP);
                check(line!=null && line.contains("11 fighters") && p.notice(i*STEP)==null,"rate limit");
            }
        }
        check(!p.holdRaids() && p.context().contains("mined 300 vs 600") && p.context().contains("21 to 31"),
                "no recovery or comparison across adjacent minutes");
        for (int i=121;i<=180;i++)
            p.sample(new AllyProgress.Sample(i*STEP,900,300,31,14,2,2,false));
        check(p.holdRaids() && p.context().contains("low reserves"),"dry mineral line");
        p.sample(new AllyProgress.Sample(200*STEP,920,320,31,14,2,2,false));
        check(!p.holdRaids() && p.context().isEmpty(),"filled a gap with stale data");
        System.out.println("PASS match trends, losses versus replacements, income slowdown, recovery and stale samples");
    }

    static void run() throws Exception {
        progress();
        for (String key:List.of("crown","road")) {
            var h=new AllyHost(key,2);
            var starts=new ArrayList<Site>();
            var mines=new LinkedHashSet<Site>();
            var registry=new AllyMines(h.scenario);
            for (var unit:h.scenario.getUnits()) {
                int id=unit.getUnitId(),x=unit.getX(),y=unit.getY();
                if (id==SPECIAL_START_LOCATION) starts.add(new Site(x,y));
                if (id<RESOURCE_MINERAL_FIELD || id>RESOURCE_MINERAL_FIELD_TYPE_3) continue;
                var pin=new AllyPings.Mark(1,0,STEP,x,y,false,1);
                var site=registry.resolve(0,"ping",pin);
                if (site!=null) mines.add(new Site(site.x(),site.y()));
            }
            check(starts.size()==6 && mines.size()==(key.equals("road")?20:6),"map coverage");
            var test=new AllyContainment(h.scenario);
            test.begin(0);
            for (var s:starts) s.show(test,14);
            for (var s:mines) s.show(test,10);
            test.finish(CLEAR);
            check(test.threat().sites()==starts.size()+mines.size(),"missed or merged mineral lines");
            for (var s:starts) check(test.target(ENEMY,s.x,s.y)==null,"main as raid target");
            for (var s:mines) check(test.target(ENEMY,s.x,s.y)!=null,"missing expansion "+s);
            var sites=mines.toArray(Site[]::new);
            economy(h,starts.getFirst(),sites[0],sites[1],sites[2]);
            flyby(h,starts.getFirst(),sites[0]);
            reserve(h,starts.getFirst(),sites[0]);
            defenses(h,starts.getFirst(),sites[0],sites[1]);
            depletion(h,starts.getFirst(),sites[0]);
            recovery(h,starts.getFirst(),sites[0],sites[1]);
        }
        System.out.println("PASS containment on both maps: productive lines, pressure levels, " +
                "depletion, defenses, expiry, visible losses and fresh reinforcements");
    }

    private static void reserve(AllyHost h,Site main,Site a) {
        var tactics=new AllyTactics(h.scenario,AllyStyle.DEFENSE);
        var economy=new AllyEconomy(AllyStyle.DEFENSE);
        economy.frame=20*AllyIntel.MINUTE;
        economy.ready[PROTOSS_NEXUS]=3;
        economy.adapt(tactics);
        check(!economy.fundReserve(2500) && !economy.airRaid(),"changes with containment disabled");
        tactics.enableContainment();
        var intel=tactics.containment();
        intel.begin(economy.frame);
        main.show(intel,7); a.show(intel,12);
        intel.finish(CLEAR);
        economy.adapt(tactics);
        check(economy.airRaid() && economy.fundReserve(1500) && !economy.fundReserve(1499),"reserve budget");
        economy.prioritize("research");
        check(!economy.airRaid(),"scouts overrode explicit research");
        economy.ready[PROTOSS_NEXUS]=2;
        check(!economy.fundReserve(2500),"reserve before third Nexus");
        economy.ready[PROTOSS_NEXUS]=3;
        economy.frame+=3*AllyIntel.MINUTE;
        check(!economy.fundReserve(2500),"stale growth budget");
    }

    private static void flyby(AllyHost h,Site main,Site a) {
        var intel=new AllyContainment(h.scenario);
        intel.begin(0);
        a.show(intel,11);
        intel.finish(CLEAR);
        check(intel.target()==null,"single glimpse of a single mine");
        intel.begin(STEP);
        a.show(intel,11);
        intel.finish(CLEAR);
        check(intel.target()!=null && intel.threat().sites()==1,"repeatedly busy expansion");
        for (int step=2;step<=22;step++) {
            intel.begin(step*STEP);
            a.show(intel,1);
            intel.finish((x,y)->x==a.x && y==a.y);
            if (step<=21) check(intel.target()!=null && intel.target().frame()==STEP,"partial sight refreshed");
        }
        check(intel.target()==null,"unbounded partial sight");
        intel.begin(23*STEP);
        main.show(intel,8); a.show(intel,6);
        intel.finish(CLEAR);
        check(intel.target()!=null,"two productive lines, 14 workers");
        intel.begin(24*STEP);
        a.show(intel,1); main.show(intel,8);
        intel.finish(CLEAR);
        check(intel.target()==null,"ignored a full view of dispersed workers");
    }

    private static void economy(AllyHost h,Site main,Site a,Site b,Site c) {
        var intel=new AllyContainment(h.scenario);
        intel.begin(0);
        intel.see(ENEMY,ZERG_HIVE,1,main.x,main.y);
        intel.see(ENEMY,ZERG_HATCHERY,2,main.x+3*T,main.y);
        intel.see(ENEMY,ZERG_LAIR,3,a.x,a.y);
        for (int i=0;i<12;i++) {
            intel.see(ENEMY,ZERG_DRONE,10+i,main.x+T,main.y+i);
            intel.see(4,TERRAN_SCV,30+i,a.x+T,a.y+i);
        }
        new Site(128*T,128*T).show(intel,20);
        intel.finish(CLEAR);
        var t=intel.threat();
        check(t.sites()==1 && t.workers()==12 && t.production()==3 && t.race().equals("Zerg") &&
                t.level()==AllyContainment.Level.BALANCED && intel.target()==null,
                "Hatchery clustering, remote depot or foreign workers: "+t);
        intel.begin(STEP);
        main.show(intel,6); a.show(intel,7);
        intel.finish(CLEAR);
        check(intel.threat().level()==AllyContainment.Level.GROWING && intel.target()==null,"normal second");
        intel.begin(2*STEP);
        main.show(intel,6); a.show(intel,7);
        for (int i=0;i<4;i++) intel.see(ENEMY,PROTOSS_GATEWAY,i+1,main.x,main.y+i);
        intel.finish(CLEAR);
        check(intel.threat().level()==AllyContainment.Level.SUPERIOR && intel.target()!=null,
                "production-backed second");
        intel.begin(3*STEP);
        main.show(intel,6); a.show(intel,7); b.show(intel,8);
        intel.finish(CLEAR);
        check(intel.threat().level()==AllyContainment.Level.SUPERIOR && intel.target().x()==b.x &&
                intel.target().y()==b.y,"well-staffed third");
        intel.begin(4*STEP);
        c.show(intel,6);
        intel.finish(FOG);
        check(intel.threat().critical() && intel.threat().sites()==4,"lost recent sightings");
        intel.begin(4*STEP+AllyIntel.MINUTE+1);
        intel.finish(FOG);
        check(intel.threat().critical() && intel.target()==null && intel.target(ENEMY,c.x,c.y)!=null,
                "launch freshness differs from active tracking");
        intel.begin(4*STEP+3*AllyIntel.MINUTE+1);
        intel.finish(FOG);
        check(intel.threat()==null && intel.target()==null,"stale economic evidence");
    }

    private static void defenses(AllyHost h,Site main,Site a,Site b) {
        var intel=new AllyContainment(h.scenario);
        intel.begin(0);
        main.show(intel,5); a.show(intel,12);
        intel.finish(CLEAR);
        check(intel.target()!=null && intel.target().level()==AllyContainment.Level.SUPERIOR,
                "busy expansion");
        intel.begin(STEP);
        main.show(intel,5); a.show(intel,12); b.show(intel,7);
        intel.see(4,PROTOSS_PHOTON_CANNON,1,a.x,a.y+7*T);
        intel.finish(CLEAR);
        var old=intel.target(ENEMY,a.x,a.y);
        check(!old.airSafe() && !old.groundSafe() && intel.target().workers()==7,
                "prefer an exposed line over enemy cross-cover");
        intel.begin(2*STEP);
        intel.finish(FOG);
        check(!intel.target(ENEMY,a.x,a.y).airSafe(),"forgot turret in fog");
        intel.begin(3*STEP);
        main.show(intel,5); a.show(intel,12);
        intel.see(ENEMY,TERRAN_MISSILE_TURRET,1,a.x,a.y+7*T);
        intel.finish(CLEAR);
        check(!intel.target().airSafe() && intel.target().groundSafe(),"air defense coverage");
        intel.begin(4*STEP);
        main.show(intel,5); a.show(intel,12);
        for (int i=0;i<4;i++) intel.fighter(4,TERRAN_MARINE,30+i,a.x,a.y+i);
        intel.finish(CLEAR);
        check(intel.target()==null && intel.target(ENEMY,a.x,a.y).defenders()==4,"mobile defense");
        intel.begin(5*STEP);
        intel.finish(FOG);
        check(intel.target()==null && intel.target(ENEMY,a.x,a.y).defenders()==4,"mobile defense in fog");
        intel.begin(17*STEP);
        intel.finish(FOG);
        check(intel.target()!=null && intel.target().defenders()==0,"transient guards");
        intel.begin(18*STEP);
        main.show(intel,5);
        intel.finish(CLEAR);
        check(intel.target(ENEMY,a.x,a.y)==null && intel.threat().sites()==1,"missing depot");
        int[][] guards={
            {ZERG_ZERGLING,PROTOSS_ZEALOT,TERRAN_SIEGE_TANK_SIEGE_MODE,PROTOSS_REAVER},
            {ZERG_DEVOURER,PROTOSS_CORSAIR,TERRAN_VALKYRIE,ZERG_SCOURGE}
        };
        for (int i=0;i<guards.length;i++) {
            intel.begin((19+i)*STEP);
            main.show(intel,5); a.show(intel,12);
            for (int j=0;j<4;j++) intel.fighter(4,guards[i][j],30+j,a.x,a.y+j);
            intel.finish(CLEAR);
            var target=intel.target();
            check(target!=null && target.defenders()==4 && target.airSafe()==(i==0) &&
                    target.groundSafe()==(i==1),"mobile weapon coverage");
        }
    }

    private static void depletion(AllyHost h,Site main,Site a) {
        var intel=new AllyContainment(h.scenario);
        intel.begin(0);
        main.show(intel,4); a.show(intel,12);
        for (var p:h.scenario.getUnits()) if (p.getUnitId()>=RESOURCE_MINERAL_FIELD &&
                p.getUnitId()<=RESOURCE_MINERAL_FIELD_TYPE_3 && Math.hypot(p.getX()-a.x,p.getY()-a.y)<10*T)
            intel.mineral(p.getX(),p.getY(),800);
        intel.finish(CLEAR);
        intel.begin(STEP);
        intel.finish(FOG);
        check(intel.target()!=null,"fog counted as depletion");
        intel.begin(2*STEP);
        main.show(intel,4); a.show(intel,12);
        intel.finish(CLEAR);
        check(intel.target()==null && intel.threat().sites()==1,"depleted mine");
    }

    private static void recovery(AllyHost h,Site main,Site a,Site b) {
        for (String mode:List.of("reinforced","fog","returning","no deaths","formation")) {
            var intel=new AllyContainment(h.scenario);
            boolean formation=mode.equals("formation");
            for (int step=0;step<3;step++) {
                intel.begin(step*STEP);
                main.show(intel,5); a.show(intel,6); b.show(intel,6);
                if (step==1 && !mode.equals("no deaths") && !formation)
                    for (int id=1;id<=3;id++) intel.fallen(ENEMY,id);
                int start=step==1 && !formation?4:1;
                int end=formation?16:6;
                for (int id=start;id<=end;id++) {
                    int handle=step==2 && !formation && !mode.equals("returning") && id<4?100+id:id;
                    intel.fighter(ENEMY,PROTOSS_DRAGOON,handle,128*T,128*T+id);
                }
                intel.finish(step==1 && mode.equals("fog")?FOG:CLEAR);
            }
            boolean fresh=mode.equals("reinforced");
            var t=intel.threat();
            check(t.recovery()==fresh && t.critical()==(fresh || formation),mode+" "+t);
        }
    }
}
