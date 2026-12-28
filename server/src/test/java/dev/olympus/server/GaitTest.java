package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GaitTest {
    /** A body on a floor at height zero that ends at {@code end}, with a landing {@code drop} lower. As vanilla moves it. */
    private static final class Body {
        double x, z, vx, vz, y, up;
        final double end, drop;
        boolean ground = true;
        int ticks;

        Body(double x, double end, double drop) { this.x = x; this.end = end; this.drop = drop; }

        void move(Gait.Push push, boolean run) {
            double accel = ground ? run ? Gait.RUN : Gait.WALK : Gait.AIR, keep = ground ? Stride.GROUND_KEEP : Stride.AIR_KEEP;
            boolean over = x < end + Gait.HEEL;
            if (ground) up = -Stride.GRAVITY * Stride.VERTICAL_KEEP;
            double floor = over ? 0 : -drop, to = y + up;
            boolean landed = to <= floor && y >= floor;
            y = landed ? floor : to;
            double mx = vx + push.x() * accel, mz = vz + push.z() * accel;
            x += mx;
            z += mz;
            vx = mx * keep;
            vz = mz * keep;
            up = (up - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
            ground = landed;
            ticks++;
        }
    }

    @Test void runsUpToAPlaceAndStopsOnIt() {
        for (double far : new double[]{0.4, 1, 2, 3.3, 5, 8}) for (boolean run : new boolean[]{false, true}) {
            var body = new Body(0, 100, 0);
            while (body.ticks < 60 && !(Math.abs(far - body.x) < 0.12 && Math.abs(body.vx) < 0.03)) {
                // As the walk does it: nobody runs the last block.
                boolean runs = run && far - body.x > 1.2;
                body.move(Gait.level(far - body.x, 0, body.vx, 0, true, runs), runs);
                assertTrue(body.x < far + 0.12, "never past it: " + body.x + " of " + far);
            }
            double pace = (run ? Gait.RUN : Gait.WALK) / (1 - Stride.GROUND_KEEP);
            assertTrue(body.ticks <= Math.ceil(far / pace) + 5, far + " blocks took " + body.ticks);
        }
    }

    @Test void comesToRestFromEveryDistance() {
        for (int cm = 0; cm <= 400; cm++) for (int angle = 0; angle < 360; angle += 15) {
            double far = cm / 100.0, tx = far * Math.cos(Math.toRadians(angle)), tz = far * Math.sin(Math.toRadians(angle));
            var body = new Body(0, 100, 0);
            int still = 0;
            while (still < 2) {
                body.move(Gait.rest(tx - body.x, tz - body.z, body.vx, body.vz, false), false);
                still = Math.hypot(body.vx, body.vz) < 0.03 && Math.hypot(tx - body.x, tz - body.z) < 0.2 ? still + 1 : 0;
                assertTrue(body.ticks < 40, far + " blocks at " + angle + " degrees: it swings at " + (tx - body.x) + " " + (tz - body.z));
            }
        }
    }

    @Test void aCornerCostsNoStop() {
        // Along x to a corner at 3, then along z to 3. On a wall one block wide the middle of the body never leaves it.
        var body = new Body(0, 100, 0);
        while (3 - body.x > 0.4) body.move(Gait.level(3 - body.x, 0, body.vx, 0, false, true), true);
        while (body.ticks < 60 && Math.hypot(3 - body.x, 3 - body.z) > 0.15) {
            body.move(Gait.level(3 - body.x, 3 - body.z, body.vx, body.vz, true, true), true);
            assertTrue(body.x < 3.3 && (body.x > 2.5 || body.z < 0.5), body.x + " " + body.z);
        }
        assertTrue(body.ticks <= 28, "took " + body.ticks);
    }

    @Test void aStepDownIsWalkedOffAndNotCreptOff() {
        for (double drop = 1; drop <= 3; drop++) {
            var body = new Body(0, 2.5, drop);
            while (body.ticks < 60 && !(body.ground && body.y < 0)) {
                double along = 3 - body.x;
                body.move(Gait.down(along, 0 - body.z, body.vx, body.vz, body.ground ? along - 0.2 : 0, body.up, body.y + drop, 0.25), false);
            }
            assertTrue(body.x > 2.8 && body.x < 3.4, drop + " deep: down at " + body.x);
            int fall = drop == 1 ? 5 : drop == 2 ? 7 : 9;
            assertTrue(body.ticks <= 15 + fall + 1, drop + " deep: took " + body.ticks);
        }
    }

    @Test void withGroundBehindTheLandingNothingBrakes() {
        var body = new Body(0, 2.5, 1);
        while (body.ticks < 60 && !(body.ground && body.y < 0)) {
            double along = 3 - body.x;
            var push = Gait.down(along, 0, body.vx, 0, body.ground ? along - 0.2 : 0, body.up, body.y + 1, 1.2);
            assertEquals(1, push.x());
            body.move(push, false);
        }
        assertTrue(body.x > 3.3 && body.x < 4.2, "down at " + body.x);
    }

    @Test void aShaftIsEnteredInLine() {
        // Half a block off the line: the body goes to the side first, or it would stay on the walls beside the shaft.
        var body = new Body(0, 1.5, 2);
        body.z = 0.4;
        while (body.ticks < 60 && !(body.ground && body.y < 0)) {
            double along = 2 - body.x;
            if (body.x > 1.8) assertTrue(Math.abs(body.z) <= 0.2, "over the edge at " + body.z);
            body.move(Gait.down(along, -body.z, body.vx, body.vz, body.ground ? along - 0.2 : 0, body.up, body.y + 2, 0.25), false);
        }
        assertTrue(body.ticks < 30, "took " + body.ticks);
    }

    @Test void aJumpUpEndsOnTheStep() {
        for (double from : new double[]{0.75, 0.95, 1.15}) for (double speed : new double[]{0, 0.118, 0.153}) {
            // In the air from the first tick on, with the ground's push in it.
            double x = 0, v = speed, y = -1, up = Stride.JUMP;
            boolean ground = true;
            int ticks = 0;
            while (ticks < 30) {
                double along = from - x;
                var push = ground ? new Gait.Push(1, 0) : Gait.down(along, 0, v, 0, 0, up, y, 0.25);
                double move = v + push.x() * (ground ? Gait.WALK : Gait.AIR);
                y += up;
                ticks++;
                if (up < 0 && y <= 0) { x += move; break; }
                // The step itself stands in the way until the feet are over it.
                if (y < 0 && x + move > from - 0.8) move = Math.max(0, from - 0.8 - x);
                x += move;
                v = move * (ground ? Stride.GROUND_KEEP : Stride.AIR_KEEP);
                up = (up - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
                ground = false;
            }
            assertEquals(9, ticks);
            assertTrue(x > from - 0.75 && x < from + 0.35, "from " + from + " at " + speed + " down at " + x);
        }
    }
}
