package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable coastal meadow. Reuse the full gallery test after the crew finds its own vantage point. */
final class ClearingProbe {
    private final BayHouseProbe build = new BayHouseProbe();
    private int row = -24;
    private boolean approached;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        if (row <= 26) {
            // Starting bank and a five-wide causeway. The only 11-wide opening starts nine blocks away.
            for (int x = -24; x <= 24; ++x) {
                int half = row >= -2 && row <= 0 ? 7 : row > 0 && row <= 8 ? 2 : row >= 9 && row <= 17 ? 5 : -1;
                if (Math.abs(x) <= half) continue;
                if (row == 8 && Math.abs(x) >= 3 && Math.abs(x) <= 5) {
                    for (int y = -60; y < -56; y++)
                        level.setBlockAndUpdate(new BlockPos(x, y, row), Blocks.BIRCH_LOG.defaultBlockState());
                    level.setBlockAndUpdate(new BlockPos(x, -56, row), Blocks.BIRCH_LEAVES.defaultBlockState()
                            .setValue(LeavesBlock.PERSISTENT, true));
                } else level.setBlockAndUpdate(new BlockPos(x, -61, row), Blocks.WATER.defaultBlockState());
            }
            row++;
            return false;
        }
        if (level.getBlockState(new BlockPos(-2, -60, 8)).isAir())
            approached |= server.getPlayerList().getPlayers().stream().anyMatch(p -> p.getBlockZ() > 2);
        if (!build.tick(server, command)) return false;
        check(approached, "No walk beyond the starting bank");
        check(level.getBlockState(new BlockPos(0, -60, 11)).is(Blocks.BIRCH_DOOR), "Wrong clearing");
        for (int x : new int[]{-5,-4,-3,3,4,5}) {
            for (int y = -60; y < -56; ++y)
                check(level.getBlockState(new BlockPos(x, y, 8)).is(Blocks.BIRCH_LOG), "Changed a shoulder trunk");
            check(level.getBlockState(new BlockPos(x, -56, 8)).is(Blocks.BIRCH_LEAVES), "Cut a crown");
            check(level.getBlockState(new BlockPos(x, -61, 7)).is(Blocks.WATER), "Filled the shoreline");
        }
        LoggerFactory.getLogger("olympus-test").info("CLEARING gallery=11x7 lane=5 trunks_preserved=6 door=0,-60,11");
        return true;
    }
}
