package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class FootholdTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Ground implements BlockGetter {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();
        Ground put(int x, int y, int z, Block block) { return put(x, y, z, block.defaultBlockState()); }
        Ground put(int x, int y, int z, BlockState state) {
            blocks.put(new BlockPos(x, y, z), state);
            return this;
        }
        @Override public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public int getHeight() { return 384; }
        @Override public int getMinY() { return -64; }
    }

    /** Orion over the eaves of a lodge: held by one or two hundredths of the lower half of a stair, which is in the cell of the feet. */
    @Test void findsTheLowerHalfOfAStairAtTheCornerOfTheEaves() {
        var ground = new Ground();
        for (int x = 296; x <= 302; x++) ground.put(x, -44, 0, Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH))
                .put(x, -43, 1, Blocks.SPRUCE_PLANKS);
        var at = new Vec3(295.71, -43.5, -0.28);
        assertEquals(new BlockPos(296, -44, 0), Foothold.under(ground, at));
        // With a block over the stair nobody can stand there.
        assertNull(Foothold.under(ground.put(296, -42, 0, Blocks.DIRT), at));
    }

    /** Hephaestus on the corner of a pillar, with the middle of the body almost a block away from the middle of it. */
    @Test void findsThePillarFromItsCorner() {
        var ground = new Ground().put(511, -44, -1, Blocks.DIRT);
        assertEquals(new BlockPos(511, -43, -1), Foothold.under(ground, new Vec3(510.82, -43, -1.21)));
        assertNull(Foothold.under(ground, new Vec3(510.69, -43, -1.21)));
    }

    @Test void staysWhereTheMiddleOfTheBodyIsCarried() {
        var ground = new Ground().put(0, 63, 0, Blocks.DIRT).put(1, 63, 0, Blocks.DIRT);
        assertEquals(new BlockPos(0, 64, 0), Foothold.under(ground, new Vec3(0.95, 64, 0.5)));
        // Low things that somebody stands on: the lower half of a stair and a path.
        ground.put(5, 64, 5, Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH)).put(8, 63, 8, Blocks.DIRT_PATH);
        assertEquals(new BlockPos(5, 64, 5), Foothold.under(ground, new Vec3(5.5, 64.5, 5.2)));
        assertEquals(new BlockPos(8, 63, 8), Foothold.under(ground, new Vec3(8.5, 63.9375, 8.5)));
    }

    @Test void takesTheNearestOfSeveralAndNoneAtAnotherHeight() {
        var ground = new Ground().put(1, 63, 0, Blocks.DIRT).put(0, 63, 1, Blocks.DIRT).put(-1, 62, 0, Blocks.DIRT);
        assertEquals(new BlockPos(1, 64, 0), Foothold.under(ground, new Vec3(0.8, 64, 0.75)));
        assertEquals(new BlockPos(0, 64, 1), Foothold.under(ground, new Vec3(0.75, 64, 0.8)));
        assertNull(Foothold.under(ground, new Vec3(0.2, 64, 0.5)));
    }

    /** Two on a pillar seven blocks up: the one from the corner went to the exact middle and pushed the other off the far side. */
    @Test void leavesRoomForAMateOnTheSameBlock() {
        assertFalse(Foothold.stands(-0.3, -0.29, false));
        assertTrue(Foothold.stands(-0.3, -0.29, true));
        assertTrue(Foothold.stands(0.05, -0.1, false));
        assertFalse(Foothold.stands(-0.45, 0, true), "too close to the edge for a push");
    }
}
