package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HighGroundTest {
    private static final BlockPos WALL = new BlockPos(-9, 86, 53);

    /** Cells that several of one crew looked at in the same moment. */
    @Test void theWallThatOneCannotReachRestsForAll() {
        var ground = new HighGround();
        ground.missed(WALL, 1000, HighGround.REST);
        for (var cell : new BlockPos[]{WALL, new BlockPos(-10, 86, 54), new BlockPos(-9, 86, 54), new BlockPos(-10, 86, 53), new BlockPos(-9, 86, 52)}) assertTrue(ground.rests(cell, 1001));
        assertFalse(ground.rests(new BlockPos(-5, 86, 49), 1001));
        assertFalse(ground.rests(WALL, 1000 + HighGround.REST));
    }

    @Test void aCutBesideItIsAReasonToTryAgain() {
        var ground = new HighGround();
        ground.missed(WALL, 0, HighGround.REST);
        ground.cut(WALL.offset(5, 0, 0));
        assertTrue(ground.rests(WALL, 1));
        ground.cut(WALL.offset(2, 0, 0));
        assertFalse(ground.rests(WALL, 1));
    }

    @Test void aShorterRestDoesNotEndALongerOne() {
        var ground = new HighGround();
        ground.missed(WALL, 0, HighGround.REST);
        ground.missed(WALL.above(), 0, HighGround.SOON);
        assertTrue(ground.rests(WALL, HighGround.SOON + 1));
    }

    @Test void itForgetsWhatIsOver() {
        var ground = new HighGround();
        for (int x = 0; x < 300; x += 3) ground.missed(new BlockPos(x, 80, 0), 0, HighGround.SOON);
        ground.missed(WALL, HighGround.SOON, HighGround.SOON);
        assertTrue(ground.rests(WALL, HighGround.SOON + 1));
    }
}
