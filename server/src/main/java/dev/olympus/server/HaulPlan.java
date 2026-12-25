package dev.olympus.server;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Who goes to the Nether for a building site, and with what on the list. Pure arithmetic over what is still missing, so the
 * same bill gives the same trips after a restart.
 */
final class HaulPlan {
    /** Ticks of gathering one traveller is sent for, about ten minutes of play. Every trip has to end, also a rich one. */
    static final int WORK = 12_000;
    static final int STACK = 64;
    /** Slots left alone for food, tools and whatever is picked up on the way. */
    static final int SPARE = 4;

    /** Every raw item a trip can bring today. Nether wart grows in fortresses only, which no supply trip looks for yet. */
    static final Set<String> RAW = Set.of("quartz", "gold_nugget", "netherrack", "blackstone", "basalt", "magma_block", "soul_sand", "soul_soil",
            "glowstone_dust", "shroomlight", "crimson_stem", "warped_stem", "nether_wart_block", "warped_wart_block", "crimson_fungus", "warped_fungus");

    /**
     * Whether trips also bring what somebody over there may have built a wall from. Off until a scene has shown that they never
     * touch one. Ores and wild fungi are nobody's wall, so they are always fetched.
     */
    static final String WALLS = "olympus.netherBuildingBlocks";
    private static final Set<String> WILD = Set.of("quartz", "gold_nugget", "crimson_fungus", "warped_fungus");
    static final String LEFT = "residents do not fetch it from the Nether yet";

    private HaulPlan() {}

    /** Somebody may be sent for it. */
    static boolean fetched(String raw) { return fetched(raw, Boolean.getBoolean(WALLS)); }
    static boolean fetched(String raw, boolean walls) { return WILD.contains(raw) || walls && known(raw); }

    static boolean known(String raw) { return ticks(raw) > 0; }

    /** Ticks one item takes somebody with an iron pickaxe, walking and looking included. Every source has to be named here. */
    static int pace(String raw) {
        int ticks = ticks(raw);
        if (ticks <= 0) throw new IllegalArgumentException("No Nether source of " + raw);
        return ticks;
    }

    private static int ticks(String raw) {
        return switch (raw) {
            case "netherrack", "nether_wart_block", "warped_wart_block" -> 7;
            case "blackstone", "basalt", "soul_sand", "soul_soil" -> 10;
            case "crimson_stem", "warped_stem", "magma_block" -> 16;
            case "glowstone_dust", "nether_wart" -> 20;
            case "gold_nugget" -> 80;
            case "quartz" -> 330;
            case "shroomlight", "crimson_fungus", "warped_fungus" -> 60;
            default -> 0;
        };
    }

    /** Uses of a pickaxe a load takes. Most of them go into the rock around a vein: measured, 6 to 57 for each quartz. */
    static int uses(Map<String, Integer> load) {
        double uses = 0;
        for (var e : load.entrySet()) uses += e.getValue() * switch (e.getKey()) {
            case "quartz" -> 15.0;
            case "gold_nugget" -> 2.0;
            case "netherrack", "blackstone", "basalt", "magma_block" -> 1.0;
            default -> 0.0;
        };
        return (int) Math.ceil(uses);
    }

    static long work(Map<String, Integer> load) {
        long ticks = 0;
        for (var e : load.entrySet()) ticks += (long) pace(e.getKey()) * e.getValue();
        return ticks;
    }

    static int slots(Map<String, Integer> load) {
        int slots = 0;
        for (int n : load.values()) slots += Math.ceilDiv(n, STACK);
        return slots;
    }

    /** How many may be away at once: as many as the work fills, and never more than half of the crew. The rest keeps building. */
    static int travellers(Map<String, Integer> need, int crew) {
        long trips = Math.ceilDiv(work(need), (long) WORK);
        return (int) Math.clamp(trips, 1, Math.max(1, crew / 2));
    }

    /**
     * The next traveller's list, or an empty one when nobody has to go.
     * @param need raw materials the site lacks, before anybody's load on the way
     * @param out what each traveller already away was sent for
     * @param free empty slots in this traveller's pack
     */
    static Map<String, Integer> next(Map<String, Integer> need, Collection<Map<String, Integer>> out, int crew, int free) {
        var missing = new TreeMap<String, Integer>();
        for (var e : need.entrySet()) if (e.getValue() > 0) missing.put(e.getKey(), e.getValue());
        if (missing.isEmpty()) return missing;
        int places = travellers(missing, crew) - out.size();
        for (var load : out) for (var e : load.entrySet()) missing.computeIfPresent(e.getKey(), (k, n) -> n > e.getValue() ? n - e.getValue() : null);
        if (places <= 0 || missing.isEmpty()) return Map.of();
        // Everybody still to leave takes the same part of every material, so one lost traveller does not lose all of one.
        double part = Math.min(1.0 / places, WORK / (double) work(missing));
        var load = new TreeMap<String, Integer>();
        for (var e : missing.entrySet()) load.put(e.getKey(), Math.min(e.getValue(), Math.max(1, (int) Math.ceil(e.getValue() * part))));
        int room = Math.max(1, free - SPARE);
        while (slots(load) > room) {
            // Take a slot from whatever fills most of them. The last stack of a material goes only when nothing else is left to cut.
            var most = load.entrySet().stream().max(java.util.Comparator.comparingInt(Map.Entry::getValue)).orElseThrow();
            int less = (Math.ceilDiv(most.getValue(), STACK) - 1) * STACK;
            if (less > 0) most.setValue(less);
            else load.remove(most.getKey());
        }
        return load;
    }
}
