package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class TossTest {
    private static final double EYE = 1.62;

    /** The game's own throw: a random bit upward or downward and a small one to the side. */
    private static double thrown(double pitch, double eye, Random random) {
        double turn = random.nextDouble() * 2 * Math.PI, off = 0.02 * random.nextDouble();
        double x = 0, y = eye - 0.3, vx = 0.3 * Math.cos(Math.toRadians(pitch)) + Math.cos(turn) * off;
        double vy = -0.3 * Math.sin(Math.toRadians(pitch)) + 0.1 + (random.nextDouble() - random.nextDouble()) * 0.1;
        for (int tick = 0; tick < 40; tick++) {
            vy -= 0.04;
            boolean floor = y + vy <= 0;
            y = floor ? 0 : y + vy;
            x += vx;
            vx *= floor ? 0.588 : 0.98;
            vy = floor ? 0 : vy * 0.98;
        }
        return x;
    }

    private static double caught(double pitch, double range, double eye) {
        var random = new Random(7);
        int n = 0;
        for (int i = 0; i < 4000; i++) {
            double x = thrown(pitch, eye, random);
            if (x > Toss.REACH && Math.abs(x - range) < Toss.REACH) n++;
        }
        return n / 4000.0;
    }

    @Test void somebodyCloseGetsTheItemAsWell() {
        for (double range : new double[]{0.85, 1, 1.2, 1.5, 2.05, 2.4, 3.2}) {
            var aim = Toss.aim(Toss.span(range, Toss.REACH, at -> true), EYE);
            assertNotNull(aim, "range " + range);
            assertTrue(caught(aim.pitch(), range, EYE) > 0.9, range + " " + aim + " " + caught(aim.pitch(), range, EYE));
        }
        // The fixed angle from before went past a neighbour every other time.
        assertTrue(caught(Math.toDegrees(Math.atan(0.46)), 0.85, EYE) < 0.5);
    }

    @Test void aStepUpOrDownIsNoObstacle() {
        for (double eye : new double[]{EYE - 1, EYE + 1, EYE + 2}) {
            var aim = Toss.aim(Toss.span(2.05, Toss.REACH, at -> true), eye);
            assertNotNull(aim, "eye " + eye);
            assertTrue(caught(aim.pitch(), 2.05, eye) > 0.9, eye + " " + aim + " " + caught(aim.pitch(), 2.05, eye));
        }
    }

    @Test void acrossTheCornerOneReachesFarther() {
        assertEquals(Toss.REACH, Toss.reach(0, -2), 1e-9);
        double reach = Toss.reach(1.5, -1.5);
        assertEquals(Toss.REACH * Math.sqrt(2), reach, 1e-9);
        // So a throw to a neighbour at the corner has to carry farther, or it is one's own again.
        double range = 1.5 * Math.sqrt(2);
        var aim = Toss.aim(Toss.span(range, reach, at -> true), EYE);
        assertNotNull(aim);
        assertTrue(aim.near() > reach - 0.21 && aim.near() > Toss.aim(Toss.span(range, Toss.REACH, at -> true), EYE).near(), aim.toString());
    }

    @Test void theItemStaysAwayFromTheEdgeBehindTheOther() {
        // The floor ends half a block behind somebody two blocks away.
        var span = Toss.span(2, Toss.REACH, at -> at < 2.5);
        var aim = Toss.aim(span, EYE);
        assertNotNull(aim);
        assertTrue((aim.near() + aim.far()) / 2 < 2.5, aim.toString());
        assertTrue(aim.pitch() > Toss.aim(Toss.span(2, Toss.REACH, at -> true), EYE).pitch());
    }

    @Test void nobodyThrowsWhereNothingCatchesTheItem() {
        assertNull(Toss.span(2, Toss.REACH, at -> false));
        var narrow = Toss.span(2, Toss.REACH, at -> at > 2 && at < 2.3);
        assertTrue(narrow == null || Toss.aim(narrow, EYE) == null);
    }

    @Test void theFlightEndsOnTheFloor() {
        var way = Toss.flight(24, EYE, false);
        assertTrue(way.size() > 4 && way.size() < 20);
        assertTrue(way.getLast().height() > 0 && way.getLast().height() < 0.4);
        for (int i = 1; i < way.size(); i++) assertTrue(way.get(i).along() > way.get(i - 1).along());
        assertTrue(Toss.flight(24, EYE, true).getLast().along() < way.getLast().along());
    }

    @Test void aNeighbourOfTheOtherOneIsLeftOut() {
        // Two abreast, a block apart, and the thrower three blocks away in the same line: what lies on this side is out of
        // the neighbour's reach.
        double range = 3, neighbour = 4;
        var aim = Toss.aim(Toss.span(range, Toss.REACH, at -> at < neighbour - Toss.REACH), EYE);
        assertNotNull(aim);
        assertTrue((aim.near() + aim.far()) / 2 < neighbour - Toss.REACH, aim.toString());
        assertTrue(caught(aim.pitch(), range, EYE) > 0.9);
    }

    @Test void somebodyWhoWalksPastGetsTheItemBeforeItIsAnybodysElse() {
        // Eight blocks away at a walk they are here after 30 ticks, at the same pace the other way never.
        assertTrue(Toss.comesBy(8, 1, -0.216, 0));
        assertFalse(Toss.comesBy(8, 1, 0.216, 0));
        // Two blocks beside the spot nobody reaches it.
        assertFalse(Toss.comesBy(8, 2, -0.216, 0));
        // From twenty blocks away not even a runner gets here in time.
        assertFalse(Toss.comesBy(20, 0, -0.28, 0));
        // Across the corner both ways have to be open at the same time.
        assertTrue(Toss.comesBy(6, 6, -0.15, -0.15));
        assertFalse(Toss.comesBy(6, 1, -0.15, -0.15));
    }

    @Test void somebodyWhoStandsCountsFromWhereTheyStand() {
        assertTrue(Toss.comesBy(1.4, -1.4, 0, 0));
        assertFalse(Toss.comesBy(1.6, 0, 0, 0));
        assertFalse(Toss.comesBy(0, 1.6, 0, 0));
    }

    @Test void whoeverHasJustPassedIsInNobodysWay() {
        assertTrue(Toss.comesBy(-1.4, 0, -0.216, 0));
        assertFalse(Toss.comesBy(-1.6, 0, -0.216, 0));
    }
}
