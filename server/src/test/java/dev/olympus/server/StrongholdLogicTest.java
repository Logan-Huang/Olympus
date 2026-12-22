package dev.olympus.server;

import dev.olympus.server.DescentPlan.Seen;
import dev.olympus.server.DescentPlan.Step;
import dev.olympus.server.EyeBearing.Flight;
import dev.olympus.server.EyeBearing.Ray;
import dev.olympus.server.FramePlan.Cell;
import dev.olympus.server.FramePlan.Frame;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class StrongholdLogicTest {
    @Test void onlyGainingDepthExtendsASealedDescent() {
        assertTrue(DescentPlan.branch(3,37,37));
        assertFalse(DescentPlan.branch(4,37,34));
        assertTrue(DescentPlan.branch(4,37,33));
        assertFalse(DescentPlan.branch(5,37,33));
        assertTrue(DescentPlan.branch(5,37,29));
        assertFalse(DescentPlan.branch(6,37,-12));
    }

    @org.junit.jupiter.api.Test void crossedBearingsFromSeenFlights() {
        var first = fly(27.5, 94, -38.5, -1368, 892, 50).ray();
        var step = first.survey(1).at(48);
        var second = fly(step[0], 75, step[1], -1368, 892, 40).ray();
        assertArrayEquals(new double[]{-1368, 892}, EyeBearing.fix(first, second), 0.01);
        assertNull(EyeBearing.fix(first, first));
        assertNull(EyeBearing.fix(first, new Ray(step[0], step[1], -first.dx(), -first.dz())));
    }
    // ---- Eye flights ----

    /** Replays vanilla 26.4's EyeOfEnder.updateDeltaMovement for a throw from (x, y, z) toward a locate point. */
    private static EyeBearing.Track fly(double x, double y, double z, double sx, double sz, int ticks) {
        double horizontal = Math.hypot(sx - x, sz - z);
        double tx, ty, tz;
        if (horizontal > 12) {
            tx = x + (sx - x) / horizontal * 12;
            tz = z + (sz - z) / horizontal * 12;
            ty = y + 8;
        } else {
            tx = sx;
            tz = sz;
            ty = 0;
        }
        var track = new EyeBearing.Track(x, y, z);
        double px = x, py = y, pz = z, vx = 0, vy = 0, vz = 0;
        for (int t = 0; t < ticks; t++) {
            px += vx;
            py += vy;
            pz += vz;
            double hx = tx - px, hz = tz - pz, hd = Math.hypot(hx, hz);
            double speed = Math.hypot(vx, vz);
            speed = speed + 0.0025 * (hd - speed);
            double ny = vy;
            if (hd < 1) {
                speed *= 0.8;
                ny *= 0.8;
            }
            double sign = py < ty ? 1 : -1;
            vx = hd < 1e-9 ? 0 : hx / hd * speed;
            vz = hd < 1e-9 ? 0 : hz / hd * speed;
            vy = ny + (sign - ny) * 0.015;
            track.see(px, py, pz);
        }
        return track;
    }

    @Test void farEyeClimbsAlongTheTrueBearing() {
        var track = fly(100.5, 70, -40.5, 900, 1300, 60);
        assertEquals(Flight.FAR, track.flight());
        var ray = track.ray();
        assertNotNull(ray);
        double expected = Math.atan2(1300 + 40.5, 900 - 100.5);
        double seen = Math.atan2(ray.dz(), ray.dx());
        assertEquals(expected, seen, 1e-6);
        assertTrue(track.run() > 9 && track.run() < 13.5, "run " + track.run());
    }

    @Test void nearEyeSinksOverTheLocatePoint() {
        var track = fly(10.5, 72, 10.5, 16, 3, 70);
        assertEquals(Flight.NEAR, track.flight());
        var at = track.target();
        assertEquals(16, at[0], 1.0);
        assertEquals(3, at[1], 1.0);
    }

    @Test void justThrownIsUnknown() {
        var track = fly(0, 70, 0, 500, 500, 3);
        assertEquals(Flight.UNKNOWN, track.flight());
        assertNull(new EyeBearing.Track(0, 70, 0).ray());
    }

    @Test void twoBearingsTriangulateTheStronghold() {
        double sx = 1400, sz = -620;
        var a = fly(0, 70, 0, sx, sz, 60).ray();
        var b = fly(300, 70, 200, sx, sz, 60).ray();
        var at = EyeBearing.intersect(a, b, 3, 4000);
        assertNotNull(at);
        assertEquals(sx, at[0], 2);
        assertEquals(sz, at[1], 2);
        // Parallel or diverging rays do not meet.
        assertNull(EyeBearing.intersect(a, a, 3, 4000));
        assertNull(EyeBearing.intersect(new Ray(0, 0, 1, 0), new Ray(0, 10, -1, -1), 3, 4000));
        // A meeting point behind a thrower is no estimate.
        assertNull(EyeBearing.intersect(new Ray(0, 0, 1, 0), new Ray(-50, 50, 0, -1), 3, 4000));
    }

    @Test void legsStopShortOfTheEstimate() {
        assertEquals(200, EyeBearing.leg(null, 0, 0, 24, 200));
        assertEquals(92, EyeBearing.leg(new double[]{100, 0}, 0, 0, 24, 200), 1e-9);
        assertEquals(24, EyeBearing.leg(new double[]{10, 0}, 0, 0, 24, 200));
    }

    @Test void yawFollowsMinecraftConvention() {
        assertEquals(0, new Ray(0, 0, 0, 1).yaw(), 1e-4);
        assertEquals(90, new Ray(0, 0, -1, 0).yaw(), 1e-4);
        assertEquals(-90, new Ray(0, 0, 1, 0).yaw(), 1e-4);
    }

    // ---- Digging down ----

    private static Step step(Seen top, Seen mid, Seen low, Seen floor) {
        return DescentPlan.next(top, mid, low, floor, -1, Seen.UNSEEN, false, false);
    }

    @Test void stairClearsTopFirstThenSteps() {
        assertEquals(Step.MINE_TOP, step(Seen.ROCK, Seen.ROCK, Seen.ROCK, Seen.UNSEEN));
        assertEquals(Step.MINE_MID, step(Seen.AIR, Seen.SOFT, Seen.ROCK, Seen.UNSEEN));
        assertEquals(Step.MINE_LOW, step(Seen.AIR, Seen.AIR, Seen.ROCK, Seen.UNSEEN));
        assertEquals(Step.LOOK, step(Seen.AIR, Seen.AIR, Seen.AIR, Seen.UNSEEN));
        assertEquals(Step.STEP, step(Seen.AIR, Seen.AIR, Seen.AIR, Seen.ROCK));
        assertEquals(Step.LOOK, step(Seen.UNSEEN, Seen.ROCK, Seen.ROCK, Seen.UNSEEN));
    }

    @Test void stairNeverOpensIntoFluidsOrFalls() {
        assertEquals(Step.TURN, step(Seen.LAVA, Seen.ROCK, Seen.ROCK, Seen.UNSEEN));
        assertEquals(Step.TURN, step(Seen.AIR, Seen.WATER, Seen.ROCK, Seen.UNSEEN));
        assertEquals(Step.SEAL, step(Seen.AIR, Seen.AIR, Seen.AIR, Seen.LAVA));
        assertEquals(Step.SEAL, DescentPlan.next(Seen.AIR, Seen.AIR, Seen.ROCK, Seen.UNSEEN, -1, Seen.UNSEEN, true, false));
        assertEquals(Step.TURN, step(Seen.AIR, Seen.HARD, Seen.ROCK, Seen.UNSEEN));
        // An open tread is taken only for a seen, short drop onto something solid.
        assertEquals(Step.LOOK, step(Seen.AIR, Seen.AIR, Seen.AIR, Seen.AIR));
        assertEquals(Step.DROP, DescentPlan.next(Seen.AIR, Seen.AIR, Seen.AIR, Seen.AIR, 3, Seen.BRICK, false, true));
        assertEquals(Step.TURN, DescentPlan.next(Seen.AIR, Seen.AIR, Seen.AIR, Seen.AIR, 4, Seen.ROCK, false, false));
        assertEquals(Step.TURN, DescentPlan.next(Seen.AIR, Seen.AIR, Seen.AIR, Seen.AIR, 2, Seen.LAVA, false, false));
    }

    @Test void masonryStopsTheStairUntilTheBreach() {
        assertEquals(Step.ARRIVED, step(Seen.ROCK, Seen.BRICK, Seen.ROCK, Seen.UNSEEN));
        assertEquals(Step.ARRIVED, step(Seen.AIR, Seen.AIR, Seen.AIR, Seen.BRICK));
        assertEquals(Step.MINE_MID, DescentPlan.next(Seen.AIR, Seen.BRICK, Seen.ROCK, Seen.UNSEEN, -1, Seen.UNSEEN, false, true));
        assertEquals(Step.STEP, DescentPlan.next(Seen.AIR, Seen.AIR, Seen.AIR, Seen.BRICK, -1, Seen.UNSEEN, false, true));
    }

    @Test void spiralTurnsClockwise() {
        assertArrayEquals(new int[]{0, 1}, DescentPlan.turn(1, 0));
        assertArrayEquals(new int[]{-1, 0}, DescentPlan.turn(0, 1));
        assertArrayEquals(new int[]{0, -1}, DescentPlan.turn(-1, 0));
        assertArrayEquals(new int[]{1, 0}, DescentPlan.turn(0, -1));
        assertTrue(DescentPlan.turnAfter(4, 4));
        assertFalse(DescentPlan.turnAfter(3, 4));
        assertFalse(DescentPlan.turnAfter(0, 4));
    }

    // ---- Filling the portal ----

    /** The vanilla portal room's ring at relative height 3 around an opening at (5, 10), from PortalRoom.postProcess. */
    private static List<Frame> vanillaRing(Set<Integer> withEyes) {
        int[][] at = {{4, 8}, {5, 8}, {6, 8}, {4, 12}, {5, 12}, {6, 12}, {3, 9}, {3, 10}, {3, 11}, {7, 9}, {7, 10}, {7, 11}};
        var frames = new ArrayList<Frame>();
        for (int i = 0; i < at.length; i++) frames.add(new Frame(at[i][0], 3, at[i][1], withEyes.contains(i)));
        return frames;
    }

    /** Floors a worker can see in the room: the stair landing at z=7 (feet 4), the room floor (feet 1), frame tops. */
    private static Set<Cell> roomFloors() {
        var cells = new HashSet<Cell>();
        for (int x = 4; x <= 6; x++) cells.add(new Cell(x, 4, 7));
        for (int x = 1; x <= 9; x++) for (int z = 1; z <= 14; z++) {
            boolean dais = x >= 3 && x <= 7 && z >= 8 && z <= 12;
            boolean stairs = x >= 4 && x <= 6 && z >= 4 && z <= 7;
            boolean lava = (x == 1 || x == 9) && z <= 3;
            if (!dais && !stairs && !lava) cells.add(new Cell(x, 1, z));
        }
        for (var frame : vanillaRing(Set.of())) cells.add(new Cell(frame.x(), 4, frame.z()));
        return cells;
    }

    @Test void ringIsFoundOnlyWhenComplete() {
        var frames = vanillaRing(Set.of(1, 7));
        var ring = FramePlan.ring(frames);
        assertNotNull(ring);
        assertEquals(5, ring.cx());
        assertEquals(10, ring.cz());
        assertEquals(3, ring.y());
        assertEquals(2, ring.filled());
        assertEquals(10, ring.empty().size());
        assertNull(FramePlan.ring(frames.subList(0, 11)));
        var shifted = new ArrayList<>(frames);
        shifted.set(0, new Frame(4, 4, 8, false));
        assertNull(FramePlan.ring(shifted));
    }

    @Test void stancesCoverEveryEmptyFrameFromOutsideTheOpening() {
        var ring = FramePlan.ring(vanillaRing(Set.of(4)));
        var plan = FramePlan.stances(ring, roomFloors(), new Cell(5, 4, 7));
        assertNotNull(plan);
        var covered = new HashSet<Frame>();
        for (var stance : plan) {
            assertFalse(ring.inside(stance.feet().x(), stance.feet().z()), "stance over the opening " + stance);
            for (var frame : stance.frames()) {
                assertFalse(frame.eye());
                assertTrue(FramePlan.reach(stance.feet(), frame) <= FramePlan.REACH * FramePlan.REACH);
                covered.add(frame);
            }
        }
        assertEquals(Set.copyOf(ring.empty()), covered);
        assertTrue(plan.size() <= 4, "too many stances: " + plan);
    }

    @Test void aFullRingNeedsNoStanceAndAnUnreachableFrameFails() {
        var all = new HashSet<Integer>();
        for (int i = 0; i < 12; i++) all.add(i);
        var full = FramePlan.ring(vanillaRing(all));
        assertTrue(FramePlan.stances(full, roomFloors(), null).isEmpty());
        var ring = FramePlan.ring(vanillaRing(Set.of()));
        assertNull(FramePlan.stances(ring, Set.of(new Cell(5, 4, 7)), null));
        // Standing cells over the opening are never used even if they would reach.
        assertNull(FramePlan.stances(ring, Set.of(new Cell(5, 4, 10)), null));
    }

    // ---- Requests ----

    @Test void requestsNameTheEndJobsAndTheirCounts() {
        assertEquals(WorkOrder.ENDER_PEARLS, WorkOrder.parse("Can you get 12 ender pearls?"));
        assertEquals(12, WorkOrder.count("Can you get 12 ender pearls?"));
        assertEquals(WorkOrder.ENDER_PEARLS, WorkOrder.parse("hunt endermen for pearls"));
        assertEquals(0, WorkOrder.count("hunt endermen for pearls"));
        assertEquals(WorkOrder.EYES_OF_ENDER, WorkOrder.parse("craft 4 eyes of ender"));
        assertEquals(4, WorkOrder.count("craft 4 eyes of ender"));
        assertEquals(WorkOrder.EYES_OF_ENDER, WorkOrder.parse("make some ender eyes please"));
        assertEquals(WorkOrder.STRONGHOLD, WorkOrder.parse("find the end portal"));
        assertEquals(WorkOrder.STRONGHOLD, WorkOrder.parse("Could you find the stronghold?"));
        assertEquals(WorkOrder.END_PORTAL, WorkOrder.parse("light the end portal"));
        assertEquals(WorkOrder.END_PORTAL, WorkOrder.parse("fill the end portal"));
        assertEquals(WorkOrder.ENTER_END, WorkOrder.parse("go to the end"));
        assertEquals(WorkOrder.ENTER_END, WorkOrder.parse("enter the end"));
        assertEquals(WorkOrder.STRONGHOLD, WorkOrder.parse(PlayerChat.parse("@Atlas find the stronghold").body()));
        assertEquals(WorkOrder.ENDER_PEARLS, WorkOrder.named("ender_pearls"));
        assertEquals(WorkOrder.ENTER_END, WorkOrder.named("enter_end"));
        // Pearls are a hunt, not a hand-over or a generic mob-drop order.
        assertNull(SupplyRequest.parse("get 12 ender pearls"));
        assertNull(MobDrops.parse("get 12 ender pearls"));
        assertNull(WorkOrder.parse("I found the end portal"));
        assertNull(WorkOrder.parse("the end is near"));
        assertEquals(0, WorkOrder.count("find the stronghold"));
    }

    @Test void eyeCraftingNamesWhatIsMissing() {
        assertEquals("", EnderEyes.missing(12, 12, 0, 6));
        assertEquals("", EnderEyes.missing(3, 3, 1, 1));
        assertEquals("2 ender pearls and 1 blaze rod", EnderEyes.missing(12, 10, 0, 5));
        assertEquals("1 blaze rod", EnderEyes.missing(1, 1, 0, 0));
        assertEquals("1 ender pearl", EnderEyes.missing(1, 0, 1, 0));
    }

    @Test void oneSeenFrameNarrowsTheRingToTwelveCandidatesAndOpenCellsPruneThem() {
        var none = Set.<Cell>of();
        assertTrue(FramePlan.centers(List.of(), none).isEmpty());
        var center = new Cell(10, 3, 20);
        // The west-side middle frame of a ring centered at (10, 3, 20).
        var frames = new ArrayList<Cell>(List.of(new Cell(8, 3, 20)));
        assertEquals(12, FramePlan.centers(frames, none).size());
        assertTrue(FramePlan.centers(frames, none).contains(center));
        // A second frame on the north side leaves only rings that hold both.
        frames.add(new Cell(10, 3, 18));
        var both = FramePlan.centers(frames, none);
        assertTrue(both.contains(center));
        assertTrue(both.size() < 12);
        // Seeing open air where a candidate ring would need a frame rules that ring out.
        var clear = new HashSet<Cell>();
        var real = FramePlan.slots(10, 3, 20);
        for (var other : both) {
            if (other.equals(center)) continue;
            for (var slot : FramePlan.slots(other.x(), other.y(), other.z()))
                if (!frames.contains(slot) && !real.contains(slot)) {
                    clear.add(slot);
                    break;
                }
        }
        assertEquals(Set.of(center), FramePlan.centers(frames, clear));
    }

    @Test void bankClimbClearsHeadroomThenFeetThenHeadAndStopsOnTop() {
        assertEquals(DescentPlan.Rise.CUT_ROOF, DescentPlan.climb(Seen.ROCK, Seen.ROCK, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.CUT_FEET, DescentPlan.climb(Seen.AIR, Seen.SOFT, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.CUT_HEAD, DescentPlan.climb(Seen.AIR, Seen.AIR, Seen.ROCK, Seen.SOFT, false));
        assertEquals(DescentPlan.Rise.CLIMB, DescentPlan.climb(Seen.AIR, Seen.AIR, Seen.AIR, Seen.ROCK, false));
        // Level or falling ground ahead ends the climb; it is never a reason to dig.
        assertEquals(DescentPlan.Rise.TOP, DescentPlan.climb(Seen.ROCK, Seen.ROCK, Seen.ROCK, Seen.AIR, false));
    }

    @Test void bankClimbNeverOpensIntoFluidsOrUnseenCells() {
        assertEquals(DescentPlan.Rise.SEAL, DescentPlan.climb(Seen.AIR, Seen.AIR, Seen.AIR, Seen.ROCK, true));
        assertEquals(DescentPlan.Rise.TURN, DescentPlan.climb(Seen.AIR, Seen.WATER, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.TURN, DescentPlan.climb(Seen.LAVA, Seen.ROCK, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.TURN, DescentPlan.climb(Seen.AIR, Seen.HARD, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.TURN, DescentPlan.climb(Seen.AIR, Seen.BRICK, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.LOOK, DescentPlan.climb(Seen.AIR, Seen.UNSEEN, Seen.ROCK, Seen.ROCK, false));
        assertEquals(DescentPlan.Rise.LOOK, DescentPlan.climb(Seen.AIR, Seen.AIR, Seen.AIR, Seen.UNSEEN, false));
        assertArrayEquals(new int[]{-1, 0}, DescentPlan.cardinal(-0.8, 0.6));
        assertArrayEquals(new int[]{0, 1}, DescentPlan.cardinal(0.3, 0.9));
    }

    @Test void nearEyeThatSinksOutOfSightIsNear() {
        var track = new EyeBearing.Track(0, 70, 0);
        for (int t = 1; t <= 8; t++) track.see(0.05 * t, 70 - 0.01 * t * t, 0);
        assertEquals(Flight.UNKNOWN, track.flight());
        for (int t = 0; t < 12; t++) track.hidden();
        assertEquals(Flight.NEAR, track.flight());
        // A climbing eye lost behind a hill is not near.
        var far = new EyeBearing.Track(0, 70, 0);
        for (int t = 1; t <= 8; t++) far.see(0.5 * t, 70 + 0.3 * t, 0);
        for (int t = 0; t < 12; t++) far.hidden();
        assertNotEquals(Flight.NEAR, far.flight());
    }

    @Test void driftCutsHeadThenFeetAndWalksOnlyOntoSeenSolidFloor() {
        assertEquals(Step.MINE_TOP, DescentPlan.level(Seen.ROCK, Seen.ROCK, Seen.UNSEEN, false));
        assertEquals(Step.MINE_MID, DescentPlan.level(Seen.AIR, Seen.SOFT, Seen.UNSEEN, false));
        assertEquals(Step.STEP, DescentPlan.level(Seen.AIR, Seen.AIR, Seen.ROCK, false));
        assertEquals(Step.TURN, DescentPlan.level(Seen.AIR, Seen.AIR, Seen.AIR, false));
        assertEquals(Step.TURN, DescentPlan.level(Seen.AIR, Seen.AIR, Seen.WATER, false));
        assertEquals(Step.TURN, DescentPlan.level(Seen.WATER, Seen.ROCK, Seen.ROCK, false));
        assertEquals(Step.LOOK, DescentPlan.level(Seen.AIR, Seen.AIR, Seen.UNSEEN, false));
        assertEquals(Step.SEAL, DescentPlan.level(Seen.AIR, Seen.AIR, Seen.ROCK, true));
        assertEquals(Step.ARRIVED, DescentPlan.level(Seen.AIR, Seen.BRICK, Seen.ROCK, false));
    }
}
