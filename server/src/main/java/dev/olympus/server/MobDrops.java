package dev.olympus.server;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Pure rules for a finite mob-drop order: which hostile drops what, how a request reads, when the
 * hunt may run and when phantoms can find a player. No game types, so every rule has a unit test.
 * The server still decides every spawn, kill and drop.
 */
final class MobDrops {
    private MobDrops() {}

    /**
     * One requested item and the vanilla hostiles that drop it. {@code chase} mobs are walked up to and
     * fought through the combat engine. Creepers are never approached: creeper defense meets them.
     * {@code insomnia} sources only appear for a player who has not slept in three days.
     */
    record Source(String item, String one, String many, List<String> mobs, boolean chase, boolean insomnia) {
        String label(int count) { return count == 1 ? one : many; }
        /** A short plural for status lines, for example "skeletons". */
        String quarry() { return mobs.getFirst().replace('_', ' ') + "s"; }
    }

    /** An explicit count of one known drop. */
    record Request(String item, int count) {
        Request {
            if (!TABLE.containsKey(item)) throw new IllegalArgumentException("Unknown mob drop");
            if (count < 1 || count > MAX) throw new IllegalArgumentException("Request 1 to " + MAX);
        }
        Source source() { return TABLE.get(item); }
        String title() { return "Collect " + count + " " + source().label(count); }
    }

    static final int MAX = 64;
    /** Vanilla phantom spawning: {@code random.nextInt(timeSinceRest) >= 72000}, so it needs more than this. */
    static final int INSOMNIA = 72_000;
    static final int DAY = 24_000;
    /** Hunting hours: monsters are out and have not yet started to burn. */
    static final int DUSK = 13_000;
    static final int DAWN = 23_000;

    private static final List<String> SKELETONS = List.of("skeleton", "stray", "bogged", "parched");
    private static final List<String> ZOMBIES = List.of("zombie", "husk", "drowned");
    // Cave spiders come from mineshaft spawners. Zombie villagers can be cured. Neither is hunted.
    private static final List<String> SPIDERS = List.of("spider");
    static final Map<String, Source> TABLE;

    static {
        var table = new LinkedHashMap<String, Source>();
        table.put("bone", new Source("bone", "bone", "bones", SKELETONS, true, false));
        table.put("arrow", new Source("arrow", "arrow", "arrows", SKELETONS, true, false));
        table.put("rotten_flesh", new Source("rotten_flesh", "rotten flesh", "rotten flesh", ZOMBIES, true, false));
        table.put("string", new Source("string", "string", "string", SPIDERS, true, false));
        table.put("spider_eye", new Source("spider_eye", "spider eye", "spider eyes", SPIDERS, true, false));
        table.put("gunpowder", new Source("gunpowder", "gunpowder", "gunpowder", List.of("creeper"), false, false));
        table.put("phantom_membrane", new Source("phantom_membrane", "phantom membrane", "phantom membranes",
                List.of("phantom"), true, true));
        // Only when a slime is actually encountered: there is no safe way to seek slime chunks by sight.
        table.put("slime_ball", new Source("slime_ball", "slimeball", "slimeballs", List.of("slime"), true, false));
        TABLE = java.util.Collections.unmodifiableMap(table);
    }

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("bone", "bone"), Map.entry("bones", "bone"),
            Map.entry("arrow", "arrow"), Map.entry("arrows", "arrow"),
            Map.entry("rotten flesh", "rotten_flesh"), Map.entry("rotten_flesh", "rotten_flesh"),
            Map.entry("string", "string"), Map.entry("strings", "string"),
            Map.entry("spider eye", "spider_eye"), Map.entry("spider eyes", "spider_eye"),
            Map.entry("spider_eye", "spider_eye"), Map.entry("spider_eyes", "spider_eye"),
            Map.entry("gunpowder", "gunpowder"), Map.entry("gun powder", "gunpowder"),
            Map.entry("phantom membrane", "phantom_membrane"), Map.entry("phantom membranes", "phantom_membrane"),
            Map.entry("phantom_membrane", "phantom_membrane"), Map.entry("phantom_membranes", "phantom_membrane"),
            Map.entry("membrane", "phantom_membrane"), Map.entry("membranes", "phantom_membrane"),
            Map.entry("slimeball", "slime_ball"), Map.entry("slimeballs", "slime_ball"),
            Map.entry("slime ball", "slime_ball"), Map.entry("slime balls", "slime_ball"),
            Map.entry("slime_ball", "slime_ball"), Map.entry("slime_balls", "slime_ball"));

    private static final Pattern ORDER = Pattern.compile(
            "(?:go )?(?:get|gather|collect|bring|fetch|hunt(?: for)?|farm) (?:me |us )?(?:some more |more )?"
                    + "([0-9]{1,3}|an?|one) ([a-z][a-z_ ]{2,30}?)"
                    + "(?: for (?:me|us))?(?: from (?:the )?(?:skeletons?|zombies?|spiders?|creepers?|phantoms?|slimes?))?"
                    + "(?: tonight| at night)?");

    /** The whole message must be one plain request. Anything else is left to other parsers. */
    static Request parse(String raw) {
        if (raw == null || raw.length() > 120 || raw.chars().anyMatch(Character::isISOControl)) return null;
        String line = raw.strip().toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll(" +", " ")
                .replaceFirst("[.!?]+$", "").replaceFirst(",? please$", "")
                .replaceFirst("^(?:hey )?(?:team|crew|everyone|guys|olympus)[, ]+", "")
                .replaceFirst("^(?:please )?(?:(?:can|could|will|would) (?:you|you guys|someone|somebody|anyone|one of you) )?(?:please )?", "");
        var match = ORDER.matcher(line);
        if (!match.matches()) return null;
        String item = NAMES.get(match.group(2).strip());
        if (item == null) return null;
        String number = match.group(1);
        int count = Character.isDigit(number.charAt(0)) ? Integer.parseInt(number) : 1;
        if (count < 1 || count > MAX || number.length() > 1 && number.charAt(0) == '0') return null;
        // "a bone" is one item. "a string" too. "a rotten flesh" reads oddly but is still one.
        return new Request(item, count);
    }

    /** A message that names a drop with a collect verb but no usable count, for a helpful refusal. */
    static boolean mentions(String raw) {
        if (raw == null || raw.length() > 160) return false;
        String line = raw.toLowerCase(Locale.ROOT);
        if (!line.matches(".*\\b(?:get|gather|collect|bring|fetch|hunt|farm)\\b.*")) return false;
        for (var name : NAMES.keySet()) if (line.contains(name)) return true;
        return false;
    }

    static boolean drops(String item, String mob) {
        var source = TABLE.get(item);
        return source != null && source.mobs().contains(mob);
    }

    /** Clock position within the day, 0 at sunrise. */
    static int dayTime(long clock) { return (int) Math.floorMod(clock, (long) DAY); }

    static boolean night(long clock) {
        int time = dayTime(clock);
        return time >= DUSK && time < DAWN;
    }

    /** True once vanilla's phantom roll can succeed for this player. */
    static boolean insomniac(int timeSinceRest) { return timeSinceRest > INSOMNIA; }

    /** Chance that one phantom-spawner check passes the rest test, before difficulty, sky and height. */
    static double restChance(int timeSinceRest) {
        return timeSinceRest <= INSOMNIA ? 0 : (timeSinceRest - INSOMNIA) / (double) timeSinceRest;
    }

    static String daysAwake(int timeSinceRest) {
        return String.format(Locale.ROOT, "%.1f", Math.max(0, timeSinceRest) / (double) DAY);
    }

    /** Ordinary drops are one night's work. Phantoms may need three sleepless days and then some luck. */
    static int nights(Source source) { return source.insomnia() ? 6 : 1; }

    /** "3/4 bones", or with a single pickup's overshoot reported as it is. */
    static String progress(int held, int goal, Source source) {
        String text = held + "/" + goal + " " + source.label(goal);
        return held > goal ? text + " (the last pickup overshot)" : text;
    }

    /**
     * Counts the nights an order has seen. A night begins at dusk and has ended once dawn follows it.
     * Works with clock jumps in either direction because it only compares successive observations.
     */
    static final class Nights {
        private boolean seen;
        private boolean dark;
        private int begun;
        private int ended;

        /** Returns true on the observation that ends a night. */
        boolean observe(long clock) {
            boolean now = night(clock);
            boolean dawn = false;
            if (!seen) {
                seen = true;
                if (now) begun = 1;
            } else if (now && !dark) {
                begun++;
            } else if (!now && dark) {
                ended++;
                dawn = true;
            }
            dark = now;
            return dawn;
        }

        boolean dark() { return dark; }
        /** Nights that have started while this order was active, including the current one. */
        int begun() { return begun; }
        int ended() { return ended; }
    }
}
