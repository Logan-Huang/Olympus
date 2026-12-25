package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

/**
 * What comes off a building site while it is cleared. Tufts, leaves and snow are left where they fall. Earth fills holes
 * and carries climbs later, so one builder walks once over the place where it has cut a mound away.
 */
final class SiteSpoil {
    /** For the next climb of one builder. */
    private static final int CLIMB = 16;
    private AABB ground;

    /** Cut without a stop for the drop: worth nothing here, or picked up later with the rest. */
    static boolean light(BlockState state) {
        return state.is(Blocks.SNOW) || state.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock || state.canBeReplaced() || EarthLoad.soil(state);
    }

    /**
     * What a floor block does not simply replace: a drift, and double grass whose upper half catches every click from above.
     * It goes with the rest of the plot, in one round, instead of with a walk for each cell when the floor is laid.
     */
    static boolean sweeps(BlockState state) {
        return state.is(Blocks.SNOW) ? state.getValue(BlockStateProperties.LAYERS) > 1
                : state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && NavigationTerrain.cover(state);
    }

    /** {@code state} came out of this cell. */
    void cut(BlockState state, BlockPos at) {
        if (state == null || !EarthLoad.soil(state)) return;
        var patch = new AABB(at).inflate(2);
        ground = ground == null ? patch : ground.minmax(patch);
    }

    boolean lies() { return ground != null; }

    /** So much earth is of use in one pack while that many holes are open. More of it may lie. */
    static int enough(int holes) { return Math.min(64, CLIMB + holes); }

    /** Over the place once, or null when there is enough earth in the pack. */
    Skill walk(Claims claims, int held, int holes) {
        var over = ground;
        ground = null;
        return over == null || held >= enough(holes) ? null : new DropWalk(claims, Items.DIRT, over, enough(holes));
    }
}
