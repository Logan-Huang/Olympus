package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class FieldStepsTest {
    private final BlockPos ares = new BlockPos(176, 63, 230), apollo = new BlockPos(132, 65, 196);
    private final FieldSteps steps = new FieldSteps();

    @Test
    void aStepIsGroundAfterThreeTriesOfWhomever() {
        assertFalse(steps.missed(ares));
        assertFalse(steps.missed(ares));
        assertFalse(steps.missed(apollo), "Each step has its own tries");
        assertTrue(steps.missed(ares));
        steps.leave(ares);
        assertTrue(steps.left(ares));
        assertFalse(steps.left(apollo));
    }

    @Test
    void aHouseWithAllItsBlocksDoesNotWaitForThemForEver() {
        assertFalse(steps.over(17_147, 0, 2));
        assertFalse(steps.over(17_147 + FieldSteps.PATIENCE - 1, 0, 2));
        assertTrue(steps.over(17_147 + FieldSteps.PATIENCE, 0, 2));
    }

    @Test
    void oneStepLessStartsTheTimeAnew() {
        steps.over(1_000, 0, 2);
        assertFalse(steps.over(1_600, 0, 1));
        assertFalse(steps.over(2_199, 0, 1));
        assertTrue(steps.over(2_200, 0, 1));
    }

    @Test
    void workAtTheHouseItselfIsNotGivenUp() {
        steps.over(1_000, 0, 2);
        assertFalse(steps.over(5_000, 1, 2));
        assertFalse(steps.over(5_020, 0, 2), "The time begins when only the field is left");
        assertFalse(steps.over(9_000, 0, 0));
    }

    @Test
    void theListForThoseWithoutWorkIsShortAndEachStepGetsOneVisit() {
        var list = new LeftSteps();
        for (int x = 0; x < LeftSteps.MOST + 1; x++) list.add(new BlockPos(x, 64, 0));
        assertNull(list.next(new BlockPos(-24, 64, 0), at -> true), "The oldest one is gone and the next is too far");
        assertEquals(new BlockPos(5, 64, 0), list.next(new BlockPos(5, 64, 1), at -> true));
        assertEquals(new BlockPos(4, 64, 0), list.next(new BlockPos(5, 64, 1), at -> at.getX() < 5));
    }
}
