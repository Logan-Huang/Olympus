package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Local provisions. A fresh receipt may guide a trip, but only a shared
 * transfer through the actual chest menu can fill a pack. */
final class Pantry {
    private Pantry() {}

    static int count(EntityPlayerMPFake p) {
        int meals = 0;
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (Reflexes.edible(stack) && MealPolicy.RATIONS.contains(LiveSnapshot.item(stack))) meals += stack.getCount();
        return meals;
    }

    private static boolean nearby(EntityPlayerMPFake p, Tasks tasks, StorageLedger.Entry entry) {
        var at = entry.at();
        return entry.crew() && at.dimension().equals(p.level().dimension().identifier().toString())
                && Math.abs(at.y() - p.getBlockY()) <= 5
                && new BlockPos(at.x(), at.y(), at.z()).distSqr(p.blockPosition()) <= 24 * 24
                && tasks.storage().fresh(entry);
    }

    static boolean established(EntityPlayerMPFake p, Tasks tasks) {
        return tasks.storage().entries().stream().anyMatch(e -> nearby(p, tasks, e));
    }

    /** Only start a seed trip when one box will complete this planting. */
    static Skill collect(Agent agent, EntityPlayerMPFake p, Tasks tasks, int need, boolean seeds) {
        if (need <= 0 || p.getInventory().getFreeSlot() < 0) return null;
        String item = null;
        int amount = 0;
        StorageLedger.Location target = null;
        var wanted = seeds ? List.of("wheat_seeds") : MealPolicy.RATIONS;
        for (var box : tasks.storage().entries()) {
            if (box.credited().isEmpty() || !nearby(p, tasks, box)) continue;
            for (String id : wanted) {
                int n = Math.min(need, box.credited().getOrDefault(id, 0));
                if (n > amount) {
                    amount = n;
                    item = id;
                    target = box.at();
                }
            }
        }
        if (item == null || seeds && amount < need) return null;
        return tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(),
                new StockRun.Need(0, 0, Map.of(item, amount), target));
    }

    static Skill share(Agent agent, EntityPlayerMPFake p, Tasks tasks, int spare, int seeds) {
        if (spare <= 0 && seeds <= 0 || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 16
                || !established(p, tasks)) return null;
        if (spare > 0) {
            var inventory = StorageLedger.totals(MenuActions.inventory(p));
            for (var meal : MealPolicy.RATIONS) {
                int n = Math.min(Math.min(spare, 6), inventory.getOrDefault(meal, 0));
                if (n > 0) return tasks.furnishings.donate(agent, p, tasks, new HomeChest.Gift(meal, n));
            }
        }
        if (seeds <= 0) return null;
        int saved = 0;
        for (var entry : tasks.storage().entries())
            if (nearby(p, tasks, entry)) saved += entry.credited().getOrDefault("wheat_seeds", 0);
        int n = Math.min(seeds, GardenLayout.SEEDS - saved);
        return n <= 0 ? null : tasks.furnishings.donate(agent, p, tasks, new HomeChest.Gift("wheat_seeds", n));
    }
}
