package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** One coal, three jobs: a steak, then an ingot over the same fire, then the furnace back in the pack while it still burns. */
final class WarmKilnProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private final BlockPos start = new BlockPos(12, 72, 12), kiln = start.east(2);
    private Skill job;
    private int ticks, step, waited;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var tasks = StockProbe.tasks();
        var level = server.overworld();
        var inv = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(100);
            for (var cell : BlockPos.betweenClosed(start.offset(-4, -1, -4), start.offset(6, -1, 4)))
                level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(kiln, Blocks.FURNACE.defaultBlockState(), 3);
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            inv.add(new ItemStack(Items.STONE_PICKAXE));
            inv.add(new ItemStack(Items.BEEF));
            inv.add(new ItemStack(Items.RAW_IRON));
            inv.add(new ItemStack(Items.COAL, 3));
            inv.add(new ItemStack(Items.OAK_PLANKS, 2));
            return false;
        }
        if (ticks > 1500 || !p.isAlive()) throw new AssertionError("Kiln stalled at step " + step);
        if (!p.onGround() || ticks < 20) return false;
        if (job == null) {
            job = switch (step) {
                case 0 -> new Smelt("cooked_beef", 1, kiln);
                case 1 -> new Smelt("iron_ingot", 1, kiln);
                default -> tasks.claims().kilns.collect(tasks, p);
            };
            // A station is left alone for a few seconds after somebody put it down.
            if (job == null && ++waited > 300) throw new AssertionError("Furnace left behind");
            return false;
        }
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError("Step " + step + ": " + job.detail());
        job = null;
        if (step == 0) {
            if (!level.getBlockState(kiln).getValue(net.minecraft.world.level.block.FurnaceBlock.LIT)) throw new AssertionError("The fire went out");
            tasks.claims().kilns.placed(p, kiln);
        }
        if (++step < 3) return false;
        if (inv.countItem(Items.COAL) != 2 || inv.countItem(Items.OAK_PLANKS) != 2 || inv.countItem(Items.IRON_INGOT) != 1
                || inv.countItem(Items.COOKED_BEEF) != 1 || inv.countItem(Items.FURNACE) != 1
                || level.getBlockEntity(kiln) instanceof FurnaceBlockEntity)
            throw new AssertionError("Wrong pack " + MenuActions.inventory(p));
        Olympus.LOG.info("WARM_KILN_OK ticks={} coalUsed=1 boardsUsed=0", ticks);
        return true;
    }
}
