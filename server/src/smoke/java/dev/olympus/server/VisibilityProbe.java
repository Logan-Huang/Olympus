package dev.olympus.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

/** Disposable flat world only. Verify the far edge and that occlusion still wins. */
public final class VisibilityProbe {
    private VisibilityProbe() {}
    public static void check(ServerPlayer p) {
        var level = p.level();
        var from = p.blockPosition().above();
        var near = from.east(8);
        var target = from.east(95);
        var distant = from.east(98);
        // The fixture runs on the very first spawn tick. Prepare every
        // intervening test chunk so that an unloaded gap cannot pass as range.
        for (int i = 0; i <= 98; i += 16) level.getChunkAt(from.east(i));
        level.getChunkAt(distant);
        level.setBlockAndUpdate(target, Blocks.DIAMOND_ORE.defaultBlockState());
        level.setBlockAndUpdate(distant, Blocks.GOLD_ORE.defaultBlockState());
        level.setBlockAndUpdate(near, Blocks.STONE.defaultBlockState());
        if (Sight.sees(p, target)) throw new AssertionError("Sight through a wall");
        level.setBlockAndUpdate(near, Blocks.AIR.defaultBlockState());
        if (!Sight.sees(p, target) || p.isWithinBlockInteractionRange(target, 0))
            throw new AssertionError("Far eye ray unavailable or invalid extended reach at " + p.getEyePosition()
                    + " target=" + target + " loaded=" + NavigationTerrain.loaded(level, from, target));
        level.setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
        if (Sight.sees(p, distant)) throw new AssertionError("Unbounded vision");
        level.setBlockAndUpdate(distant, Blocks.AIR.defaultBlockState());
        LoggerFactory.getLogger("olympus-test").info("SIGHT visible=95 occluded=false reach=false beyond96=false");
    }
}
