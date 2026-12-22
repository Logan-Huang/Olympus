package dev.olympus.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Maps the words a player types for an item to one known plain item id. Pure and closed: only ids from the crafting,
 * transfer and procurement tables can come out, never text from the message. Generic requests use three ids that no
 * real item has: {@link #LOGS} (logs of whatever species is nearest), {@link #PLANKS} and {@link #FOOD}.
 */
final class ItemNames {
    private ItemNames() {}

    static final String LOGS = "logs";
    static final String PLANKS = "planks";
    static final String FOOD = "food";

    /** {@code typo} is the phrase as heard when a close spelling was accepted, otherwise null. */
    record Match(String id, String typo, boolean plural) {}

    private static final List<String> SPECIES = List.of("oak", "spruce", "birch", "jungle", "acacia",
            "dark_oak", "mangrove", "cherry", "pale_oak");
    private static final List<String> TIERS = List.of("wooden", "stone", "copper", "iron", "golden", "diamond", "netherite");
    private static final List<String> TOOLS = List.of("pickaxe", "axe", "shovel", "hoe", "sword");
    private static final List<String> ARMOR = List.of("helmet", "chestplate", "leggings", "boots");
    static final Set<String> EDIBLE = Set.of("bread", "apple", "baked_potato", "carrot", "cooked_beef", "cooked_porkchop",
            "cooked_chicken", "cooked_mutton", "cooked_cod", "cooked_salmon", "cooked_rabbit", "golden_carrot",
            "sweet_berries", "melon_slice", "pumpkin_pie", "cookie", "mushroom_stew", "beetroot_soup");
    private static final Map<String, String> NAMES = new LinkedHashMap<>();

    static {
        // Generic wood. "Wood" means logs of whatever species the crew finds first.
        for (var word : List.of("wood", "woods", "log", "logs", "timber", "trunk", "trunks", "tree", "trees",
                "wood log", "wood logs", "wooden log", "wooden logs", "tree log", "tree logs"))
            NAMES.put(word, LOGS);
        for (var word : List.of("plank", "planks", "wood plank", "wood planks", "wooden plank", "wooden planks",
                "board", "boards", "wood board", "wood boards", "wooden boards", "lumber"))
            NAMES.put(word, PLANKS);
        for (var word : List.of("food", "foods", "something to eat", "snack", "snacks", "meal", "meals"))
            NAMES.put(word, FOOD);
        for (var species : SPECIES) {
            String name = species.replace('_', ' ');
            for (var log : List.of(" log", " logs", " wood", " woods", " tree", " trees", " trunk", " trunks"))
                NAMES.put(name + log, species + "_log");
            for (var plank : List.of(" plank", " planks", " board", " boards", " wood planks", " wood plank"))
                NAMES.put(name + plank, species + "_planks");
        }
        alias("stick", "stick", "sticks", "wooden stick", "wooden sticks", "wood stick", "wood sticks");
        alias("cobblestone", "cobblestone", "cobble", "cobbles", "cobble stone", "cobblestones", "rock", "rocks");
        alias("stone", "stone", "stones", "smooth stone block");
        alias("cobbled_deepslate", "cobbled deepslate", "deepslate cobble", "deepslate cobblestone");
        alias("iron_ingot", "iron", "iron ingot", "iron ingots", "ingot", "ingots", "iron bar");
        alias("raw_iron", "raw iron", "iron ore", "iron ores");
        alias("gold_ingot", "gold", "gold ingot", "gold ingots", "golden ingot");
        alias("raw_gold", "raw gold", "gold ore", "gold ores");
        alias("copper_ingot", "copper", "copper ingot", "copper ingots");
        alias("raw_copper", "raw copper", "copper ore", "copper ores");
        alias("coal", "coal", "coals", "coal ore", "coal ores", "coal lump", "coal lumps");
        alias("charcoal", "charcoal", "charcoals");
        alias("diamond", "diamond", "diamonds", "diamond ore", "diamond ores", "dia", "dias", "gem", "gems");
        alias("emerald", "emerald", "emeralds");
        alias("redstone", "redstone", "redstone dust", "red stone");
        alias("lapis_lazuli", "lapis", "lapis lazuli");
        alias("torch", "torch", "torches", "light", "lights");
        alias("crafting_table", "crafting table", "crafting tables", "craft table", "crafting bench", "workbench",
                "work bench", "workbenches", "table", "bench");
        alias("furnace", "furnace", "furnaces", "oven", "smelter");
        alias("chest", "chest", "chests");
        alias("ladder", "ladder", "ladders");
        alias("bucket", "bucket", "buckets", "empty bucket");
        alias("water_bucket", "water bucket", "bucket of water");
        alias("shears", "shears", "shear", "scissors");
        alias("shield", "shield", "shields");
        alias("bow", "bow", "bows");
        alias("arrow", "arrow", "arrows");
        alias("fishing_rod", "fishing rod", "fishing rods", "rod", "fishing pole");
        alias("flint_and_steel", "flint and steel", "lighter");
        alias("bread", "bread", "breads", "loaf", "loaves", "loaf of bread");
        alias("apple", "apple", "apples");
        alias("cooked_beef", "steak", "steaks", "cooked beef", "beef");
        alias("cooked_porkchop", "cooked porkchop", "cooked pork chop", "porkchop", "pork chop", "pork", "bacon");
        alias("cooked_chicken", "cooked chicken", "chicken");
        alias("cooked_mutton", "cooked mutton", "mutton");
        alias("glass", "glass", "glass block", "glass blocks");
        alias("sand", "sand");
        alias("dirt", "dirt", "dirt block", "dirt blocks");
        alias("string", "string", "strings");
        alias("bone", "bone", "bones");
        alias("feather", "feather", "feathers");
        alias("flint", "flint");
        alias("paper", "paper");
        alias("book", "book", "books");
        alias("white_wool", "wool", "white wool");
        alias("white_bed", "bed", "beds", "white bed");
        alias("bowl", "bowl", "bowls");
        alias("campfire", "campfire", "camp fire");
        alias("gunpowder", "gunpowder", "gun powder");
        alias("ender_pearl", "ender pearl", "ender pearls", "enderpearl", "enderpearls", "pearl", "pearls");
        alias("blaze_rod", "blaze rod", "blaze rods", "blazerod", "blazerods");
        alias("ender_eye", "eye of ender", "eyes of ender", "ender eye", "ender eyes");
        for (var tier : TIERS) {
            var words = new ArrayList<String>(List.of(tier.replace('_', ' ')));
            if (tier.equals("wooden")) words.add("wood");
            if (tier.equals("golden")) words.add("gold");
            for (var word : words) {
                for (var tool : TOOLS) {
                    String id = tier + "_" + tool;
                    var nouns = switch (tool) {
                        case "pickaxe" -> List.of("pickaxe", "pick axe", "pick", "pickax", "pickaxes", "picks");
                        case "axe" -> List.of("axe", "hatchet", "axes");
                        case "shovel" -> List.of("shovel", "spade", "shovels");
                        default -> List.of(tool, tool + "s");
                    };
                    for (var noun : nouns) NAMES.put(word + " " + noun, id);
                }
                if (tier.equals("wooden") || tier.equals("stone")) continue;
                for (var piece : ARMOR) {
                    String id = (tier.equals("golden") ? "golden" : tier) + "_" + piece;
                    NAMES.put(word + " " + piece, id);
                    if (piece.equals("chestplate")) NAMES.put(word + " chest plate", id);
                    if (!piece.endsWith("s")) NAMES.put(word + " " + piece + "s", id);
                }
            }
        }
    }

    static {
        // A tool without a tier is the plain early-game one a teammate would hand over: stone.
        for (var tool : TOOLS) {
            var nouns = switch (tool) {
                case "pickaxe" -> List.of("pickaxe", "pick axe", "pick", "pickax", "pickaxes", "picks");
                case "axe" -> List.of("axe", "hatchet", "axes");
                case "shovel" -> List.of("shovel", "spade", "shovels");
                default -> List.of(tool, tool + "s");
            };
            for (var noun : nouns) NAMES.putIfAbsent(noun, "stone_" + tool);
        }
    }

    private static void alias(String id, String... words) {
        for (var word : words) NAMES.put(word, id);
    }

    /** Every phrase this resolver accepts, for tests and the help reply. */
    static Set<String> phrases() { return NAMES.keySet(); }

    private static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("a", 1), Map.entry("an", 1), Map.entry("one", 1), Map.entry("single", 1), Map.entry("two", 2),
            Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7),
            Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11),
            Map.entry("twelve", 12), Map.entry("thirteen", 13), Map.entry("fourteen", 14), Map.entry("fifteen", 15),
            Map.entry("sixteen", 16), Map.entry("seventeen", 17), Map.entry("eighteen", 18), Map.entry("nineteen", 19),
            Map.entry("twenty", 20), Map.entry("thirty", 30), Map.entry("forty", 40), Map.entry("fifty", 50),
            Map.entry("sixty", 60), Map.entry("dozen", 12), Map.entry("couple", 2), Map.entry("pair", 2),
            Map.entry("few", 3));

    /** A number written in digits or plain English words up to 9999. Null when it is not a number. */
    static Integer number(String raw) {
        String text = raw.strip().toLowerCase(Locale.ROOT).replace('-', ' ').replaceAll(" +", " ");
        if (text.matches("[0-9]{1,4}")) return Integer.parseInt(text);
        if (text.startsWith("a ")) text = text.substring(2);
        var direct = NUMBERS.get(text);
        if (direct != null) return direct;
        var parts = text.split(" ");
        if (parts.length == 2) {
            var tens = NUMBERS.get(parts[0]);
            var ones = NUMBERS.get(parts[1]);
            if (tens != null && ones != null && tens >= 20 && tens % 10 == 0 && ones >= 1 && ones <= 9) return tens + ones;
        }
        return null;
    }

    /** The default batch for a request that names an item without a count, such as "get me wood". */
    static int some(String id, boolean plural) {
        if (!plural || unstackable(id)) return 1;
        return switch (id) {
            case LOGS -> 16;
            case PLANKS -> 32;
            case "cobblestone", "stone", "cobbled_deepslate", "dirt", "sand" -> 32;
            case "stick", "torch", "arrow" -> 16;
            case "diamond" -> 3;
            case "emerald" -> 1;
            case "iron_ingot", "raw_iron", "gold_ingot", "raw_gold", "copper_ingot", "raw_copper" -> 3;
            case FOOD -> 8;
            default -> id.endsWith("_log") ? 16 : id.endsWith("_planks") ? 32 : 8;
        };
    }

    static boolean unstackable(String id) {
        return FieldTools.tier(id) > 0 || id.endsWith("_sword") || id.endsWith("_shovel") || id.endsWith("_hoe")
                || ARMOR.stream().anyMatch(id::endsWith) || id.endsWith("_bed") || Set.of("bucket", "water_bucket",
                "shears", "shield", "bow", "fishing_rod", "flint_and_steel").contains(id);
    }

    /** "oak planks", "1 diamond", "16 logs", "food". */
    static String label(String id, int count) {
        String name = switch (id) {
            case LOGS -> "logs";
            case PLANKS -> "planks";
            case FOOD -> "food";
            default -> id.replace('_', ' ');
        };
        if (count == 1 && name.equals("logs")) return "log";
        if (count == 1 && name.equals("planks")) return "plank";
        if (count == 1 || isMass(id) && !id.endsWith("_ingot") || name.endsWith("s") || id.endsWith("_planks")
                || UNCOUNTED.contains(id)) return name;
        return name.endsWith("ch") || name.endsWith("sh") || name.endsWith("x") ? name + "es" : name + "s";
    }

    /** Names that read the same for any amount. */
    private static final Set<String> UNCOUNTED = Set.of("flint", "paper", "white_wool", "cobbled_deepslate", "flint_and_steel",
            "raw_iron", "raw_gold", "raw_copper",
            "cooked_beef", "cooked_porkchop", "cooked_chicken", "cooked_mutton", "cooked_cod", "cooked_salmon", "cooked_rabbit");

    /** Resolve a cleaned item phrase. Exact names win, then a plural form, then one unique close spelling. */
    static Match resolve(String phrase) {
        if (phrase == null) return null;
        String text = phrase.strip().toLowerCase(Locale.ROOT).replace('’', '\'').replace('-', ' ').replace('_', ' ')
                .replaceAll(" +", " ").replaceFirst("^(?:some|any|a few|a couple of|a couple|a|an|the|your|our|my|more|of) ", "")
                .replaceFirst("^(?:new|fresh|spare|extra|good|nice|decent) ", "")
                .replaceFirst(" (?:please|pls|plz|now|asap|for me|for us|too)$", "");
        if (text.isEmpty() || text.length() > 48) return null;
        var exact = NAMES.get(text);
        // "Birch wood" is a mass noun like "wood": a batch, not one log.
        boolean plural = text.endsWith("s") && !text.endsWith("ss") || isMass(exact) || text.endsWith(" wood");
        if (exact != null) return new Match(exact, null, plural);
        for (var single : singulars(text)) {
            var id = NAMES.get(single);
            if (id != null) return new Match(id, null, true);
        }
        // A set is not a misspelled item: "iron tools" once brought iron boots and "iron gear" iron ingots.
        if (COLLECTIVE.contains(text.substring(text.lastIndexOf(' ') + 1))) return null;
        // A single close spelling. Short words must match exactly, so "axe" is never read as "ax" + noise.
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        boolean tie = false;
        for (var name : NAMES.keySet()) {
            if (Math.abs(name.length() - text.length()) > 2) continue;
            int limit = text.length() >= 9 ? 2 : text.length() >= 5 ? 1 : 0;
            int d = distance(text, name, limit);
            if (d > limit) continue;
            if (d < bestDistance) {
                bestDistance = d;
                best = name;
                tie = false;
            } else if (d == bestDistance && !NAMES.get(name).equals(NAMES.get(best))) tie = true;
        }
        if (best == null || tie) return null;
        var id = NAMES.get(best);
        return new Match(id, text, best.endsWith("s") || text.endsWith("s") && !text.endsWith("ss") || isMass(id));
    }

    private static final Set<String> COLLECTIVE = Set.of("tool", "tools", "gear", "armor", "armour", "kit", "set", "sets",
            "stuff", "equipment", "weapon", "weapons");

    private static boolean isMass(String id) {
        return id != null && (id.equals(LOGS) || id.equals(PLANKS) || id.equals(FOOD) || id.equals("cobblestone")
                || id.equals("stone") || id.equals("coal") || id.equals("charcoal") || id.equals("iron_ingot")
                || id.equals("gold_ingot") || id.equals("copper_ingot") || id.equals("dirt") || id.equals("sand")
                || id.equals("redstone") || id.equals("lapis_lazuli") || id.equals("glass") || id.equals("bread")
                || id.equals("string") || id.equals("gunpowder"));
    }

    private static List<String> singulars(String text) {
        var forms = new ArrayList<String>();
        if (text.endsWith("ies")) forms.add(text.substring(0, text.length() - 3) + "y");
        if (text.endsWith("es")) forms.add(text.substring(0, text.length() - 2));
        if (text.endsWith("s")) forms.add(text.substring(0, text.length() - 1));
        return forms;
    }

    /** Optimal string alignment distance, abandoned early above {@code limit}. */
    static int distance(String a, String b, int limit) {
        int n = a.length(), m = b.length();
        if (Math.abs(n - m) > limit) return limit + 1;
        int[][] d = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) d[i][0] = i;
        for (int j = 0; j <= m; j++) d[0][j] = j;
        for (int i = 1; i <= n; i++) {
            int row = Integer.MAX_VALUE;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int v = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1))
                    v = Math.min(v, d[i - 2][j - 2] + 1);
                d[i][j] = v;
                row = Math.min(row, v);
            }
            if (row > limit) return limit + 1;
        }
        return d[n][m];
    }
}
