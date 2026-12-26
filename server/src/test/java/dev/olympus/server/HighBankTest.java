package dev.olympus.server;

import dev.olympus.server.WaterCrossing.ShelfView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class HighBankTest {
    private static final BlockPos POST = new BlockPos(192, 65, 192);
    private static final Vec3 FEET = Vec3.atBottomCenterOf(POST);
    private static final Vec3 OFFSET = new Vec3(192.758, 65, 192.531);
    private static final Vec3 WEST_LIP = new Vec3(192.18064, 65, 192.51677);
    private static final double SURFACE = 62 + 8.0 / 9;

    @Test void theProposedNorthPeekNeedsOnlyItsOwnVisibleHeadroom() {
        var landing = POST.north().below(4);
        var water = new BlockHitResult(new Vec3(192.506, SURFACE, 191.084), Direction.UP, landing.above(), false);
        assertTrue(WaterCrossing.floodedLanding(landing, cell -> {
            assertEquals(landing, cell, "another edge cannot decide this landing");
            return WaterCrossing.lowerHit(OFFSET, cell, aim -> {
                assertEquals(191.05, aim.z, 1e-8);
                return water;
            });
        }));
        assertFalse(WaterCrossing.floodedLanding(POST.east().below(4), cell -> water));
        assertFalse(WaterCrossing.floodedLanding(POST.north().below(2), cell -> water));
    }

    @Test void aHiddenWestLandingStillGetsItsOrdinaryPeek() {
        var landing = POST.west().below(4);
        var lip = new BlockHitResult(new Vec3(192.034, 65, 192.518), Direction.UP, POST.below(), false);
        assertFalse(WaterCrossing.floodedLanding(landing, cell -> WaterCrossing.lowerHit(OFFSET, cell, aim -> {
            assertEquals(191.05, aim.x, 1e-8);
            return lip;
        })));
        assertFalse(WaterCrossing.floodedLanding(landing, cell -> null));
    }

    @Test void aDryLedgeWithNoWaterHitIsNotSuppressed() {
        var landing = POST.north().below(4);
        assertFalse(WaterCrossing.floodedLanding(landing, cell -> WaterCrossing.lowerHit(OFFSET, cell,
                aim -> BlockHitResult.miss(aim, Direction.UP, BlockPos.containing(aim)))));
    }

    @Test void aWestPeekRevealsTheExactObscuredHeadCellFromTheSamePost() {
        var landing = POST.west().below(4);
        var lip = new BlockHitResult(new Vec3(192.034, 65, 192.518), Direction.UP, POST.below(), false);
        assertEquals(ShelfView.POST, WaterCrossing.classifyShelf(OFFSET, landing, lip, p -> fail("hidden water")));
        assertTrue(WaterCrossing.approachedLip(OFFSET, WEST_LIP, landing));
        var water = new BlockHitResult(new Vec3(191.07631, SURFACE, 192.50039), Direction.UP, landing.above(), false);
        assertEquals(ShelfView.FLOODED, WaterCrossing.classifyShelf(WEST_LIP, landing, water, landing.above()::equals));
        assertEquals(ShelfView.OTHER, WaterCrossing.classifyShelf(WEST_LIP, landing, water, p -> false));
        assertEquals(ShelfView.OTHER, WaterCrossing.classifyShelf(WEST_LIP, landing, null, p -> fail("no sight")));
        assertEquals(ShelfView.OTHER, WaterCrossing.classifyShelf(WEST_LIP, POST.north().below(4), water,
                p -> fail("wrong landing")));
    }

    @Test void changedFootingOrNoApproachCannotResumeAFailedShelf() {
        var landing = POST.west().below(4);
        assertFalse(WaterCrossing.approachedLip(OFFSET, OFFSET, landing));
        assertFalse(WaterCrossing.approachedLip(OFFSET, OFFSET.add(.1, 0, 0), landing));
        assertFalse(WaterCrossing.approachedLip(OFFSET, WEST_LIP.add(-1, 0, 0), landing));
        assertFalse(WaterCrossing.approachedLip(OFFSET, WEST_LIP.add(0, .25, 0), landing));
        assertFalse(WaterCrossing.approachedLip(OFFSET, WEST_LIP, landing.above()));
        assertFalse(WaterCrossing.approachedLip(OFFSET, WEST_LIP, landing.south()));
    }

    @Test void fromCentreTheLongerLookClearsTheLipAndHitsTheFirstColumn() {
        assertTrue(FEET.y - 1.6 > SURFACE);
        var eye = FEET.add(0, 1.62, 0);
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = POST.relative(side);
            var hit = WaterCrossing.lowerHit(FEET, cell, aim -> {
                var ray = aim.subtract(eye);
                var lip = eye.add(ray.scale(.5 / ray.horizontalDistance()));
                assertTrue(lip.y > FEET.y, "ray blocked by the launch post");
                assertTrue(aim.y <= SURFACE && aim.y >= FEET.y - 2.2);
                var point = eye.add(ray.scale((SURFACE - eye.y) / ray.y));
                assertEquals(cell.below(3), BlockPos.containing(point));
                return new BlockHitResult(point, Direction.UP, BlockPos.containing(point), false);
            });
            assertNotNull(hit);
            assertEquals(SURFACE, hit.getLocation().y, 1e-8);
        }
    }

    @Test void noEntryOnMissingOccludedOrDifferentColumnEvidence() {
        var cell = POST.east();
        var point = Vec3.atBottomCenterOf(cell.below(3)).add(0, 8.0 / 9, 0);
        assertNull(WaterCrossing.lowerHit(FEET, cell, end -> null));
        assertNull(WaterCrossing.lowerHit(FEET, cell, end -> BlockHitResult.miss(end, Direction.UP, cell.below(3))));
        assertNull(WaterCrossing.lowerHit(FEET, cell, end ->
                new BlockHitResult(point, Direction.WEST, cell.below(3), false)));
        assertNull(WaterCrossing.lowerHit(FEET, cell, end ->
                new BlockHitResult(point, Direction.UP, cell.below(3), true)));
        assertNull(WaterCrossing.lowerHit(FEET, cell, end ->
                new BlockHitResult(point.add(1, 0, 0), Direction.UP, cell.east().below(3), false)));
        assertNull(WaterCrossing.lowerHit(FEET, cell.north(), end -> fail("diagonal is not a witnessed edge")));
        assertNull(WaterCrossing.lowerHit(FEET, cell.east(), end -> fail("second column cannot certify the first")));
    }

    @Test void retainsTheExistingDropLimitAndLeavesOrdinaryEntryToTheShortLook() {
        var cell = POST.north();
        for (double drop : new double[]{1.1, 1.6, 2.2, 2.201, 3.1}) {
            var point = Vec3.atBottomCenterOf(cell).add(0, -drop, 0);
            var hit = WaterCrossing.lowerHit(FEET, cell, end ->
                    new BlockHitResult(point, Direction.UP, BlockPos.containing(point), false));
            assertEquals(drop == 2.2, hit != null);
        }
    }
}
