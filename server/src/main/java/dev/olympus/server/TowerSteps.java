package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Blocks that somebody of the crew has put under the own feet, so that whoever stands on them may take them out again. One
 * was left on a tower of 27 blocks for 9,000 ticks: boards are no natural ground, and nobody knew any more whose they were.
 *
 * <p>Whoever laid one stood on what is under it. So it is known without a look that the feet find a floor there, as long as
 * neither of the two has changed. In memory only, the overworld only, and never more than {@link #MOST}.
 */
final class TowerSteps {
    static final int MOST = 512;
    private static final Map<MinecraftServer, TowerSteps> KNOWN = new WeakHashMap<>();

    private final LinkedHashMap<BlockPos, Block> steps = new LinkedHashMap<>();

    static void laid(ServerLevel level, BlockPos pos, Block block) {
        if (level == level.getServer().overworld()) KNOWN.computeIfAbsent(level.getServer(), ignored -> new TowerSteps()).laid(pos, block);
    }

    /** It has become a piece of a house. What stands on it may still go. */
    static void stays(ServerLevel level, BlockPos pos) {
        var own = KNOWN.get(level.getServer());
        if (own != null) own.stays(pos);
    }

    static boolean own(ServerLevel level, BlockPos pos) {
        var own = KNOWN.get(level.getServer());
        return own != null && level == level.getServer().overworld() && own.own(pos);
    }

    /** Every change of a block in the world. One or two reads of the map. */
    static void changed(ServerLevel level, BlockPos pos, Block now) {
        if (KNOWN.isEmpty() || !level.getServer().isSameThread()) return;
        var own = KNOWN.get(level.getServer());
        if (own != null && level == level.getServer().overworld()) own.changed(pos, now);
    }

    void laid(BlockPos pos, Block block) {
        steps.putLast(pos.immutable(), block);
        if (steps.size() > MOST) steps.pollFirstEntry();
    }

    boolean own(BlockPos pos) { return steps.containsKey(pos); }

    /** Whatever is there now is not the crew's, and what stood on it has lost the floor that was known. */
    void changed(BlockPos pos, Block now) {
        if (steps.isEmpty()) return;
        var laid = steps.get(pos);
        // Grass grows over the earth of somebody's step.
        if (laid == now || laid == Blocks.DIRT && now == Blocks.GRASS_BLOCK) return;
        steps.remove(pos);
        steps.remove(pos.above());
    }

    void stays(BlockPos pos) { steps.remove(pos); }

    int size() { return steps.size(); }
}
