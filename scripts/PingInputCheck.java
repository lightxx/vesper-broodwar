import java.util.ArrayDeque;
import java.util.List;
import org.fogofwarlabs.sc4j.engine.lockstep.LockstepTransport;
import org.fogofwarlabs.sc4j.engine.lockstep.PeerTurn;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.data.format.replay.*;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.Player;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerRelations;
import org.fogofwarlabs.sc4j.scr.game.replay.GameSourceFile;
import org.fogofwarlabs.sc4j.scr.game.replay.ReplayRuntime;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.NetworkPeerUtils;
import org.fogofwarlabs.sc4j.scr.game.session.setup.MeleeGameSetup;
import org.fogofwarlabs.sc4j.scr.game.state.GameData;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Offline received-turn tests. No network, UI or chat worker. */
final class PingInputCheck {
    static PeerTurn ping(int net,int x,int y) {
        var payload=ReplayCommandCodecs.encode(ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(x,y));
        return new PeerTurn(NetworkPeerUtils.getPeer(net),
                ReplayCommandCodecs.prefixType(ReplayCommandIds.MINIMAP_PING,payload));
    }

    static void run(GameData data) throws Exception {
        for (String key:List.of("crown","road")) exercise(new AllyHost(key,2),data);
    }

    private static void exercise(AllyHost host,GameData data) throws Exception {
        var table=CheckAlly.seats(host,false);
        // Simulate an empty network ID from someone leaving the lobby, and a real opposing human.
        int first=4,second=2,enemy=3;
        table.playerId[1]=first;
        table.type[3]=MeleeGameSetup.TYPE_HUMAN;
        table.playerId[3]=enemy;
        table.name[3]="Enemy";
        var options=LobbyTable.createResolutionOptions(AllyHost.TVB);
        int seed=AllyStarts.choose(table,options,host.center,CheckAlly.FIXTURE_SEED);
        var mpq=MpqArchive.open(host.map);
        var setup=MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY),"Seat0",table,options,
                AllyHost.TVB.createTemplate(),GameSpeed.FASTEST,true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Neighbors",24);
        var live=new LiveGame(setup,seed,0);
        // Same exchange path as LocalLanGuest. Loop Vesper's own packets back and
        // supply three remote pings on the first turn after SC4J's startup turn.
        live.attachNetwork(new LockstepTransport() {
            final ArrayDeque<byte[]> pending=new ArrayDeque<>();
            boolean startup=true;
            public int getTurnsInTransit() { return pending.size(); }
            public void sendTurn(byte[] turn) { pending.add(turn.clone()); }
            public List<PeerTurn> receiveTurns() {
                var local=new PeerTurn(NetworkPeerUtils.getPeer(0),pending.remove());
                if (startup) { startup=false; return List.of(local); }
                return List.of(local,ping(first,1337,2624),ping(enemy,1024,1024),ping(second,7200,6001));
            }
        },3);
        var rt=ReplayRuntime.createLiveGame(live.getReplay(),host.scenario,data,live.getLocalPlayer(),
                live.getLocalSlot(),true,live.getTeamSlotRaces(),640,480,100000);
        rt.setSourceFile(GameSourceFile.read(host.map));
        try (var sim=rt.getGame()) {
            live.startSession(sim,rt.getFrameTiming());
            live.setSyncSource(sim,()->0);
            rt.start(0);
            if (rt.getFailure()!=null) throw rt.getFailure();
            live.attachReplaySession(rt.getSession());
            int slot=live.findSlot(first),other=live.findSlot(second);
            CheckAlly.check(slot==(host.center+5)%6 && other==(host.center+1)%6 && live.findSlot(enemy)>=0,
                    "invalid ping fixture");
            var pings=new AllyPings();
            pings.tick(live,sim);
            CheckAlly.check(live.submit(ReplayCommandIds.MINIMAP_PING,ReplayCommandCodecs.encode(
                    ReplayCommandCodecs.MINIMAP_PING,new ReplayPositionCommand(512,512))),"local ping rejected");
            CheckAlly.check(live.exchangeTurn(0),"in-memory turn exchange stalled");
            rt.step(GameSpeed.FASTEST_DURATION);
            if (rt.getFailure()!=null) throw rt.getFailure();
            int f=sim.getCurrentFrame();
            CheckAlly.check(live.getHistory().stream().filter(c->c.getTypeId()==ReplayCommandIds.MINIMAP_PING).count()==4
                    && live.getSyncMismatches()==0,"native exchange dropped a ping or lost sync");
            pings.tick(live,sim);
            var a=pings.recent(first,f);
            var b=pings.recent(second,f);
            CheckAlly.check(f==1 && a!=null && a.frame()==0 && a.slot()==slot && a.x()==1337 && a.y()==2624
                    && !a.ambiguous() && b!=null && b.slot()==other && b.x()==7200 && b.y()==6001
                    && pings.recent(enemy,f)==null && pings.recent(0,f)==null,"native ping routing");
            // Same history and new invalid commands must leave both references untouched.
            pings.tick(live,sim);
            live.recordTurnStep(List.of(ping(first,sim.getMap().getWidth()*32,3),ping(second,0,65535),
                    ping(1,768,768)),f);
            pings.tick(live,sim);
            CheckAlly.check(pings.recent(first,f)==a && pings.recent(second,f)==b
                    && pings.recent(1,f)==null,"reprocessed history, invalid coordinate or unassigned sender");
            live.recordTurnStep(List.of(ping(first,5000,3500)),f);
            pings.tick(live,sim);
            var changed=pings.recent(first,f);
            CheckAlly.check(changed.ambiguous() && changed.id()!=a.id() && pings.recent(second,f)==b,
                    "ambiguous or cross-player target");
            live.recordTurnStep(List.of(ping(first,5010,3512)),f);
            pings.tick(live,sim);
            var confirmed=pings.recent(first,f);
            CheckAlly.check(!confirmed.ambiguous() && confirmed.id()!=changed.id()
                    && pings.recent(first,f+20*24+1)==null,"confirmation or expiration");
            live.recordTurnStep(List.of(ping(first,1337,2624),ping(first,5011,3514)),f);
            pings.tick(live,sim);
            CheckAlly.check(!pings.recent(first,f).ambiguous() && pings.recent(first,f).x()==5011,
                    "could not confirm the first of two different targets");
            // Revalidate the live alliance and player status while the mark is still fresh.
            sim.getPlayerTable().requirePlayerRelations().setAlliance(slot,host.center,PlayerRelations.ENEMY);
            sim.getPlayerTable().requirePlayer(other).setVictoryState(Player.VICTORY_STATE_DEFEATED);
            live.recordTurnStep(List.of(ping(first,4512,3620),ping(second,40,40)),f);
            pings.tick(live,sim);
            CheckAlly.check(pings.recent(first,f)==null && pings.recent(second,f)==null,
                    "retained an ineligible sender");
            System.out.println("PASS "+host.name+" native ping exchange, sender slots, ally filtering, bounds, ambiguity and expiry");
        }
    }
}
