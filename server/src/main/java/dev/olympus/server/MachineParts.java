package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Resolve the short, fixed dependency chain on a private inventory copy before spending anything. */
final class MachineParts {
    enum Part {
        OAK_PLANKS, STICKS, OAK_FENCE, OAK_TRAPDOOR, OAK_SLAB, CHEST, BARREL, HOPPER, FURNACE,
        REDSTONE_TORCH, COMPARATOR, REPEATER, REDSTONE_LAMP, SOUL_CAMPFIRE;

        String recipe() { return name().toLowerCase(Locale.ROOT); }
    }

    record Batch(Part part, int times) {
        Batch {
            if (times <= 0 || times > 16) throw new IllegalArgumentException("Invalid component count");
        }
    }

    private final ArrayList<Stack> inventory;
    private final ArrayList<Batch> batches = new ArrayList<>();

    private MachineParts(List<Stack> inventory) { this.inventory = new ArrayList<>(inventory); }

    static Optional<List<Batch>> prepare(Map<String, Integer> bill, List<Stack> inventory) {
        var plan = new MachineParts(inventory);
        return plan.schedule(bill) ? Optional.of(List.copyOf(plan.batches)) : Optional.empty();
    }

    private int count(String item) {
        int total = 0;
        for (var stack : inventory) if (stack.id().equals(item)) total += stack.count();
        return total;
    }

    private int missing(Map<String, Integer> bill, Part part) {
        return Math.max(0, bill.getOrDefault(part.recipe(), 0) - count(part.recipe()));
    }

    private boolean schedule(Map<String, Integer> bill) {
        for (var item : List.of("cobblestone", "turtle_egg", "soul_sand", "wither_rose"))
            if (count(item) < bill.getOrDefault(item, 0)) return false;
        int hoppers = missing(bill, Part.HOPPER);
        int chests = Math.max(hoppers - count("chest"), 0);
        int barrel = missing(bill, Part.BARREL);
        int fence = Math.ceilDiv(missing(bill, Part.OAK_FENCE), 3);
        int hatch = Math.ceilDiv(missing(bill, Part.OAK_TRAPDOOR), 2);
        int campfire = missing(bill, Part.SOUL_CAMPFIRE);
        int comparator = missing(bill, Part.COMPARATOR);
        int repeater = missing(bill, Part.REPEATER);
        int torches = Math.max(0, 3 * comparator + 2 * repeater - count("redstone_torch"));
        int sticks = Math.ceilDiv(Math.max(0, fence * 2 + campfire * 3 + torches - count("stick")), 4);
        int slabs = 0, boards = 0;
        for (var wood : CraftPlan.woods()) {
            boards += count(wood + "_planks");
            slabs += count(wood + "_slab");
        }
        int slabBatch = slabs < 2 * barrel ? 1 : 0;
        int oak = fence * 4 + hatch * 6 + slabBatch * 3;
        int boardDeficit = Math.max(oak - count("oak_planks"), oak + sticks * 2 + barrel * 6 + chests * 8 - boards);
        int logs = Math.ceilDiv(Math.max(0, boardDeficit), 4);
        if (!make(Part.OAK_PLANKS, logs) || !make(Part.STICKS, sticks)
                || !make(Part.OAK_FENCE, fence) || !make(Part.OAK_TRAPDOOR, hatch)
                || !make(Part.OAK_SLAB, slabBatch) || !make(Part.BARREL, barrel)
                || !make(Part.CHEST, chests) || !make(Part.HOPPER, hoppers)
                || !make(Part.SOUL_CAMPFIRE, campfire)
                || !make(Part.FURNACE, missing(bill, Part.FURNACE))
                || !make(Part.REDSTONE_TORCH, torches) || !make(Part.COMPARATOR, comparator)
                || !make(Part.REPEATER, repeater) || !make(Part.REDSTONE_LAMP, missing(bill, Part.REDSTONE_LAMP)))
            return false;
        return bill.entrySet().stream().allMatch(item -> count(item.getKey()) >= item.getValue());
    }

    private boolean make(Part part, int times) {
        if (times == 0) return true;
        var plans = CraftPlan.prepare(part.recipe(), times, 3, inventory);
        if (plans.isEmpty()) return false;
        for (var plan : plans.get()) {
            for (var payment : plan.transfers()) {
                int i = payment.inventorySlot();
                inventory.set(i, inventory.get(i).minusOne());
            }
            int room = inventory.indexOf(Stack.EMPTY);
            for (int i = 0; i < inventory.size(); i++) {
                var stack = inventory.get(i);
                if (stack.id().equals(plan.output()) && stack.count() + plan.amount() <= 64) {
                    room = i;
                    break;
                }
            }
            if (room < 0) return false;
            inventory.set(room, new Stack(plan.output(), inventory.get(room).count() + plan.amount()));
        }
        batches.add(new Batch(part, times));
        return true;
    }
}
