package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Disposable replay of a find beyond the finder's own tools. The gems go to the chest and not into a chestplate, a
 * builder without a pickaxe fetches three and makes one, and only then does the finder take the rest for armor. */
final class CrewPickProbe {
    private final BlockPos old = new BlockPos(0, 72, 0), chest = old.east(40);
    private final ArmorSupply planner = new ArmorSupply();
    private final MineTrail trail = new MineTrail();
    private int ticks, phase;
    private Skill action;

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }

    private static void stand(EntityPlayerMPFake p, BlockPos feet) {
        p.snapTo(Vec3.atBottomCenterOf(feet), 0, 0);
        p.connection.resetPosition();
    }

    private void setup(EntityPlayerMPFake finder, EntityPlayerMPFake builder, Tasks tasks) {
        finder.level().setBlockAndUpdate(old, Blocks.AIR.defaultBlockState());
        stand(finder, chest.south(2));
        stand(builder, chest.south(7));
        finder.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        var inv = finder.getInventory();
        inv.clearContent();
        for (var tool : java.util.List.of(Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE, Items.DIAMOND_SWORD, Items.DIAMOND_SHOVEL))
            inv.add(new ItemStack(tool));
        inv.add(new ItemStack(Items.DIAMOND, 11));
        inv.add(new ItemStack(Items.OAK_PLANKS, 8));
        builder.getInventory().clearContent();
        builder.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
        builder.getInventory().add(new ItemStack(Items.OAK_PLANKS, 8));
    }

    boolean tick(EntityPlayerMPFake finder, EntityPlayerMPFake builder, Tasks tasks, Agent miner, Agent peer) {
        if (++ticks == 1) setup(finder, builder, tasks);
        var actor = phase == 1 ? builder : finder;
        check(ticks < 1800, "Crew pick timeout in phase " + phase + " at " + actor.position());
        if (ticks < 10 || action == null && !actor.onGround()) return false;
        if (ticks == 10) {
            check(CrewGems.lacking(finder) == 3 && CrewGems.lacking(builder) == 0, "Miscounted " + CrewGems.lacking(finder));
            check(CrewGems.owed(finder, tasks.storage()) == 3, "Owed " + CrewGems.owed(finder, tasks.storage()));
            check(FieldKit.gemOrder(finder, true, 0).recipe().equals("diamond_chestplate")
                    && FieldKit.gemOrder(finder, true, 3) == null, "Armor before the crew's pickaxe");
            check(CrewGems.carries(finder, tasks.storage()) && !CrewGems.carries(builder, tasks.storage()), "Free for a building shift");
            check(ArmorShare.forPick(finder) == 11 && ArmorShare.surplus(finder) < 11, "Kept the armor fund from a first pickaxe");
        }
        if (action == null) {
            trail.owe(actor == finder ? CrewGems.owed(finder, tasks.storage()) : 0);
            var next = planner.plan(actor == finder ? miner : peer, actor, tasks, trail, 0, 0, true);
            if (next == null) return false; // usual retry cooldown
            action = next.action();
            Olympus.LOG.info("CREW_PICK phase={} owed={} task={}", phase, trail.owed(), action.detail());
        }
        var result = action.tick(actor);
        if (result == Skill.Outcome.RUNNING) return false;
        action.stop(actor);
        check(result == Skill.Outcome.SUCCESS, "Crew pick phase " + phase + " " + action.detail());
        action = null;
        var paid = tasks.storage().remembered(actor, chest).credited().getOrDefault("diamond", 0);
        if (phase == 0) {
            check(finder.getInventory().countItem(Items.DIAMOND) == 0 && paid == 11, "Finder paid " + paid);
            check(CrewGems.owed(finder, tasks.storage()) == 0, "Owes what already waits in the chest");
            check(!CrewGems.carries(finder, tasks.storage()), "Still on a delivery");
            check(CrewGems.spare(finder, paid) == 8 && CrewGems.spare(builder, paid) == 11, "Left nothing for the builder");
            stand(finder, chest.offset(-4, 0, 7));
            phase++;
        } else if (phase == 1) {
            if (!FieldKit.diamondPick(builder)) return false;
            check(paid == 8 && builder.getInventory().countItem(Items.DIAMOND) == 0, "Took more than one pickaxe costs");
            check(CrewGems.lacking(finder) == 0, "Still counted");
            stand(builder, chest.offset(4, 0, 7));
            phase++;
        } else if (finder.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)) {
            check(paid == 0 && finder.getInventory().countItem(Items.DIAMOND) == 0, "Unpaid chestplate");
            Olympus.LOG.info("CREW_PICK pick=true armor=after tick={}", ticks);
            return true;
        }
        return false;
    }
}
