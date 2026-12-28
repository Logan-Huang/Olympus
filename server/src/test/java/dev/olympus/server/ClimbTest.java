package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Random;

class ClimbTest {
    private static final double NONE = Double.POSITIVE_INFINITY;

    /** Where a body is that goes up as the reckoning says, with vanilla's motion along the line. */
    private static final class Body {
        double x, y, v, up = -0.0784, landed = Double.NaN, speed;
        int ticks, jumps, runs;
        boolean ground = true, sprinting, hit;

        /** Up to the landing on the last of these steps, and no farther than a hundred ticks. */
        void go(double v, double[] at, double[] top, double limit) {
            this.v = v;
            for (int jump = 0; ticks < 100 && !(ground && y > top[at.length - 1] - 0.01); ) {
                while (jump < at.length - 1 && ground && y > top[jump] - 0.01) jump++;
                double floor = jump == 0 ? 0 : top[jump - 1];
                boolean more = jump + 1 < at.length;
                var to = new Climb.Steps(at[jump] - x, top[jump] - floor, more ? at[jump + 1] - x : NONE, more ? top[jump + 1] - top[jump] : 0, more ? NONE : limit - x, NONE, 1, true);
                int push;
                boolean jumps = false;
                if (ground) {
                    var move = Climb.start(this.v, 0, to);
                    jumps = move.jump();
                    sprinting = !jumps || move.run();
                    push = !jumps || move.run() ? 1 : move.push();
                } else {
                    push = Climb.air(this.v, up, y - floor, sprinting, to, 1);
                    if (push <= 0) sprinting = false;
                }
                step(push, jumps, at, top);
            }
        }

        private void step(int push, boolean jumps, double[] at, double[] top) {
            boolean was = ground;
            if (jumps) {
                up = Stride.JUMP;
                this.jumps++;
                if (sprinting) { v += Stride.SPRINT_BOOST; runs++; }
            }
            v += push * (was ? sprinting ? Gait.RUN : Gait.WALK : sprinting ? Stride.AIR_RUN : Gait.AIR);
            double floor = 0, wall = NONE;
            for (int i = 0; i < at.length; i++) if (x > at[i] + 1e-9 && y >= top[i] - 1e-9) floor = top[i];
            ground = up <= 0 && y + up <= floor;
            y = ground ? floor : y + up;
            up = ((ground ? 0 : up) - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
            for (int i = 0; i < at.length; i++) if (y < top[i] - 1e-9) { wall = at[i]; break; }
            x += v;
            if (x > wall) { x = wall; v = 0; hit = true; }
            v *= was ? Stride.GROUND_KEEP : Stride.AIR_KEEP;
            if (ground && !was) { landed = x; speed = v; }
            ticks++;
        }
    }

    private static Body go(double v, double[] at, double[] top, double limit) {
        var body = new Body();
        body.go(v, at, top, limit);
        return body;
    }

    /** From any distance and at any speed it comes up with one jump for each step, and never farther than it may. */
    @Test void comesDownOnTheStepAndNotBeyondIt() {
        var random = new Random(7);
        for (int i = 0; i < 4000; i++) {
            double v = random.nextDouble() * 0.16, edge = 0.05 + random.nextDouble() * 4, limit = edge + 0.7 + random.nextDouble() * 3;
            var body = go(v, new double[]{edge}, new double[]{1}, limit);
            String what = "from " + edge + " at " + v + " up to " + limit;
            assertEquals(1, body.jumps, what);
            assertEquals(1, body.y, what);
            assertTrue(body.landed > edge && body.landed <= limit + 1e-6, what + " came down at " + body.landed);
        }
    }

    /** With less than a run-up the keys wait until the feet are over the step. To run against it costs all the speed. */
    @Test void doesNotRunAgainstTheStep() {
        for (double edge = 0.4; edge < 3; edge += 0.05) assertFalse(go(0.12, new double[]{edge}, new double[]{1}, 9).hit, "from " + edge);
    }

    /** Two blocks of ground between the steps are enough to take each of them at a run. Without a look at the next one every second jump was made at a walk. */
    @Test void runsUpAFlightOfSteps() {
        for (double first = 1.5; first < 3.5; first += 0.1) {
            var body = go(0.153, new double[]{first, first + 2, first + 4, first + 6}, new double[]{1, 2, 3, 4}, first + 12);
            assertEquals(4, body.jumps, "from " + first);
            assertFalse(body.hit, "from " + first);
            assertTrue(body.runs >= 2, body.runs + " of four from " + first);
            assertTrue(body.speed > 0.17, "comes up with " + body.speed + " from " + first);
        }
    }

    /** Steps as steep as a stair: one jump each and no fall. */
    @Test void climbsAStair() {
        for (double v = 0; v < 0.16; v += 0.02) {
            var body = go(v, new double[]{1, 2, 3}, new double[]{1, 2, 3}, 7);
            assertEquals(3, body.y);
            assertEquals(3, body.jumps, "at " + v);
        }
    }

    /** Where the way turns on top it does not come down behind the corner, and it brakes when a push has carried it too far. */
    @Test void keepsOutOfTheCorner() {
        var straight = new Climb.Steps(1, 1, NONE, 0, 9, NONE, 1, true);
        assertTrue(Climb.start(0.153, 0, straight).run());
        var corner = new Climb.Steps(1, 1, NONE, 0, 9, 1.8, 0, true);
        assertFalse(Climb.start(0.153, 0, corner).worth() > Climb.start(0.153, 0, straight).worth());
        assertEquals(-1, Climb.air(0.3, 0, 1.25, true, new Climb.Steps(-1, 1, NONE, 0, 0.2, NONE, 1, true), -1), "nothing comes down before the limit any more");
    }
}
