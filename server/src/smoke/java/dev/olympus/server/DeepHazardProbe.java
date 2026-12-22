package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Disposable descending tunnel over a sealed lake. An ordinary cut must
 * reveal it, then the player must retrace the stairs and work a dry level. */
public final class DeepHazardProbe {
    private final MineTrail trail = new MineTrail();
    private final Agent miner = new Agent("Hades", "Hades");
    private final BlockPos start = new BlockPos(48, -48, 0);
    private final boolean sculk = "sculk".equals(System.getProperty("olympus.test.ironRoute"));
    private int ticks;
    private int lowest = start.getY();
    private Tasks.Completion result;
    private int pivot;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(120);
            for (var pos : BlockPos.betweenClosed(start.offset(-4, -12, -14), start.offset(14, 3, 4))) {
                var block = pos.equals(start) || pos.equals(start.above()) ? Blocks.AIR : Blocks.DEEPSLATE;
                if (!sculk && pos.getY() == -55) block = Blocks.LAVA;
                if (sculk && pos.equals(start.offset(6, -5, 0))) block = Blocks.SCULK;
                level.setBlock(pos, block.defaultBlockState(), 2);
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
        }
        if (!p.isAlive() || p.isInLava() || p.isOnFire() || p.getHealth() < 20)
            throw new AssertionError("Damaged while retreating " + p.blockPosition());
        lowest = Math.min(lowest, p.getBlockY());
        if (ticks == 6) {
            if (trail.branchLevel(start) != Prospect.DIAMOND_LEVEL || LavaWatch.visible(p, start, 2) != null)
                throw new AssertionError("Predicted a hidden hazard");
            tasks.start(miner, p, UUID.randomUUID(), new Prospect(tasks, Direction.EAST, false, trail,
                    Prospect.Goal.DIAMOND), end -> result = end);
        }
        if (result == null) return false;
        if (pivot == 0) {
            if (!result.status().equals("failed") || !result.detail().contains(sculk ? "sculk" : "lava")
                    || lowest > -52 || p.getBlockY() <= lowest || trail.branchLevel(p.blockPosition()) <= Prospect.DIAMOND_LEVEL)
                throw new AssertionError("Failed retreat " + result + " low=" + lowest + " at " + p.blockPosition());
            pivot = p.getBlockY();
            result = null;
            tasks.start(miner, p, UUID.randomUUID(), new Prospect(tasks, Direction.NORTH, false, trail,
                    Prospect.Goal.DIAMOND), end -> result = end);
            return false;
        }
        if (!result.status().equals("succeeded") || p.getBlockZ() > -6 || p.getBlockY() < -53
                || p.getBlockY() < Math.min(pivot, trail.branchLevel(p.blockPosition()))
                || trail.branchLevel(start.north(32)) != Prospect.DIAMOND_LEVEL)
            throw new AssertionError("Failed dry branch " + result + " at " + p.blockPosition());
        Olympus.LOG.info("DEEP HAZARD saw={} low={} turn={} dry={} ticks={}",
                sculk ? "sculk" : "lava", lowest, pivot, p.blockPosition(), ticks);
        return true;
    }
}
