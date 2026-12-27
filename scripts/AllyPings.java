import org.fogofwarlabs.sc4j.base.binary.LittleEndianUtils;
import org.fogofwarlabs.sc4j.scr.data.format.replay.ReplayCommandIds;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerRelations;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;

/** Match-local map references. Runs on the host's game thread, issues no orders. */
final class AllyPings {
    // Ping coordinates are map pixels. Network IDs are the chat senders, not the map slots.
    record Mark(int net,int slot,int frame,int x,int y,boolean ambiguous,long id) {}

    private static final int SECOND=24, TILE=32, LIFETIME=20*SECOND, AIM=6*TILE;
    private final Mark[] latest=new Mark[8];
    private final Mark[] alternative=new Mark[8];
    private int cursor;
    private long serial;
    long sequence() { return serial; }

    Mark recent(int net,int frame) {
        if (net<0 || net>=latest.length) return null;
        var m=latest[net];
        return m!=null && frame>=m.frame && frame-m.frame<=LIFETIME ? m : null;
    }

    // Compare the mark at request time with this sender's current recent mark.
    // Always use the original coordinates, so a series of small moves cannot drag a queued order.
    static boolean same(Mark a,Mark b) {
        return a!=null && b!=null && !a.ambiguous && !b.ambiguous && a.net==b.net && a.slot==b.slot
                && Math.abs((long)b.frame-a.frame)<=LIFETIME && Math.hypot(a.x-b.x,a.y-b.y)<=AIM;
    }

    private static boolean eligible(LiveGame live,Game sim,int net,int slot) {
        return AllyRadio.ally(live,sim,slot) && live.getPlayerId(slot)==net
            && sim.getPlayerTable().requirePlayerRelations().getAlliance(slot,live.getLocalPlayer())!=PlayerRelations.ENEMY;
    }

    void tick(LiveGame live,Game sim) {
        int now=sim.getCurrentFrame();
        for (var m:latest) {
            if (m!=null && (recent(m.net,now)==null || !eligible(live,sim,m.net,m.slot)))
                latest[m.net]=alternative[m.net]=null;
        }
        // LiveGame.getHistory() only appends confirmed commands. Consume the new suffix once.
        // Never install a replacement listener on ReplaySession, which handles sync checks.
        var history=live.getHistory();
        for (int end=history.size();cursor<end;cursor++) {
            var command=history.get(cursor);
            if (command.getTypeId()!=ReplayCommandIds.MINIMAP_PING) continue;
            int net=command.getPlayerId();
            if (net<0 || net>=latest.length || net==live.getLocalPlayerId()) continue;
            int slot=live.findSlot(net);
            if (!eligible(live,sim,net,slot)) continue;
            long stamp=command.getFrame();
            if (stamp<0 || stamp>now || now-stamp>LIFETIME) continue;
            byte[] data=command.getPayload();
            if (data.length!=4) continue;
            int x=LittleEndianUtils.readInt(data,0,2), y=LittleEndianUtils.readInt(data,2,2);
            if (x>=sim.getMap().getWidth()*TILE || y>=sim.getMap().getHeight()*TILE) continue;
            var prev=latest[net];
            if (prev!=null && stamp<prev.frame) continue;
            // Repeat either candidate to resolve ambiguity. Allow small aiming errors.
            var other=alternative[net];
            boolean ambiguous=prev!=null && stamp-prev.frame<=4*SECOND
                    && Math.hypot(x-prev.x,y-prev.y)>AIM
                    && (other==null || Math.hypot(x-other.x,y-other.y)>AIM);
            alternative[net]=ambiguous ? prev : null;
            latest[net]=new Mark(net,slot,(int)stamp,x,y,ambiguous,++serial);
        }
    }
}
