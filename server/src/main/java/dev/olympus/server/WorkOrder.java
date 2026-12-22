package dev.olympus.server;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Complete sentences only. No player text becomes a command, a coordinate or a recipe. */
enum WorkOrder {
    BED("Craft a bed", "Check matching wool and planks", "Prepare the materials", "Craft and verify the bed"),
    IRON_PICKAXE("Make an iron pickaxe", "Mine and smelt three ingots", "Return and prepare handles", "Craft the pick"),
    DIAMONDS("Mine diamonds", "Make wooden, stone and iron picks", "Stair down to diamond level",
            "Strip mine and collect the diamonds", "Climb back up the stairs"),
    WATER("Fetch water", "Prepare a bucket", "Collect source water"),
    WATER_CHEST("Deliver a water bucket", "Prepare supplies", "Collect water", "Stock a single chest"),
    SORT("Sort carried items", "Group ordinary stacks", "Verify the inventory"),
    SORT_CHEST("Sort the delivery chest", "Check the crew chest", "Group and verify stacks"),
    FISH("Go fishing", "Prepare the rod", "Cast and watch the float", "Reel in the catch"),
    TAME("Tame an animal", "Select bait", "Approach a wild animal", "Feed and verify trust"),
    TAME_CAT("Tame a cat", "Find fresh fish", "Let the cat approach", "Offer fish and verify trust"),
    TAME_WOLF("Tame a wolf", "Find bones", "Approach a wild wolf", "Offer bones and verify trust"),
    TAME_PARROT("Tame a parrot", "Find seeds", "Approach a wild parrot", "Offer seeds and verify trust"),
    REDSTONE("Build an automatic smelter", "Survey and count stock", "Wire the output gauge", "Install furnace and hoppers"),
    MOB_FARM("Build a mob farm", "Survey and count stock", "Install the collector", "Build trap and lure"),
    GOLD_FARM("Build a gold farm", "Survey and count stock", "Install the collector", "Build trap and lure"),
    NETHER("Go to the Nether", "Find a lit portal or pack for a new one", "Get obsidian and build it", "Walk through the portal"),
    OVERWORLD("Return to the Overworld", "Find the portal", "Walk through the portal", "Check arrival"),
    BARTER("Barter with a piglin", "Wear gold armor", "Offer a gold ingot", "Collect the barter"),
    NETHERITE("Get a netherite ingot", "Mine ancient debris", "Prepare gold and smelt", "Craft the ingot"),
    MENDING("Buy a Mending book", "Find or recruit a librarian", "Inspect offers", "Buy the book"),
    TRADING_HALL("Build a trading hall", "Prepare materials", "Build stalls", "Finish workstations"),
    BEACON("Get a beacon", "Check star and obsidian", "Prepare glass", "Craft the beacon"),
    END_GATEWAY("Go through an End gateway", "Find a visible gateway", "Climb level with it", "Throw a pearl in",
            "Arrive on the other side"),
    END_CITY("Raid an End city for an elytra", "Cut End stone to bridge with", "Find the ship by sight",
            "Bridge across the void", "Breach the hold and fight", "Take the elytra and loot", "Walk back to the gateway"),
    END_EXIT("Leave the End", "Find the exit portal", "Walk to the fountain", "Step in and respawn at home"),
    NETHER_PORTAL("Build a Nether portal", "Pack a diamond pick, a bucket and iron",
            "Find lava, water and flint, then build the frame", "Light the portal"),
    BLAZE_RODS("Fetch blaze rods", "Wear gold and ready the shield", "Walk through the portal",
            "Find a fortress by sight", "Fight blazes for rods", "Walk the trail home"),
    ENDER_PEARLS("Hunt endermen for pearls", "Roof a stance and wait for dark", "Provoke and fight from cover",
            "Collect the pearls"),
    EYES_OF_ENDER("Craft eyes of ender", "Grind blaze rods to powder", "Craft the eyes", "Check the count"),
    STRONGHOLD("Find the stronghold", "Measure two eye bearings", "Walk to their intersection", "Dig a safe stair",
            "Explore to the portal room"),
    END_PORTAL("Light the End portal", "Count the frames with eyes", "Fill every empty frame", "Check that it is lit"),
    ENTER_END("Go to the End", "Gather blaze rods and pearls", "Craft eyes of ender", "Find the stronghold",
            "Light the portal and step in"),
    END_CRYSTALS("Shoot exposed End crystals", "Check sight lines and blast clearance", "Draw the bow",
            "Watch for the crystal to break"),
    // Enchanting and brewing (ADR 0030). Each potion is its own job so that no argument travels with the id.
    ENCHANTING_TABLE("Set up an enchanting table", "Check the book, diamonds and obsidian", "Craft the table",
            "Place it and its bookshelves"),
    ENCHANT("Enchant a weapon, tool or armor", "Choose the best plain piece", "Take worn armor off",
            "Pay lapis and levels at the table", "Wear it again"),
    BREW_FIRE_RESISTANCE("Brew fire resistance", Steps.BREW),
    BREW_LONG_FIRE_RESISTANCE("Brew long fire resistance", Steps.BREW),
    BREW_HEALING("Brew healing", Steps.BREW),
    BREW_STRONG_HEALING("Brew strong healing", Steps.BREW),
    BREW_STRENGTH("Brew strength", Steps.BREW),
    BREW_LONG_STRENGTH("Brew long strength", Steps.BREW),
    BREW_STRONG_STRENGTH("Brew strong strength", Steps.BREW);

    private static final class Steps {
        static final String[] BREW = {"Check ingredients and craft what is missing", "Fill bottles and set up the stand",
                "Brew and collect"};
    }

    final String title;
    final List<String> steps;

    WorkOrder(String title, String... steps) {
        this.title = title;
        this.steps = List.of(steps);
    }

    String id() { return name().toLowerCase(Locale.ROOT); }
    static List<String> ids() { return Arrays.stream(values()).map(WorkOrder::id).toList(); }

    static WorkOrder named(String name) {
        for (var order : values()) if (order.id().equals(name)) return order;
        throw new IllegalArgumentException("Unknown survival job");
    }

    private static final Pattern PREFIX = Pattern.compile(
            "^(?:please )?(?:(?:can|could|would|will) (?:you|someone|somebody|anyone|one of you) )?(?:please )?(?:go )?");
    private static final Pattern WATER_REQUEST = Pattern.compile(
            "(?:get|fetch|bring|make|craft|collect) (?:me |us )?(?:a |one |the )?(?:water bucket|bucket of water)"
                    + "((?: and)? (?:(?:put|place|store|leave|drop|deposit) (?:it )?)?(?:in|into|inside) (?:a |the |our )?chest)?");

    private static final Pattern NETHER_REQUEST = Pattern.compile(
            "(?:let'?s (?:all )?(?:go |head |travel )?)?(?:(?:travel|head|come|run|get|move|jump|walk|hop|come with me) )?(?:in)?to the nether"
                    + "(?: with (?:me|us)| together| now)?"
                    + "|(?:take|bring|lead|guide|get) (?:me|us) (?:in)?to the nether"
                    + "|(?:enter|explore|visit) the nether(?: with (?:me|us))?"
                    + "|(?:go |walk |step |come )?(?:through|into|in|use) the (?:nether )?portal(?: with (?:me|us))?");
    private static final Pattern NETHER_EXIT = Pattern.compile(
            "(?:come |get |head )?(?:back|home) (?:from|out of) the nether|(?:leave|exit) the nether|(?:come|get) out of the nether"
                    + "|(?:come |head |return )?(?:back )?(?:home )?to the overworld|return (?:home )?from the nether");

    private static final Pattern RODS = Pattern.compile(
            "(?:get|fetch|bring|collect|gather|farm|hunt) (?:me |us )?(?:some |the )?(?:([1-9][0-9]?) )?blaze rods?");
    private static final Pattern PEARLS = Pattern.compile(
            "(?:get|hunt|collect|gather|farm|bring|fetch) (?:me |us )?(?:some |(\\d{1,2}) )?ender ?pearls?(?: for (?:me|us))?"
                    + "|(?:hunt|kill|fight) (?:some )?endermen(?: for (?:ender ?)?pearls)?");
    private static final Pattern EYES = Pattern.compile(
            "(?:craft|make) (?:me |us )?(?:some |an? |(\\d{1,2}) )?(?:eyes? of ender|ender eyes?)(?: for (?:me|us))?");

    private static final Pattern BREW = Pattern.compile(
            "(?:brew|make) (?:me |us )?(?:an? |one |some |the |three )?(?:(long|extended|strong) )?(?:potions? of )?"
                    + "(?:(long|extended|strong) )?(fire resistance|healing|strength)(?: (ii|2))?(?: potions?)?(?: for (?:me|us))?");
    private static final Pattern ENCHANTING_TABLE_REQUEST = Pattern.compile(
            "(?:make|craft|build|set up|place) (?:me |us )?(?:an |a |the )?(?:enchanting|enchantment) table(?: for (?:me|us))?");
    private static final Pattern ENCHANT_REQUEST = Pattern.compile(
            "enchant(?: (?:something|your (?:best )?(?:gear|equipment|kit)))?");

    /** The brewing job for a phrase such as "brew a long fire resistance potion", or null. Invalid pairs are refused. */
    private static WorkOrder brew(String s) {
        var match = BREW.matcher(s);
        if (!match.matches() || match.group(1) != null && match.group(2) != null) return null;
        String word = match.group(1) != null ? match.group(1) : match.group(2);
        if (match.group(4) != null) {
            if (word != null) return null;
            word = "strong";
        }
        String modifier = word == null ? "" : word.equals("strong") ? "strong_" : "long_";
        String id = "brew_" + modifier + match.group(3).replace(' ', '_');
        for (var order : values()) if (order.id().equals(id)) return order;
        return null;
    }

    private static String normalize(String line) {
        if (line == null || line.length() > 160 || line.indexOf('\n') >= 0) return null;
        String s = line.strip().toLowerCase(Locale.ROOT).replaceAll(" +", " ")
                .replaceFirst("[?!.]+$", "").replaceFirst(",? please$", "");
        return PREFIX.matcher(s).replaceFirst("");
    }

    /** The count in a blaze rod request, the default when none is named, or null for any other line. */
    static Integer rods(String line) {
        String s = normalize(line);
        if (s == null) return null;
        var rods = RODS.matcher(s);
        if (!rods.matches()) return null;
        if (rods.group(1) == null) return NetherRules.DEFAULT_RODS;
        int count = Integer.parseInt(rods.group(1));
        return count >= 1 && count <= NetherRules.MAX_RODS ? count : null;
    }

    /** The number in a counted request such as "get 12 ender pearls", or 0 for the job's default. */
    static int count(String line) {
        String s = normalize(line);
        if (s == null) return 0;
        for (var pattern : new Pattern[]{PEARLS, EYES}) {
            var match = pattern.matcher(s);
            if (match.matches() && match.group(1) != null) return Math.min(64, Integer.parseInt(match.group(1)));
        }
        return 0;
    }

    static WorkOrder parse(String line) {
        String s = normalize(line);
        if (s == null) return null;
        if (rods(line) != null) return BLAZE_RODS;
        if (NETHER_EXIT.matcher(s).matches()) return OVERWORLD;
        if (NETHER_REQUEST.matcher(s).matches()) return NETHER;
        if (s.matches("(?:build|make|light|craft|set up|put up|construct) (?:me |us )?(?:a |an |the |another |our )?(?:new )?(?:nether )?portal"
                + "(?: to the nether)?(?: for (?:me|us))?(?: (?:here|over here|right here|nearby|near (?:me|us|here|the house|home|base|the base)))?"))
            return NETHER_PORTAL;
        if (PEARLS.matcher(s).matches()) return ENDER_PEARLS;
        if (EYES.matcher(s).matches()) return EYES_OF_ENDER;
        if (s.matches("(?:find|locate|look for|search for) (?:me |us )?(?:the |a |an )?(?:stronghold|end portal)")) return STRONGHOLD;
        if (s.matches("(?:light|fill|activate|open|power) (?:the |an |a )?end portal")) return END_PORTAL;
        // The prefix already dropped a leading "go".
        if (s.matches("(?:(?:travel|head|jump) )?(?:in)?to the end|enter the end|through the end portal")) return ENTER_END;
        if (s.matches("(?:shoot|destroy|break|take out) (?:the |any |some )?(?:visible |exposed )?(?:end|ender|dragon) crystals?"))
            return END_CRYSTALS;
        if (BREW.matcher(s).matches()) return brew(s);
        if (ENCHANTING_TABLE_REQUEST.matcher(s).matches()) return ENCHANTING_TABLE;
        if (ENCHANT_REQUEST.matcher(s).matches()) return ENCHANT;
        if (s.matches("(?:craft|make) (?:me |us )?(?:a |one |the )?bed(?: for (?:me|us))?")) return BED;
        if (s.matches("(?:craft|make|get|forge) (?:me |us )?(?:an? |one |the )?iron (?:pickaxe|pick)")) return IRON_PICKAXE;
        // Mining verbs only. "Give me / get me / find / collect 3 diamonds" is a hand-over to the speaker
        // (SupplyRequest), which mines through this job when nobody carries enough and then delivers.
        if (s.matches("(?:mine|dig up|dig for|go mine|go dig for|go mining for) (?:me |us )?"
                + "(?:some |a few |[1-9][0-9]? )?diamonds?(?: for (?:me|us))?")
                || s.matches("(?:go )?(?:diamond mining|mining for diamonds|look for diamonds|search for diamonds)")) return DIAMONDS;
        var water = WATER_REQUEST.matcher(s);
        if (water.matches()) return water.group(1) == null ? WATER : WATER_CHEST;
        if (s.matches("(?:make|build|construct|set up) (?:me |us )?(?:a |an |the )?(?:(?:automatic|automated|auto) )?gold farm")) return GOLD_FARM;
        if (s.matches("(?:make|build|construct|set up) (?:a |an |the )?(?:automatic |auto |hostile )?mob farm")) return MOB_FARM;
        if (s.matches("(?:make|build|construct|set up) (?:a |the )?(?:complex )?redstone (?:machine|contraption)")) return REDSTONE;
        if (s.matches("(?:make|build|construct|set up) (?:a |the )?(?:villager )?trading hall")) return TRADING_HALL;
        if (s.matches("(?:get|make|craft|bring|fetch) (?:me |us )?(?:a |one |the )?netherite ingot")) return NETHERITE;
        if (s.matches("(?:get|make|craft|build|bring|fetch) (?:me |us )?(?:a |one |the )?beacon")) return BEACON;
        if (s.matches("(?:get|find|make|set up) (?:me |us )?(?:a |the )?mending (?:villager|librarian|trade)")) return MENDING;
        if (s.matches("(?:trade|barter) with (?:a |the )?piglins?")) return BARTER;
        if (s.matches("(?:get|find|bring|fetch) (?:me |us )?(?:an? |the )?elytra(?: from (?:an? |the )?end (?:city|ship))?")
                || s.matches("(?:raid|loot) (?:an? |the )?end (?:city|ship)")) return END_CITY;
        if (s.matches("(?:build|make|set up) (?:a |an )?(?:automatic |auto[- ]?|automated )smelter")) return REDSTONE;
        return switch (s) {
            case "return through the portal" -> OVERWORLD;
            case "fish", "fishing", "catch fish", "catch a fish", "catch some fish" -> FISH;
            case "sort items", "sort your items", "sort your inventory", "organize your inventory", "sort inventory" -> SORT;
            case "sort the chest", "sort the delivery chest", "sort chest", "sort the items in the chest" -> SORT_CHEST;
            case "tame an animal", "tame a pet" -> TAME;
            case "tame a wolf", "tame a dog" -> TAME_WOLF;
            case "tame a cat" -> TAME_CAT;
            case "tame a parrot" -> TAME_PARROT;
            default -> null;
        };
    }
}
