import java.nio.file.*;
import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrRaceIds;
import org.fogofwarlabs.sc4j.scr.data.format.chk.ChkFile;
import org.fogofwarlabs.sc4j.scr.data.format.mpq.MpqArchive;
import org.fogofwarlabs.sc4j.scr.game.frame.GameSpeed;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerTypes;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.*;
import org.fogofwarlabs.sc4j.scr.net.lan.LobbyTable;

/** Test fixtures only. No sockets or human clients. */
final class AllyMatches {
    private AllyMatches() {}

    // Select the first seed for each distinct opposing start in ascending seed order.
    // The positions are used only to define the test matrix, never by the controller.
    static List<Integer> seeds(MeleeGameSetup setup, int home, int from, boolean sweep) throws java.io.IOException {
        Map<Integer,Integer> starts = new LinkedHashMap<>();
        for (int seed=from; seed<from+4096; seed++) {
            var game = new LiveGame(setup,seed);
            if (game.getLocalPlayer()!=home) continue;
            if (!sweep) return List.of(seed);
            var slots = game.getReplay().getHeader().getPlayers();
            for (int i=0; i<6; i++)
                if (slots.get(i).getType()==PlayerTypes.COMPUTER) starts.putIfAbsent(i,seed);
            if (starts.size()==5) return List.copyOf(starts.values());
        }
        throw new IllegalStateException("Could not cover requested starts");
    }

    /** Computer Terran and Zerg stand in for the two people in the regular Top vs Bottom layout. */
    static MeleeGameSetup team(Path map, ChkFile scenario) throws Exception {
        return topBottom(map,scenario,new int[]{ScrRaceIds.PROTOSS,ScrRaceIds.TERRAN,ScrRaceIds.ZERG,
                            ScrRaceIds.PROTOSS,ScrRaceIds.TERRAN,ScrRaceIds.ZERG});
    }

    static MeleeGameSetup topBottom(Path map, ChkFile scenario,int[] races) throws Exception {
        var options = AllyHost.TVB;
        var seats = LobbyTable.create(scenario, options);
        int host = seats.placePlayer(options, new boolean[LobbyTable.RECORDS], null, null, 0, "Vesper", 0, 0);
        if (host!=0) throw new IllegalStateException("No host seat");
        for (int i=0; i<6; i++) {
            int state = races[i]<0 ? LobbyTable.SLOT_CLOSED : LobbyTable.SLOT_COMPUTER;
            if (i>0 && seats.applySlotState(options,i,state,0)==null)
                throw new IllegalStateException("Unable to set computer seat "+i);
            if (races[i]>=0) seats.applyRaceRequest(options,i,races[i]);
        }
        var mpq = MpqArchive.open(map);
        var setup = MeleeGameSetup.createNetwork(mpq.readFile(ChkFile.ARCHIVE_ENTRY), "Vesper",
            seats.createResolutionTable(options),LobbyTable.createResolutionOptions(options),
            options.createTemplate(), GameSpeed.FASTEST, true);
        setup.setMapArchive(mpq);
        setup.setNetworkGameInformation("Neighbors",24);
        return setup;
    }

    /** Vesper alone vs two allied Computers on the opposing side of the normal LAN layout. */
    static void pair(Path out, String key, Path map, ChkFile scenario, int from, int cap,
                     org.fogofwarlabs.sc4j.scr.game.state.GameData data) throws Exception {
        int home=AllyStarts.center(scenario);
        for (String pair : List.of("pt","pz","tz")) {
            int first = pair.charAt(0)=='p' ? ScrRaceIds.PROTOSS : ScrRaceIds.TERRAN;
            int second = pair.charAt(1)=='t' ? ScrRaceIds.TERRAN : ScrRaceIds.ZERG;
            var setup=topBottom(map,scenario,new int[]{ScrRaceIds.PROTOSS,-1,-1,first,second,-1});
            for (int seed=from; ; seed++) {
                if (seed-from>=4096) throw new IllegalStateException("No opposing positions");
                var live=new LiveGame(setup,seed,0);
                if (live.getLocalPlayer()!=home) continue;
                var slots=live.getReplay().getHeader().getPlayers();
                if (slots.get((home+5)%6).getType()==PlayerTypes.COMPUTER ||
                    slots.get((home+1)%6).getType()==PlayerTypes.COMPUTER) continue;
                AllyBenchmark.play(data,out,key,pair,seed,cap,map,scenario,live);
                break;
            }
        }
    }

    static int teamSeed(MeleeGameSetup setup, int home, int from) throws java.io.IOException {
        for (int seed=from; seed<from+4096; seed++) {
            var live = new LiveGame(setup, seed, 0);
            if (live.getLocalPlayer()!=home) continue;
            var slots = live.getReplay().getHeader().getPlayers();
            if (slots.get((home+5)%6).getTeam()==1 && slots.get((home+1)%6).getTeam()==1)
                return seed;
        }
        throw new IllegalStateException("No adjacent home team");
    }
}
