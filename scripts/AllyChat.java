import java.util.Locale;
import java.util.regex.Pattern;

/** Live games use mentions only for routing. The old shortcuts are offline-only. */
public final class AllyChat {
    private AllyChat() {}

    // A standalone Vesper or @Vesper, or the explicit short address v:.
    private static final Pattern ADDRESS = Pattern.compile(
            "^(?:@?vesper(?=\\z|[\\h,:!?])[,!?:]?|v:)\\h*", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEFEND = Pattern.compile(
            "^(?:help|guard|defend|protect|cover)\\h+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern END = Pattern.compile("[.!?]+\\z");

    private static final Pattern NAME = Pattern.compile("\\bvesper\\b", Pattern.CASE_INSENSITIVE);

    static boolean addressed(String line) {
        return ADDRESS.matcher(line.strip()).find() || NAME.matcher(line).find();
    }

    /** Returns null for ordinary chat. Every other result is a fixed command, never chat text. */
    public static String offlineShortcut(String text, int senderFlank, String firstName, String secondName) {
        if (text == null) return null;
        String line = text.strip();
        var address = ADDRESS.matcher(line);
        if (!address.find()) return null;
        String body = line.substring(address.end()).strip();
        if (body.isEmpty()) return "help";
        if (body.codePoints().anyMatch(Character::isISOControl)) return "unknown";

        var defend = DEFEND.matcher(body);
        if (defend.matches()) {
            String literal = defend.group(1);
            String target = END.matcher(literal).replaceFirst("").stripTrailing();
            // Reserve relative destinations so a player named "Me" cannot redirect help.
            return switch (target.toLowerCase(Locale.ROOT)) {
                case "me" -> senderFlank == -1 ? "first" : senderFlank == 1 ? "second" : "unknown";
                case "first", "1" -> "first";
                case "second", "2" -> "second";
                case "home" -> "home";
                default -> {
                    // Prefer a complete literal name, even if it ends in punctuation.
                    String name = player(literal, firstName, secondName);
                    if (name == null) name = player(target, firstName, secondName);
                    yield name == null ? "unknown" : name;
                }
            };
        }
        String command = END.matcher(body).replaceFirst("").stripTrailing().toLowerCase(Locale.ROOT);
        return switch (command) {
            case "help", "commands", "" -> "help";
            case "first", "second", "home", "attack", "regroup", "auto", "status" -> command;
            case "push" -> "attack";
            case "fall back", "retreat" -> "regroup";
            default -> "unknown";
        };
    }

    private static String player(String target, String first, String second) {
        if (target.isBlank()) return null;
        boolean a = target.equalsIgnoreCase(first);
        boolean b = target.equalsIgnoreCase(second);
        if (a && b) return "unknown";
        return a ? "first" : b ? "second" : null;
    }
}
