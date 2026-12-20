package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;

/**
 * An unarmed worker makes a sword from what it carries, with ordinary crafting: planks from logs,
 * sticks, then a stone or wooden sword at a carried or nearby workbench. The portable workbench
 * is placed beside the worker and packed again by the same job. Only plain stacks are used.
 */
final class Armory extends JobSteps {
    private final Tasks tasks;
    private final Direction forward;
    private final CombatPlan.Arms arms;
    private int step;

    private Armory(Tasks tasks, Direction forward, CombatPlan.Arms arms) {
        this.tasks = tasks;
        this.forward = forward;
        this.arms = arms;
    }

    /** A job for the best sword the pack allows, or null without materials or a free slot. */
    static Armory start(Tasks tasks, EntityPlayerMPFake p) {
        var arms = arms(p);
        return arms == null ? null : new Armory(tasks, p.getDirection(), arms);
    }

    static CombatPlan.Arms arms(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        if (inventory.getFreeSlot() < 0) return null;
        int logs = 0, planks = 0, sticks = 0, stone = 0, tables = 0;
        for (var stack : inventory.getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(ItemTags.LOGS)) logs += stack.getCount();
            else if (stack.is(ItemTags.PLANKS)) planks += stack.getCount();
            else if (stack.is(Items.STICK)) sticks += stack.getCount();
            else if (stack.is(Items.COBBLESTONE) || stack.is(Items.COBBLED_DEEPSLATE)) stone += stack.getCount();
            else if (stack.is(Items.CRAFTING_TABLE)) tables += stack.getCount();
        }
        return CombatPlan.arms(logs, planks, sticks, stone, tables);
    }

    String recipe() { return arms.recipe(); }

    private static boolean armed(EntityPlayerMPFake p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if ((stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) && FieldTools.usable(stack)) return true;
        return false;
    }

    @Override String name() { return "making a " + arms.recipe().replace('_', ' '); }

    @Override public String detail() { return name(); }

    @Override Skill next(EntityPlayerMPFake p) {
        while (true) {
            switch (step++) {
                case 0 -> {
                    if (arms.plankBatches() > 0) return new Craft("planks", arms.plankBatches());
                }
                case 1 -> {
                    if (arms.sticks() && p.getInventory().countItem(Items.STICK) == 0) return new Craft("sticks", 1);
                }
                case 2 -> {
                    if (!armed(p)) return Workshop.craft(tasks, p, forward, arms.recipe(), 1);
                }
                default -> {
                    return armed(p) ? null : fail("no " + arms.recipe() + " after crafting");
                }
            }
        }
    }

    /** The finished weapon, for the log. */
    static String weapon(EntityPlayerMPFake p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) return LiveSnapshot.item(stack);
        return "none";
    }
}
