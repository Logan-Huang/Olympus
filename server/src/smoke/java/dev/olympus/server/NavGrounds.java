package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.function.IntBinaryOperator;

/**
 * Ground for the bench that is not grass: snow in every depth and what a walker has to go round or may not enter at all.
 * Each kind lies in a lane of its own, across the straight way, with grass on both sides of it unless the lane says otherwise.
 */
final class NavGrounds {
    static final int LENGTH = 20;
    private static final int HALF = 8, FROM = 8, TO = 11, WIDE = 4;
    /** Nobody may have a part of the body in these. */
    private static final Set<Block> INSIDE = Set.of(Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH, Blocks.CAMPFIRE);
    /** Nobody may stand on these. Ice is not one of them: it may be crossed at a walk. */
    private static final Set<Block> UNDER = Set.of(Blocks.POWDER_SNOW, Blocks.HONEY_BLOCK, Blocks.MAGMA_BLOCK, Blocks.FARMLAND, Blocks.CAMPFIRE);

    private NavGrounds() {}

    /** Snow over the whole lane, as many layers as asked for at a distance from the start. 9 stands for powder snow. */
    static void snow(ServerLevel level, BlockPos start, IntBinaryOperator layers) {
        for (int dx = -HALF; dx <= LENGTH + HALF; dx++) for (int dz = -HALF; dz <= HALF; dz++) {
            int deep = layers.applyAsInt(dx, dz);
            level.setBlock(start.offset(dx, 0, dz), deep == 9 ? Blocks.POWDER_SNOW.defaultBlockState()
                    : Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, deep), 2);
        }
    }

    static boolean ring(int dx, int dz) { return Math.max(Math.abs(dx), Math.abs(dz)) == 1; }

    /** Powder snow level with the ground and two blocks deep, under a thin cover everywhere else. */
    static void pit(ServerLevel level, BlockPos start) {
        snow(level, start, (dx, dz) -> 1);
        across(level, start.below(), Blocks.POWDER_SNOW.defaultBlockState());
        across(level, start.below(2), Blocks.POWDER_SNOW.defaultBlockState());
        across(level, start, Blocks.AIR.defaultBlockState());
    }

    /** A patch in the straight way, in the layer of {@code start}. */
    static void across(ServerLevel level, BlockPos start, BlockState state) {
        for (int dx = FROM; dx <= TO; dx++) for (int dz = -WIDE; dz <= WIDE; dz++) level.setBlock(start.offset(dx, 0, dz), state, 2);
    }

    /** Cactus stands apart from everything beside it. */
    static void cactus(ServerLevel level, BlockPos start) {
        for (int dx = FROM; dx <= TO; dx++) for (int dz = -WIDE; dz <= WIDE; dz++) if ((dx + dz) % 2 == 0) {
            level.setBlock(start.offset(dx, -1, dz), Blocks.SAND.defaultBlockState(), 2);
            level.setBlock(start.offset(dx, 0, dz), Blocks.CACTUS.defaultBlockState(), 2);
        }
    }

    static BlockState bushes() { return Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3); }

    /** Whether the body is in or on something it has to keep off. */
    static boolean trespass(ServerPlayer p) {
        var level = p.level();
        if (p.onGround() && UNDER.contains(level.getBlockState(BlockPos.containing(p.getX(), p.getY() - 0.06, p.getZ())).getBlock())) return true;
        return BlockPos.betweenClosedStream(p.getBoundingBox().deflate(1e-3)).anyMatch(at -> INSIDE.contains(level.getBlockState(at).getBlock()));
    }

    static Vec3 on(BlockPos start) { return Vec3.atBottomCenterOf(start); }
}
