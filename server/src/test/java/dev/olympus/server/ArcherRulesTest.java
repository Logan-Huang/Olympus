package dev.olympus.server;

import dev.olympus.server.ArcherRules.Footwork;
import dev.olympus.server.ArcherRules.Heading;
import dev.olympus.server.ArcherRules.Line;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class ArcherRulesTest {
    @Test void aDrawIsLooseAfterAFullSecond() {
        assertEquals(20, ArcherRules.untilLoose(0, false, false));
        assertEquals(6, ArcherRules.untilLoose(14, false, false));
        assertEquals(0, ArcherRules.untilLoose(35, false, false), "held behind a wall and due at once");
        assertEquals(45, ArcherRules.untilLoose(0, true, false), "a crossbow is wound first");
        assertEquals(20, ArcherRules.untilLoose(0, true, true), "then held");
    }

    @Test void arrowsTakeLongerOverDistance() {
        assertTrue(ArcherRules.arrowTicks(3) <= 4);
        assertTrue(ArcherRules.arrowTicks(16) >= 13);
        assertEquals(1, ArcherRules.arrowTicks(0));
    }

    @Test void runsInBetweenShots() {
        assertEquals(Footwork.RUSH, ArcherRules.footwork(12, -1, true, false));
        assertEquals(Footwork.RUSH, ArcherRules.footwork(12, 15, true, false), "still far from the draw's end");
        assertEquals(Footwork.RUSH, ArcherRules.footwork(3, 15, true, false), "in reach, so strike");
    }

    @Test void waitsOutADrawJustOutsideReach() {
        assertEquals(Footwork.WAIT, ArcherRules.footwork(5, 15, true, false));
        assertEquals(Footwork.RUSH, ArcherRules.footwork(5, 15, false, false), "another archer's draw is no reason to wait");
        assertEquals(Footwork.RUSH, ArcherRules.footwork(5, 40, true, true), "winding a crossbow leaves time to close");
    }

    @Test void crossesTheLineWhenAnArrowIsDue() {
        assertEquals(Footwork.CROSS, ArcherRules.footwork(12, 6, true, false));
        assertEquals(Footwork.CROSS, ArcherRules.footwork(3, 0, false, false));
        assertEquals(Footwork.RUSH, ArcherRules.footwork(3, 0, true, true), "finish a pillager in reach");
        assertEquals(Footwork.CROSS, ArcherRules.footwork(7, 0, true, true));
    }

    @Test void theBestHeadingClearsEveryArrow() {
        var north = new Heading(0, -1);
        var single = ArcherRules.headings(List.of(new Line(north, 5)), north, 0, null).getFirst();
        assertTrue(Math.abs(single.x()) > 0.9, "straight across " + single);
        // Two archers at a right angle: neither line may be followed.
        var east = new Heading(1, 0);
        var pair = ArcherRules.headings(List.of(new Line(north, 5), new Line(east, 5)), north, 0, null).getFirst();
        assertTrue(Math.abs(pair.x()) > 0.5 && Math.abs(pair.z()) > 0.5, "between both lines " + pair);
        // Far off there is time to gain ground as well.
        var far = ArcherRules.headings(List.of(new Line(north, 14)), north, 1, null).getFirst();
        assertTrue(far.z() < -0.5 && Math.abs(far.x()) > 0.3, "forward and aside " + far);
    }

    @Test void keepsItsCourseWhileAnArrowFlies() {
        var north = new Heading(0, -1);
        var west = new Heading(-1, 0);
        assertTrue(ArcherRules.headings(List.of(new Line(north, 6)), north, 0, west).getFirst().dot(west) > 0.9);
        assertTrue(ArcherRules.headings(List.of(new Line(north, 6)), north, 0, new Heading(1, 0)).getFirst().dot(west) < -0.9);
    }

    @Test void anExposedWorkerCanLeaveBowRangeBeforeTradingPunches() {
        assertTrue(ArcherRules.stand(1, 14.5, 0, false, false, false), "ordinary duel strength alone would allow it");
        assertTrue(ArcherRules.withdrawOnSight(true, 14.5, 0, false, 13.17));
        assertTrue(ArcherRules.withdrawOnSight(true, 15.5, 0, false, 16));
        assertFalse(ArcherRules.withdrawOnSight(false, 14.5, 0, false, 13.17));
        assertFalse(ArcherRules.withdrawOnSight(true, 16, 0, false, 13.17));
        assertFalse(ArcherRules.withdrawOnSight(true, 14.5, 1, false, 13.17));
        assertFalse(ArcherRules.withdrawOnSight(true, 14.5, 0, true, 13.17));
    }

    @Test void distantSightingsAndCloseCountersKeepTheirExistingRules() {
        assertFalse(ArcherRules.withdrawOnSight(true, 14.5, 0, false, 16.1), "outside bow range");
        assertFalse(ArcherRules.withdrawOnSight(true, 14.5, 0, false, 9.5), "closer to a trade than an exit");
        assertTrue(ArcherRules.withdrawOnSight(true, 14.5, 0, false, 10));
        assertFalse(ArcherRules.withdrawOnSight(true, 14.5, 0, false, 5));
        assertFalse(ArcherRules.withdrawOnSight(true, 4, 0, false, 3));
    }

    @Test void aBareWorkerDoesNotLeaveTheYardWalkToEnterBowRange() {
        assertTrue(ArcherRules.passDistantBow("walk", 23.137812, false, false, false));
        assertTrue(ArcherRules.passDistantBow("build", 16.01, false, false, false));
        assertFalse(ArcherRules.passDistantBow("walk", 16, false, false, false));
        assertFalse(ArcherRules.passDistantBow("walk", 3, false, false, false));
        assertFalse(ArcherRules.passDistantBow("walk", 23, true, false, false), "armed");
        assertFalse(ArcherRules.passDistantBow("walk", 23, false, false, true), "active bow or recent exchange");
    }

    @Test void protectionAndCallsStillTakeTheDistantCandidate() {
        for (String duty : List.of("idle", "follow", "watch", "patrol", "hunt"))
            assertFalse(ArcherRules.passDistantBow(duty, 23, false, false, false), duty);
        // A call counts even if this worker would already have won the ordinary allocation.
        assertTrue(CombatPlan.assigned(1, 0, 0, 0, false, false));
        assertFalse(ArcherRules.passDistantBow("walk", 23, false, true, false));
    }

    @Test void aRecoveredWorkerDoesNotRepeatTheBlockedBareApproach() {
        assertTrue(ArcherRules.stand(1, 20, 0, false, false, false));
        assertTrue(ArcherRules.withdrawAfterBreak(9, 9, true, 0, false, 13.8));
        assertFalse(ArcherRules.withdrawAfterBreak(-1, 9, true, 0, false, 13.8), "no prior break");
        assertFalse(ArcherRules.withdrawAfterBreak(9, 10, true, 0, false, 13.8), "different shooter");
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, false, 0, false, 13.8), "off duty");
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, true, 1, false, 13.8));
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, true, 0, true, 13.8));
    }

    @Test void theSameShooterCanStillCloseForACounter() {
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, true, 0, false, 16.1));
        assertTrue(ArcherRules.withdrawAfterBreak(9, 9, true, 0, false, 16));
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, true, 0, false, 9.5));
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, true, 0, false, 5));
        assertFalse(ArcherRules.withdrawAfterBreak(9, 9, true, 0, false, 2.72));
    }

    @Test void theNumberOfArchersDecidesWhetherToStand() {
        assertTrue(ArcherRules.stand(2, 10, 0, false, true, false));
        assertFalse(ArcherRules.stand(2, 8, 0, false, true, false));
        assertTrue(ArcherRules.stand(2, 8, 0, false, true, true), "an exchange under way is finished");
        assertTrue(ArcherRules.stand(2, 8, 0, true, true, false), "a shield is worth a wound");
        assertFalse(ArcherRules.stand(3, 12, 0, false, true, false));
        assertTrue(ArcherRules.stand(3, 12, 15, false, true, false), "so is iron");
        assertTrue(ArcherRules.stand(1, 12, 0, false, false, false));
        assertFalse(ArcherRules.stand(1, 10, 0, false, false, false), "ten punches take too long at half health");
        assertTrue(ArcherRules.stand(1, 10, 0, false, true, false));
        assertFalse(ArcherRules.stand(1, 6, 0, false, true, false), "two arrows from death");
        assertFalse(ArcherRules.stand(2, 20, 15, false, false, false), "bare hands never take on two");
    }

    @Test void staysWithTheArcherInHand() {
        assertTrue(ArcherRules.keep(3, 8, 0));
        assertTrue(ArcherRules.keep(5, 2, 2), "one already wounded is finished");
        assertFalse(ArcherRules.keep(5, 2, 0));
        assertFalse(ArcherRules.keep(12, 5, 3));
    }
}
