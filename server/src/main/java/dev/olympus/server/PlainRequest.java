package dev.olympus.server;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Plain requests that no item, job or conversation parser claimed: house work, places and a help reply for anything
 * else that reads like a request. Pure: it only classifies whole messages. House requests route to the house flow's
 * existing entry points ({@code BUILD_HOUSE} to the starter project, {@code FINISH_HOUSE} to resuming the recorded
 * house); places route to a registered job by name when one exists, to a known landmark answer, or to an honest reply.
 */
record PlainRequest(Kind kind, String subject) {
    enum Kind { BUILD_HOUSE, FINISH_HOUSE, PLACE, HELP }

    private static final String ASK = "^(?:(?:hey |ok |okay )?(?:guys|team|crew|everyone|olympus)[, ]+)?(?:please |pls |plz )?"
            + "(?:(?:can|could|would|will) (?:you|you guys|someone|somebody|anyone|one of you|y'all|we) )?(?:please )?(?:go )?";
    private static final String HOUSE = "(?:house|home|base|shelter|hut|cabin|cottage|place to live|place to stay)";
    private static final Pattern BUILD = Pattern.compile(ASK
            + "(?:(?:build|make|construct|put up|set up|start|craft|create|get started on)(?: building)? (?:me |us )?"
            + "(?:a |an |the |our |my |some |one )?(?:new |small |little |big |nice |quick |simple |starter |basic |wooden |cozy )*"
            + HOUSE + "(?: for (?:me|us))?(?: (?:near|next to|by|close to|around|beside) (?:me|us|here)| here| over here| right here| nearby)?"
            + "|(?:i|we) (?:need|want|would like) (?:(?:you |someone |somebody |y'all )?to (?:build|make) )?(?:a |an |some |us a |me a )?"
            + "(?:new |small |little |starter )?" + HOUSE + "(?: (?:near|next to|by) (?:me|us)| here)?"
            + "|" + HOUSE + " (?:please|pls|plz|time|now))");
    private static final Pattern FINISH = Pattern.compile(ASK
            + "(?:(?:finish|resume|continue|complete|get back to|go back to)(?: building| constructing| working on| work on)?"
            + " (?:the |our |my |this |that )?(?:unfinished |half built |partially built )?(?:" + HOUSE + "|build|building|construction|project)"
            + "|(?:finish|resume|continue|keep|get back to|go back to) (?:building|constructing)(?: it| (?:the |our |my |this )?" + HOUSE + ")?"
            + "|(?:keep|continue|resume) (?:going|working) on (?:the |our |my )?" + HOUSE
            + "|back to building)");
    private static final Pattern PLACE = Pattern.compile(ASK
            + "(?:(?:find|locate|look for|search for|show me|take me to|lead me to|guide me to|where(?: is|'s| are)|any)"
            + "(?: me| us)?(?: the way to)? (?:the |a |an |some |any |another )?(?:nearest |closest |nearby |good )?"
            + "([a-z][a-z ]{1,30}?)(?: nearby| near me| around here| for me)?)");
    /** Every place a player may name, mapped to the key used in replies and registered job names. */
    private static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("village", "village"), Map.entry("villages", "village"), Map.entry("town", "village"),
            Map.entry("villagers", "village"),
            Map.entry("cave", "cave"), Map.entry("caves", "cave"), Map.entry("cave entrance", "cave"),
            Map.entry("mine", "cave"), Map.entry("ravine", "cave"),
            Map.entry("forest", "trees"), Map.entry("woods", "trees"), Map.entry("grove", "trees"),
            Map.entry("stronghold", "stronghold"), Map.entry("end portal", "stronghold"), Map.entry("portal room", "stronghold"),
            Map.entry("the end", "stronghold"), Map.entry("end", "stronghold"),
            Map.entry("nether fortress", "fortress"), Map.entry("fortress", "fortress"), Map.entry("blaze spawner", "fortress"),
            Map.entry("blazes", "fortress"), Map.entry("bastion", "bastion"), Map.entry("nether portal", "nether_portal"),
            Map.entry("portal", "nether_portal"), Map.entry("ruined portal", "ruined_portal"),
            Map.entry("end city", "end_city"), Map.entry("end ship", "end_city"),
            Map.entry("desert temple", "temple"), Map.entry("temple", "temple"), Map.entry("pyramid", "temple"),
            Map.entry("jungle temple", "temple"), Map.entry("mineshaft", "mineshaft"), Map.entry("abandoned mineshaft", "mineshaft"),
            Map.entry("ocean monument", "monument"), Map.entry("monument", "monument"), Map.entry("woodland mansion", "mansion"),
            Map.entry("mansion", "mansion"), Map.entry("ancient city", "ancient_city"), Map.entry("trial chamber", "trial_chamber"),
            Map.entry("shipwreck", "shipwreck"), Map.entry("buried treasure", "treasure"), Map.entry("treasure", "treasure"),
            Map.entry("igloo", "igloo"), Map.entry("pillager outpost", "outpost"), Map.entry("outpost", "outpost"),
            Map.entry("dungeon", "dungeon"), Map.entry("spawner", "dungeon"), Map.entry("lava", "lava"), Map.entry("water", "water"),
            Map.entry("house", "home"), Map.entry("base", "home"), Map.entry("home", "home"));
    /** Registered job ids that can satisfy a place, coordinated by name with the jobs that provide them. */
    static final Map<String, String> PLACE_JOBS = Map.of("village", "village", "stronghold", "stronghold",
            "fortress", "fortress", "end_city", "end_city");

    private static final String PORTAL = "(?:nether |working )?(?:portal|nether gate)";
    /** The extra a house order may carry: "build a house with a nether portal near me". */
    private static final Pattern WITH_PORTAL = Pattern.compile(" (?:with|and|plus|that has|which has|including) (?:a |an |the |its own |it's own )?"
            + PORTAL + "(?: (?:too|as well|outside|inside|in it|attached|included|next to it|beside it|by it|room))?(?= |$)");
    private static final Pattern BESIDE_HOUSE = Pattern.compile(ASK
            + "(?:(?:build|make|construct|add|put|attach|set up|put up) (?:me |us )?(?:a |an |the |our |my )?(?:new )?" + PORTAL
            + " (?:to|on|onto|near|by|beside|next to|outside|behind|at|for|with) (?:the |our |my |this |that )?" + HOUSE
            + "|(?:give|get) (?:the |our |my |this |that )?" + HOUSE + " (?:a |its own )?" + PORTAL + ")");

    static boolean buildHouse(String text) { return matches(BUILD, plain(text)); }

    /** A house order that also asks for a Nether portal. */
    static boolean housePortal(String text) {
        return text != null && text.length() <= 160 && !plain(text).equals(clean(text)) && buildHouse(text);
    }

    /** A Nether portal for a house that already stands. */
    static boolean portalBeside(String text) { return matches(BESIDE_HOUSE, text); }

    /** The sentence without its portal clause. */
    private static String plain(String text) {
        return text == null ? null : WITH_PORTAL.matcher(clean(text)).replaceFirst("");
    }

    /** "build a simple house near me": the crew's own cottage, even with a Studio design saved. */
    static boolean simpleHouse(String text) {
        return buildHouse(text) && text.toLowerCase(java.util.Locale.ROOT).matches("(?s).*\\b(?:simple|basic|quick)\\b.*");
    }

    /** "build a house here" names the spot. "near here" does not. */
    static boolean houseHere(String text) {
        return buildHouse(text) && plain(text).matches(".*(?<! near| next to| by| close to| around| beside) here\\b.*");
    }

    static boolean finishHouse(String text) { return matches(FINISH, text); }

    static PlainRequest parse(String text) {
        if (text == null || text.length() > 160 || text.chars().anyMatch(Character::isISOControl)) return null;
        if (finishHouse(text)) return new PlainRequest(Kind.FINISH_HOUSE, "house");
        if (buildHouse(text)) return new PlainRequest(Kind.BUILD_HOUSE, "house");
        var place = place(text);
        if (place != null) return new PlainRequest(Kind.PLACE, place);
        return request(text) ? new PlainRequest(Kind.HELP, "") : null;
    }

    /** {@link #parse}, minus help for addressed talk and places that an existing factual answer covers. */
    static PlainRequest route(String text, boolean addressed, boolean factual) {
        var plain = parse(text);
        if (plain == null || plain.kind() == Kind.HELP && addressed || plain.kind() == Kind.PLACE && factual) return null;
        return plain;
    }

    /** The place key, or null when the message does not name a known place. */
    static String place(String text) {
        var m = PLACE.matcher(clean(text));
        if (!m.matches()) return null;
        return PLACES.get(m.group(1).strip());
    }

    private static final String WORK = "(?:give|get|bring|fetch|grab|find|make|craft|build|mine|chop|cut|smelt|cook|collect"
            + "|gather|dig|farm|help|hand|pass|send|deliver|locate|search|look for|fill|put|drop|store|deposit|stash|equip|forge"
            + "|kill|hunt|fight|attack|go|come|follow|guard|protect|light|place|plant|harvest|trade|enchant|brew|tame|breed|fish"
            + "|clear|repair|fix|upgrade|finish|start|stop|take|lead|guide|fly|travel|explore|scout|raid|defeat)\\b.*";

    /** Reads like an instruction or a want, as opposed to talk between players. */
    static boolean request(String text) {
        String line = clean(text);
        if (line.isEmpty() || line.length() > 160) return false;
        String rest = line.replaceFirst("^(?:(?:hey )?(?:guys|team|crew|everyone|olympus)[, ]+)?(?:please |pls |plz )?"
                + "(?:(?:can|could|would|will) (?:you|you guys|someone|somebody|anyone|one of you|y'all) )?(?:please )?", "");
        // Anything asked of the crew ("can you dance?") is a request, even when the verb is unknown.
        boolean asked = !rest.equals(line) && line.matches("(?:(?:hey )?(?:guys|team|crew|everyone|olympus)[, ]+)?(?:please |pls |plz )?"
                + "(?:can|could|would|will) (?:you|you guys|someone|somebody|anyone|one of you|y'all) .+");
        return asked || rest.matches(WORK) || line.matches("(?:i|we) (?:really |still |just )?(?:need|want|would like|'d like) .+")
                || line.matches("(?:can|could|may) (?:i|we) (?:please )?(?:have|get|borrow) .+") || line.matches("(?:gimme|need) .+");
    }

    private static boolean matches(Pattern pattern, String text) {
        return text != null && text.length() <= 120 && pattern.matcher(clean(text)).matches();
    }

    private static String clean(String text) {
        return text.strip().toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll(" +", " ")
                .replaceFirst("[?!.]+$", "").replaceFirst(",? (?:please|pls|plz|thanks|thank you|thx)$", "")
                .replaceFirst("[?!.]+$", "").strip();
    }

    /** A known landmark question the crew already answers, or null. */
    static String landmarkQuestion(String place) {
        return switch (place) {
            case "cave" -> "where is the nearest cave entrance?";
            case "trees" -> "where are the nearest trees?";
            case "home" -> "where is the house?";
            case "lava", "water" -> "where can I find " + place + "?";
            default -> null;
        };
    }

    /** The reply for a place nobody can look for yet. */
    static String unsupported(String place) {
        String name = switch (place) {
            case "stronghold" -> "the stronghold and End portal";
            case "fortress" -> "a Nether fortress";
            case "nether_portal" -> "a Nether portal";
            case "ruined_portal" -> "a ruined portal";
            case "end_city" -> "an End city";
            case "ancient_city" -> "an ancient city";
            case "trial_chamber" -> "a trial chamber";
            case "monument" -> "an ocean monument";
            case "mansion" -> "a woodland mansion";
            case "treasure" -> "buried treasure";
            case "dungeon" -> "a dungeon";
            default -> "a " + place.replace('_', ' ');
        };
        String hint = switch (place) {
            case "end_city" -> " In the End, ask “@Hades raid an End city”.";
            case "fortress" -> " Ask “get 7 blaze rods” and we'll look for one from the portal.";
            case "stronghold" -> " Ask “find the stronghold” with eyes of ender in the pack.";
            default -> "";
        };
        return "Nobody can search for " + name + " on request yet." + hint
                + " I can point you to known caves (“find a cave”), trees (“find a forest”) and the house (“where is the house?”).";
    }

    /** What works, for a request nothing matched. */
    static String help() {
        return "I couldn't match that. Try “give me 32 oak planks”, “get me a stone pickaxe”, “I need 16 torches”, "
                + "“give me iron armor”, “find diamonds”, “build a house near me”, “build a house with a nether portal”, “finish the house”, “find a cave”, “follow me”, “come here” "
                + "or “my request”.";
    }
}
