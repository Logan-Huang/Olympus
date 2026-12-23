package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Disposable surface replay. An equipped miner returns with a full pack,
 * the closest cache becomes inaccessible, and the builder must walk to a
 * second cache beyond the normal 32-block unloading range. */
final class DiamondBankProbe {
    private final BlockPos near = new BlockPos(0, 72, 0);
    private final BlockPos far = near.east(40);
    private final ArmorSupply planner = new ArmorSupply();
    private int ticks, phase;
    private Skill action;

    private static void stand(EntityPlayerMPFake p, BlockPos feet) {
        p.snapTo(Vec3.atBottomCenterOf(feet), 0, 0);
        p.connection.resetPosition();
    }

    private void setup(EntityPlayerMPFake donor, EntityPlayerMPFake builder) {
        var world = donor.level();
        for (var pos : BlockPos.betweenClosed(near.offset(-5,-1,-6), far.offset(5,-1,9)))
            world.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        world.setBlockAndUpdate(near, Blocks.CHEST.defaultBlockState());
        world.setBlockAndUpdate(far, Blocks.CHEST.defaultBlockState());
        world.setBlockAndUpdate(far.west(2), Blocks.CRAFTING_TABLE.defaultBlockState());
        stand(donor, near.south(2));
        stand(builder, near.south(8));
        builder.getInventory().clearContent();
        // With the tools in hand, the next gems are for the suit.
        for (var tool : java.util.List.of(Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE, Items.DIAMOND_SWORD, Items.DIAMOND_SHOVEL))
            builder.getInventory().add(new ItemStack(tool));
        var inv = donor.getInventory();
        for (int i = 0; i < 36; i++) inv.setItem(i, new ItemStack(Items.GRAVEL, 64));
        inv.setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
        inv.setItem(1, new ItemStack(Items.DIAMOND, 16));
        // A donor without a sword and an axe would keep the five for those.
        inv.setItem(2, new ItemStack(Items.DIAMOND_SWORD));
        inv.setItem(3, new ItemStack(Items.DIAMOND_AXE));
        if (!FieldKit.missing(donor, true).isEmpty()) throw new AssertionError("Donor lost his suit");
    }

    boolean tick(EntityPlayerMPFake donor, EntityPlayerMPFake builder, Tasks tasks, Agent miner, Agent peer) {
        if (++ticks == 1) setup(donor, builder);
        var actor = phase < 2 ? donor : builder;
        if (ticks > 1800) throw new AssertionError("Diamond bank timeout in phase " + phase + " at " + actor.position());
        if (ticks < 10 || action == null && !actor.onGround()) return false;
        if (action == null) {
            if (phase < 2 && (donor.getInventory().getFreeSlot() >= 0
                    || !tasks.storage().placed(donor, phase == 0 ? near : far)))
                throw new AssertionError("Expected a full donor and a witnessed cache");
            if (phase == 0) {
                action = new AtBlock(tasks.claims(), near, new Transfer("diamond", 8, true, near, tasks.storage()).shared());
            } else {
                var next = planner.plan(phase == 1 ? miner : peer, actor, tasks, new MineTrail(), 0, 0, false);
                if (next == null && phase == 3) return false; // usual retry cooldown
                if (next == null) throw new AssertionError("No bank action in phase " + phase + " at " + actor.position());
                action = next.action();
            }
            Olympus.LOG.info("DIAMOND_BANK phase={} task={}", phase, action.detail());
        }
        var result = action.tick(actor);
        if (result == Skill.Outcome.RUNNING) return false;
        action.stop(actor);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError("Bank phase " + phase + " " + action.detail());
        action = null;
        switch (phase++) {
            case 0 -> {
                for (var pos : BlockPos.betweenClosed(near.offset(-1,0,-1), near.offset(1,3,1)))
                    if (!near.equals(pos)) donor.level().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                stand(donor, far.south(2));
            }
            case 1 -> {
                if (donor.getInventory().countItem(Items.DIAMOND) != 0 || donor.getInventory().getFreeSlot() < 0
                        || tasks.storage().remembered(donor, far).credited().getOrDefault("diamond", 0) != 8)
                    throw new AssertionError("Packed donor failed to pay");
                stand(donor, far.south(7));
            }
            case 2 -> {
                if (!tasks.mineStore.missed(builder).contains(near) || tasks.mineStore.missed(donor).contains(near)
                        || builder.getInventory().countItem(Items.DIAMOND) != 0)
                    throw new AssertionError("Expected a walker-specific failed approach");
                // Two unrelated earlier failures must not exhaust a fresh trip.
                tasks.mineStore.missedApproach(builder, near.west(20));
                tasks.mineStore.missedApproach(builder, near.north(20));
            }
            case 3 -> {
                if (builder.getInventory().countItem(Items.DIAMOND) != 8
                        || !builder.isWithinBlockInteractionRange(far, 0))
                    throw new AssertionError("Did not reach the second bank at " + builder.position());
            }
            default -> {
                if (!builder.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)) return false;
                if (builder.getInventory().countItem(Items.DIAMOND) != 0
                        || tasks.storage().remembered(builder, near).credited().getOrDefault("diamond", 0) != 8
                        || tasks.storage().remembered(builder, far).credited().containsKey("diamond")
                        || !FieldKit.missing(donor, true).isEmpty())
                    throw new AssertionError("Incorrect chest, suit or crafting debit");
                Olympus.LOG.info("DIAMOND_BANK paid=8 blocked=8 equipped=true tick={}", ticks);
                return true;
            }
        }
        return false;
    }
}
