package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StepOffTest {
    /** A wall of the given height at each place, and the ground under everything. */
    private static Set<BlockPos> walls(int... xzTop) {
        var solid = new HashSet<BlockPos>();
        for (int i = 0; i < xzTop.length; i += 3) for (int y = 0; y < xzTop[i + 2]; y++) solid.add(new BlockPos(xzTop[i], y, xzTop[i + 1]));
        return solid;
    }

    private static boolean open(Set<BlockPos> solid, BlockPos feet, boolean climbs) { return StepOff.open(at -> at.getY() >= 0 && !solid.contains(at), at -> false, feet, climbs); }

    /** The outer corner at which ten people waited for the one who stood in it. Two sides are open, and it is nine blocks down. */
    @Test void theStepBesideSomebodyOnTheEdgeIsTheLastWayOut() {
        var solid = walls(0, 0, 9, 1, 0, 10, 0, -1, 13);
        var feet = new BlockPos(0, 9, 0);
        assertTrue(open(solid, feet, false), "Up onto the block beside it");
        solid.add(new BlockPos(1, 10, 0));
        assertFalse(open(solid, feet, false), "Nine blocks down are no way out");
        assertTrue(open(solid, feet, true), "On its own pillar it comes down as it went up");
    }

    /** The other one had a step beside it, and somebody laid the block over its head. */
    @Test void nobodyHopsUpWithABlockOverTheHead() {
        var feet = new BlockPos(0, 9, 0);
        for (var over : List.of(new BlockPos(0, 11, 0), new BlockPos(1, 11, 0))) {
            var solid = walls(0, 0, 9, 1, 0, 10, -1, 0, 13, 0, -1, 13);
            assertTrue(open(solid, feet, false));
            solid.add(over);
            assertFalse(open(solid, feet, false), over.toShortString());
        }
    }

    @Test void fourBlocksDownAreAWayOutAndFiveAreNot() {
        for (int top : new int[]{9, 7, 5, 4}) {
            var solid = walls(0, 0, 9, 1, 0, top, -1, 0, 13, 0, -1, 13, 0, 1, 13);
            assertEquals(top >= 5, open(solid, new BlockPos(0, 9, 0), false), "Down to " + top);
        }
    }

    /** Two side by side in the last two cells of an edge, each with the other one as its only way. */
    @Test void aCellInWhichAMateStandsIsNoWayOut() {
        var solid = walls(0, 0, 9, 1, 0, 9, -1, 0, 13, 0, -1, 13, 1, -1, 13, 2, 0, 13);
        var feet = new BlockPos(0, 9, 0);
        assertTrue(open(solid, feet, false));
        assertFalse(StepOff.open(at -> at.getY() >= 0 && !solid.contains(at), at -> at.getX() == 1, feet, false));
    }
}
