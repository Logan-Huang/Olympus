package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.NavigationRoute.Surface;
import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Step;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

class YardCourseTest {
    /** Columns of earth up to a height, blocks on their own in the air, and columns nobody has looked at. */
    private static final class Yard implements SchematicRoute.Ground {
        final Map<List<Integer>, Integer> height = new HashMap<>();
        final Set<Cell> blocks = new HashSet<>();
        final Set<List<Integer>> unseen = new HashSet<>();
        final Map<Cell, NavigationRoute.Leaf> doors = new HashMap<>();
        @Override public NavigationRoute.Leaf panel(Cell c) { return doors.get(c); }

        int top(int x, int z) { return height.getOrDefault(List.of(x, z), 0); }
        private boolean solid(int x, int y, int z) { return y < top(x, z) || blocks.contains(new Cell(x, y, z)); }
        /** The highest floor in a column that is not over these feet. */
        double under(int x, double y, int z) {
            for (int at = (int) Math.floor(y + 1e-7); at > -40; at--) if (solid(x, at - 1, z)) return at;
            return -99;
        }
        @Override public boolean clear(Cell c) { return !unseen.contains(List.of(c.x(), c.z())) && !solid(c.x(), c.y(), c.z()); }
        @Override public double stand(Cell c) { return clear(c) && clear(c.offset(0, 1, 0)) && solid(c.x(), c.y() - 1, c.z()) ? c.y() : Double.NaN; }
    }

    private static final NavigationRoute.Cell HERE = new NavigationRoute.Cell(0, 0);

    @Test void findsTheFootingOfAColumn() {
        var yard = new Yard();
        assertEquals(new Surface(0, true, true), YardCourse.surface(yard, HERE, 0));
        yard.height.put(List.of(0, 0), 1);
        assertEquals(1, YardCourse.surface(yard, HERE, 0).y());
        yard.height.put(List.of(0, 0), 2);
        assertFalse(YardCourse.surface(yard, HERE, 0).usable(), "a wall");
        yard.height.put(List.of(0, 0), -3);
        assertEquals(-3, YardCourse.surface(yard, HERE, 0).y());
        yard.height.put(List.of(0, 0), -9);
        assertFalse(YardCourse.surface(yard, HERE, 0).usable(), "too deep");
    }

    @Test void neitherAWallNorTheUnknownIsFooting() {
        var yard = new Yard();
        yard.blocks.add(new Cell(0, 1, 0));
        assertFalse(YardCourse.surface(yard, HERE, 0).usable(), "no room for the head");
        yard.blocks.clear();
        yard.blocks.add(new Cell(0, 2, 0));
        assertEquals(new Surface(0, false, true), YardCourse.surface(yard, HERE, 0), "no room for a jump");
        yard.unseen.add(List.of(0, 0));
        assertFalse(YardCourse.surface(yard, HERE, 0).usable());
    }

    /** Through a wall with a door. Its panel is three sixteenths of a block thick, across the way while it is shut and along it while it is open. */
    @Test void runsThroughAnOpenDoorAndStopsBeforeAShutOne() {
        var yard = new Yard();
        for (int z = -4; z <= 4; z++) if (z != 0) yard.height.put(List.of(5, z), 3);
        var steps = SchematicRoute.find(yard, new Cell(0, 0, 3), new Cell(10, 0, -3), new Cell(-2, -2, -5), new Cell(12, 4, 5), 2500);
        var free = walk(new YardCourse(steps, 1), yard, 0.5, 0, 3.5, 90);
        for (var side : List.of(new NavigationRoute.Leaf(5, 0, 6, 0.1875), new NavigationRoute.Leaf(5, 0.8125, 6, 1))) {
            yard.doors.put(new Cell(5, 0, 0), side);
            var body = walk(new YardCourse(steps, 1), yard, 0.5, 0, 3.5, 90);
            assertFalse(body.gaveUp);
            assertEquals(10.5, body.x, 0.2);
            assertEquals(-2.5, body.z, 0.2);
            assertTrue(body.ticks <= free.ticks + 6, body.ticks + " ticks, and " + free.ticks + " without a panel");
            assertTrue(body.ran > 0.7 * body.ticks, body.ran + " of " + body.ticks + " at a run");
        }
        for (var side : List.of(new NavigationRoute.Leaf(5, 0, 5.1875, 1), new NavigationRoute.Leaf(5.8125, 0, 6, 1))) {
            yard.doors.put(new Cell(5, 0, 0), side);
            var body = walk(new YardCourse(steps, 1), yard, 0.5, 0, 3.5, 90);
            assertTrue(body.x + 0.3 <= side.minX() + 1e-6 && body.x > side.minX() - 1, "stands at " + body.x);
        }
    }

    @Test void endsBeforeALadder() {
        var ladder = new SchematicRoute.Ladder(new Cell(3, 0, 0), new Cell(3, 4, 0), new SchematicRoute.Facing(-1, 0));
        var steps = List.of(new Step(new Cell(0, 0, 0), 0, null), new Step(new Cell(1, 0, 0), 0, null), new Step(new Cell(2, 0, 0), 0, null), new Step(new Cell(4, 5, 0), 5, ladder));
        var course = new YardCourse(steps, 1);
        assertEquals(3, course.end());
        var body = walk(course, new Yard(), 0.5, 0, 0.5, 40);
        assertEquals(2.5, body.x, 0.2);
        assertTrue(course.index() < 3);
    }

    /** From wherever in its cell a body sets off, it stops at the end and does not swing about it. */
    @Test void comesToRestAtTheEnd() {
        for (int cells = 1; cells <= 4; cells++) for (int cx = 0; cx < 10; cx++) for (int cz = 0; cz < 10; cz++) {
            var steps = new java.util.ArrayList<Step>();
            for (int i = 0; i <= cells; i++) steps.add(new Step(new Cell(i, 0, 0), 0, null));
            var body = walk(new YardCourse(steps, 1), new Yard(), 0.05 + cx / 10.0, 0, 0.05 + cz / 10.0, 60);
            assertTrue(body.ticks <= 40, cells + " cells from " + cx + " " + cz + " took " + body.ticks);
            assertEquals(cells + 0.5, body.x, 0.2);
            assertEquals(0.5, body.z, 0.2);
        }
    }

    /** Whoever may stand a third of a block off the middle runs into the last cell and lets go there. */
    @Test void runsIntoTheLastCell() {
        int[] ticks = new int[2];
        for (int cells = 3; cells <= 8; cells++) for (int cx = 0; cx < 10; cx++) {
            var steps = new java.util.ArrayList<Step>();
            for (int i = 0; i <= cells; i++) steps.add(new Step(new Cell(i, 0, 0), 0, null));
            var goal = new Cell(cells, 0, 0);
            var body = walk(new YardCourse(steps, 1, YardStride.REST), new Yard(), 0.05 + cx / 10.0, 0, 0.5, 60, goal);
            var before = walk(new YardCourse(steps, 1), new Yard(), 0.05 + cx / 10.0, 0, 0.5, 60, goal);
            assertTrue(body.ticks <= before.ticks, body.ticks + " ticks after " + before.ticks);
            ticks[0] += before.ticks;
            ticks[1] += body.ticks;
        }
        assertTrue(ticks[1] < ticks[0], ticks[1] + " ticks after " + ticks[0]);
    }

    /** Two blocks of ground on every step: up it goes as fast as over level ground, but for the start. */
    @Test void runsUpTheHillBesideTheHouse() {
        var yard = new Yard();
        for (int x = 0; x < 20; x++) for (int z = -2; z <= 2; z++) yard.height.put(List.of(x, z), Math.max(0, x / 2 - 1));
        var steps = SchematicRoute.find(yard, new Cell(0, 0, 0), new Cell(16, 7, 0), new Cell(-1, 0, -2), new Cell(19, 12, 2), 2500);
        var body = walk(new YardCourse(steps, 1), yard, 0.5, 0, 0.5, 200);
        assertFalse(body.gaveUp);
        assertEquals(16.5, body.x, 0.2);
        assertTrue(body.ticks <= 90, body.ticks + " ticks for sixteen blocks and seven steps");
    }

    /** A block laid on the way while somebody runs along it. */
    @Test void givesBackAWayThatIsShut() {
        var yard = new Yard();
        for (int z = -3; z <= 3; z++) yard.height.put(List.of(2, z), 3);
        var steps = List.of(new Step(new Cell(0, 0, 0), 0, null), new Step(new Cell(1, 0, 0), 0, null), new Step(new Cell(2, 0, 0), 0, null), new Step(new Cell(3, 0, 0), 0, null));
        var course = new YardCourse(steps, 2);
        assertNull(course.tick(new Course.Body(1.65, 0, 0.5, 0, 0, -0.0784, -90, true, false), yard, true));
    }

    /**
     * In the opening of a window over a door, 4 blocks up, with the yard one deeper: the way goes down into the room and out by the door, so its second cell lies
     * under the body's own feet. A builder of the 26th stood over that cell for 8,000 ticks, and the house waited for the place to put the pane.
     */
    @Test void goesOffTheShelfAndNotThroughIt() {
        var yard = new Yard();
        for (int z : new int[]{-1, 1}) for (int y = 0; y < 8; y++) yard.blocks.add(new Cell(0, y, z));
        for (int y : new int[]{2, 3, 6}) yard.blocks.add(new Cell(0, y, 0));
        for (int x = 1; x < 6; x++) for (int z = -3; z <= 3; z++) yard.height.put(List.of(x, z), -1);
        var steps = SchematicRoute.find(yard, new Cell(0, 4, 0), new Cell(3, -1, 0), new Cell(-4, -4, -4), new Cell(6, 8, 4), 2500);
        assertEquals(List.of(new Cell(0, 4, 0), new Cell(-1, 0, 0), new Cell(0, 0, 0)), steps.subList(0, 3).stream().map(Step::feet).toList(), "" + steps);
        for (int cx = 1; cx < 10; cx++) for (int cz = 3; cz < 8; cz++) {
            var body = walk(new YardCourse(steps, 1), yard, cx / 10.0, 4, cz / 10.0, 200);
            assertFalse(body.gaveUp, "from " + cx + " " + cz);
            assertEquals(3.5, body.x, 0.2, "from " + cx + " " + cz + " in " + body.ticks);
        }
    }

    /** From two cells before the edge the next lower cell but one can lie under the floor beside the body. */
    @Test void goesRoundTheEdgeOfAFloorAndUnderIt() {
        var yard = new Yard();
        for (int x = 0; x < 3; x++) for (int z = 0; z < 2; z++) yard.blocks.add(new Cell(x, 2, z));
        var steps = new java.util.ArrayList<Step>();
        steps.add(new Step(new Cell(0, 3, 0), 3, null));
        for (int x = 1; x < 3; x++) steps.add(new Step(new Cell(x, 3, 0), 3, null));
        steps.add(new Step(new Cell(3, 0, 0), 0, null));
        for (int x = 3; x >= 0; x--) steps.add(new Step(new Cell(x, 0, 1), 0, null));
        for (int cx = 1; cx < 10; cx++) for (int cz = 1; cz < 10; cz++) {
            var body = walk(new YardCourse(steps, 1), yard, cx / 10.0, 3, cz / 10.0, 200);
            assertFalse(body.gaveUp, "from " + cx + " " + cz);
            assertEquals(0.5, body.x, 0.2, "from " + cx + " " + cz);
            assertEquals(1.5, body.z, 0.2, "from " + cx + " " + cz);
        }
    }

    /** Over uneven ground with holes and unseen cells beside the way: it gets there, at a run, and never stands on either. */
    @Test void runsOverStepsAndTreadsOnNothingElse() {
        var random = new Random(4);
        int ways = 0, tried = 0, ran = 0, ticks = 0;
        for (int round = 0; round < 400 && ways < 120; round++) {
            var yard = new Yard();
            double a = random.nextDouble() * 9, b = random.nextDouble() * 9;
            for (int x = -3; x <= 18; x++) for (int z = -8; z <= 8; z++) {
                yard.height.put(List.of(x, z), (int) Math.floor(2.4 * Math.sin((x + a) / 3.7) + 2 * Math.cos((z + b) / 3.1)));
                if (x != 0 && random.nextInt(14) == 0) yard.height.put(List.of(x, z), -30);
                else if (x != 0 && random.nextInt(20) == 0) yard.unseen.add(List.of(x, z));
            }
            int gz = random.nextInt(13) - 6;
            Cell from = new Cell(0, yard.top(0, 0), 0), to = new Cell(14, yard.top(14, gz), gz);
            var steps = SchematicRoute.find(yard, from, to, new Cell(-3, -12, -8), new Cell(18, 12, 8), 2500);
            if (steps.size() < 2 || !SchematicRoute.safeDescent(steps)) continue;
            tried++;
            var course = new YardCourse(steps, 1);
            var body = walk(course, yard, 0.5, from.y(), 0.5, 260);
            // Where the feet know no way on, the site goes on from cell to cell.
            if (body.gaveUp) continue;
            ways++;
            assertEquals(14.5, body.x, 0.2, "round " + round);
            assertEquals(gz + 0.5, body.z, 0.2, "round " + round);
            ran += body.ran;
            ticks += body.ticks;
        }
        assertTrue(ways > 0.8 * tried, "only " + ways + " of " + tried + " ways to the end");
        assertTrue(ran > 0.4 * ticks, ran + " of " + ticks + " ticks at a run");
    }

    private static final class Walked { double x, z; int ticks, ran; boolean gaveUp; }

    /** The body as the server moves it. */
    private static Walked walk(YardCourse course, Yard yard, double x, double y, double z, int limit) { return walk(course, yard, x, y, z, limit, null); }

    /** @param goal where it is enough that the body will come to rest near the middle, as for most work. Null when it has to stand there */
    private static Walked walk(YardCourse course, Yard yard, double x, double y, double z, int limit, Cell goal) {
        var out = new Walked();
        double vx = 0, vz = 0, up = -0.0784, top = y;
        float yaw = -90;
        boolean ground = true, sprinting = false;
        int still = 0;
        while (still < 2 && out.ticks++ < limit) {
            if (goal != null && ground && YardStride.rests(goal.x() + 0.5 - x, goal.z() + 0.5 - z, vx, vz, YardStride.REST)) break;
            var order = course.tick(new Course.Body(x, y, z, vx, vz, up, yaw, ground, sprinting), yard, true);
            if (order == null) { out.gaveUp = true; break; }
            yaw = Heading.walking(yaw, 0, order.dx(), order.dy(), order.dz(), !ground).yaw();
            double off = Math.abs(Heading.difference((float) Math.toDegrees(Math.atan2(-order.push().x(), order.push().z())), yaw));
            sprinting = Math.hypot(order.push().x(), order.push().z()) > 0 && off <= 45 && (ground ? order.run() : sprinting);
            if (sprinting) out.ran++;
            double accel = ground ? sprinting ? Gait.RUN : Gait.WALK : sprinting ? Stride.AIR_RUN : Gait.AIR, keep = ground ? Stride.GROUND_KEEP : Stride.AIR_KEEP;
            if (order.jump() && ground) {
                up = 0.42;
                if (sprinting) { vx -= 0.2 * Math.sin(Math.toRadians(yaw)); vz += 0.2 * Math.cos(Math.toRadians(yaw)); }
            }
            vx += order.push().x() * accel;
            vz += order.push().z() * accel;
            double floor = -99;
            for (int cx = (int) Math.floor(x - 0.3); cx <= (int) Math.floor(x + 0.3); cx++) for (int cz = (int) Math.floor(z - 0.3); cz <= (int) Math.floor(z + 0.3); cz++)
                floor = Math.max(floor, yard.under(cx, y, cz));
            boolean lands = up <= 0 && y + up <= floor;
            y = lands ? floor : y + up;
            up = ((lands ? 0 : up) - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
            if (free(yard, x + vx, y, z)) x += vx; else vx = 0;
            if (free(yard, x, y, z + vz)) z += vz; else vz = 0;
            vx *= keep;
            vz *= keep;
            ground = lands;
            if (ground) {
                assertTrue(top - y < 4.01, "fell " + (top - y));
                top = y;
                assertFalse(yard.unseen.contains(List.of((int) Math.floor(x), (int) Math.floor(z))), "stands on unseen ground at " + x + " " + z);
            } else top = Math.max(top, y);
            still = ground && course.index() == course.end() - 1 && Math.hypot(vx, vz) < 0.03 ? still + 1 : 0;
            out.x = x;
            out.z = z;
        }
        return out;
    }

    private static boolean free(Yard yard, double x, double y, double z) {
        for (int cx = (int) Math.floor(x - 0.2999); cx <= (int) Math.floor(x + 0.2999); cx++) for (int cz = (int) Math.floor(z - 0.2999); cz <= (int) Math.floor(z + 0.2999); cz++)
            for (int cy = (int) Math.floor(y + 1e-7); cy < y + 1.8; cy++) if (yard.solid(cx, cy, cz)) return false;
        for (var leaf : yard.doors.values()) if (x + 0.2999 > leaf.minX() && x - 0.2999 < leaf.maxX() && z + 0.2999 > leaf.minZ() && z - 0.2999 < leaf.maxZ()) return false;
        return true;
    }
}
