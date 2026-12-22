package dev.olympus.server;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** A builder's own budget. Keep whole log posts aside when calculating plank conversions. */
record HouseTimber(int logs, int batches, int sticks, int fences, int stairs, int slabs, int ladders,
                   boolean table, boolean door, StudioTimber exact) {
    HouseTimber(int logs, int batches, int sticks, int fences, int stairs, int slabs, int ladders,
                boolean table, boolean door) {
        this(logs, batches, sticks, fences, stairs, slabs, ladders, table, door, null);
    }

    static HouseTimber reserve(Map<String, Integer> cost, List<CraftPlan.Stack> stock, boolean leader) {
        int posts = count(cost, HouseEnvelope::log);
        int panels = count(cost, id -> id.endsWith("_planks"));
        int fences = recipes(cost, stock, "_fence", 3);
        int stairs = recipes(cost, stock, "_stairs", 4);
        int slabs = recipes(cost, stock, "_slab", 6);
        int ladders = Math.ceilDiv(Math.max(0, cost.getOrDefault("ladder", 0) - count(stock, "ladder"::equals)), 3);
        int sticks = Math.ceilDiv(Math.max(0, 2 * fences + 7 * ladders - count(stock, "stick"::equals)), 4);
        boolean door = leader && count(stock, id -> HouseEnvelope.family(id, "_door")) == 0;
        boolean table = leader && count(stock, "crafting_table"::equals) == 0;
        int need = panels + 4 * fences + 2 * sticks + 6 * stairs + 3 * slabs + (door ? 6 : 0) + (table ? 4 : 0);
        int boards = count(stock, id -> HouseEnvelope.family(id, "_planks"));
        int batches = Math.ceilDiv(Math.max(0, need - boards), 4);
        int logs = count(stock, HouseEnvelope::log);
        // A bamboo block yields only two boards. Do not spend it twice.
        int bamboo = count(stock, "bamboo_block"::equals);
        if (bamboo > 0 && batches > 0) {
            int normal = Math.min(batches, logs - bamboo);
            int missing = Math.max(0, need - boards - normal * 4);
            int use = Math.min(bamboo, Math.ceilDiv(missing, 2));
            batches = normal + use + Math.ceilDiv(Math.max(0, missing - 2 * use), 4);
        }
        return new HouseTimber(Math.max(0, posts + batches - logs), batches, sticks, fences, stairs, slabs, ladders,
                table, door);
    }

    static int recipes(Map<String, Integer> cost, List<CraftPlan.Stack> stock, String suffix, int output) {
        Predicate<String> family = id -> HouseEnvelope.family(id, suffix);
        return Math.ceilDiv(Math.max(0, count(cost, family) - count(stock, family)), output);
    }

    /** Boards from a shared store can replace a milling batch, never a whole post. */
    int boardShortage(Map<String, Integer> cost, List<CraftPlan.Stack> stock) {
        if (logs <= 0 || batches <= 0) return 0;
        int required = count(cost, id -> id.endsWith("_planks")) + 4 * fences + 2 * sticks
                + 6 * stairs + 3 * slabs + (door ? 6 : 0) + (table ? 4 : 0);
        int missing = required - count(stock, id -> HouseEnvelope.family(id, "_planks"));
        int free = Math.max(0, count(stock, HouseEnvelope::log) - count(cost, HouseEnvelope::log));
        int normal = Math.min(free, count(stock, id -> HouseEnvelope.log(id) && !id.equals("bamboo_block")));
        return Math.max(0, missing - 4 * normal - 2 * (free - normal));
    }

    private static int count(Map<String, Integer> cost, Predicate<String> filter) {
        return cost.entrySet().stream().filter(e -> filter.test(e.getKey())).mapToInt(Map.Entry::getValue).sum();
    }

    private static int count(List<CraftPlan.Stack> inventory, Predicate<String> filter) {
        return inventory.stream().filter(s -> !s.id().contains(":") && filter.test(s.id())).mapToInt(CraftPlan.Stack::count).sum();
    }

    /** The planks somebody carries, with every log counted as the four it makes. */
    static int boards(List<CraftPlan.Stack> bag) {
        return count(bag, id -> HouseEnvelope.family(id, "_planks")) + 4 * count(bag, HouseEnvelope::log);
    }

    /** Prefer the approved palette, then the largest compatible stack to keep neighboring panels consistent. */
    static String choose(Blueprint.Block block, List<CraftPlan.Stack> stock) {
        if (block.role() == Blueprint.Role.LIGHT) return count(stock, "torch"::equals) > 0 ? "torch" : null;
        if (block.role() == Blueprint.Role.LADDER) return count(stock, "ladder"::equals) > 0 ? "ladder" : null;
        if (block.role() == Blueprint.Role.WINDOW) {
            if (count(stock, "glass_pane"::equals) > 0) return "glass_pane";
            if (count(stock, "glass"::equals) > 0) return "glass";
        }
        if (StudioMasonry.material(block.item()))
            return count(stock, block.item()::equals) > 0 ? block.item() : null;
        String suffix = block.item().substring(block.item().lastIndexOf('_'));
        Predicate<String> compatible = block.role() == Blueprint.Role.POST
                ? HouseEnvelope::log : id -> HouseEnvelope.family(id, suffix);
        return stock.stream().filter(s -> s.count() > 0 && !s.id().contains(":") && compatible.test(s.id()))
                .max(Comparator.comparing((CraftPlan.Stack s) -> s.id().equals(block.item())).thenComparingInt(CraftPlan.Stack::count))
                .map(CraftPlan.Stack::id).orElse(null);
    }
}
