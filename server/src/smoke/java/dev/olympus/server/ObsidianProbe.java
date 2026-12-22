package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.function.Consumer;

/** Disposable phase 210. Two separate ponds within reach of one dry bank. */
final class ObsidianProbe {
    private final EnchantSupply supply = new EnchantSupply();
    private final Agent agent = new Agent("Atlas", "Atlas");
    private Skill job;
    private boolean refusals, crafting;
    private int ticks;

    boolean tick(EntityPlayerMPFake p, Tasks tasks, BlockPos start, Consumer<String> command) {
        var level = p.level();
        var bank = start.below();
        var target = bank.north();
        var inv = p.getInventory();
        var decoy = start.north(3);
        if (++ticks == 1) {
            command.accept("mode Atlas manual");
            for (int x = -4; x <= 4; x++) for (int z = -3; z <= 4; z++) {
                var cell = bank.offset(x, 0, z);
                level.setBlockAndUpdate(cell.below(), Blocks.STONE.defaultBlockState());
                var type = (z >= 2 || x <= -2 && z >= 0 || x <= -3 && z == -1) ? Blocks.LAVA
                        : Math.abs(x) <= 1 && z <= -1 && z >= -2 ? Blocks.WATER : Blocks.STONE;
                level.setBlockAndUpdate(cell, type.defaultBlockState());
            }
            level.setBlockAndUpdate(decoy, Blocks.OBSIDIAN.defaultBlockState());
            inv.add(new ItemStack(Items.CRAFTING_TABLE));
            inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
            inv.add(new ItemStack(Items.DIAMOND, 2));
            inv.add(new ItemStack(Items.BOOK));
            inv.add(new ItemStack(Items.IRON_INGOT, 6));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            p.setExperienceLevels(20);
            if (supply.plan(agent, p, tasks, false) != null || ObsidianCast.plan(p, tasks) != null)
                throw new AssertionError("Missing helmet");
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            return false;
        }
        if (ticks > 2400 || p.getHealth() != 20 || !p.onGround() || p.isInLiquid()
                || !p.blockPosition().equals(start) && !p.blockPosition().equals(start.east())
                     && !p.blockPosition().equals(start.north())
                || !level.getBlockState(decoy).is(Blocks.OBSIDIAN)
                || !level.getBlockState(bank).is(Blocks.STONE)
                || !level.getBlockState(target.below()).is(Blocks.STONE)
                || level.getBlockState(target).is(Blocks.LAVA))
            throw new AssertionError("Unsafe bank at " + p.position() + " t=" + ticks);
        // Each sighting is independent. Come back to the bank if the portable
        // table's pickup took the worker onto the next dry block.
        if (job == null && !p.blockPosition().equals(start)) job = new Walk(start, 0.26);
        if (job == null) {
            if (p.getDeltaMovement().horizontalDistanceSqr() >= 0.0025 || p.isShiftKeyDown()) return false;
            if (!refusals && inv.countItem(Items.LAVA_BUCKET) == 1) {
                tasks.claims().reserveYard(new AABB(target));
                if (supply.plan(agent, p, tasks, true) != null) throw new AssertionError("Claim ignored");
                tasks.claims().releaseYard();
                level.setBlockAndUpdate(target.below(), Blocks.WATER.defaultBlockState());
                if (supply.plan(agent, p, tasks, true) != null) throw new AssertionError("Deep pool");
                level.setBlockAndUpdate(target.below(), Blocks.GRAVEL.defaultBlockState());
                if (supply.plan(agent, p, tasks, true) != null) throw new AssertionError("Unstable bed");
                level.setBlockAndUpdate(target.below(), Blocks.STONE.defaultBlockState());
                var candidate = supply.plan(agent, p, tasks, true);
                if (candidate == null) throw new AssertionError("No basin in sight at " + p.position());
                level.setBlockAndUpdate(target, Blocks.OBSIDIAN.defaultBlockState());
                if (candidate.action().tick(p) != Skill.Outcome.FAILED || inv.countItem(Items.LAVA_BUCKET) != 1
                        || !level.getBlockState(target).is(Blocks.OBSIDIAN) || supply.plan(agent, p, tasks, true) != null)
                    throw new AssertionError("Changed target was not declined");
                candidate.action().stop(p);
                level.setBlockAndUpdate(target, Blocks.WATER.defaultBlockState());
                refusals = true;
            }
            if (inv.countItem(Items.OBSIDIAN) == 4) {
                if (supply.plan(agent, p, tasks, true) != null) throw new AssertionError("Fifth cast");
                if (inv.countItem(Items.CRAFTING_TABLE) == 1) {
                    job = tasks.place("crafting_table", start.east(2));
                } else {
                    crafting = true;
                    job = tasks.craft("enchanting_table", 1);
                }
            } else {
                var plan = supply.plan(agent, p, tasks, true);
                if (plan == null) throw new AssertionError("No order at t=" + ticks + " " + p.position() + " " + MenuActions.inventory(p));
                Olympus.LOG.info("CAST tick={} job={} obsidian={}", ticks, plan.title(), inv.countItem(Items.OBSIDIAN));
                job = plan.action();
            }
        }
        var result = job.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS)
            throw new AssertionError("t=" + ticks + " " + job.detail() + " " + p.position() + " "
                    + level.getEntities(p, new AABB(target).inflate(4)).stream().map(e -> e.position()).toList());
        job = null;
        if (!crafting) return false;
        int wear = inv.getNonEquipmentItems().stream().filter(s -> s.is(Items.DIAMOND_PICKAXE))
                .mapToInt(ItemStack::getDamageValue).findFirst().orElse(-1);
        var stats = p.getStats();
        if (!refusals || wear != 4 || stats.getValue(Stats.BLOCK_MINED, Blocks.OBSIDIAN) != 4
                || stats.getValue(Stats.ITEM_PICKED_UP, Items.OBSIDIAN) != 4
                || stats.getValue(Stats.ITEM_CRAFTED, Items.BUCKET) != 1
                || stats.getValue(Stats.ITEM_CRAFTED, Items.ENCHANTING_TABLE) != 1
                || !level.getBlockState(target).is(Blocks.WATER) || !level.getFluidState(target).isSource()
                || inv.countItem(Items.IRON_INGOT) != 3 || inv.countItem(Items.BUCKET) != 1
                || inv.countItem(Items.LAVA_BUCKET) != 0 || inv.countItem(Items.OBSIDIAN) != 0
                || inv.countItem(Items.BOOK) != 0 || inv.countItem(Items.DIAMOND) != 0
                || inv.countItem(Items.ENCHANTING_TABLE) != 1)
            throw new AssertionError("Missing payments, pickup or water refill");
        Olympus.LOG.info("OBS_CAST ticks={} buckets=1 mined=4 picked=4 wear={} hp={} table=1", ticks, wear, p.getHealth());
        return true;
    }
}
