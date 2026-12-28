package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class EyeRayTest {
    @BeforeAll static void blocks() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class World implements BlockGetter {
        final Map<BlockPos, BlockState> cells = new HashMap<>();
        final Set<BlockPos> parts = new HashSet<>();
        void lay(BlockPos pos, BlockState state) {
            cells.put(pos, state);
            parts.add(new BlockPos(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) { return cells.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return 384; }
        @Override public int getMinY() { return -64; }

        /** As a chunk gives them: it knows which of its parts are bare. */
        EyeRay.Cells cells(boolean knows, int[] asked) {
            return new EyeRay.Cells() {
                private boolean bare;
                @Override public BlockState at(int x, int y, int z) {
                    asked[knows ? 1 : 0]++;
                    bare = knows && !parts.contains(new BlockPos(x >> 4, y >> 4, z >> 4));
                    return getBlockState(new BlockPos(x, y, z));
                }
                @Override public boolean bare() { return bare; }
            };
        }
    }

    /** Whatever the game answers is the measure: full blocks, thin ones, water, a slab under water, grass, a hopper with its own shape for clicks, and other kinds of air. */
    @Test void answersAsTheGameDoes() {
        var kinds = List.of(Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState(),
                Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST), Blocks.OAK_FENCE.defaultBlockState(), Blocks.GLASS_PANE.defaultBlockState(),
                Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP).setValue(BlockStateProperties.WATERLOGGED, true), Blocks.HOPPER.defaultBlockState(),
                Blocks.CAULDRON.defaultBlockState(), Blocks.CAVE_AIR.defaultBlockState(), Blocks.VOID_AIR.defaultBlockState(), Blocks.SNOW.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState());
        var random = new Random(26);
        int hits = 0, wet = 0;
        long bare = 0;
        for (int yard = 0; yard < 40; yard++) {
            var world = new World();
            // Every other yard is wide, with a block here and there in a few parts of it and nothing at all in the others.
            boolean wide = yard % 2 == 1;
            for (int i = 0; i < (wide ? 40 : 1); i++) {
                int px = wide ? (random.nextInt(6) - 3) * 16 : -8, py = wide ? (random.nextInt(6) - 3) * 16 : -8, pz = wide ? (random.nextInt(6) - 3) * 16 : -8;
                for (int k = 0; k < 260; k++) world.lay(new BlockPos(px + random.nextInt(16), py + random.nextInt(16), pz + random.nextInt(16)), kinds.get(random.nextInt(kinds.size())));
            }
            for (int i = 0; i < 1_000; i++) {
                var from = point(random, wide ? 100 : 24);
                var look = new ClipContext(from, i % 200 == 0 ? from : point(random, wide ? 100 : 24), i % 2 == 0 ? ClipContext.Block.OUTLINE : ClipContext.Block.COLLIDER,
                        i % 3 == 0 ? ClipContext.Fluid.NONE : ClipContext.Fluid.ANY, CollisionContext.empty());
                var game = world.clip(look);
                var asked = new int[2];
                EyeRay.clip(world, look, world.cells(false, asked));
                var ours = EyeRay.clip(world, look, world.cells(true, asked));
                bare += asked[0] - asked[1];
                assertEquals(game.getType(), ours.getType());
                assertEquals(game.getBlockPos(), ours.getBlockPos());
                assertEquals(game.getDirection(), ours.getDirection());
                assertEquals(game.getLocation(), ours.getLocation());
                assertEquals(game.isInside(), ours.isInside());
                if (game.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) continue;
                hits++;
                if (!world.getFluidState(game.getBlockPos()).isEmpty()) wet++;
            }
        }
        assertTrue(hits > 5_000 && wet > 500, hits + " hits, " + wet + " of them in water or lava");
        assertTrue(bare > 100_000, bare + " cells passed without a question");
    }

    private static Vec3 point(Random random, double wide) { return new Vec3((random.nextDouble() - .5) * wide, (random.nextDouble() - .5) * wide, (random.nextDouble() - .5) * wide); }
}
