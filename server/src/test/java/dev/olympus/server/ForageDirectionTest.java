package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ForageDirectionTest {
    private static final BlockPos HERE = new BlockPos(-103, 90, 12);
    private static final BlockPos YARD = new BlockPos(-70, 94, 12);
    private static final BlockPos WEST = new BlockPos(-109, 85, 13);
    private static final BlockPos EAST = HERE.east(7).below(2);

    private static BlockPos pick(BlockPos yard, BlockPos... seen) {
        var grass = new FieldOfView.GrassChoice(HERE, yard);
        for (var at : seen) if (grass.consider(at, ignored -> true)) break;
        return grass.choice();
    }

    @Test void onlyAfterSustainedCriticalSearchOutsideStarvationRescue() {
        assertTrue(RecoverySearch.favorCrew(4288, 14, 1.5f));
        assertFalse(RecoverySearch.favorCrew(1199, 14, 1.5f));
        assertFalse(RecoverySearch.favorCrew(4288, 6, 1.5f));
        assertFalse(RecoverySearch.favorCrew(4288, 18, 1.5f));
        assertFalse(RecoverySearch.favorCrew(4288, 14, 7));
    }

    @Test void aShallowerDescentTowardTheCrewSurvivesEitherSightOrder() {
        assertEquals(EAST, pick(YARD, WEST, EAST));
        assertEquals(EAST, pick(YARD, EAST, WEST));
        assertEquals(WEST, pick(null, EAST, WEST));
        assertEquals(WEST, pick(YARD.below(6), WEST, EAST));
    }

    @Test void oneStepDownAndAwayCanYieldOnlyToHigherGroundTowardTheCrew() {
        var away = HERE.west(7).below();
        var level = HERE.east(6);
        assertEquals(level, pick(YARD, away, level));
        assertEquals(away, pick(null, away, level));
        assertEquals(away, pick(YARD, away, EAST, level.below(), HERE.west(8)));
        assertEquals(HERE.west(8), pick(YARD, HERE.west(8), level.above()));
    }

    @Test void noAlternativeCannotCostTheOriginalSafeRoute() {
        var grass = new FieldOfView.GrassChoice(HERE, YARD);
        assertNull(grass.choice());
        assertFalse(grass.consider(WEST, at -> true));
        assertFalse(grass.consider(EAST, at -> false));
        assertEquals(WEST, grass.choice());
        assertEquals(WEST, pick(YARD, WEST));
        assertEquals(EAST, pick(YARD, EAST, HERE.east(8).below(2)));
    }
}
