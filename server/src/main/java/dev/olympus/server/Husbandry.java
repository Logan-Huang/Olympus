package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/** Survival work orders for fish and companion animals. */
final class Husbandry {
    private Husbandry() {}

    static Skill tame(Tasks tasks, String species) {
        return new Tame(tasks.claims(), species);
    }

    static int score(WorkOrder order, EntityPlayerMPFake player) {
        if (order == WorkOrder.FISH) {
            int gear = rod(player) >= 0 ? 100 : player.getInventory().countItem(Items.STRING) >= 2 ? 35 : 0;
            return gear == 0 ? 0 : gear + (Fishing.nearWater(player) ? 45 : 0);
        }
        return Tame.score(player, order == WorkOrder.TAME ? "any" : order.id().substring(5));
    }

    static int rod(EntityPlayerMPFake player) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.is(Items.FISHING_ROD) && FieldTools.usable(stack)) return i;
        }
        return -1;
    }

    static Skill fish(Tasks tasks) {
        return new JobSteps() {
            private Fishing trip;
            private int attempts;

            @Override public int step() { return trip == null ? 0 : trip.step(); }

            @Override public String skillName() { return "fish"; }

            @Override String name() {
                return trip != null && done() ? trip.detail() : "fishing";
            }

            @Override Skill next(EntityPlayerMPFake player) {
                if (trip != null) return null;
                if (rod(player) >= 0) return trip = new Fishing(tasks.claims());
                if (++attempts > 2 || player.getInventory().countItem(Items.STRING) < 2)
                    return fail("bring a plain rod or 2 string and 3 sticks near a crafting table");
                if (player.getInventory().countItem(Items.STICK) < 3) return tasks.assistedCraft(player, "sticks", 1);
                return tasks.craft("fishing_rod", 1);
            }
        };
    }
}
