package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dev.olympus.server.ScoutPorch.Floor.*;
import static org.junit.jupiter.api.Assertions.*;

class ScoutPorchTest {
    private static final BlockPos RALLY = new BlockPos(18, 13, 14);

    @Test void anInsideMissCanSeeTheSouthTreadLaterWithoutBacktracking() {
        var porch = new ScoutPorch();
        var lip = new BlockPos(18, 15, 17);
        var looked = new ArrayList<BlockPos>();
        assertNull(porch.row(lip, RALLY, (at, out) -> {
            looked.add(at);
            return at.equals(lip) ? PLANK : UNKNOWN;
        }));
        assertEquals(List.of(lip, lip.south()), looked);
        assertNull(porch.row(lip, RALLY, (at, out) -> fail("Repeated the same look")));
        // The scout already crossed the gap and stands on the far board, as in sixPocketSouth.
        var across = lip.south(2);
        looked.clear();
        assertEquals(Direction.SOUTH, porch.row(across, RALLY, (at, out) -> {
            looked.add(at);
            return at.equals(across.south(2)) ? TREAD : PLANK;
        }));
        assertEquals(List.of(across, across.south(), across.south(2)), looked);
        assertNull(porch.turn());
        assertNull(porch.row(across.south(), RALLY, (at, out) -> fail("Second exit offered")));
    }

    @Test void sideRowsStayOnTheirOwnPlanksInEveryOrientation() {
        for (var dir : Direction.Plane.HORIZONTAL) {
            var feet = RALLY.above(2).relative(dir, 3).relative(dir.getClockWise());
            var stair = feet.relative(dir, 4);
            var porch = new ScoutPorch();
            assertEquals(dir, porch.row(feet, RALLY, (at, out) -> {
                assertEquals(dir, out);
                return at.equals(stair) ? TREAD : PLANK;
            }));
            assertNull(porch.turn());
        }
    }

    @Test void northWallDetourLeavesASouthLookBeforeCrossingTheBrokenBoard() {
        var porch = new ScoutPorch();
        var lip = new BlockPos(18, 15, 17);
        // The westbound scout reached the north wall long before the opening.
        for (int z : List.of(10, 11)) for (int x = 16; x < 20; x++) {
            assertNull(porch.row(new BlockPos(x, 15, z), RALLY, (at, out) -> {
                assertEquals(Direction.NORTH, out);
                return at.getZ() == 9 ? UNKNOWN : PLANK;
            }));
        }
        assertNull(porch.row(new BlockPos(21, 15, 10), RALLY, (at, out) -> fail("Exceeded north budget")));
        var looked = new ArrayList<BlockPos>();
        assertEquals(Direction.SOUTH, porch.row(lip, RALLY, (at, out) -> {
            looked.add(at);
            if (at.equals(lip.south())) return GAP;
            if (at.equals(lip.west().south())) return UNKNOWN;
            return at.equals(lip.east().south(4)) ? TREAD : PLANK;
        }));
        assertEquals(lip.east(), porch.turn());
        assertEquals(List.of(lip, lip.south(), lip.west(), lip.west().south(), lip.east(), lip.east().south(),
                lip.east().south(2), lip.east().south(3), lip.east().south(4)), looked);
        assertNull(porch.row(lip.east(), RALLY, (at, out) -> fail("Second exit offered")));
    }

    @Test void gapDoesNotAuthorizeABlindSidestepOrSkippingAnotherMissingBoard() {
        var lip = RALLY.above(2).south(3);
        var porch = new ScoutPorch();
        var looked = new ArrayList<BlockPos>();
        assertNull(porch.row(lip, RALLY, (at, out) -> {
            looked.add(at);
            if (at.equals(lip.south()) || at.equals(lip.east().south(2))) return GAP;
            if (at.equals(lip.west())) return UNKNOWN;
            return at.getZ() == lip.getZ() + 4 ? TREAD : PLANK;
        }));
        assertEquals(List.of(lip, lip.south(), lip.west(), lip.east(), lip.east().south(), lip.east().south(2)), looked);
        assertNull(porch.turn());
    }

    @Test void reachingTheTurnRequiresFreshSightOfTheChosenLane() {
        var lip = RALLY.above(2).south(3);
        var porch = new ScoutPorch();
        var dir = porch.row(lip, RALLY, (at, out) -> {
            if (at.equals(lip.south())) return GAP;
            return at.getZ() == lip.getZ() + 4 ? TREAD : PLANK;
        });
        assertEquals(Direction.SOUTH, dir);
        assertEquals(lip.west(), porch.turn());
        assertFalse(porch.intact(lip, dir, (at, out) -> fail("Still at the lip")));
        assertFalse(porch.intact(lip.west(), dir, (at, out) -> {
            assertEquals(lip.west().getX(), at.getX());
            return at.equals(lip.west().south()) ? UNKNOWN : PLANK;
        }));
        assertTrue(porch.intact(lip.west(), dir, (at, out) -> at.equals(lip.west().south(4)) ? TREAD : PLANK));
    }

    @Test void noGuessAtACornerOrOverTheEdgeAndBoundedWorkOnMisses() {
        var porch = new ScoutPorch();
        for (var feet : List.of(RALLY, RALLY.east(2), RALLY.west(3).north(3)))
            assertNull(porch.row(feet, RALLY, (at, out) -> fail("No clear direction")));
        var looked = new ArrayList<BlockPos>();
        for (var dir : Direction.Plane.HORIZONTAL) {
            for (int z = -2; z < 2; z++) for (int x : List.of(3, 4)) {
                var feet = RALLY.above(2).relative(dir, x).relative(dir.getClockWise(), z);
                assertNull(porch.row(feet, RALLY, (at, out) -> {
                    looked.add(at);
                    return at.equals(feet.relative(dir)) ? GAP : PLANK;
                }));
            }
            assertNull(porch.row(RALLY.relative(dir, 5), RALLY, (at, out) -> fail("Survey budget exceeded")));
        }
        assertEquals(4 * 8 * 12, looked.size());
        assertNull(new ScoutPorch().row(RALLY.south(4), RALLY, (at, out) -> TREAD));
    }
}
