package dev.olympus.server;

import java.util.Set;

/** Budget one piece at a time, using the most protective affordable slot first. */
final class ArmorPlan {
    private ArmorPlan() {}

    enum Part {
        CHEST("chestplate", 8), LEGS("leggings", 7), HEAD("helmet", 5), FEET("boots", 4);
        final String suffix;
        final int cost;
        Part(String suffix, int cost) {
            this.suffix = suffix;
            this.cost = cost;
        }
    }

    record Order(String recipe, String heat, int ore, int sticks) {}

    static int cost(Set<Part> slots, int supply) {
        for (var part : Part.values())
            if (slots.contains(part) && part.cost <= supply) return part.cost;
        return 0;
    }

    /** Complete a single recipe without funding a pick on its own, or
     * topping up a wearer who can already make a piece. */
    static int contribution(Set<Part> slots, int held, int spare, int reserved) {
        if (cost(slots, held - reserved) != 0) return 0;
        int price = cost(slots, held + spare - reserved);
        return price == 0 ? 0 : price + reserved - held;
    }

    // FieldKit spends three gems first if this worker is about to resume
    // mining. Don't turn another resident's last boots into a pick and change.
    static StockRun.Need diamonds(Set<Part> slots, int held, int credit, boolean needsPick) {
        int n = contribution(slots, held, credit, needsPick ? 3 : 0);
        return n > 0 ? new StockRun.Need(0, 0, "diamond", n) : null;
    }

    /** Ingots a miner takes up to the builders. Two shields are worth the climb, or the last one that is missing. */
    static int shields(int unguarded, int iron) {
        int wanted = Math.min(unguarded, 5);
        return iron >= Math.min(wanted, 2) ? Math.min(wanted, iron) : 0;
    }

    static int surplus(Set<Part> open, int held, int reserve) {
        for (var part : open) reserve += part.cost;
        return Math.max(0, held - reserve);
    }

    // A single house visit should bring back enough for a piece, not scatter
    // the last three ingots between three workers. The actual menu must agree.
    static StockRun.Need need(Set<Part> slots, String item, int carried, int credited) {
        return need(slots, item, carried, credited, false);
    }

    static StockRun.Need need(Set<Part> slots, String item, int carried, int credited, boolean shield) {
        // A shield spends one ingot before any armor. Never leave an
        // incomplete suit recipe in a builder's inventory after that debit.
        int guard = shield && (item.equals("iron_ingot") || item.equals("raw_iron")) && credited > 0 ? 1 : 0;
        int total = guard + cost(slots, carried + credited - guard);
        if (total <= carried) return null;
        return new StockRun.Need(0, 0, item, total - carried);
    }

    static StockRun.Need furnace(int held, int cobble, int slate) {
        int missing = 8 - held;
        if (missing <= 0 || cobble + slate < missing) return null;
        return new StockRun.Need(0, 0, cobble >= slate ? "cobblestone" : "cobbled_deepslate",
                Math.min(missing, Math.max(cobble, slate)));
    }

    // An outfitted miner with no ore pick can resume the deep shift
    // immediately. Leave a full chestplate recipe for the next resident.
    static StockRun.Need replacement(int held, int credit) {
        int missing = 3 - held;
        return missing > 0 && credit >= missing + Part.CHEST.cost
                ? new StockRun.Need(0, 0, "diamond", missing) : null;
    }

    /**
     * Boards of one kind for a shield that the house does not need, counting logs not cut yet.
     * Fences, stairs and slabs are often still boards while their builder waits, so those stay aside as well.
     * Null when every spare board would have to come out of a wall.
     */
    static String boards(java.util.List<CraftPlan.Stack> stock, java.util.Map<String, Integer> owed) {
        var spare = new java.util.TreeMap<String, Integer>();
        for (var stack : stock) if (stack.count() > 0) spare.merge(stack.id(), stack.count(), Integer::sum);
        owed.forEach((id, count) -> spare.computeIfPresent(id, (key, held) -> Math.max(0, held - count)));
        var boards = new java.util.TreeMap<String, Integer>();
        spare.forEach((id, count) -> {
            String family = CraftPlan.logFamily(id);
            if (id.endsWith("_planks") && !id.contains(":")) boards.merge(id, count, Integer::sum);
            // Bamboo gives half as many boards and is seldom at hand.
            else if (family != null && !family.equals("bamboo")) boards.merge(family + "_planks", 4 * count, Integer::sum);
        });
        var parts = HouseTimber.reserve(owed, stock, false);
        int least = 6 + 4 * parts.fences() + 2 * parts.sticks() + 6 * parts.stairs() + 3 * parts.slabs();
        String best = null;
        for (var entry : boards.entrySet())
            if (entry.getValue() >= least && (best == null || entry.getValue() > boards.get(best))) best = entry.getKey();
        return best;
    }

    /** An axe takes two sticks. Those cut for the fences and ladders of the house are not spare. */
    static boolean handle(java.util.List<CraftPlan.Stack> stock, java.util.Map<String, Integer> owed) {
        var parts = HouseTimber.reserve(owed, stock, false);
        int due = 2 * parts.fences() + 7 * parts.ladders();
        return due == 0 || stock.stream().filter(s -> s.id().equals("stick")).mapToInt(CraftPlan.Stack::count).sum() >= due + 2;
    }

    static Order armor(Set<Part> open, String tier, int stock, int raw, int reserve) {
        int budget = stock + raw - reserve;
        for (var part : Part.values()) {
            if (!open.contains(part) || part.cost > budget) continue;
            int ore = Math.max(0, part.cost - stock);
            return new Order(tier + "_" + part.suffix, ore == 0 ? "" : tier + "_ingot", ore, 0);
        }
        return null;
    }
}
