package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reconstruct the packed kiln below the Tide house porch in a disposable world. */
final class PackedPorchProbe {
    private static final BlockPos KILN = new BlockPos(-17, 90, 40);
    private static final BlockPos GOAL = new BlockPos(-15, 90, 54);
    private int ticks;
    private boolean invited, packed;
    private Skill job;
    private Tasks tasks;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Poseidon");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Poseidon") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            tasks = StockProbe.tasks();
            var level = p.level();
            level.getChunkAt(KILN);
            level.getChunkAt(GOAL);
            for (int side = -2; side <= 2; side++) {
                var at = KILN.south(side);
                for (int dy = 0; dy <= 3; dy++)
                    level.setBlockAndUpdate(at.east().above(dy), Blocks.OAK_PLANKS.defaultBlockState());
                level.setBlockAndUpdate(at.west(), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(at, Blocks.DIRT.defaultBlockState());
                for (int dy = 1; dy <= 3; dy++) level.setBlockAndUpdate(at.above(dy), Blocks.AIR.defaultBlockState());
                if (side >= 0) level.setBlockAndUpdate(at.above(3), Blocks.OAK_SLAB.defaultBlockState());
            }
            level.setBlockAndUpdate(KILN.below(), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(KILN, Blocks.FURNACE.defaultBlockState());
            tasks.claims().kilns.placed(p, KILN);
            p.snapTo(Vec3.atBottomCenterOf(KILN.north().above()));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 8));
        }
        if (ticks < 90) return false;
        if (!p.isAlive() || p.getHealth() < 20 || ticks > 900)
            throw new AssertionError("Lost the route at " + p.position() + " " + (job == null ? "-" : job.detail()));
        if (packed && job == null) {
            if (!p.onGround()) return false;
            if (!p.blockPosition().equals(KILN)) throw new AssertionError("Missed the sunken workstation");
            var install = Workshop.furnace(tasks, p, Direction.WEST, null);
            if (install instanceof Excavate cut && cut.target().equals(KILN.south()))
                throw new AssertionError("Dug a second furnace pit under the eaves");
            install.stop(p);
            job = new Walk(GOAL, 1.6).homeward().surfaceTrip(p.blockPosition());
        }
        if (job == null) job = tasks.claims().kilns.collect(tasks, p);
        if (job == null) return false;
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING) return false;
        Olympus.LOG.info("PORCH_PACK at={} tick={} status={} detail={}", p.position(), ticks, result, job.detail());
        if (result != Skill.Outcome.SUCCESS)
            throw new AssertionError("Stuck at " + p.position() + " " + job.detail());
        job.stop(p);
        if (!packed) {
            packed = true;
            job = null;
            return false;
        }
        if (p.getInventory().countItem(Items.FURNACE) != 1 || p.getInventory().countItem(Items.COBBLESTONE) != 8
                || !p.level().getBlockState(KILN.above(3)).is(Blocks.OAK_SLAB))
            throw new AssertionError("Lost kiln or damaged porch");
        return true;
    }
}
