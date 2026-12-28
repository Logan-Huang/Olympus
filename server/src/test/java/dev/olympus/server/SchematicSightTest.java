package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchematicSightTest {
    @BeforeAll static void blocks() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    /** Stone everywhere. Counts who asks for a block. */
    private static final class Stone implements BlockGetter {
        int asked;
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) { asked++; return Blocks.STONE.defaultBlockState(); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return 384; }
        @Override public int getMinY() { return -64; }
    }

    @Test void aBlockThatNobodyHasSeenIsOpenAndTheWorldIsNotAsked() {
        var world = new Stone();
        var sight = new SchematicSight(BlockPos.ZERO, new BlockPos(8, 8, 8));
        var floor = new BlockPos(3, 0, 3);
        assertTrue(sight.state(world, floor).isAir());
        assertEquals(0, world.asked);
        sight.learn(floor);
        assertTrue(sight.state(world, floor).is(Blocks.STONE));
        assertTrue(sight.state(world, floor.east()).isAir(), "its neighbour is a guess");
        assertEquals(1, world.asked);
    }

    /** The cells of a line are those that a look at every third of a block finds, inside the site and nowhere else. */
    @Test void aLineShowsTheCellsItGoesThrough() {
        var random = new java.util.Random(3);
        BlockPos min = new BlockPos(-6, -4, -5), max = new BlockPos(7, 9, 6);
        for (int i = 0; i < 500; i++) {
            Vec3 eye = point(random), end = i % 50 == 0 ? eye : point(random);
            var sight = new SchematicSight(min, max);
            sight.along(eye, end);
            var cells = new java.util.HashSet<BlockPos>();
            int steps = (int) Math.ceil(eye.distanceTo(end) / 0.3);
            for (int s = 0; s < steps; s++) cells.add(BlockPos.containing(eye.lerp(end, s / (double) steps)));
            cells.removeIf(at -> at.getX() < -6 || at.getX() > 7 || at.getY() < -4 || at.getY() > 9 || at.getZ() < -5 || at.getZ() > 6);
            assertEquals(cells.size(), sight.size());
            for (var at : cells) assertTrue(sight.known(at));
        }
    }

    /** The furnaces and tables of the crew stand there. The work on the house takes that ground for unseen, as before. */
    @Test void theGroundRoundTheSiteIsKeptApart() {
        var sight = new SchematicSight(BlockPos.ZERO, new BlockPos(9, 5, 9));
        sight.along(new Vec3(5.5, 1.5, 5.5), new Vec3(-20.5, 1.5, 5.5));
        assertTrue(sight.known(new BlockPos(0, 1, 5)));
        assertFalse(sight.known(new BlockPos(-1, 1, 5)));
        assertTrue(sight.knownRound(new BlockPos(0, 1, 5)));
        assertTrue(sight.knownRound(new BlockPos(-8, 1, 5)));
        assertFalse(sight.knownRound(new BlockPos(-9, 1, 5)), "eight blocks and no more");
        assertFalse(sight.knownRound(new BlockPos(-3, 2, 5)), "nobody has looked there");
        assertEquals(6, sight.size());
    }

    private static Vec3 point(java.util.Random random) { return new Vec3(random.nextDouble() * 22 - 11, random.nextDouble() * 22 - 11, random.nextDouble() * 22 - 11); }
}
