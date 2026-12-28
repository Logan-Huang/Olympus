package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CornerStepTest {
    private static final BlockPos HERE = new BlockPos(5, 71, -3);

    @Test void stepsTowardTheCellAndBackFromTheWall() {
        var off = CornerStep.off(HERE, HERE.west().below(), Direction.NORTH.ordinal());
        assertEquals(-CornerStep.OFF, off.x);
        assertEquals(CornerStep.OFF, off.z);
        off = CornerStep.off(HERE, HERE.south(), Direction.WEST.ordinal());
        assertEquals(CornerStep.OFF, off.x);
        assertEquals(CornerStep.OFF, off.z);
    }

    @Test void onlyRightBesideTheCellAndAcrossTheView() {
        assertNull(CornerStep.off(HERE, HERE.west(2), Direction.NORTH.ordinal()));
        assertNull(CornerStep.off(HERE, HERE.west().north(), Direction.NORTH.ordinal()));
        assertNull(CornerStep.off(HERE, HERE.north(), Direction.NORTH.ordinal()));
        assertNull(CornerStep.off(HERE, HERE.south(), Direction.NORTH.ordinal()));
        assertNull(CornerStep.off(HERE, HERE.below(), Direction.NORTH.ordinal()));
        // Turns with nobody.
        assertNull(CornerStep.off(HERE, HERE.west(), -1));
    }

    /** The feet stay over their own block, and the view then points clearly to the wall. From the middle it does not. */
    @Test void turnsTheStairAndKeepsTheBlockUnderTheFeet() {
        // Half a body is 0.3 wide. On a stair of the row the heels stay on the upper half, or the builder would sink into the cell.
        assertTrue(0.5 + CornerStep.OFF + CornerStep.NEAR - 0.3 < 0.5);
        // The nearest of the three spots across the face is a fifth of a block from its edge.
        double clear = Math.tan(Math.toRadians(45 + 7));
        assertTrue(0.5 + CornerStep.OFF - CornerStep.NEAR > (0.5 - CornerStep.OFF + CornerStep.NEAR + 0.2) * clear);
        assertFalse(0.5 > (0.5 + 0.2) * clear);
    }
}
