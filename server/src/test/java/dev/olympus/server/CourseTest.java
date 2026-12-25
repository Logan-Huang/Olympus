package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Function;

/** One look at a time at what the feet do: {@link Lane}, {@link Slope} and {@link Course}. Whole ways are in {@link RunnerTest}. */
class CourseTest {
    private static final Surface FLAT = new Surface(0, true);

    private static Course.Body body(double x, double y, double z, double vx, double vz, boolean sprinting) {
        float yaw = vx == 0 && vz == 0 ? -90 : (float) Math.toDegrees(Math.atan2(-vx, vz));
        return new Course.Body(x, y, z, vx, vz, -0.0784, yaw, true, sprinting);
    }

    private static Course way(Step... steps) { return new Course(new ArrayDeque<>(List.of(steps))); }
    private static Step step(int x, int z, double y) { return new Step(new Cell(x, z), y); }

    @Test void aLaneEndsAtTheFirstCellTheBodyWouldTouch() {
        Function<Cell, Surface> wall = c -> c.x() >= 5 ? Surface.UNKNOWN : FLAT;
        assertEquals(5 - 0.3 - 0.5, Lane.along(wall, 0.5, 0.5, 1, 0, 9, 0.3, 0).clear(), 1e-3);
        assertEquals(3, Lane.along(wall, 0.5, 0.5, 1, 0, 3, 0.3, 0).clear(), 1e-6);
        Function<Cell, Surface> lava = c -> c.x() == 4 && c.z() == 1 ? Surface.DANGER : FLAT;
        assertFalse(Lane.along(lava, 0.5, 0.5, 1, 0, 9, 0.3, 0).danger(), "a body in the middle of its row passes beside it");
        assertTrue(Lane.along(lava, 0.5, 0.75, 1, 0, 9, 0.3, 0).danger());
    }

    @Test void aBodyThatTouchesAWallMayGoAlongItAndAway() {
        Function<Cell, Surface> wall = c -> c.z() >= 1 ? Surface.UNKNOWN : FLAT;
        assertEquals(6, Lane.along(wall, 0.5, 0.7, 1, 0, 6, 0.3, 0).clear(), 1e-6);
        assertEquals(6, Lane.along(wall, 0.5, 0.7, 0, -1, 6, 0.3, 0).clear(), 1e-6);
        assertTrue(Lane.along(wall, 0.5, 0.7, 0, 1, 6, 0.3, 0).clear() < 0.01);
    }

    @Test void headsForTheFarthestCellInAStraightLine() {
        var course = way(step(1, 0, 0), step(2, 1, 0), step(3, 2, 0), step(4, 3, 0));
        var body = body(0.5, 0, 0.5, 0.1, 0.1, true);
        // One cell farther with every look, so that a tick stays cheap.
        for (int i = 0; i < 3; i++) course.follow(body, c -> FLAT, true, true);
        var order = course.follow(body, c -> FLAT, true, true);
        assertTrue(order.run());
        assertEquals(new Cell(4, 3), course.first().cell());
        assertTrue(order.push().x() > 0.5 && order.push().z() > 0.3);
    }

    @Test void neverCutsACornerOverGroundItHasNotSeen() {
        var course = way(step(1, 0, 0), step(2, 0, 0), step(3, 1, 0), step(3, 2, 0));
        course.follow(body(0.5, 0, 0.5, 0, 0, false), c -> c.x() == 2 && c.z() == 1 ? Surface.UNKNOWN : FLAT, true, true);
        assertEquals(new Cell(2, 0), course.first().cell());
    }

    @Test void stopsInFrontOfAHazardThatShowsUpOnTheWay() {
        var course = way(step(8, 0, 0));
        double x = 0.5, v = 0.153;
        for (int tick = 0; tick < 60; tick++) {
            var order = course.follow(body(x, 0, 0.5, v, 0, true), c -> c.x() == 3 ? Surface.DANGER : FLAT, true, true);
            if (order == null) break;
            double move = v + order.push().x() * (order.run() ? Gait.RUN : Gait.WALK);
            x += move;
            v = move * Stride.GROUND_KEEP;
            assertTrue(x + 0.3 < 3, "touched it at " + x);
        }
    }

    @Test void aWayThatIsShutRightAheadHasToBePlannedAgain() {
        assertNull(way(step(1, 0, 0), step(2, 0, 0)).follow(body(0.69, 0, 0.5, 0, 0, false), c -> c.x() == 1 ? Surface.UNKNOWN : FLAT, true, true));
    }

    @Test void aCornerOfTheCellThatShutsTheWayIsLeftThroughItsMiddle() {
        // From the corner the wall at 1,1 is in the way to the cell on the other side.
        Function<Cell, Surface> view = c -> c.x() == -1 && c.z() == 1 ? Surface.UNKNOWN : FLAT;
        var course = way(step(-1, 0, 0), step(-2, 0, 0));
        var body = body(0.42, 0, 0.85, 0, 0, false);
        course.join(body, view);
        assertEquals(new Cell(0, 0), course.first().cell());
        var order = course.follow(body, view, true, true);
        assertNotNull(order);
        assertTrue(order.push().z() < 0);
    }

    @Test void aRunDownTheStepsHoldsOnlyWhereItCanStillEnd() {
        Function<Cell, Surface> stairs = c -> new Surface(-Math.clamp(c.x(), 0, 5), true);
        var top = body(0.9, 0, 0.5, 0.153, 0, true);
        assertTrue(Slope.along(stairs, 0.9, 0.5, 1, 0, 6.6, 0.32).holds(top, true, 6.4));
        // The same steps, but nobody has seen what is behind the second one.
        Function<Cell, Surface> half = c -> c.x() > 2 ? Surface.UNKNOWN : stairs.apply(c);
        assertTrue(Slope.along(half, 1.8, 0.5, 1, 0, 6.6, 0.32).holds(body(1.8, -1, 0.5, 0.153, 0, true), true, 6.4), "it can still stop on the step");
        assertFalse(Slope.along(half, 2.3, 0.5, 1, 0, 6.6, 0.32).holds(body(2.3, -1, 0.5, 0.25, 0, true), true, 6.4));
        // A hole of three blocks behind the first.
        Function<Cell, Surface> hole = c -> new Surface(c.x() < 1 ? 0 : c.x() < 2 ? -1 : -4, true);
        var edge = body(2.1, -1, 0.5, 0.153, 0, true);
        assertFalse(Slope.along(hole, 2.1, 0.5, 1, 0, 6.6, 0.32).holds(edge, true, 6.4));
        // Lava at the foot.
        Function<Cell, Surface> lava = c -> c.x() >= 2 ? Surface.DANGER : stairs.apply(c);
        assertFalse(Slope.along(lava, 1.6, 0.5, 1, 0, 6.6, 0.32).holds(body(1.6, -1, 0.5, 0.153, 0, true), true, 6.4));
    }

    /** Once the heels are over the edge there is only the air to brake in, and that takes a third of a block more. */
    @Test void aRunIsNotCarriedByTheVeryEndOfAnEdge() {
        Function<Cell, Surface> steps = c -> c.x() < 1 ? new Surface(1, true) : c.x() < 2 ? new Surface(0, true) : Surface.UNKNOWN;
        int held = 0;
        for (int place = 90; place < 134; place++) for (int speed = 0; speed < 28; speed++) {
            double x = place / 100.0, start = speed / 100.0;
            var line = Slope.along(steps, x, 0.5, 1, 0, 1.03, 0.32);
            if (!line.holds(body(x, 1, 0.5, start, 0, true), true, 1.03)) continue;
            held++;
            // As the server moves it: pushed on in this tick, held back from the next one on.
            double at = x, v = start, y = 1, up = -0.0784;
            boolean ground = true;
            for (int tick = 0; tick < 40; tick++) {
                double floor = at - 0.3 < 1 ? 1 : 0;
                double move = tick == 0 ? v + Gait.RUN : Math.max(0, v - (ground ? Gait.WALK : Gait.AIR));
                boolean lands = up <= 0 && y + up <= floor;
                y = lands ? floor : y + up;
                up = ((lands ? 0 : up) - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
                at += move;
                v = move * (ground ? Stride.GROUND_KEEP : Stride.AIR_KEEP);
                ground = lands;
            }
            assertTrue(at + 0.3 < 2, "from " + x + " with " + start + " it comes to rest at " + at);
        }
        assertTrue(held > 100, "only " + held + " may run on");
    }

    @Test void heelsOnTheLastStepDoNotSendTheBodyBack() {
        // The middle is over the next lower cell already.
        var course = way(step(1, 0, 0), step(2, 0, -1), step(3, 0, -2), step(4, 0, -2), step(5, 0, -2));
        var order = course.follow(body(2.1, 0, 0.5, 0.15, 0, true), c -> new Surface(-Math.clamp(c.x() - 1, 0, 2), true), true, true);
        assertTrue(order.push().x() > 0, "goes on");
        assertTrue(course.first().cell().x() >= 2);
    }

    @Test void somebodyWhoKeepsAppendingNeverMakesTheBodySlowDown() {
        var way = new ArrayDeque<Step>(List.of(step(1, 0, 0), step(2, 0, 0)));
        var course = new Course(way);
        double x = 0.5, v = 0;
        int last = 2;
        for (int tick = 0; tick < 40; tick++) {
            while (last < Math.floor(x) + 4) way.addLast(step(++last, 0, 0));
            var order = course.follow(body(x, 0, 0.5, v, 0, tick > 1), c -> FLAT, true, false);
            assertNotNull(order, "at " + x);
            double move = v + order.push().x() * (order.run() ? Gait.RUN : Gait.WALK);
            x += move;
            v = move * Stride.GROUND_KEEP;
            if (tick > 8) assertTrue(move > 0.27, "slow at " + tick + ": " + move);
        }
    }
}
