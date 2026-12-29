package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GradedReturnTest {
    private static final BlockPos START = new BlockPos(-47, 111, 8), FLOOR = new BlockPos(-47, 108, 12);
    private static final List<BlockPos> TREADS = List.of(START, START.south().below(), START.south(2).below(2),
            FLOOR.north(), FLOOR);

    @Test void onlyAnUnfedCriticalPatientWithWalkingReserveAfterTheMealWait() {
        assertTrue(GradedReturn.eligible(1200, 7, 2.84f));
        assertFalse(GradedReturn.eligible(1199, 7, 2.84f));
        assertFalse(GradedReturn.eligible(1200, 6, 2.84f));
        assertFalse(GradedReturn.eligible(1200, 18, 2.84f));
        assertFalse(GradedReturn.eligible(1200, 7, 6.1f));
        assertFalse(GradedReturn.eligible(1200, 7, 0));
    }

    @Test void threeSingleDropsAndTheFlatLastStepNeedTheWholeColumn() {
        var checks = new ArrayList<Integer>();
        assertTrue(GradedReturn.lane(START, FLOOR, 3, (feet, side, height) -> {
            assertEquals(Direction.SOUTH, side);
            if (!TREADS.contains(feet)) return false;
            checks.add(height);
            return true;
        }));
        assertEquals(List.of(2, 3, 3, 3, 2), checks);
        assertFalse(GradedReturn.lane(START, FLOOR, 3, (feet, side, height) ->
                TREADS.contains(feet) && (!feet.equals(FLOOR.north()) || height < 3)));
    }

    @Test void anyMissingOrDeniedTreadVetoesTheWholeRouteIncludingBothEnds() {
        for (var missing : TREADS)
            assertFalse(GradedReturn.lane(START, FLOOR, 3,
                    (feet, side, height) -> TREADS.contains(feet) && !feet.equals(missing)));
    }

    @Test void noTwoBlockDropOrSubstituteLandingAboveTheHouse() {
        var ledge = List.of(START, START.south(), FLOOR.north(2).above(), FLOOR.north(), FLOOR);
        assertFalse(GradedReturn.lane(START, FLOOR, 3, (feet, side, height) -> ledge.contains(feet)));
        assertFalse(GradedReturn.lane(START, FLOOR, 3, (feet, side, height) -> true));
    }

    @Test void rejectUnsafeSpanGradeAndBearingBeforeLooking() {
        GradedReturn.Tread unused = (feet, side, height) -> fail("Outside the local descent");
        assertFalse(GradedReturn.lane(START, FLOOR, 2.99, unused));
        assertFalse(GradedReturn.lane(START, FLOOR.south(), 3, unused));
        assertFalse(GradedReturn.lane(START, FLOOR.north().west(), 3, unused));
        assertFalse(GradedReturn.lane(START, FLOOR.below(), 5, unused));
        assertFalse(GradedReturn.lane(START, FLOOR.north(2), 3, unused));
        assertFalse(GradedReturn.lane(FLOOR, START, 3, unused));
        assertFalse(GradedReturn.lane(START, START.south(), 3, unused));
    }

    @Test void stopAReplanOutsideTheWitnessedLaneOrAfterTheShortBudget() {
        for (var feet : TREADS) assertTrue(GradedReturn.inLane(START, FLOOR, feet, 58));
        assertFalse(GradedReturn.inLane(START, FLOOR, START.west(), 1));
        assertFalse(GradedReturn.inLane(START, FLOOR, START.north(), 1));
        assertFalse(GradedReturn.inLane(START, FLOOR, FLOOR.below(), 30));
        assertFalse(GradedReturn.inLane(START, FLOOR, FLOOR.south(), 30));
        assertFalse(GradedReturn.inLane(START, FLOOR, FLOOR, 120));
    }
}
