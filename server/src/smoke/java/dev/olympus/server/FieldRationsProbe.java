package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** A disappearing kitchen and only diagonal spaces for the portable oven. */
final class FieldRationsProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private final BlockPos start = new BlockPos(12, 72, 12);
    private Skill job;
    private int ticks;
    private boolean diagonal;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var tasks = StockProbe.tasks();
        var level = server.overworld();
        var inv = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(150);
            for (var cell : BlockPos.betweenClosed(start.offset(-5,-1,-5),start.offset(5,-1,5)))
                level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            for (var side : Direction.Plane.HORIZONTAL) {
                var at = start.relative(side);
                level.setBlockAndUpdate(at, Blocks.TORCH.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            inv.add(new ItemStack(Items.IRON_PICKAXE));
            inv.add(new ItemStack(Items.CRAFTING_TABLE));
            inv.add(new ItemStack(Items.FURNACE));
            inv.add(new ItemStack(Items.PORKCHOP, 3));
            inv.add(new ItemStack(Items.OAK_PLANKS, 48));
            return false;
        }
        if (ticks > 3000 || !p.isAlive()) throw new AssertionError("Rations stalled " + p.position());
        if (job == null) {
            if (!p.onGround()) return false;
            if (new Hunt.Supplies().choose(miner,p,tasks,tasks.settlement,false) != null)
                throw new AssertionError("Spending the last mining timber");
            inv.add(new ItemStack(Items.OAK_PLANKS, 6));
            var choice = new Hunt.Supplies().choose(miner,p,tasks,tasks.settlement,false);
            if (choice == null) throw new AssertionError("No local cook");
            job = choice.action();
            level.setBlockAndUpdate(start.north(3), Blocks.FURNACE.defaultBlockState());
            if (Solo.tick(job, p) != Skill.Outcome.RUNNING) throw new AssertionError("Cook failed to start");
            level.setBlockAndUpdate(start.north(3), Blocks.AIR.defaultBlockState());
            return false;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            if (!level.getBlockState(start.relative(side)).is(Blocks.TORCH)) throw new AssertionError("Damaged lighting");
            var box = start.relative(side).relative(side.getClockWise());
            if (level.getBlockState(box).is(Blocks.FURNACE)) diagonal = true;
        }
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (!diagonal || result != Skill.Outcome.SUCCESS || inv.countItem(Items.FURNACE) != 1
                || inv.countItem(Items.COOKED_PORKCHOP) != 3 || inv.countItem(Items.PORKCHOP) != 0
                || inv.countItem(Items.OAK_PLANKS) != 52 || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.FURNACE) != 1
                || !Farm.ready(p)) throw new AssertionError(job.detail() + " pack=" + MenuActions.inventory(p));
        Olympus.LOG.info("FIELD_RATIONS_OK ticks={} diagonal=true packed=true cooked=3 spentPlanks=2", ticks);
        return true;
    }
}
