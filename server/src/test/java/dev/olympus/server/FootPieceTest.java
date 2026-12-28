package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FootPieceTest {
    @BeforeAll static void registry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void wholeBlocksAndPostsServeAsAStep() {
        assertTrue(FootPiece.fits(Blocks.OAK_LOG.defaultBlockState()));
        assertTrue(FootPiece.fits(Blocks.OAK_PLANKS.defaultBlockState()));
        assertTrue(FootPiece.fits(Blocks.STONE_BRICKS.defaultBlockState()));
    }

    @Test void whatWouldLieWrongOrIsNoStepDoesNot() {
        assertFalse(FootPiece.fits(Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X)), "a beam");
        assertFalse(FootPiece.fits(Blocks.OAK_STAIRS.defaultBlockState()));
        assertFalse(FootPiece.fits(Blocks.OAK_SLAB.defaultBlockState()));
        assertFalse(FootPiece.fits(Blocks.FURNACE.defaultBlockState()), "it has a front");
        assertFalse(FootPiece.fits(Blocks.OAK_DOOR.defaultBlockState()));
        assertFalse(FootPiece.fits(Blocks.GLASS_PANE.defaultBlockState()));
    }
}
