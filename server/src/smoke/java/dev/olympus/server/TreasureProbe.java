package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.Vec3;

/** Disposable shore. Verify dry misses, a deep access step and a submerged column. */
public final class TreasureProbe {
    private BlockPos top;
    private int ticks, phase;
    private Skill work;
    private boolean excavated;
    private int paid;
    private boolean reachedThird, usedStep;
    private TreasureFinds reports = new TreasureFinds();
    private FieldOfView vision;

    public boolean tick(MinecraftServer server, ServerPlayer worker, java.util.function.Consumer<String> command) {
        var p = (EntityPlayerMPFake) worker;
        var tasks = StockProbe.tasks();
        var level = server.overworld();
        check(++ticks < 1800 && p.isAlive(), "timed out in phase " + phase + " at " + p.position());
        if (top == null) {
            server.tickRateManager().setTickRate(80);
            top = new BlockPos(TreasureSite.column(p.getBlockX()), p.getBlockY() - 1, TreasureSite.column(p.getBlockZ()));
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                var here = top.offset(x, 0, z);
                level.setBlockAndUpdate(here.below(), Blocks.SANDSTONE.defaultBlockState());
                level.setBlockAndUpdate(here, Blocks.SAND.defaultBlockState());
            }
            level.setBlockAndUpdate(top.east(3), Blocks.WATER.defaultBlockState());
            p.getInventory().add(new ItemStack(Items.SAND, 3));
            p.snapTo(Vec3.atBottomCenterOf(top.above().north(3)), 0, 0);
            return false;
        }
        if (!p.onGround() && work == null) return false;
        if (work == null && phase >= 2) {
            // Discovery must start from actual eye rays. Do not pass a target to the planner.
            vision.observe(p);
            work = vision.treasure.plan(p, tasks);
            if (work == null) return false;
            check(vision.treasure.plan(p, tasks) == null, "duplicate dig");
        } else if (work == null) {
            int tick = server.getTickCount();
            check(Sight.hits(Sight.soil(p, Vec3.atCenterOf(top).add(0, .49, 0)), top), "hidden sand");
            reports.seen(p, top, level.getBlockState(top), tick);
            check(reports.plan(p, tasks) == null, "dug without seeing water");
            var sea = top.east(3);
            check(Sight.hits(Sight.ray(p, Vec3.atCenterOf(sea).add(0, .37, 0), 8, ClipContext.Fluid.ANY), sea), "hidden water");
            reports.seen(p, sea, level.getBlockState(sea), tick);
            check(StructureChest.visible(p, top.below()) == null, "saw through sand");
            work = reports.plan(p, tasks);
            check(work != null && reports.plan(p, tasks) == null, "no unique beach claim");
        }
        int before = TreasureDig.stock(p);
        var outcome = work.tick(p);
        if (phase == 6) {
            // Count actual placement debits on action ticks separately from later sand pickups.
            paid += Math.max(0, before - TreasureDig.stock(p));
            reachedThird |= level.getBlockState(top.below(2)).isAir();
            usedStep |= p.blockPosition().equals(top.north()) && level.getBlockState(top.north()).isAir();
        }
        boolean wet = phase == 3 || phase == 4;
        if (wet) check(!p.isInLiquid(), "left dry bank");
        if (wet ? !level.getBlockState(top.below()).is(Blocks.SAND) : level.getBlockState(top).isAir()) excavated = true;
        if (phase == 5) {
            check(Protection.blocked(level, top.below(2)), "fixture protection missing");
            check(level.getBlockState(top.below()).is(Blocks.SAND) && level.getBlockState(top.below(2)).is(Blocks.SAND),
                    "worker dug into the protected boundary");
        }
        if (outcome == Skill.Outcome.RUNNING) return false;
        work.stop(p);
        check(excavated, "dig failed " + work.detail() + " at " + p.position());
        if (phase == 0) {
            check(outcome == Skill.Outcome.FAILED && level.getBlockState(top).is(Blocks.SAND),
                    "miss not refilled " + work.detail() + " at " + p.position());
            check(reports.plan(p, tasks) == null, "repeated a miss");
            level.setBlockAndUpdate(top.below(), Blocks.CHEST.defaultBlockState());
            var chest = (ChestBlockEntity) level.getBlockEntity(top.below());
            chest.setLootTable(BuiltInLootTables.BURIED_TREASURE);
            chest.setLootTableSeed(817);
            p.snapTo(Vec3.atBottomCenterOf(top.above().north(3)), 0, 0);
            work = null;
            reports = new TreasureFinds();
            excavated = false;
            phase++;
            return false;
        }
        if (phase == 6) {
            check(outcome == Skill.Outcome.FAILED && reachedThird && usedStep && paid == 4
                    && p.getBlockY() == top.getY() + 1 && level.getBlockState(top.north()).is(Blocks.SAND),
                    "deep miss or step incomplete " + work.detail() + " at " + p.position() + " paid=" + paid);
            for (int depth = 0; depth < 3; depth++)
                check(level.getBlockState(top.below(depth)).is(Blocks.SAND), "unfilled layer " + depth);
        } else if (phase == 5) {
            check(outcome == Skill.Outcome.FAILED && level.getBlockState(top).is(Blocks.SAND),
                    "failed to refill before protected boundary");
        } else if (phase == 4) {
            check(outcome == Skill.Outcome.FAILED && level.getBlockState(top.below()).is(Blocks.SAND)
                    && level.getBlockState(top).is(Blocks.WATER), "submerged miss not restored " + work.detail());
        } else {
            check(outcome == Skill.Outcome.SUCCESS, "loot failed " + work.detail() + " at " + p.position());
            var chest = (ChestBlockEntity) level.getBlockEntity(top.below(phase == 2 ? 3 : phase == 3 ? 2 : 1));
            check(chest.getLootTable() == null && chest.isEmpty() && p.getInventory().countItem(Items.HEART_OF_THE_SEA) == phase,
                    "missing treasure phase " + phase);
            if (phase == 2) check(p.getBlockY() == top.getY() + 1 && level.getBlockState(top.north()).is(Blocks.SAND),
                    "failed to return and restore the step");
        }
        check(p.containerMenu == p.inventoryMenu, "left menu open");
        if (phase < 6) {
            phase++;
            // Stay clear of both the protected Y -55 fixture and flat-world bedrock.
            if (phase == 2) top = top.above(18);
            // Probe the protected layer, then return to the high beach for a deep miss.
            if (phase == 5) top = top.atY(-53);
            if (phase == 6) top = top.atY(-43);
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                var here = top.offset(x, 0, z);
                for (int i = 4; i > 0; i--) level.setBlockAndUpdate(here.below(i), Blocks.SANDSTONE.defaultBlockState());
                level.setBlockAndUpdate(here, Blocks.SAND.defaultBlockState());
            }
            level.setBlockAndUpdate(top.east(3), Blocks.WATER.defaultBlockState());
            if (phase < 4) {
                var box = top.below(phase == 2 ? 3 : 2);
                level.setBlockAndUpdate(box, Blocks.CHEST.defaultBlockState());
                var chest = (ChestBlockEntity) level.getBlockEntity(box);
                chest.setLootTable(BuiltInLootTables.BURIED_TREASURE);
                chest.setLootTableSeed(817);
            }
            if (phase == 2 || phase >= 5) level.setBlockAndUpdate(top.below(2), Blocks.SAND.defaultBlockState());
            level.setBlockAndUpdate(top.below(), Blocks.SAND.defaultBlockState());
            level.setBlockAndUpdate(top, phase == 3 || phase == 4 ? Blocks.WATER.defaultBlockState() : Blocks.SAND.defaultBlockState());
            p.getInventory().add(new ItemStack(Items.SAND, 4));
            p.snapTo(Vec3.atBottomCenterOf(top.above().north(3)), 0, 0);
            work = null;
            vision = new FieldOfView();
            excavated = false;
            return false;
        }
        Olympus.LOG.info("TREASURE_PASS ticks={} dryMiss=refilled wetMiss=refilled deep=3 paid={} heart=3 protected=true", ticks, paid);
        return true;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
