import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;
import org.fogofwarlabs.sc4j.scr.game.player.*;
import org.fogofwarlabs.sc4j.scr.game.session.LiveGame;
import org.fogofwarlabs.sc4j.scr.game.state.Game;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameChat;
import org.fogofwarlabs.sc4j.scr.net.room.ScrGameRoom;
import static org.fogofwarlabs.sc4j.scr.content.ScrUnitIds.*;

/** One match, one operator. Game messages travel through SC4J's chat channel, separate from turns. */
final class AllyRadio {
    private record Request(int sender, int slot, boolean whisper, int frame, int proposal, int ticket, int coverVersion, int expansionVersion, int patrol, AllyPings.Mark mark, AllyCoordination.Snapshot snapshot) {}
    private record Decision(String guard, String focus, String maneuver) {
        // Once the host accepts an order, report the actual change. A player can joke
        // while asking for urgent help, so keep the model's social wording out of it.
        String confirmation(int center,boolean de,String answer) {
            var text=new StringJoiner(" ");
            if (!guard.equals("keep")) {
                if (guard.equals("home")) text.add(de?"Ich decke zu Hause.":"Covering home.");
                else {
                    String flank=guard.equals("first")?"NW":center==0?(de?"NO":"NE"):"SW";
                    text.add((de?"Ich decke ":"Covering ")+flank+".");
                }
            }
            if (!focus.equals("keep")) text.add(switch (focus) {
                case "detection" -> de?"Detektion zuerst.":"Detection first.";
                case "antiair" -> de?"Luftabwehr zuerst.":"Anti-air first.";
                case "air" -> de?"Scouts zuerst.":"Scouts first.";
                case "research" -> de?"Forschung zuerst.":"Research first.";
                default -> de?"Ich passe den Bau an.":"Adapting production.";
            });
            if (!maneuver.equals("keep")) text.add(switch (maneuver) {
                case "prepare" -> de?"Ich halte mich bereit.":"Preparing to attack.";
                case "attack" -> de?"Ich gehe zum Angriff.":"Going on offense.";
                case "regroup" -> de?"Ich sammle die Truppen.":"Regrouping.";
                default -> de?"Ich entscheide wieder.":"Resuming normal tactics.";
            });
            return text.length()==0 ? answer : text.toString();
        }
    }
    private record Reply(int id, String line, Decision plan, AllyBanter.Voice voice) {}
    private record Dispatch(int id,int sender,boolean whisper,int version) {}
    private Dispatch dispatch;
    private final Map<Integer,Request> requests = new LinkedHashMap<>();
    private final ArrayBlockingQueue<Reply> replies = new ArrayBlockingQueue<>(16);
    private final AllyCoordination coordination=new AllyCoordination();
    final AllyPings pings=new AllyPings();
    private final int[] lastCoverDecision=new int[8], lastExpansion=new int[8];
    private static final Set<String> PATROL=Set.of("patrol_accept","patrol_skip","patrol_pause","patrol_why","patrol_reserve");
    private static final Set<String> EXPANSIONS=Set.of("expand_ping","expand_natural","expand_n","expand_ne",
            "expand_e","expand_se","expand_s","expand_sw","expand_w","expand_nw","expand_wgas","expand_egas","expand_cancel");
    private final int[] lastReadiness=new int[8];
    private final int[] lastPostDecision=new int[8];
    private final ScrGameChat chat;
    private final Consumer<String> operator;
    private Consumer<String> mind;
    private int serial, lastFocus;
    int lastFocus() { return lastFocus; }
    private AllyBanter banter;
    void enableBanter() { banter=new AllyBanter(); }
    AllyBanter banter() { return banter; }
    private void priority() { if (banter!=null) banter.priority(); }

    void finish(LiveGame live,Game sim,boolean safe) {
        banter.finish(this,live,sim,safe,!requests.isEmpty());
    }

    boolean social(LiveGame live,Game sim,int net,boolean whisper,String text) {
        if (net>=0 && (!ally(live,sim,live.findSlot(net)) || live.getPlayerId(live.findSlot(net))!=net)) return false;
        int[] recipients=whisper ? new int[]{net} : teamIds(live,sim);
        return recipients.length>0 && (!whisper || net>=0) && chat.send(encode(text,whisper),recipients);
    }
    AllyRadio(ScrGameChat chat, Consumer<String> operator) {
        this.chat = chat;
        this.operator = operator;
    }

    private Consumer<String> feedback;
    // Avoid talking over a teammate with a competing automatic proposal.
    boolean awaitingReply(int frame) {
        for (var q:requests.values()) if (frame-q.frame<12*24) return true;
        return false;
    }
    void connect(Consumer<String> worker) { mind=worker; }
    void feedback(Consumer<String> sink) { feedback=sink; }

    // Machine output is data. Never pass it through the terminal command interpreter.
    boolean decision(String line) {
        String[] parts=line.split(" ",6);
        AllyBanter.Voice voice=null;
        if (parts.length==6 && (parts[5].startsWith("@answer.") || parts[5].startsWith("@quip.")
                || parts[5].startsWith("@quiet.") || parts[5].startsWith("@resume."))) {
            int space=parts[5].indexOf(' ');
            if (banter==null || space<0 || (voice=AllyBanter.Voice.parse(parts[5].substring(0,space)))==null) return false;
            if (!voice.kind().equals("answer") && (!parts[2].equals("keep") || !parts[3].equals("keep") || !parts[4].equals("keep"))) return false;
            parts[5]=parts[5].substring(space+1);
        }
        if (parts.length!=6 || !parts[0].equals("decide") || !parts[1].matches("[1-9][0-9]{0,7}")
                || !(PATROL.contains(parts[2]) || EXPANSIONS.contains(parts[2]) || Set.of("keep","first","second","home","watch","post",
                        "release","screen","unscreen").contains(parts[2]))
                || !Set.of("keep","auto","air","research","detection","antiair").contains(parts[3])
                || !(AllyCoordination.action(parts[4]) || Set.of("keep","auto","attack","regroup","prepare","ready","delay").contains(parts[4]))
                || AllyCoordination.action(parts[4]) && (!parts[2].equals("keep") || !parts[3].equals("keep"))
                || !clean(parts[5]) || parts[5].getBytes(StandardCharsets.UTF_8).length>78) return false;
        // A location request cannot also trigger a global attack or production change.
        if ((PATROL.contains(parts[2]) || AllyPosts.action(parts[2]) || coverAction(parts[2]) || EXPANSIONS.contains(parts[2])) && (!parts[3].equals("keep") || !parts[4].equals("keep"))) return false;
        return replies.offer(new Reply(Integer.parseInt(parts[1]),parts[5],new Decision(parts[2],parts[3],parts[4]),voice));
    }

    private static boolean coverAction(String action) {
        return action.equals("screen") || action.equals("unscreen");
    }

    private void event(String line) {
        if (operator!=null) operator.accept(line);
    }

    // Only the operator's stdin can enqueue a reply. Untrusted chat text never reaches this method.
    boolean queue(String input) {
        String[] parts = input.strip().split(" +",3);
        boolean team = parts.length>=2 && parts[0].equals("team");
        if (!team && (parts.length!=3 || !parts[0].equals("reply") || !parts[1].matches("[1-9][0-9]{0,7}"))) return false;
        String line = team ? input.strip().substring(5).strip() : parts[2];
        if (!clean(line) || line.getBytes(StandardCharsets.UTF_8).length>78) return false;
        return replies.offer(new Reply(team?0:Integer.parseInt(parts[1]),line,null,null));
    }

    private static boolean clean(String text) {
        return !text.isBlank() && text.codePoints().noneMatch(c -> Character.isISOControl(c)
            || Character.getType(c)==Character.FORMAT || c==0x2028 || c==0x2029 || c==0xfffd);
    }

    static String decode(byte[] packet) {
        if (packet.length<4 || (packet[0]!=0 && packet[0]!=1)) return null;
        int end=2;
        while (end<packet.length && end<82 && packet[end]!=0) end++;
        if (end==packet.length || packet[end]!=0) return null;
        String text = new String(packet,2,end-2,StandardCharsets.UTF_8);
        return clean(text) ? text : null;
    }

    static byte[] encode(String text, boolean whisper) {
        var raw = text.getBytes(StandardCharsets.UTF_8);
        if (!clean(text) || raw.length>78) throw new IllegalArgumentException("Invalid chat line");
        byte[] packet = new byte[raw.length+3];
        packet[0]=(byte)(whisper?1:0);
        System.arraycopy(raw,0,packet,2,raw.length);
        return packet;
    }

    static boolean ally(LiveGame live,Game sim,int slot) {
        int me = live.getLocalPlayer();
        if (slot<0 || slot>=6 || slot==me || live.getPlayerId(slot)<0) return false;
        var pt=sim.getPlayerTable();
        var p=pt.getPlayer(slot);
        return p!=null && p.getType()==PlayerTypes.HUMAN && !p.isFinished()
            && p.getTeam()==pt.requirePlayer(me).getTeam()
            && pt.requirePlayerRelations().getAlliance(me,slot)!=PlayerRelations.ENEMY;
    }

    private static int[] teamIds(LiveGame live,Game sim) {
        return java.util.stream.IntStream.range(0,6).filter(p -> ally(live,sim,p))
            .map(live::getPlayerId).filter(id->id>=0 && id<8).distinct().toArray();
    }

    boolean whisper(int net,String line) {
        priority();
        return net>=0 && net<8 && chat.send(encode(line,true),new int[]{net});
    }

    boolean tellTeam(LiveGame live,Game sim,String line) {
        priority();
        int[] recipients = teamIds(live,sim);
        return recipients.length>0 && chat.send(encode(line,false),recipients);
    }

    void report(LiveGame live,Game sim,AllyPosts.Notice notice) {
        priority();
        int slot=live.findSlot(notice.net());
        if (!ally(live,sim,slot) || live.getPlayerId(slot)!=notice.net()) return;
        if (notice.whisper()) chat.send(encode(notice.line(),true),new int[]{notice.net()});
        else tellTeam(live,sim,notice.line());
    }

    private String handlePost(AllyHost host,Game sim,Request q,int id,String action) {
        if (id<=lastPostDecision[q.sender]) return null;
        lastPostDecision[q.sender]=id;
        if (action.equals("release")) return host.posts.release(q.sender,q.whisper);
        var m=q.mark;
        if (m==null) return "Could you ping the spot and ask me again?";
        if (!m.ambiguous() && !AllyPings.same(m,pings.recent(q.sender,sim.getCurrentFrame())))
            return "Your ping changed or expired. Please mark it and ask again.";
        if (m.ambiguous()) return "I saw two spots. Ping the one you mean and ask again?";
        if (action.equals("post") && host.reserved()) return "My ground troops are committed. Ask me again after we regroup.";
        return host.posts.assign(sim,m,q.whisper,action);
    }

    private String expansion(AllyHost host,LiveGame live,Game sim,Request q,int id,String action) {
        if (id<=lastExpansion[q.sender]) return null;
        lastExpansion[q.sender]=id;
        int now=sim.getCurrentFrame();
        boolean cancel=action.equals("expand_cancel");
        // A follow-up can arrive before the first model response. Only allow that
        // cancellation to cross the one dispatch it follows, never a reassignment.
        boolean followup=cancel && dispatch!=null && dispatch.id<id && dispatch.sender==q.sender
                && dispatch.whisper==q.whisper && dispatch.version==q.expansionVersion+1
                && dispatch.version==host.expansionVersion() && host.escorting();
        if (now-q.frame>12*24 || q.coverVersion!=host.coverVersion()
                || (q.expansionVersion!=host.expansionVersion() && !followup))
            return "The situation changed. Please ask again if you need an escort.";
        var mark=q.mark;
        if (!cancel) {
            if (mark!=pings.recent(q.sender,now)) return "Your mark changed or expired. Ping the mine and ask again.";
            if (mark!=null && (mark.ambiguous() || mark.slot()!=live.findSlot(q.sender)))
                return "Please ping one mine and ask again.";
            if (action.equals("expand_ping") && mark==null) return "Which mine? Ping the minerals and ask me again.";
        }
        // The worker chooses a description. Only the game resolves a site or a player.
        String result=host.expansionOrder(live,sim,live.findSlot(q.sender),q.whisper,
                action.substring("expand_".length()),cancel ? null : mark);
        if (!cancel && host.expansionVersion()==q.expansionVersion+1)
            dispatch=new Dispatch(id,q.sender,q.whisper,host.expansionVersion());
        return result;
    }

    static String status(Game sim,int me) {
        var c=sim.getPlayerTable().getUnitAccounting();
        return c.getCompletedTypeCount(PROTOSS_NEXUS,me)+" bases, "
            + c.getCompletedTypeCount(PROTOSS_PROBE,me)+" probes, "
            + c.getCompletedTypeCount(PROTOSS_ZEALOT,me)+" zealots, "
            + c.getCompletedTypeCount(PROTOSS_DRAGOON,me)+" dragoons, "
            + c.getCompletedTypeCount(PROTOSS_OBSERVER,me)+" observers, "
            + c.getCompletedTypeCount(PROTOSS_HIGH_TEMPLAR,me)+" high templars, "
            + c.getCompletedTypeCount(PROTOSS_SCOUT,me)+" scouts, "
            + c.getCompletedTypeCount(PROTOSS_STARGATE,me)+" stargates, "
            + c.getCompletedTypeCount(PROTOSS_ROBOTICS_FACILITY,me)+" robotics, "
            + c.getCompletedTypeCount(PROTOSS_TEMPLAR_ARCHIVES,me)+" archives, storm="
            + sim.getPlayerTable().requirePlayerTechnology().isResearched(me,
                org.fogofwarlabs.sc4j.scr.content.ScrTechIds.PSIONIC_STORM)
            + ", minerals="+sim.getPlayerTable().requirePlayer(me).getMinerals()
            + ", gas="+sim.getPlayerTable().requirePlayer(me).getGas();
    }

    private record LobbyRequest(int sender, String name, long time) {}
    private final Map<Integer,LobbyRequest> lobbyRequests = new LinkedHashMap<>();

    private static String lobbyGuest(ScrGameRoom lobby,int player,int guests) {
        if (player<0 || player>=8 || lobby.isLocalPlayer(player)) return null;
        int seat=lobby.getPlayerSlot(player);
        if (seat<1 || seat>guests) return null;
        var member=lobby.getRecord(seat);
        if (member.getType()!=PlayerTypes.HUMAN || member.getTeam()!=1 || member.getPlayerId()!=player) return null;
        return clean(member.getName()) ? member.getName() : null;
    }

    // Before kickoff SC4J uses room messages. They are public to the lobby, with no whispers.
    void lobby(ScrGameRoom room,int guests,long now) {
        if (!lobbyRequests.isEmpty()) lobbyRequests.values().removeIf(q -> now-q.time>90_000_000_000L);
        for (var msg=room.pollChat(); msg!=null; msg=room.pollChat()) {
            String name=lobbyGuest(room,msg.getPlayer(),guests);
            if (name==null || !clean(msg.getText()) || !AllyChat.addressed(msg.getText()) || lobbyRequests.size()>=16) continue;
            int id=++serial;
            lobbyRequests.put(id,new LobbyRequest(msg.getPlayer(),name,now));
            int seat=room.getPlayerSlot(msg.getPlayer());
            if (mind!=null) mind.accept(id+"\tlobby\t"+(seat==1?"first":"second")+"\t"+name+"\tWaiting to start\tnone\t"+msg.getText());
            else event("VESPER_IN "+id+" lobby public seat="+(seat+1)+" | from "+name+" | "+msg.getText());
        }
        for (Reply reply; (reply=replies.poll())!=null;) {
            var q=lobbyRequests.remove(reply.id);
            if (q==null || !q.name.equals(lobbyGuest(room,q.sender,guests))) {
                event("VESPER_EXPIRED "+reply.id);
                continue;
            }
            boolean sent=room.sendChat(reply.line);
            if (sent && feedback!=null) feedback.accept("0\tfeedback\t"+reply.id+"\t"+reply.line);
            event((sent?"VESPER_SENT ":"VESPER_FAILED ")+reply.id+" lobby public");
        }
    }

    void finishLobby() {
        lobbyRequests.clear();
        replies.clear();
    }

    // Called on the game thread. No inference, shell commands, stdin reads, or waits.
    void tick(LiveGame live,Game sim,AllyHost host) {
        int frame=sim.getCurrentFrame(), me=live.getLocalPlayer();
        long markId=pings.sequence();
        pings.tick(live,sim);
        if (mind!=null || operator!=null) coordination.observe(host,live,sim,frame);
        if (markId!=pings.sequence()) priority();
        var slots=live.getReplay().getHeader().getPlayers();
        int first=(me+5)%6, second=(me+1)%6;
        requests.values().removeIf(q -> frame-q.frame()>(mind==null ? 2160 : 600));
        for (var message:chat.receive()) {
            int net=message.getSender();
            if (net<0 || net>=8) continue;
            int slot=live.findSlot(net);
            if (!ally(live,sim,slot) || net!=live.getPlayerId(slot)) continue;
            byte[] packet=message.getData();
            String line=decode(packet);
            if (line==null) continue;
            boolean privateLine=packet[0]==1;
            if (!privateLine && !AllyChat.addressed(line)) {
                if (banter!=null) banter.incoming(0,frame);
                continue;
            }
            if (mind==null && operator==null) {
                String intent=AllyChat.offlineShortcut(line,slot==first?-1:1,slots.get(first).getName(),slots.get(second).getName());
                if (intent!=null && !line.strip().endsWith("?")) host.plan(intent);
                continue;
            }
            if (requests.size()>=16) continue;
            int id=++serial;
            if (banter!=null) banter.incoming(id,frame);
            var mark=pings.recent(net,frame);
            var snapshot=coordination.capture(host,frame,mark);
            requests.put(id,new Request(net,slot,privateLine,frame,host.proposalId(),host.launchTicket(),host.coverVersion(),host.expansionVersion(),host.patrolTicket(net,privateLine),mark,snapshot));
            String name=slots.get(slot).getName();
            if (!clean(name)) name="ally";
            String channel=privateLine?"private":"team", flank=slot==first?"first":"second";
            // Only the speaker's own assignment can be referred to as "my guard".
            String state="frame="+frame+" "+status(sim,me)+" "+host.teamState()
                    +", "+host.coverStatus(privateLine,net)+", "+host.expansionStatus(privateLine,net)
                    +(host.learning==null ? "" : host.learning.context(net,privateLine))
                    +host.posts.context(mark,net,privateLine,frame)+snapshot.context();
            if (mind!=null) {
                if (banter!=null) state+=banter.quiet() ? ", banter=quiet" : ", banter=on";
                String a=slots.get(first).getName(), b=slots.get(second).getName();
                if (clean(a)) state+=" first="+a;
                if (host.guests==2 && clean(b)) state+=" second="+b;
                // Include validity separately from prose, scoped to this request and sender.
                String pin=mark==null ? "none" : mark.ambiguous() ? "ambiguous" : "confirmed";
                mind.accept(id+"\t"+channel+"\t"+flank+"\t"+name+"\t"+state+"\t"+pin+"\t"+line);
            } else event("VESPER_IN "+id+" "+channel+" seat="+(slot+1)+" flank="+flank
                +" | "+state+" | from "+name+" | "+line);
        }
        for (Reply reply; (reply=replies.poll())!=null;) {
            Request q=requests.remove(reply.id);
            if (reply.id!=0 && (q==null || q.slot!=live.findSlot(q.sender) || !ally(live,sim,q.slot))) {
                event("VESPER_EXPIRED "+reply.id);
                continue;
            }
            boolean addPunchline=false;
            String response=reply.line;
            if (reply.voice!=null) {
                var voice=reply.voice;
                banter.observe(reply.id,q.whisper,frame,voice);
                if (voice.kind().equals("quip")) {
                    banter.direct(reply.id,q.sender,q.whisper,q.frame,reply.line);
                    continue;
                }
                if (!voice.kind().equals("answer")) {
                    banter.change(reply.id,q.sender,q.whisper,voice);
                    continue;
                }
            }
            if (reply.plan!=null) {
                var p=reply.plan;
                // A delayed approval for an expired or vetoed objective must
                // never become a generic attack or commit to a different site.
                boolean leadAction=AllyCoordination.action(p.maneuver);
                boolean checkIn=p.maneuver.equals("ready") || p.maneuver.equals("delay");
                if ((!p.maneuver.equals("keep") && q.proposal!=host.proposalId())
                        || leadAction && q.proposal!=0
                        || checkIn && (q.proposal==0 || reply.id<=lastReadiness[q.sender])) {
                    event("VESPER_EXPIRED "+reply.id+" proposal");
                    continue;
                }
                // A slow reply must not silently replace a newer team production decision.
                if (!p.focus.equals("keep") && reply.id<=lastFocus) {
                    event("VESPER_EXPIRED "+reply.id+" focus");
                    continue;
                }
                boolean legacyPush=p.maneuver.equals("attack") || p.maneuver.equals("prepare");
                if (!leadAction && q.proposal==0 && !p.maneuver.equals("keep") &&
                        (coordination.outdated(host,reply.id,q.snapshot) || legacyPush && q.snapshot.version()!=0
                        && (!p.guard.equals("keep") || !p.focus.equals("keep")))) {
                    event("VESPER_EXPIRED "+reply.id+" orders");
                    continue;
                }
                if (leadAction || q.snapshot.version()!=0 && q.proposal==0 && legacyPush) {
                    String action=leadAction ? p.maneuver : p.maneuver.equals("attack") ? "go_current" : "plan_current";
                    response=coordination.decide(host,sim,q.slot,reply.id,q.snapshot,action,pings.recent(q.sender,frame),
                            q.coverVersion!=host.coverVersion() || q.expansionVersion!=host.expansionVersion());
                } else if (PATROL.contains(p.guard)) {
                    response=host.patrolOrder(q.sender,q.whisper,q.patrol,frame-q.frame,p.guard);
                } else if (EXPANSIONS.contains(p.guard)) {
                    response=expansion(host,live,sim,q,reply.id,p.guard);
                    if (response==null) continue;
                } else if (coverAction(p.guard)) {
                    // The sender can ask only for their own column. A late all-clear
                    // must not recall a replacement detachment, even for the same ally.
                    if (reply.id<=lastCoverDecision[q.sender]) continue;
                    lastCoverDecision[q.sender]=reply.id;
                    if (frame-q.frame>12*24 || q.coverVersion!=host.coverVersion()
                            || q.expansionVersion!=host.expansionVersion())
                        response="The situation changed. Please ask again if you still need cover.";
                    else response=host.coverOrder(live.findSlot(q.sender),frame,q.whisper,p.guard.equals("unscreen"));
                } else if ((p.maneuver.equals("attack") || p.maneuver.equals("prepare")) &&
                        (host.covering() || q.coverVersion!=host.coverVersion())) {
                    response="Hold the attack. Let's confirm again after the withdrawal.";
                } else if ((host.escorting() || q.expansionVersion!=host.expansionVersion()) &&
                        (p.maneuver.equals("attack") || p.maneuver.equals("prepare")
                        || p.guard.equals("post") || p.guard.equals("watch"))) {
                    response="My troops need to regroup. Please confirm again once they're back.";
                } else if (AllyPosts.action(p.guard)) {
                    // The model supplies intent only. Coordinates come from this sender's
                    // confirmed turn at request time, never from chat or generated text.
                    response=handlePost(host,sim,q,reply.id,p.guard);
                    if (response==null) continue;
                } else if (q.proposal!=0 && (checkIn || p.maneuver.equals("attack") || p.maneuver.equals("prepare"))) {
                    response=host.operationOrder(live.findSlot(q.sender),p.maneuver,frame,q.ticket);
                    if (response==null) continue;
                    if (checkIn) lastReadiness[q.sender]=reply.id;
                    if (host.applyDecision(p.guard,p.focus,"keep") && !p.focus.equals("keep")) lastFocus=reply.id;
                } else if (!host.applyDecision(p.guard,p.focus,p.maneuver)) {
                    event("VESPER_DECLINED "+reply.id);
                    continue;
                } else {
                    if (!p.focus.equals("keep")) lastFocus=reply.id;
                    if (reply.voice!=null) {
                        response=p.confirmation(host.center,reply.voice.language().equals("de"),response);
                        addPunchline=reply.voice.tone().equals("playful") && !p.focus.equals("keep")
                                && p.guard.equals("keep") && p.maneuver.equals("keep");
                    }
                }
                if (!leadAction && !p.maneuver.equals("keep")) coordination.supersede(reply.id);
                event("VESPER_PLAN "+reply.id+" "+p.guard+" "+p.focus+" "+p.maneuver);
            }
            if (addPunchline) {
                banter.production(reply.id,q.sender,q.whisper,q.frame,response,reply.line);
                continue;
            }
            boolean whisper = q!=null && q.whisper;
            int[] targets = whisper ? new int[]{q.sender} : teamIds(live,sim);
            // The provider treats negative IDs as broadcasts. Never send without a validated human recipient.
            priority();
            boolean sent = targets.length>0 && chat.send(encode(response,whisper),targets);
            if (sent && q!=null && feedback!=null) feedback.accept("0\tfeedback\t"+reply.id+"\t"+response);
            event((sent?"VESPER_SENT ":"VESPER_FAILED ")+reply.id+" recipients="+targets.length);
        }
    }
}
