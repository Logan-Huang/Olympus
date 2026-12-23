package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Plan only for the ordinary furnace. The menu still has to consume each ingredient and produce each result. */
record SmeltPlan(List<Integer> inputs, List<Integer> fuels) {
    private record Recipe(String name, Material input, Material result) {}
    private static final List<Recipe> OPTIONS = java.util.stream.Stream.concat(java.util.stream.Stream.of(
            new Recipe("charcoal", Material.LOG, Material.CHARCOAL),
            new Recipe("iron_ingot", Material.RAW_IRON, Material.IRON_INGOT),
            new Recipe("gold_ingot", Material.RAW_GOLD, Material.GOLD_INGOT),
            new Recipe("netherite_scrap", Material.ANCIENT_DEBRIS, Material.NETHERITE_SCRAP),
            new Recipe("copper_ingot", Material.RAW_COPPER, Material.COPPER_INGOT),
            new Recipe("stone", Material.COBBLESTONE, Material.STONE),
            new Recipe("cooked_cod", Material.COD, Material.COOKED_COD),
            new Recipe("cooked_salmon", Material.SALMON, Material.COOKED_SALMON),
            new Recipe("cooked_beef", Material.BEEF, Material.COOKED_BEEF),
            new Recipe("cooked_mutton", Material.MUTTON, Material.COOKED_MUTTON),
            new Recipe("cooked_porkchop", Material.PORKCHOP, Material.COOKED_PORKCHOP),
            new Recipe("cooked_chicken", Material.CHICKEN, Material.COOKED_CHICKEN),
            new Recipe("cooked_rabbit", Material.RABBIT, Material.COOKED_RABBIT),
            new Recipe("glass", Material.SAND, Material.GLASS),
            new Recipe("brick", Material.CLAY_BALL, Material.BRICK),
            new Recipe("smooth_quartz", Material.QUARTZ_BLOCK, Material.SMOOTH_QUARTZ),
            new Recipe("terracotta", Material.CLAY, Material.TERRACOTTA)),
            FieldMaterials.GLAZED.stream().sorted().map(id -> new Recipe(id, Material.COLORED, Material.GLAZED))).toList();
    static final List<String> RECIPES = OPTIONS.stream().map(Recipe::name).toList();
    static final int COOK_TICKS = 200;
    private static final int COAL_TICKS = 1600;
    private static final int PLANK_TICKS = 300;

    /** With this many in the pack one of them pays for a batch while wood is short. */
    static final int SPARE_COAL = 2;
    private static final java.util.Set<Material> MEAT = java.util.EnumSet.of(Material.BEEF, Material.MUTTON, Material.PORKCHOP,
            Material.CHICKEN, Material.RABBIT, Material.COD, Material.SALMON);

    private static int count(List<Stock> stock, Material material) {
        return stock.stream().filter(s -> s.material() == material).mapToInt(Stock::count).sum();
    }

    enum Material {
        LOG, RAW_IRON, IRON_INGOT, RAW_COPPER, COPPER_INGOT, COBBLESTONE, STONE, SAND, GLASS,
        COD, COOKED_COD, SALMON, COOKED_SALMON, BEEF, COOKED_BEEF, MUTTON, COOKED_MUTTON, PORKCHOP, COOKED_PORKCHOP,
        CHICKEN, COOKED_CHICKEN, RABBIT, COOKED_RABBIT,
        CLAY, CLAY_BALL, BRICK, TERRACOTTA, COLORED, GLAZED, QUARTZ_BLOCK, SMOOTH_QUARTZ,
        RAW_GOLD, GOLD_INGOT, ANCIENT_DEBRIS, NETHERITE_SCRAP, COAL, CHARCOAL, PLANK, OTHER
    }
    record Stock(Material material, int count) {}

    /** Each entry in the plan represents a single transfer from an ordinary player inventory slot. */
    static Optional<SmeltPlan> prepare(String recipe, int times, List<Stock> stock) {
        if (!RECIPES.contains(recipe) || times < 1 || times > 64) return Optional.empty();
        var ingredient = OPTIONS.get(RECIPES.indexOf(recipe)).input();
        var inputs = new ArrayList<Integer>();
        var coals = new ArrayList<Integer>();
        var planks = new ArrayList<Integer>();
        for (int slot = 0; slot < stock.size(); slot++) {
            var stack = stock.get(slot);
            var slots = switch (stack.material()) {
                case COAL -> coals;
                case CHARCOAL -> ingredient == Material.LOG ? null : coals;
                case PLANK -> planks;
                default -> stack.material() == ingredient ? inputs : null;
            };
            if (slots != null) {
                for (int i = 0; i < stack.count() && slots.size() < times; i++) slots.add(slot);
            }
        }
        if (inputs.size() < times) return Optional.empty();

        // A stranded miner can replace handles and workbenches only with timber. Spend one of
        // multiple coals on an ore batch before burning the last few planks in the pack. A single ingot or steak counts too:
        // one plank was all a miner with eleven iron was short of for the handle of its pickaxe.
        if ((ingredient == Material.RAW_COPPER || ingredient == Material.RAW_IRON || MEAT.contains(ingredient)) && times <= 8
                && count(stock, Material.COAL) + count(stock, Material.CHARCOAL) >= SPARE_COAL
                && count(stock, Material.PLANK) - Math.ceilDiv(2 * times, 3) < 8)
            return Optional.of(new SmeltPlan(List.copyOf(inputs), List.of(coals.getFirst())));

        // Minimize the unused burn time. Break ties in favor of fewer fuel items.
        int required = COOK_TICKS * times;
        int best = Integer.MAX_VALUE;
        List<Integer> fuel = null;
        for (int coal = 0; coal <= Math.min(coals.size(), Math.ceilDiv(required, COAL_TICKS)); coal++) {
            int plank = Math.max(0, Math.ceilDiv(required - coal * COAL_TICKS, PLANK_TICKS));
            int heat = coal * COAL_TICKS + plank * PLANK_TICKS;
            if (plank > planks.size() || heat > best) continue;
            best = heat;
            fuel = new ArrayList<>(coals.subList(0, coal));
            fuel.addAll(planks.subList(0, plank));
        }
        return fuel == null ? Optional.empty() : Optional.of(new SmeltPlan(List.copyOf(inputs), List.copyOf(fuel)));
    }

    /** Check free space after our planned transfers, before committing any fuel. */
    boolean fits(String recipe, List<Stock> stock) {
        var product = OPTIONS.get(RECIPES.indexOf(recipe)).result();
        int[] remaining = stock.stream().mapToInt(Stock::count).toArray();
        for (int slot : inputs) remaining[slot]--;
        for (int slot : fuels) remaining[slot]--;
        int room = 0;
        for (int i = 0; i < remaining.length; i++) {
            if (remaining[i] == 0) return true;
            if (stock.get(i).material() == product) room += 64 - remaining[i];
        }
        return room >= inputs.size();
    }
}
