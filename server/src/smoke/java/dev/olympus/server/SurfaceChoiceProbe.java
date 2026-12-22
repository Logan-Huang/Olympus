package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Phase 73 only. A known stair is available to Hades alongside the scout's natural caves. */
public final class SurfaceChoiceProbe {
    private SurfaceChoiceProbe() {}

    public static void prepare(ServerPlayer scout, BlockPos top) {
        var player = (EntityPlayerMPFake) scout;
        var tasks = StockProbe.tasks();
        var trail = new MineTrail();
        int depth = top.getY() - 16;
        for (int i = 0; i <= depth; i++) {
            var step = top.east(i).below(i);
            player.level().setBlockAndUpdate(step.below(), Blocks.STONE.defaultBlockState());
            if (i > 0) {
                for (int y = 0; y < 4; y++) {
                    player.level().setBlockAndUpdate(step.above(y).north(), Blocks.STONE.defaultBlockState());
                    player.level().setBlockAndUpdate(step.above(y).south(), Blocks.STONE.defaultBlockState());
                }
                player.level().setBlockAndUpdate(step.above(3), Blocks.STONE.defaultBlockState());
            }
            trail.record(step);
        }
        player.snapTo(Vec3.atBottomCenterOf(top.east(depth).below(depth)));
        player.setOnGround(true);
        tasks.landmarks.prospect(player, tasks, trail, 5, 0);
        player.snapTo(Vec3.atBottomCenterOf(top));
        player.setOnGround(true);
        if (new LandmarkSight(player, tasks.claims()).mouth(top, Direction.EAST) != null)
            throw new AssertionError("Mistook a one-wide descending staircase for a cave");
        var choice = tasks.landmarks.prospect(player, tasks, new MineTrail(), 5, 0);
        if (choice == null || !choice.goal().objective().equals("Reuse a surveyed mine"))
            throw new AssertionError("Lost the shared mine fallback " + choice);
    }

    public static void choose(ServerPlayer miner) {
        var tasks = StockProbe.tasks();
        var choice = tasks.landmarks.prospect((EntityPlayerMPFake) miner, tasks, new MineTrail(), 8, 0);
        if (choice == null || !choice.goal().objective().equals("Return to a known cave"))
            throw new AssertionError("Ignored nearby cave for shared stair " + choice);
    }
}
