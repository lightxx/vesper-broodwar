import java.util.*;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;

/** Check the adviser independently of either the chat operator or the game clock. */
final class AdvisorCheck {
    private static void check(boolean ok,String message) { CheckAlly.check(ok,message); }

    static void rules() {
        var e=new AllyEconomy(AllyStyle.DEFENSE);
        var a=new AllyAdvisor();
        var sent=new ArrayList<String>();
        a.connect(sent::add);
        int start=AllyAdvisor.FIRST;
        for (int i=0;i<5;i++) a.fighter(3,true);
        a.scan(start-24,9);
        a.fighter(3,true);
        a.fighter(4,false);
        a.scan(start,10);
        a.tick(start-1,true,e,0,0,()->"too soon");
        a.tick(start,true,e,2000,2,()->"2 bases");
        String summary=sent.getFirst();
        check(sent.size()==1 && summary.contains("2 bases") && summary.contains("ground 0 air 5")
                && summary.contains("ground 1 air 0"),"incorrect peaks "+summary);
        check(!a.decision("decide 1 attack protect Now!") && !a.decision("decide 1 air attack Go!")
                && !a.decision("decide 1 air support bad\ninput."),"unbounded advice");
        check(a.decision("decide 2 research support Wrong request.") &&
                a.decision("decide 1 antiair protect Five flyers seen."),"send advice");
        String note=a.tick(start+48,true,e,2010,2,()->"ignored");
        check(note!=null && AllyRadio.encode(note,false).length<=81 && e.antiAir() && a.supportLimit()==4
                && e.priority().equals("auto"),"valid plan ignored");
        int next=start+AllyAdvisor.INTERVAL;
        a.scan(next,2);
        a.tick(next,true,e,3000,6,()->"2 bases");
        check(sent.size()==2 && sent.getLast().contains("combat losses 4")
                && !sent.getLast().contains("opponent "),"stale observations");
        check(a.decision("decide 2 research support Too late."),"late answer format");
        a.tick(next+24*25,true,e,3000,6,()->"ignored");
        check(e.focus().equals("auto") && a.supportLimit()==8,"expired plan or stale response");
        check(!a.guide("guide attack protect") && a.guide("guide research support"),"console grammar");
        a.tick(next+24*26,true,e,3100,6,()->"unused");
        check(a.supportLimit()==12 && e.focus().equals("research"),"host guidance ignored");
        a.tick(next+24*27,false,e,3100,6,()->"unused");
        check(a.supportLimit()==8 && e.focus().equals("auto"),"unsafe posture persisted");
        a.tick(next+AllyAdvisor.INTERVAL,true,e,3400,8,()->"2 bases");
        check(sent.size()==2,"console review budget");
        int finalReview=next+AllyAdvisor.INTERVAL+24*26;
        a.tick(finalReview,true,e,3500,8,()->"2 bases");
        e.prioritize("detection");
        a.decision("decide 3 air support Late during a request.");
        a.tick(finalReview+48,true,e,3500,8,()->"unused");
        e.prioritize("auto");
        a.tick(finalReview+72,true,e,3500,8,()->"unused");
        check(sent.size()==3 && e.focus().equals("auto") && a.supportLimit()==8,"reapplied stale advice");
        System.out.println("PASS strategy limits, peak sightings, expiry, manual priority, late replies and emergency reset");
    }

    private record Army(int dragoons,int zealots,int probes,int bases,boolean storm) {}
    private Army reference;

    void control(AllyHost h,LiveGame live,ReplayRuntime rt) throws Exception {
        reference=game(h,live,rt,false,false);
    }

    void guided(AllyHost h,LiveGame live,ReplayRuntime rt,boolean model) throws Exception {
        var guided=game(h,live,rt,true,model);
        String report="strategy at frame 14400, local="+reference+" guided="+guided;
        // A live adviser is free to choose a different plan. The recorded choice
        // in the offline test must actually change completed unit counts.
        if (!model) check(guided.dragoons>reference.dragoons && guided.zealots<reference.zealots
                && guided.probes==reference.probes && guided.bases==reference.bases,report);
        System.out.println("PASS "+report);
    }

    // Accelerate the opening, then run at Fastest wall time while the real worker
    // answers. No production code sleeps or waits for the adviser on a game tick.
    private Army game(AllyHost host,LiveGame live,ReplayRuntime rt,boolean enabled,boolean model) throws Exception {
        var sim=rt.getGame();
        var advisor=host.advisor();
        var prompts=new ArrayList<String>();
        if (enabled && !model) advisor.connect(line->{
            prompts.add(line);
            advisor.decision("decide 1 antiair protect Enemy flyers threaten our ground army.");
        });
        int first=-1, applied=-1;
        try (var worker=model ? new AllyMind(advisor) : null) {
            for (int f=0;f<=14400;f++) {
                if (f==AllyAdvisor.FIRST-120) {
                    var scope=sim.getExecutionScope();
                    scope.beginFramePhase(0);
                    try {
                        var a=sim.getTriggerUnitActions();
                        int x=113*32,y=86*32;
                        Objects.requireNonNull(a.createUnit(PROTOSS_OBSERVER,x,y,live.findSlot(1),100000));
                        for (int i=0;i<9;i++)
                            Objects.requireNonNull(a.createUnit(TERRAN_WRAITH,x+i%3*48,y+i/3*48,live.findSlot(3),100000));
                    } finally { scope.endFramePhase(); }
                }
                check(host.tick(live,sim),"match ended");
                if (f>=AllyAdvisor.FIRST && f%24==0 && first<0) {
                    first=f;
                    check(advisor.sightings().contains("air 9"),"missing shared sight "+advisor.sightings());
                }
                if (applied<0 && !advisor.context().isEmpty()) {
                    check(enabled && first>=0,"unexpected review");
                    applied=f;
                    advisor.connect(null); // Measure one recommendation, then let it expire.
                    if (!model) check(prompts.size()==1 && prompts.getFirst().contains("air 9")
                            && !prompts.getFirst().contains("Seat") && !prompts.getFirst().contains("Enemy"),"wrong prompt");
                    System.out.println("PASS "+(model?"live Codex":"simulated")+" strategy after "+(f-first)
                            +" frames while playing"+advisor.context());
                }
                if (enabled && first>=0 && applied<0) {
                    check(f-first<20*24,"no valid strategy before deadline "+host.situation()+" "+prompts);
                    if (model) Thread.sleep(GameSpeed.FASTEST_DURATION);
                }
                if (f==14400) break;
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
            }
        }
        int me=host.center;
        var pt=sim.getPlayerTable();
        var c=pt.getUnitAccounting();
        var army=new Army(c.getCompletedTypeCount(PROTOSS_DRAGOON,me),c.getCompletedTypeCount(PROTOSS_ZEALOT,me),
                c.getCompletedTypeCount(PROTOSS_PROBE,me),c.getCompletedTypeCount(PROTOSS_NEXUS,me),
                pt.requirePlayerTechnology().isResearched(me,org.fogofwarlabs.sc4j.scr.content.ScrTechIds.PSIONIC_STORM));
        check(first>=0 && enabled==(applied>=0) && advisor.context().isEmpty(),"review or expiry missing");
        if (enabled) {
            check(advisor.guide("guide air protect"),"host input");
            for (int i=0;i<24;i++) {
                live.exchangeTurn(sim.getCurrentFrame());
                rt.step(GameSpeed.FASTEST_DURATION);
                if (rt.getFailure()!=null) throw rt.getFailure();
                check(host.tick(live,sim),"match ended");
            }
            check(!advisor.context().isEmpty(),"missing host guidance");
            host.applyDecision("keep","research","keep");
            check(advisor.context().isEmpty() && host.teamState().contains("priority=research"),"manual override");
        }
        return army;
    }
}
