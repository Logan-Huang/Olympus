package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Simulate a changed work face during the first swing. Never drop anything from that tree. */
final class TimberChangeProbe {
    private int ticks;
    private BlockPos first;
    private BlockPos spare;
    private boolean changed;

    boolean tick(ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        if (++ticks == 1) {
            check(p.getInventory().isEmpty(), "Started with items");
            level.getServer().tickRateManager().setTickRate(75);
            first = p.blockPosition().south(2);
            spare = p.blockPosition().north(3);
            for (var pos : new BlockPos[] {first, spare}) {
                level.setBlockAndUpdate(pos, Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(pos.above(), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            }
            command.accept("gather Atlas 1");
        }
        check(ticks < 1500, "Failed to gather from a different observed tree");
        if (!changed && p.isSwinging()) {
            check(level.getBlockState(first).is(Blocks.OAK_LOG), "First swing missed");
            level.setBlockAndUpdate(first, Blocks.STONE.defaultBlockState());
            changed = true;
        }
        if (!changed || p.getInventory().countItem(Items.OAK_LOG) == 0) return false;
        check(level.getBlockState(first).is(Blocks.STONE) && level.getBlockState(spare).isAir()
                && p.getInventory().countItem(Items.OAK_LOG) == 1, "Changed block or incorrect harvest");
        return true;
    }
}
