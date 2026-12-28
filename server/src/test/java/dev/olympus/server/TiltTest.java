package dev.olympus.server;

import dev.olympus.server.Tilt.Answer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TiltTest {
    private static final double HORSE = 0.3, IRON = 0.95;

    @Test void aChargeHurtsMoreTheFasterItComes() {
        // A zombie's bare blow is three. Its spear adds a point for each block a second.
        assertEquals(8, Tilt.blow(3, HORSE, IRON));
        assertEquals(5, Tilt.blow(3, 0.117, IRON));
        assertEquals(3, Tilt.blow(3, 0, IRON));
    }

    @Test void aSpearReachesTwiceAsFarAsAFist() {
        double foot = Tilt.reach(2.25, 0.125, 0.117);
        assertEquals(2.79, foot, 0.01);
        assertTrue(foot > 1.9 * 1.43);
        assertTrue(Tilt.reach(2.25, 0.125, HORSE) < 3.3, "still short of a sword");
    }

    @Test void countsTheTicksToThePoint() {
        assertEquals(0, Tilt.due(-0.2, 0.3));
        assertEquals(10, Tilt.due(3, 0.3));
        assertEquals(Tilt.NEVER, Tilt.due(3, -0.3), "rides away");
        assertEquals(Tilt.NEVER, Tilt.due(3, 0), "stands");
        assertEquals(Tilt.NEVER, Tilt.due(-0.2, 0), "stands, even with the point at the chest");
    }

    @Test void theShieldTakesThePointAndTheBlowFollows() {
        assertEquals(Answer.FIGHT, Tilt.answer(true, true, false, true, 30, 100), "far off");
        assertEquals(Answer.GUARD, Tilt.answer(true, true, false, true, CombatPlan.SHIELD_DELAY, 100), "just in time to come up");
        assertEquals(Answer.GUARD, Tilt.answer(true, true, true, true, 0, 100), "even with the bearer in reach");
        assertEquals(Answer.FIGHT, Tilt.answer(true, true, true, true, 0, 1), "the point has landed");
        assertEquals(Answer.GUARD, Tilt.answer(true, true, true, true, 0, Tilt.SPENT), "and can land again");
        assertEquals(Answer.FIGHT, Tilt.answer(true, true, true, false, Tilt.NEVER, 100), "it stands or rides away");
    }

    @Test void withoutAShieldItWalksBackBeforeThePoint() {
        assertEquals(Answer.GIVE, Tilt.answer(false, false, false, true, 4, 100));
        assertEquals(Answer.GIVE, Tilt.answer(false, false, true, false, 0, 100));
        assertEquals(Answer.GIVE, Tilt.answer(false, false, true, true, 0, 2), "a hit is no reason to stop");
        assertEquals(Answer.GIVE, Tilt.answer(false, true, false, true, 4, 100), "already on the way when it strikes");
        assertEquals(Answer.FIGHT, Tilt.answer(false, true, true, true, 2, 100));
        assertEquals(Answer.FIGHT, Tilt.answer(false, true, false, true, 40, 100));
    }

    @Test void aSlowBearerIsLetIntoReach() {
        assertEquals(Answer.AWAIT, Tilt.answer(false, true, false, false, 4, 100));
        assertEquals(Answer.AWAIT, Tilt.answer(false, true, false, true, 10, 100));
    }

    @Test void givesGroundStraightBackHoweverFastTheHorse() {
        double[] room = new double[Footwork.HEADINGS], brink = new double[Footwork.HEADINGS];
        java.util.Arrays.fill(room, 3.6);
        java.util.Arrays.fill(brink, Footwork.OPEN);
        for (double gap = 2; gap < 4.5; gap += 0.1) {
            var step = Footwork.choose(java.util.List.of(Tilt.point(0, gap)), room, brink, 8, 0, 0, -1, false);
            assertFalse(step.stand(), "at " + gap);
            assertTrue(Footwork.z(step.heading()) < -0.9, "away from it at " + gap);
        }
    }
}
