package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** One ingot and six boards. A builder who was brought iron makes the shield between two loads of timber. */
final class ShieldKit extends JobSteps {
    private final Tasks tasks;
    private int steps;

    private ShieldKit(Tasks tasks) { this.tasks = tasks; }

    static ShieldKit plan(Tasks tasks, EntityPlayerMPFake p) {
        if (!p.onGround() || !Farm.ready(p)) return null;
        boolean packed = p.getOffhandItem().isEmpty() && p.getInventory().countItem(Items.SHIELD) > 0;
        return packed && Equipment.ready(p) || p.getInventory().getFreeSlot() >= 0
                && p.getInventory().countItem(Items.IRON_INGOT) > 0 && FieldKit.readyForShield(p) ? new ShieldKit(tasks) : null;
    }

    /** Boards to saw before the bench: six for the shield and four for a table if none is near. */
    static int batches(int boards, boolean table) {
        return Math.max(0, Math.ceilDiv(6 + (table ? 0 : 4) - boards, 4));
    }

    @Override String name() { return "making a shield"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (Equipment.ready(p)) return new Equipment();
        if (p.getOffhandItem().is(Items.SHIELD)) return null;
        if (++steps > 4 || p.getInventory().countItem(Items.IRON_INGOT) == 0) return fail("materials changed");
        boolean table = p.getInventory().countItem(Items.CRAFTING_TABLE) > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        int boards = 0;
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS) && stack.getComponentsPatch().isEmpty()) boards += stack.getCount();
        int batches = batches(boards, table);
        return batches > 0 ? tasks.craft("planks", batches) : Workshop.craft(tasks, p, p.getDirection(), "shield", 1);
    }
}
