import java.util.*;
import org.fogofwarlabs.sc4j.scr.content.ScrOrderIds;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitGroupFlags;
import org.fogofwarlabs.sc4j.scr.data.type.constant.UnitTypeFlags;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerColorRows;
import org.fogofwarlabs.sc4j.scr.game.player.PlayerRelations;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.session.setup.LobbyResolution;
import org.fogofwarlabs.sc4j.scr.game.sprite.Sprite;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.game.unit.UnitStatusFlags;

/** Observed enemy structures. A chat request freezes its own short list of valid objectives. */
final class AllyTargets {
    private static final int TILE=32, RADIUS=12*TILE, MEMORY=7*AllyIntel.MINUTE;
    // SC:R network color IDs. Both normal blue and azure can appear in the same game.
    private static final String[] COLORS={
        "Red","Blue","Teal","Purple","Orange","Brown","White","Yellow","Green","Pale-yellow","Tan",
        "Azure-blue","Pale-green","Pale-blue","Cyan","Pink","Olive","Lime","Navy-blue","Magenta","Gray","Dark-gray"
    };
    private record Site(int owner,int x,int y) {}
    private record Seen(Site site,String race,String color,boolean depot,int frame) {
        AllyIntel.Threat threat() {
            String name=color.isEmpty() ? race : color+" "+race;
            return new AllyIntel.Threat(site.owner,race,site.x,site.y,name+(depot?" depot":" building"),depot?2:1);
        }
    }

    private final Map<Site,Seen> reports=new LinkedHashMap<>();
    private final int center;
    private int nextScan;
    private final String[] colors=new String[6];

    AllyTargets(int center) { this.center=center; }

    static String sector(int x,int y) {
        String ns=y<2920 ? "north" : y>4270 ? "south" : "";
        String ew=x<2800 ? "west" : x>5392 ? "east" : "";
        return ns.isEmpty() && ew.isEmpty() ? "middle" : ns+ew;
    }

    // The network's actual display color overrides the legacy replay-header permutation.
    static String color(int rgba,int legacy) {
        if (rgba==0) return legacy>=0 && legacy<12 ? COLORS[legacy] : "";
        for (int id=0;id<COLORS.length;id++)
            if (LobbyResolution.getColorRgb(id)==(rgba>>>8)) return COLORS[id];
        return ""; // An arbitrary custom RGB has no reliable name.
    }

    private String color(Game sim,LiveGame live,int owner) {
        if (colors[owner]==null) {
            var players=sim.getPlayerTable();
            int rgba=0;
            if (live!=null) {
                var table=live.getReplay().getCustomColors();
                if (table!=null) rgba=PlayerColorRows.decodeCustomColor(table,owner);
            } else {
                var rows=players.getPlayerColorRows();
                if (rows!=null && rows.hasCustomColor(owner)) rgba=rows.getCustomColor(owner);
            }
            colors[owner]=color(rgba,players.requirePlayer(owner).getColor());
        }
        return colors[owner];
    }

    void scan(Game sim,LiveGame live,int frame) {
        if (frame<nextScan) return;
        nextScan=frame+24;
        var pt=sim.getPlayerTable();
        var relations=pt.requirePlayerRelations();
        var pool=sim.getUnitSystem().getUnitPool();
        var types=sim.requireGameData().getUnitTypes();
        int bit=1<<center, enemies=0;
        for (int owner=0;owner<6;owner++) {
            var player=pt.getPlayer(owner);
            if (owner==center || player==null || player.isFinished()
                    || player.getTeam()==pt.requirePlayer(center).getTeam()
                    || relations.getAlliance(center,owner)!=PlayerRelations.ENEMY) continue;
            enemies|=1<<owner;
            for (int i=pool.getFirstOwnerIndex(owner);i!=0;i=pool.getNextOwnerIndex(i)) {
                var unit=pool.getUnit(i);
                var sprite=unit.getSpriteOrNull();
                if (sprite==null || (sprite.getFlags()&Sprite.FLAG_HIDDEN)!=0
                        || (sprite.getVisibilityFlags()&bit)==0
                        || ((unit.getStatus()&AllyCounter.HIDDEN)!=0 && (unit.getDetectionFlags()&bit)==0)
                        || (unit.getStatus()&(UnitStatusFlags.FLYING|UnitStatusFlags.LOADED))!=0
                        || unit.getPrimaryOrder()==ScrOrderIds.DIE) continue;
                int type=unit.getUnitId(), flags=types.getFlags(type);
                if ((flags&UnitTypeFlags.BUILDING)==0) continue;
                // Infer race from the visible building, never an unscouted random player's slot.
                String race=switch (types.getGroupFlags(type)&(UnitGroupFlags.ZERG|UnitGroupFlags.TERRAN|UnitGroupFlags.PROTOSS)) {
                    case UnitGroupFlags.ZERG -> "Zerg";
                    case UnitGroupFlags.TERRAN -> "Terran";
                    case UnitGroupFlags.PROTOSS -> "Protoss";
                    default -> null;
                };
                if (race!=null) observe(owner,sprite.getX(),sprite.getY(),race,color(sim,live,owner),
                        (flags&UnitTypeFlags.RESOURCE_DEPOT)!=0,frame);
            }
        }
        finish(frame,enemies,(x,y)->(sim.getMap().getTileFlagsAtPosition(x,y)&bit)==0);
    }

    void observe(int owner,int x,int y,String race,String color,boolean depot,int frame) {
        Site site=new Site(owner,x,y);
        reports.put(site,new Seen(site,race,color,depot,frame));
    }

    // Retain a location under fog without following the unit's live handle.
    void finish(int frame,int enemies,AllyIntel.Visible visible) {
        reports.values().removeIf(s -> (enemies&(1<<s.site.owner))==0 || frame-s.frame>MEMORY
                || s.frame!=frame && visible.at(s.site.x,s.site.y));
    }

    boolean valid(AllyIntel.Threat target,int frame) {
        if (target==null) return false;
        Seen s=reports.get(new Site(target.owner(),target.x(),target.y()));
        return s!=null && s.race.equals(target.race()) && frame>=s.frame && frame-s.frame<=MEMORY;
    }

    private static double distance(Site s,AllyPings.Mark m) {
        return m==null || m.ambiguous() ? Double.POSITIVE_INFINITY : Math.hypot(s.x-m.x(),s.y-m.y());
    }

    Menu menu(int frame,AllyPings.Mark mark) {
        // Rank the marked area first, then depots and recent sightings. Collapse a base's buildings.
        var candidates=new ArrayList<>(reports.values());
        candidates.removeIf(s->frame<s.frame || frame-s.frame>MEMORY);
        candidates.sort(Comparator.comparing((Seen s)->distance(s.site,mark)>RADIUS)
                .thenComparing(s->!s.depot)
                .thenComparingDouble(s->distance(s.site,mark))
                .thenComparing(Seen::frame,Comparator.reverseOrder()));
        List<AllyIntel.Threat> choices=new ArrayList<>();
        for (Seen s:candidates) {
            if (choices.stream().anyMatch(t->t.owner()==s.site.owner &&
                    Math.hypot(s.site.x-t.x(),s.site.y-t.y())<=RADIUS)) continue;
            choices.add(s.threat());
            if (choices.size()>=8) break;
        }
        return new Menu(choices,mark);
    }

    static final class Menu {
        private final List<AllyIntel.Threat> choices;
        private final AllyPings.Mark mark;
        private Menu(List<AllyIntel.Threat> list,AllyPings.Mark mark) {
            choices=List.copyOf(list);
            this.mark=mark;
        }

        AllyIntel.Threat choose(String key) {
            if ("auto".equals(key)) return choices.isEmpty() ? null : choices.getFirst();
            if (key==null || key.length()!=2 || key.charAt(0)!='s') return null;
            int index=key.charAt(1)-'0';
            return index>=0 && index<choices.size() ? choices.get(index) : null;
        }

        AllyIntel.Threat near(AllyPings.Mark m) {
            if (m==null || m.ambiguous()) return null;
            AllyIntel.Threat best=null;
            for (var t:choices) {
                if (Math.hypot(m.x()-t.x(),m.y()-t.y())>RADIUS) continue;
                if (best!=null && best.owner()!=t.owner()) return null;
                if (best==null) best=t;
            }
            return best;
        }

        String status() {
            if (choices.isEmpty()) return "targets none scouted";
            var out=new StringJoiner(", ","targets ","");
            for (int i=0;i<choices.size();i++) {
                var t=choices.get(i);
                String label=t.evidence();
                out.add("s"+i+"="+label+" "+sector(t.x(),t.y())+" ("+t.tile()+")");
            }
            var pointed=near(mark);
            if (pointed!=null) out.add("your ping matches s"+choices.indexOf(pointed));
            return out.toString();
        }
    }
}
