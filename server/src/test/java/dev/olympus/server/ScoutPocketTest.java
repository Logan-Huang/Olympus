package dev.olympus.server;

import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import net.minecraft.core.BlockPos;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Wrenstep east scout. Characterize local escape separately from progress towards the house. */
class ScoutPocketTest {
    private static final At WEST = new At(-1, 1, 0);
    private static final At START = new At(0, 0, 0);
    private static final At EAST = new At(1, 0, 0);

    /** Synthetic three-cell view with a west step and one exit east over a visible floor. */
    private record View(boolean revealed, int penalty) implements HolePlan.Ground {
        @Override public Kind kind(At at) {
            if (at.equals(EAST) && !revealed) return Kind.UNKNOWN;
            if (at.x() == -1 && at.z() == 0) return at.y() < 1 ? Kind.FIRM : Kind.OPEN;
            if (at.x() >= 2 || at.equals(EAST) || at.equals(EAST.above())
                    || at.x() == 0 && (at.z() == 0 || at.z() == 1))
                return at.y() < 0 ? Kind.FIRM : Kind.OPEN;
            return Kind.FIRM;
        }

        @Override public int cut(At at) { return HolePlan.NEVER; }
        @Override public boolean gift(At at) { return false; }
        @Override public boolean loose(At at) { return false; }
        @Override public int dislike(At at) { return at.equals(EAST) ? penalty : 0; }
    }

    @Test void bothWestboundStartsCanStillHaveTheSameEastboundExit() {
        // One narrow-hole exit costs another 150 each time. It remains usable if it is the only way.
        for (int cost : new int[]{0, 150, 38 * 150}) {
            var view = new View(false, cost);
            var walk = new HolePlan.Step(HolePlan.Act.WALK, START, EAST, List.of());
            var drop = new HolePlan.Step(HolePlan.Act.DROP, WEST, START, List.of());
            for (var feet : List.of(START, WEST)) {
                var pocket = HolePlan.pocket(view, feet);
                assertTrue(pocket.hole() && pocket.doubt());
                assertEquals(3, pocket.cells().size());
                var plan = new HolePlan(view, 0, 0, -1, 0).find(feet, pocket);
                assertTrue(plan.open());
                assertEquals(feet.equals(WEST) ? List.of(drop, walk) : List.of(walk), plan.steps());
                assertTrue(plan.cost() > cost);
            }
        }
        var after = HolePlan.pocket(new View(true, 0), EAST);
        assertTrue(after.room());
        assertTrue(after.cells().contains(WEST), "a newly open view also permits a walk straight back");
    }

    @Test void changingJobsInTheSamePocketRetainsTheLastEscapeLocation() {
        var rounds = new HoleWatch.Rounds();
        // Observed starts on the approach east, with representative tick intervals.
        assertFalse(rounds.begins(736, 56, 220, 0));
        assertTrue(rounds.begins(736, 57, 219, 100));
        assertTrue(rounds.begins(737, 59, 220, 140));
        assertTrue(rounds.begins(733, 60, 221, 300));
        assertEquals(3, rounds.count);
        rounds.count = 0; // HoleWatch.done returns AGAIN. The next assignment heads west.
        assertTrue(rounds.begins(733, 60, 221, 544));
        assertTrue(rounds.begins(732, 61, 221, 604));
        assertTrue(rounds.begins(732, 61, 221, 664));
        assertEquals(3, rounds.count);
    }

    private static final At DROP = new At(0, -1, 1), LEDGE = new At(0, 1, -1);

    /** Synthetic six-cell view. A side passage comes into view one step down, before a planned cut. */
    private record Hollow(boolean revealed, boolean canClimb, Map<BlockPos, Integer> exits) implements HolePlan.Ground {
        @Override public Kind kind(At p) {
            if (p.z() == 0 && p.x() >= -4 && p.x() <= 0 && (p.y() == 0 || p.y() == 1)) return Kind.OPEN;
            if (p.equals(LEDGE) || p.equals(LEDGE.above())) return Kind.OPEN;
            if (p.z() == 1 && p.x() > 0 && p.y() <= 0) {
                if (!revealed) return Kind.UNKNOWN;
                return p.y() >= -1 ? Kind.OPEN : Kind.FIRM;
            }
            if (p.equals(DROP) || p.equals(DROP.above()) || p.equals(DROP.above(2))) return Kind.OPEN;
            if (p.x() == 0 && p.y() == -1 && (p.z() == 2 || p.z() == 3)) return Kind.OPEN;
            if (p.equals(new At(0, 0, 3))) return Kind.OPEN;
            return Kind.FIRM;
        }

        @Override public int cut(At p) {
            if (canClimb && p.equals(START.above(2))) return 42;
            return p.equals(new At(0, 0, 2)) ? 17 : HolePlan.NEVER;
        }
        @Override public boolean gift(At p) { return false; }
        @Override public boolean loose(At p) { return false; }
        @Override public int dislike(At p) {
            int cost = 0;
            for (var exit : exits.entrySet()) if (exit.getKey().closerThan(HoleSight.pos(p), 1.5)) cost += exit.getValue();
            return cost;
        }

        HolePlan.Plan plan(At repeatedLanding) {
            var pocket = HolePlan.pocket(this, START);
            assertEquals(6, pocket.cells().size());
            assertTrue(pocket.cells().contains(DROP));
            return new HolePlan(this, 0, 0, -354, -226).avoidingDrop(repeatedLanding).find(START, pocket);
        }

        HolePlan.Plan retry(HoleWatch.Rounds rounds, boolean held, boolean atStart) {
            var way = rounds.prepare(new HoleExit(null, null), HoleWatch.exitCosts(exits, false), held, HolePlan.WIDE);
            return way.planner(this, 0, 0, -354, -226, atStart).find(START, HolePlan.pocket(this, START, HolePlan.WIDE));
        }
    }

    @Test void aRepeatedFirstDropFavorsASupportedClimbEvenWhenThePlanEndsFurtherOn() {
        var plan = new Hollow(false, true, Map.of()).plan(null);
        assertTrue(plan.open());
        assertEquals(HolePlan.Act.DROP, plan.first().act());
        assertEquals(DROP, plan.first().to());
        assertTrue(plan.first().cuts().isEmpty());
        assertFalse(plan.steps().get(1).cuts().isEmpty(), "HoleExit cannot follow the next step without a cut");
        assertEquals(new At(0, -1, 3), plan.steps().getLast().to());
        var after = HolePlan.pocket(new Hollow(true, true, Map.of()), DROP);
        assertTrue(after.room() && after.cells().contains(START));

        var rounds = new HoleWatch.Rounds();
        rounds.begins(0, 0, 0, 0);
        rounds.finish(true, HoleSight.pos(DROP));
        rounds.begins(0, 0, 0, 40);
        var once = new Hollow(false, true, Map.of(HoleSight.pos(DROP), 150));
        assertEquals(plan, once.retry(rounds, true, true));
        rounds.finish(true, HoleSight.pos(DROP));
        rounds.begins(0, 0, 0, 80);
        var repeated = new Hollow(false, true, Map.of(HoleSight.pos(DROP), 300));
        var up = repeated.retry(rounds, true, true);
        assertTrue(up.open() && HolePlan.floor(repeated, LEDGE));
        assertEquals(List.of(new HolePlan.Step(HolePlan.Act.CLIMB, START, LEDGE, List.of(START.above(2)))), up.steps());
        // A retreat stopped this attempt before it landed. Resume the same trip in this pocket.
        assertTrue(rounds.begins(0, 0, 0, 120));
        assertEquals(3, rounds.count);
        assertEquals(up, repeated.retry(rounds, true, true));
        assertEquals(plan, repeated.retry(rounds, true, false), "the first drop only matters at takeoff");
        assertEquals(plan, repeated.retry(rounds, false, true), "open-ground recovery is independent");
        rounds.finish(false, HoleSight.pos(DROP));
        assertEquals(plan, repeated.retry(rounds, true, true), "a stroll cannot confirm the previous narrow exit");
    }

    @Test void theOnlyEscapeKeepsItsDropAndPaysAtMostOnePenalty() {
        var only = new Hollow(false, false, Map.of(HoleSight.pos(DROP), 300));
        var ordinary = only.plan(null);
        var retry = only.plan(DROP);
        assertTrue(retry.open());
        assertEquals(ordinary.steps(), retry.steps());
        assertEquals(ordinary.cost() + 150, retry.cost());
        var end = HoleSight.pos(retry.steps().getLast().to());
        var both = new Hollow(false, false, Map.of(HoleSight.pos(DROP), 300, end, 450));
        assertEquals(ordinary.cost() + 450, both.plan(DROP).cost());
    }

    @Test void aDropLaterInTheRouteKeepsItsOrdinaryCost() {
        var view = new Hollow(false, true, Map.of(HoleSight.pos(DROP), 300));
        var before = new At(-1, 0, 0);
        var pocket = HolePlan.pocket(view, before);
        var ordinary = new HolePlan(view, 0, 0, -354, -226).find(before, pocket);
        assertEquals(START, ordinary.first().to());
        assertEquals(DROP, ordinary.steps().get(1).to());
        assertEquals(ordinary, new HolePlan(view, 0, 0, -354, -226).avoidingDrop(DROP).find(before, pocket));
    }

    @Test void aNearbyLandingOrInterruptedAttemptIsNotARepeatedDrop() {
        var rounds = new HoleWatch.Rounds();
        rounds.begins(0, 0, 0, 0);
        var view = new Hollow(false, true, Map.of());
        var ordinary = view.plan(null);
        rounds.finish(true, HoleSight.pos(DROP));
        rounds.begins(0, 0, 0, 40); // Interrupted before reaching an exit.
        rounds.begins(0, 0, 0, 80);
        assertEquals(ordinary, view.retry(rounds, true, true));
        var nearby = DROP.below();
        rounds.finish(true, HoleSight.pos(nearby));
        assertEquals(ordinary, view.retry(rounds, true, true));
        rounds.begins(0, 0, 0, 120);
        rounds.finish(true, HoleSight.pos(nearby));
        var adjacent = new Hollow(false, true, Map.of(HoleSight.pos(nearby), 300));
        assertTrue(adjacent.dislike(DROP) > 0);
        assertEquals(ordinary, adjacent.retry(rounds, true, true));
    }

    @Test void aFailedEscapeOrExpiredPocketClearsConfirmedLandings() {
        var view = new Hollow(false, true, Map.of());
        for (boolean expired : List.of(false, true)) {
            var rounds = new HoleWatch.Rounds();
            rounds.begins(0, 0, 0, 0);
            rounds.finish(true, HoleSight.pos(DROP));
            rounds.begins(0, 0, 0, 40);
            rounds.finish(true, HoleSight.pos(DROP));
            assertTrue(rounds.begins(0, 0, 0, 80));
            assertEquals(HolePlan.Act.CLIMB, view.retry(rounds, true, true).first().act());
            if (expired) assertFalse(rounds.begins(0, 0, 0, 80 + HoleWatch.Rounds.LATER));
            else rounds.finish(true, null);
            assertEquals(HolePlan.Act.DROP, view.retry(rounds, true, true).first().act());
        }
    }
}
