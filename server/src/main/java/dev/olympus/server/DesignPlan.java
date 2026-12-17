package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** A materials budget. Re-plan after gathering and verify every actual craft and placement separately. */
record DesignPlan(Blueprint blueprint, List<Craft> crafts, Map<String, Integer> smelts, Map<String, Integer> missing) {
    record Craft(String recipe, int times, String output) {}

    private static final Set<String> PICKS = Set.of("wooden_pickaxe", "stone_pickaxe", "copper_pickaxe",
            "iron_pickaxe", "golden_pickaxe", "diamond_pickaxe", "netherite_pickaxe");

    static DesignPlan prepare(Blueprint blueprint, Map<String, Integer> stock, boolean hasTable, boolean hasFurnace) {
        if (stock.size() > 512 || stock.values().stream().anyMatch(n -> n < 0 || n > 1_000_000)) {
            throw new IllegalArgumentException("Invalid stock");
        }
        String door = blueprint.door().item();
        String wood = door.substring(0, door.length() - "_door".length());
        var budget = new Budget(stock, wood);
        boolean needDoor = stock.getOrDefault(door, 0) == 0;
        boolean needTorch = blueprint.light() != null && stock.getOrDefault("torch", 0) == 0;
        boolean smelt = needTorch && stock.getOrDefault("coal", 0) == 0 && stock.getOrDefault("charcoal", 0) == 0;
        boolean makeFurnace = smelt && !hasFurnace && stock.getOrDefault("furnace", 0) == 0;
        boolean makeTable = (makeFurnace || needDoor) && !hasTable && stock.getOrDefault("crafting_table", 0) == 0;
        int stone = stock.getOrDefault("cobblestone", 0) + stock.getOrDefault("cobbled_deepslate", 0)
                + stock.getOrDefault("blackstone", 0);
        boolean makePick = makeFurnace && stone < 8 && PICKS.stream().noneMatch(id -> stock.getOrDefault(id, 0) > 0);
        int sticks = (makePick ? 2 : 0) + (needTorch ? 1 : 0);
        boolean makeSticks = sticks > stock.getOrDefault("stick", 0);

        if (makeFurnace && stone < 8) budget.missing.put("cobblestone", 8 - stone);
        // A door batch needs six matching planks. Allocate them before interchangeable wall and roof pieces.
        if (needDoor) budget.spend(wood, 6);
        if (smelt) {
            budget.reserveCharcoalLog();
            budget.mixed(1, true);
        }
        budget.mixed((makeTable ? 4 : 0) + (makePick ? 3 : 0) + (makeSticks ? 2 : 0), false);
        int solids = (int) blueprint.blocks().stream().filter(block ->
                block.role() == Blueprint.Role.WALL || block.role() == Blueprint.Role.ROOF).count();
        var resolved = blueprint.withPlanks(budget.mixed(solids, false));

        var crafts = new ArrayList<Craft>();
        for (String family : CraftPlan.woods()) {
            int batches = budget.conversions.getOrDefault(family, 0);
            while (batches > 0) {
                int count = Math.min(64, batches);
                crafts.add(new Craft("planks", count, family + "_planks"));
                batches -= count;
            }
        }
        if (makeTable) crafts.add(new Craft("crafting_table", 1, "crafting_table"));
        if (needDoor) crafts.add(new Craft(door, 1, door));
        if (makeSticks) crafts.add(new Craft("sticks", 1, "stick"));
        if (makePick) crafts.add(new Craft("wooden_pickaxe", 1, "wooden_pickaxe"));
        if (makeFurnace) crafts.add(new Craft("furnace", 1, "furnace"));
        // Smelt after the furnace is ready and before crafting the torch.
        if (needTorch) crafts.add(new Craft("torch", 1, "torch"));
        return new DesignPlan(resolved, List.copyOf(crafts), smelt ? Map.of("charcoal", 1) : Map.of(),
                Map.copyOf(budget.missing));
    }

    private static final class Budget {
        private final String preferred;
        private final Map<String, Integer> logs = new HashMap<>();
        private final Map<String, Integer> planks = new HashMap<>();
        private final Map<String, Integer> conversions = new HashMap<>();
        private final Map<String, Integer> missing = new TreeMap<>();

        Budget(Map<String, Integer> stock, String preferred) {
            this.preferred = preferred;
            for (String wood : CraftPlan.woods()) {
                planks.put(wood, stock.getOrDefault(wood + "_planks", 0));
            }
            stock.forEach((id, count) -> {
                String family = CraftPlan.logFamily(id);
                if (family != null) logs.merge(family, count, Integer::sum);
            });
        }

        private static boolean flammable(String wood) {
            return !wood.equals("warped") && !wood.equals("crimson");
        }

        private static String log(String wood) {
            return switch (wood) {
                case "warped", "crimson" -> wood + "_stem";
                case "bamboo" -> "bamboo_block";
                default -> wood + "_log";
            };
        }

        private static int yieldPerLog(String wood) {
            return wood.equals("bamboo") ? 2 : 4;
        }

        void reserveCharcoalLog() {
            for (String wood : CraftPlan.woods()) {
                if (flammable(wood) && !wood.equals("bamboo") && logs.getOrDefault(wood, 0) > 0) {
                    logs.merge(wood, -1, Integer::sum);
                    return;
                }
            }
            String wood = flammable(preferred) && !preferred.equals("bamboo") ? preferred : "oak";
            missing.merge(log(wood), 1, Integer::sum);
        }

        void spend(String wood, int count) {
            int available = planks.get(wood);
            if (available < count) {
                int batches = Math.ceilDiv(count - available, yieldPerLog(wood));
                int used = Math.min(logs.getOrDefault(wood, 0), batches);
                if (batches > used) missing.merge(log(wood), batches - used, Integer::sum);
                conversions.merge(wood, batches, Integer::sum);
                logs.merge(wood, -used, Integer::sum);
                available += batches * yieldPerLog(wood);
            }
            planks.put(wood, available - count);
        }

        Map<String, Integer> mixed(int count, boolean fuel) {
            var allocation = new TreeMap<String, Integer>();
            // Use loose planks before converting any additional logs.
            for (int pass = 0; pass < 2; pass++) {
                for (String wood : CraftPlan.woods()) {
                    if (count == 0) return allocation;
                    if (fuel && !flammable(wood)) continue;
                    int available = pass == 0 ? planks.get(wood) : logs.getOrDefault(wood, 0) * yieldPerLog(wood);
                    int take = Math.min(count, available);
                    if (take == 0) continue;
                    spend(wood, take);
                    allocation.merge(wood + "_planks", take, Integer::sum);
                    count -= take;
                }
            }
            if (count > 0) {
                String wood = fuel && !flammable(preferred) ? "oak" : preferred;
                spend(wood, count);
                allocation.merge(wood + "_planks", count, Integer::sum);
            }
            return allocation;
        }
    }
}
