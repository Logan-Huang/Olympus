package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/** Each step moves one ordinary item between two separately indexed inventories. */
record TransferPlan(int source, int target) {
    static final List<String> ITEMS;
    static final List<String> QUARRY = List.of("andesite", "diorite", "granite", "tuff");

    static {
        var items = new TreeSet<>(CraftPlan.materials());
        items.addAll(List.of("dirt", "apple", "raw_iron", "raw_copper", "sand", "red_sand", "water_bucket"));
        ITEMS = List.copyOf(items);
    }

    static boolean allowed(String item) {
        return !item.contains(":") && (ITEMS.contains(item) || QUARRY.contains(item)
                || item.equals("lapis_lazuli") || item.equals("lapis_block") || item.equals("obsidian")
                || item.equals("enchanting_table") || item.equals("wheat_seeds") || MealPolicy.RATIONS.contains(item)
                || SupplyRequest.EXTRA.contains(item) || StudioMasonry.material(item));
    }

    /** What the crew keeps in its own boxes and takes out again: besides goods every block it can build with. */
    static boolean crewCargo(String item) {
        return item.equals("gravel") || item.equals("leaf_litter") || allowed(item)
                || !item.contains(":") && BlockFamilies.ofItem(item) != null;
    }

    static Optional<List<TransferPlan>> prepare(String item, int count, int limit,
                                                List<Stack> source, List<Stack> target) {
        return prepare(item, count, limit, source, target, false);
    }

    static Optional<List<TransferPlan>> prepare(String item, int count, int limit,
                                                List<Stack> source, List<Stack> target, boolean crew) {
        if (!(crew ? crewCargo(item) : allowed(item)) || count < 1 || count > 64 || limit < 1 || limit > 64)
            return Optional.empty();
        var from = new ArrayList<Integer>();
        var to = new ArrayList<Integer>();
        for (int i = 0; i < source.size(); i++) {
            var stack = source.get(i);
            if (stack.id().equals(item)) append(from, count, i, stack.count());
        }
        if (from.size() != count) return Optional.empty();
        // Fill matching stacks first and leave storage for non-stackable tools.
        for (int i = 0; i < target.size(); i++) {
            var stack = target.get(i);
            if (stack.id().equals(item)) append(to, count, i, limit - stack.count());
        }
        for (int i = 0; i < target.size(); i++) {
            if (target.get(i).equals(Stack.EMPTY)) append(to, count, i, limit);
        }
        if (to.size() != count) return Optional.empty();
        var plan = new ArrayList<TransferPlan>();
        for (int i = 0; i < count; i++) plan.add(new TransferPlan(from.get(i), to.get(i)));
        return Optional.of(List.copyOf(plan));
    }

    private static void append(List<Integer> slots, int count, int slot, int available) {
        for (int i = 0; i < available && slots.size() < count; i++) slots.add(slot);
    }
}
