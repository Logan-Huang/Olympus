package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** One ingot and six boards. A builder who was brought iron makes the shield between two loads of timber. */
final class ShieldKit extends JobSteps {
    private final Tasks tasks;
    /** What the house still needs from this pack. Null while the next count can buy more timber. */
    private final java.util.Map<String, Integer> owed;
    private int steps, trips;

    private ShieldKit(Tasks tasks, java.util.Map<String, Integer> owed) {
        this.tasks = tasks;
        this.owed = owed;
    }

    static ShieldKit plan(Tasks tasks, EntityPlayerMPFake p) {
        if (!p.onGround() || !Farm.ready(p)) return null;
        boolean packed = p.getOffhandItem().isEmpty() && p.getInventory().countItem(Items.SHIELD) > 0;
        return packed && Equipment.ready(p) || p.getInventory().getFreeSlot() >= 0
                && p.getInventory().countItem(Items.IRON_INGOT) > 0 && FieldKit.readyForShield(p) ? new ShieldKit(tasks, null) : null;
    }

    /**
     * A builder who only waits for the others. The bench of the yard is near and no more timber will be counted,
     * so boards that belong to the house stay in the pack. One without a part in the walls may cut a small tree.
     */
    static ShieldKit waiting(Tasks tasks, EntityPlayerMPFake p, java.util.Map<String, Integer> owed) {
        if (!p.onGround() || !Farm.ready(p) || !p.getOffhandItem().isEmpty() || p.getInventory().getFreeSlot() < 0) return null;
        if (p.getInventory().countItem(Items.SHIELD) > 0) return Equipment.ready(p) ? new ShieldKit(tasks, owed) : null;
        if (p.getInventory().countItem(Items.IRON_INGOT) == 0 || !table(p)) return null;
        return ArmorPlan.boards(MenuActions.inventory(p), owed) != null || owed.isEmpty() && daylight(p)
                ? new ShieldKit(tasks, owed) : null;
    }

    /** The wooden axe wears out before the walls stand. Any boards may go into the next one if they are all of one kind. */
    static boolean spareAxe(EntityPlayerMPFake p, java.util.Map<String, Integer> owed) {
        if (Armory.armed(p) || !table(p) || !Farm.ready(p)) return false;
        if (owed.isEmpty()) return true;
        var stock = MenuActions.inventory(p);
        String boards = ArmorPlan.boards(stock, owed);
        return boards != null && ArmorPlan.handle(stock, owed) && stock.stream().allMatch(s -> !s.id().endsWith("_planks") || s.id().equals(boards));
    }

    private static boolean table(EntityPlayerMPFake p) {
        return p.getInventory().countItem(Items.CRAFTING_TABLE) > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
    }

    private static boolean daylight(EntityPlayerMPFake p) {
        return !TrekPlan.dark(MobDrops.dayTime(p.level().getOverworldClockTime()));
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
        if (owed != null) return spare(p);
        boolean table = table(p);
        int boards = 0;
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS) && stack.getComponentsPatch().isEmpty()) boards += stack.getCount();
        int batches = batches(boards, table);
        return batches > 0 ? tasks.craft("planks", batches) : Workshop.craft(tasks, p, p.getDirection(), "shield", 1);
    }

    private Skill spare(EntityPlayerMPFake p) {
        var stock = MenuActions.inventory(p);
        String boards = ArmorPlan.boards(stock, owed);
        if (boards == null) return owed.isEmpty() && daylight(p) && trips++ == 0
                ? new Gather(tasks.claims(), 2, null, 40).forCrew() : fail("no boards to spare");
        int held = stock.stream().filter(s -> s.id().equals(boards)).mapToInt(CraftPlan.Stack::count).sum()
                - owed.getOrDefault(boards, 0);
        if (held < 6) return tasks.craft(new FrameKit.Batch("planks", boards, Math.ceilDiv(6 - Math.max(0, held), 4), owed));
        return Workshop.craft(tasks, p, p.getDirection(), new FrameKit.Batch("shield", "shield", 1, owed, boards));
    }
}
