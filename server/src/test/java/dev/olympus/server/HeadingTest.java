package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class HeadingTest {
    @Test void preservesTheCheckedCourseThroughTurnsAndWraps() {
        for (int initial = -360; initial <= 360; initial += 15) for (int desired = -180; desired < 180; desired += 15) {
            double x = -Math.sin(Math.toRadians(desired)), z = Math.cos(Math.toRadians(desired));
            var move = Heading.walking(initial, 0, x, 0, z);
            assertTrue(Math.abs(Heading.difference(move.yaw(), initial)) <= Heading.WALK_TURN + 0.001);
            if (Math.abs(Heading.difference(desired, move.yaw())) > 70.001) {
                assertEquals(0, move.forward());
                assertEquals(0, move.strafe());
                continue;
            }
            assertTrue(move.forward() > 0);
            double a = Math.toRadians(move.yaw());
            assertEquals(x, Math.cos(a) * move.strafe() - Math.sin(a) * move.forward(), 0.00001);
            assertEquals(z, Math.sin(a) * move.strafe() + Math.cos(a) * move.forward(), 0.00001);
            assertEquals(1, Math.hypot(move.forward(), move.strafe()), 0.00001);
        }
        assertEquals(181, Heading.turn(179, -179, 28));
        assertEquals(-181, Heading.turn(-179, 179, 28));
    }

    @Test void facesTheReturnRouteEvenWhenEveryStepIsOneBlock() {
        var move = Heading.walking(180, 0, 0, 0, 1.35);
        assertEquals(180 - Heading.WALK_TURN, move.yaw());
        assertEquals(0, move.forward());
        float previous = Heading.WALK_TURN;
        for (int tick = 0; tick < 10; tick++) {
            var next = Heading.walking(move.yaw(), move.pitch(), 0, 0, 1);
            assertTrue(next.forward() >= 0);
            float rate = Math.abs(Heading.difference(next.yaw(), move.yaw()));
            assertTrue(rate <= previous + 0.001, "Turn must ease out without reversing");
            assertTrue(next.yaw() >= 0 && next.yaw() <= move.yaw());
            previous = rate;
            move = next;
        }
        assertEquals(0, move.yaw(), 2);
        assertEquals(1, move.forward(), 0.001);
    }

    @Test void lookingTowardADistantHillDoesNotTiltTheViewLikeAStepAtTheFeet() {
        var step = Heading.walking(0, 4, 0, 1, 1);
        var hill = Heading.walking(0, 4, 0, 1, 22);
        assertTrue(step.pitch() < hill.pitch());
        assertTrue(hill.pitch() >= 3 && hill.pitch() <= 5);
    }

    @Test void easesTheViewThroughAShortAirborneLandingWithoutChangingCourse() {
        var ground = Heading.walking(-40, 0, 1, .25, 0);
        var air = Heading.walking(-40, 0, 1, .25, 0, true);
        assertTrue(Math.abs(air.yaw() + 40) < Math.abs(ground.yaw() + 40));
        assertTrue(air.forward() > 0);
        double yaw = Math.toRadians(air.yaw());
        assertEquals(1, air.strafe() * Math.cos(yaw) - air.forward() * Math.sin(yaw), 1e-6);
        assertEquals(0, air.strafe() * Math.sin(yaw) + air.forward() * Math.cos(yaw), 1e-6);
    }

    @Test void usesASidestepForCloseCorrectionsAndIgnoresTinyWobbles() {
        var step = Heading.walking(0, 78, 0.35, 0, 0);
        assertEquals(0, step.yaw());
        assertEquals(66, step.pitch());
        assertEquals(1, step.strafe());
        assertEquals(0, Heading.walking(0, 0, 0.01, 0, 1).yaw());
        assertEquals(0, Heading.walking(5, 0, 0, 0, 0).forward());
    }

}
