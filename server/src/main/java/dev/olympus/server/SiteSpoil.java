package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

import java.util.function.Predicate;

/**
 * What comes off a building site while it is cleared. Tufts, leaves and snow are left where they fall. Earth fills holes
 * and carries climbs later, so one builder walks once over the place where it has cut a mound away.
 */
final class SiteSpoil {
    /** For the next climb of one builder. */
    private static final int CLIMB = 16;
    /** Ticks that somebody may hit at one block without the tool for it. */
    private static final int BY_HAND = 160;
    private AABB ground;

    /** Cut without a stop for the drop: worth nothing here, or picked up later with the rest. */
    static boolean light(BlockState state) {
        return state.is(Blocks.SNOW) || state.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock || state.canBeReplaced() || EarthLoad.soil(state);
    }

    /**
     * The same for sand and rock that the house takes no more of. At five lodges by the sea each of some 470 such cells took 12 to 18
     * ticks longer than a cell of earth, because the builder waited until the drop was in the pack.
     * @param owed whether the house still takes more of an item than the crew carries
     */
    static boolean light(BlockState state, Predicate<String> owed) {
        if (light(state)) return true;
        String block = SchematicPlan.path(state.getBlock());
        // Glass is made of either sand, and a furnace of either stone.
        return switch (block) {
            case "stone", "deepslate" -> !owed.test("cobblestone") && !owed.test("cobbled_deepslate");
            case "sand", "red_sand" -> !owed.test("sand") && !owed.test("red_sand");
            case "sandstone", "red_sandstone", "gravel", "granite", "diorite", "andesite", "tuff" -> !owed.test(block);
            default -> false;
        };
    }

    /**
     * Rock that comes out under bare hands and leaves nothing, as for every player: sandstone in 80 ticks, stone in 150. Where nobody
     * wants the drop that beats a pickaxe of one's own. At six lodges the crew spent 4,500 to 10,500 ticks on the way to one, and the
     * ground stood still meanwhile.
     */
    static boolean byHand(BlockState state, Predicate<String> owed) {
        float hardness = state.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return !light(state) && light(state, owed) && hardness > 0 && hardness * (state.requiresCorrectToolForDrops() ? 100 : 30) <= BY_HAND;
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
