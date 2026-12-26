package dev.olympus.server;

import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HolePlanTest {
    @Test void reserveOnlyDropsTheWorkerCanTake() {
        assertFalse(BankFill.safeDrop(12.5f, 5));
        assertTrue(BankFill.safeDrop(12.5f, 3));
        assertTrue(BankFill.safeDrop(15, 6));
        assertFalse(BankFill.safeDrop(20, 8));
    }

    /** Flat ground with its surface at feet height 0. Everything is in view unless it is said not to be. */
    private static final class Land implements HolePlan.Ground {
        final Map<At, Kind> changed = new HashMap<>();
        final Set<At> kept = new HashSet<>(), falling = new HashSet<>(), inside = new HashSet<>();
        int cut = 17;
        boolean gifts = true;

        Land dig(int depth, int[]... cells) {
            for (var cell : cells) for (int y = -depth; y < 0; y++) changed.put(new At(cell[0], y, cell[1]), Kind.OPEN);
            return this;
        }

        Land set(Kind kind, int x, int y, int z) {
            changed.put(new At(x, y, z), kind);
            return this;
        }

        @Override public Kind kind(At pos) { return changed.getOrDefault(pos, pos.y() < 0 ? Kind.FIRM : Kind.OPEN); }
        @Override public int cut(At pos) { return kept.contains(pos) ? HolePlan.NEVER : cut; }
        @Override public boolean gift(At pos) { return gifts && kind(pos) == Kind.FIRM; }
        @Override public boolean loose(At pos) { return falling.contains(pos); }
        @Override public boolean inside(At feet) { return inside.contains(feet); }

        HolePlan.Plan plan(int x, int y, int z, int supply) {
            var start = new At(x, y, z);
            return new HolePlan(this, supply, 0, 0, 0).find(start, HolePlan.pocket(this, start));
        }

        boolean hole(int x, int y, int z) { return HolePlan.pocket(this, new At(x, y, z)).hole(); }
    }

    @Test void upwardEscapeRequiresStockAndASafeVisibleCut() {
        var land = new Land().set(Kind.FIRM, 0, 2, 0);
        var feet = new At(0, 0, 0);
        var head = feet.above(2);
        var plan = new HolePlan(land, 1, 0, 0, 0);
        assertEquals(List.of(head), plan.digUp(feet).cuts());
        assertNull(new HolePlan(land, 0, 0, 0, 0).digUp(feet));
        land.falling.add(head.above());
        assertNull(plan.digUp(feet));
        land.falling.clear();
        land.kept.add(head);
        assertNull(plan.digUp(feet));
        land.kept.clear();
        land.changed.put(head, Kind.UNKNOWN);
        assertNull(plan.digUp(feet));
    }

    private static final int[][] TWO = {{0, 0}, {0, 1}};

    private static List<Act> acts(HolePlan.Plan plan) { return plan.steps().stream().map(HolePlan.Step::act).toList(); }
    private static int blocks(HolePlan.Plan plan) { return plan.steps().stream().mapToInt(step -> step.cuts().size()).sum(); }

    @Test void onlyWallsTwoBlocksHighMakeAHole() {
        assertFalse(new Land().hole(0, 0, 0));
        assertFalse(new Land().dig(1, TWO).hole(0, -1, 0));
        assertTrue(new Land().dig(2, TWO).hole(0, -2, 0));
        // One low side is enough.
        assertFalse(new Land().dig(2, TWO).dig(1, new int[]{1, 0}).hole(0, -2, 0));
    }

    /** The sand bed of the 24th of December: two deep and longer than any hole, and six of a crew paced its floor for minutes. */
    @Test void aWidePitIsLeftUpItsWall() {
        var land = new Land();
        for (int x = 0; x < 24; x++) for (int z = 0; z < 4; z++) land.dig(2, new int[]{x, z});
        var start = new At(12, -2, 1);
        var pocket = HolePlan.pocket(land, start, HolePlan.WIDE);
        assertTrue(pocket.room() && !pocket.hole(), "too wide for a hole");
        assertTrue(HolePlan.sunk(land, start, pocket));
        for (int supply : new int[]{0, 4}) {
            var plan = new HolePlan(land, supply, 0, 0, -1).above(0).find(start, pocket);
            assertTrue(plan.open());
            assertEquals(0, plan.steps().getLast().to().y(), "supply " + supply);
            assertTrue(blocks(plan) <= 1);
        }
        // Forty columns are more than a hole has, too, and all of them are looked at.
        var less = new Land();
        for (int x = 0; x < 10; x++) for (int z = 0; z < 4; z++) less.dig(2, new int[]{x, z});
        assertFalse(HolePlan.pocket(less, new At(5, -2, 1)).hole());
        assertTrue(HolePlan.sunk(less, new At(5, -2, 1), HolePlan.pocket(less, new At(5, -2, 1), HolePlan.WIDE)));
        // One low side within reach of the feet, and the walk finds it by itself.
        land.dig(1, new int[]{12, -1});
        assertFalse(HolePlan.sunk(land, start, HolePlan.pocket(land, start, HolePlan.WIDE)));
    }

    @Test void openGroundIsNoPit() {
        var land = new Land();
        assertFalse(HolePlan.sunk(land, new At(0, 0, 0), HolePlan.pocket(land, new At(0, 0, 0), HolePlan.WIDE)));
        // Among trees nothing leads up either, and it stays with a few steps on.
        for (int[] tree : new int[][]{{2, 2}, {-2, 1}, {0, -3}}) for (int y = 0; y < 5; y++) {
            land.set(Kind.FIRM, tree[0], y, tree[1]);
            land.kept.add(new At(tree[0], y, tree[1]));
        }
        var start = new At(0, 0, 0);
        var plan = new HolePlan(land, 0, 0, 0, 0).above(2).find(start, HolePlan.pocket(land, start, HolePlan.WIDE));
        assertTrue(plan == null || !plan.open());
    }

    @Test void aStepUpNeedsRoomOverTheOwnHead() {
        assertTrue(new Land().dig(1, TWO).set(Kind.FIRM, 0, 1, 0).set(Kind.FIRM, 0, 1, 1).hole(0, -1, 0));
        assertFalse(new Land().dig(1, TWO).set(Kind.FIRM, 0, 1, 1).hole(0, -1, 0));
    }

    @Test void whatIsOutOfViewIsDoubtful() {
        var land = new Land().dig(2, new int[]{0, 0}).set(Kind.UNKNOWN, 1, -2, 0).set(Kind.UNKNOWN, 1, -1, 0);
        var pocket = HolePlan.pocket(land, new At(0, -2, 0));
        assertTrue(pocket.hole() && pocket.doubt());
        assertFalse(HolePlan.pocket(new Land().dig(2, TWO), new At(0, -2, 0)).doubt());
    }

    /** Whoever steps off a wall sees the ground beyond the edge, not the foot of the wall itself. */
    @Test void aLandingNeedsMoreThanACornerToStandIn() {
        assertTrue(HolePlan.wayOn(new Land(), new At(0, 0, 0)));
        assertTrue(HolePlan.wayOn(new Land().set(Kind.UNKNOWN, 0, 0, -1).set(Kind.UNKNOWN, 0, 1, -1), new At(0, 0, 0)));
        assertFalse(HolePlan.wayOn(new Land().dig(6, new int[]{0, 0}), new At(0, -6, 0)));
        assertFalse(HolePlan.wayOn(new Land().dig(6, TWO), new At(0, -6, 0)));
        assertTrue(HolePlan.wayOn(new Land().dig(6, TWO).dig(6, new int[]{1, 1}), new At(0, -6, 0)));
        // Nothing round it in view: no reason to believe in a way on.
        var blind = new Land();
        for (var side : HolePlan.Side.values()) blind.set(Kind.UNKNOWN, new At(0, 0, 0).relative(side).x(), 0, new At(0, 0, 0).relative(side).z());
        assertFalse(HolePlan.wayOn(blind, new At(0, 0, 0)));
    }

    @Test void aLongPassageThatGoesOnOutOfViewIsNoHole() {
        var passage = new Land();
        for (int z = 0; z < 14; z++) passage.dig(4, new int[]{0, z});
        assertTrue(passage.hole(0, -4, 0));
        for (int y = -4; y < 0; y++) passage.set(Kind.UNKNOWN, 0, y, 14);
        assertFalse(passage.hole(0, -4, 0));
        assertFalse(HolePlan.pocket(passage, new At(0, -4, 0)).room());
    }

    @Test void aBlockFromThePackIsTheQuickestWayUp() {
        assertEquals(List.of(Act.PILLAR, Act.CLIMB), acts(new Land().dig(2, TWO).plan(0, -2, 0, 5)));
        assertEquals(List.of(Act.PILLAR, Act.PILLAR, Act.CLIMB), acts(new Land().dig(3, TWO).plan(0, -3, 0, 5)));
    }

    @Test void anExposedRiseNeedsTheStockFloorAndClearanceForItsLedge() {
        var ledge = new Land().dig(6, new int[]{0, -1}, new int[]{0, 1}, new int[]{-1, 0});
        ledge.cut = HolePlan.NEVER;
        for (int y = 0; y < 3; y++) ledge.set(Kind.FIRM, 1, y, 0);
        assertNull(ledge.plan(0, 0, 0, 1));
        assertEquals(List.of(Act.PILLAR, Act.PILLAR, Act.CLIMB), acts(ledge.plan(0, 0, 0, 2)));
        for (var hidden : List.of(new At(0, 1, 0), new At(0, 2, 0), new At(0, 3, 0), new At(0, 4, 0),
                new At(1, 2, 0), new At(1, 3, 0), new At(1, 4, 0))) {
            var seen = ledge.kind(hidden);
            ledge.changed.put(hidden, Kind.UNKNOWN);
            assertNull(ledge.plan(0, 0, 0, 2), hidden.toString());
            ledge.changed.put(hidden, seen);
        }
        // A visible overhead obstruction can still be cleared before spending the first support.
        ledge.cut = 17;
        for (int y = 0; y < 3; y++) ledge.kept.add(new At(1, y, 0));
        var head = new At(0, 2, 0);
        ledge.changed.put(head, Kind.FIRM);
        var plan = ledge.plan(0, 0, 0, 2);
        assertEquals(List.of(Act.PILLAR, Act.PILLAR, Act.CLIMB), acts(plan));
        assertEquals(List.of(head), plan.first().cuts());
        ledge.kept.add(head);
        assertNull(ledge.plan(0, 0, 0, 2));
    }

    @Test void anEnclosedSingleCellCanStillRiseWithoutSeeingTheRim() {
        var shaft = new Land().dig(20, new int[]{0, 0});
        shaft.cut = HolePlan.NEVER;
        var plan = shaft.plan(0, -20, 0, 2);
        assertFalse(plan.open());
        assertEquals(List.of(Act.PILLAR, Act.PILLAR), acts(plan));
    }

    @Test void emptyHandsCutOneBlockOutOfAShallowHole() {
        var plan = new Land().dig(2, TWO).plan(0, -2, 0, 0);
        assertTrue(plan.open());
        assertEquals(1, blocks(plan));
        assertEquals(Act.CLIMB, plan.first().act());
        // The rim goes, the block under it is the step.
        assertEquals(-1, plan.first().cuts().getFirst().y());
        assertEquals(-1, plan.first().to().y());
    }

    @Test void deeperHolesTakeAStair() {
        var land = new Land().dig(5, TWO);
        land.gifts = false;
        var plan = land.plan(0, -5, 0, 0);
        assertTrue(plan.open());
        assertTrue(plan.steps().stream().allMatch(step -> step.act() == Act.CLIMB), plan.toString());
        // Three to a step, for the head of a jumping body, and less near the top.
        assertEquals(3 + 3 + 2 + 1, blocks(plan));
    }

    @Test void slowRockIsSparedWhenThereIsAnythingToStandOn() {
        var land = new Land().dig(2, TWO);
        land.cut = 152;
        land.gifts = false;
        assertEquals(Act.PILLAR, land.plan(0, -2, 0, 1).first().act());
        assertEquals(1, blocks(land.plan(0, -2, 0, 0)));
    }

    @Test void aGuardedWallLeavesTheOtherSides() {
        var land = new Land().dig(2, TWO);
        for (int y = -3; y < 0; y++) for (int z = -3; z < 5; z++) for (int x : new int[]{1, 2}) land.kept.add(new At(x, y, z));
        var plan = land.plan(0, -2, 0, 0);
        assertTrue(plan.first().to().x() <= 0, plan.toString());
        for (int x = -7; x < 8; x++) for (int y = -8; y < 0; y++) for (int z = -7; z < 8; z++) land.kept.add(new At(x, y, z));
        assertNull(land.plan(0, -2, 0, 0));
        assertEquals(Act.PILLAR, land.plan(0, -2, 0, 1).first().act());
    }

    @Test void nothingIsBroughtDownOnTheOwnHead() {
        var land = new Land().dig(2, TWO);
        for (int z = 0; z < 2; z++) {
            land.set(Kind.FIRM, 0, 0, z).set(Kind.FIRM, 0, 1, z);
            land.falling.add(new At(0, 1, z));
        }
        var plan = land.plan(0, -2, 0, 5);
        for (var step : plan.steps()) for (var pos : step.cuts()) assertFalse(pos.x() == 0 && pos.y() == 0, plan.toString());
    }

    @Test void aFenceIsLeftFromOneBlockUp() {
        var land = new Land();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 2; z++) if (x != 0 || z < 0 || z > 1) {
            land.set(Kind.TALL, x, 0, z);
            land.kept.add(new At(x, 0, z));
        }
        assertTrue(land.hole(0, 0, 0));
        assertEquals(List.of(Act.PILLAR, Act.WALK, Act.DROP), acts(land.plan(0, 0, 0, 1)));
        // Without a block there is earth in the floor next door.
        assertEquals(Act.GATHER, land.plan(0, 0, 0, 0).first().act());
    }

    @Test void aDoorIsAWayOut() {
        var land = new Land();
        for (int x = -1; x <= 1; x++) for (int y = 0; y < 3; y++) for (int z = -1; z <= 2; z++) if (x != 0 || z < 0 || z > 1 || y == 2) {
            land.set(Kind.FIRM, x, y, z);
            land.kept.add(new At(x, y, z));
        }
        land.set(Kind.DOOR, -1, 0, 0).set(Kind.DOOR, -1, 1, 0);
        assertTrue(land.hole(0, 0, 0));
        assertEquals(List.of(Act.DOOR), acts(land.plan(0, 0, 0, 3)));
    }

    @Test void theSideTowardsTheJobComesFirst() {
        var land = new Land().dig(2, TWO);
        var start = new At(0, -2, 0);
        var pocket = HolePlan.pocket(land, start);
        assertTrue(new HolePlan(land, 0, 0, 10, 0).find(start, pocket).first().to().x() > 0);
        assertTrue(new HolePlan(land, 0, 0, -10, 0).find(start, pocket).first().to().x() < 0);
    }

    @Test void withoutOpenGroundInReachItGoesUp() {
        var land = new Land().dig(30, TWO);
        for (int y = -27; y < 0; y++) for (int z = 0; z < 2; z++) land.set(Kind.FIRM, 0, y, z);
        var plan = land.plan(0, -30, 0, 0);
        assertFalse(plan.open());
        assertEquals(Act.CLIMB, plan.first().act());
    }

    @Test void theHoleAndTheOwnShaftAreNoWayOut() {
        // Two blocks up on carried earth, in a pocket deep in the rock, with the next block over the head just out.
        var rock = new Land();
        rock.cut = 152;
        rock.gifts = false;
        for (int y = -12; y <= -11; y++) rock.set(Kind.OPEN, 0, y, 1);
        for (int y = -10; y <= -8; y++) rock.set(Kind.OPEN, 0, y, 0);
        // The feet do not get back into the pocket from here. Taken for ground outside, it is worth cutting down to.
        assertTrue(rock.plan(0, -10, 0, 4).open());
        rock.inside.add(new At(0, -12, 1));
        for (int y = -10; y <= -8; y++) rock.inside.add(new At(0, y, 0));
        var plan = rock.plan(0, -10, 0, 4);
        assertFalse(plan.open());
        assertTrue(plan.steps().stream().allMatch(step -> step.act() == Act.PILLAR), plan.toString());
    }

    @Test void breakingTimeIsVanillas() {
        assertEquals(17, HolePlan.effort(0.5f, 1, true));
        assertEquals(152, HolePlan.effort(1.5f, 1, false));
        assertEquals(14, HolePlan.effort(1.5f, 4, true));
    }

    @Test
    void waterIsNoWallButNoWayOutEither() {
        var pit = new Land().dig(3, TWO);
        pit.changed.put(new At(0, -3, 0), Kind.WET);
        pit.changed.put(new At(0, -3, 1), Kind.WET);
        assertTrue(pit.hole(0, -3, 0));
        assertTrue(pit.plan(0, -3, 0, 0).open());
        var lake = new Land();
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) lake.changed.put(new At(x, -1, z), Kind.WET);
        assertFalse(lake.hole(0, -1, 0));
    }

    @Test
    void aBodyThatGetsNowhereInTheOpenTakesAFewSteps() {
        var steps = HolePlan.away(new Land(), new At(0, 0, 0), 1, 0);
        assertTrue(steps.size() >= 5);
        assertTrue(steps.getLast().to().x() >= 5);
        assertEquals(List.of(), HolePlan.away(new Land().dig(2, TWO), new At(0, -2, 0), 1, 0));
    }

    @Test
    void withNothingToStepOnAPenIsLeftFromBelow() {
        var pen = new Land();
        pen.gifts = false;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 2; z++) if (x != 0 || z < 0 || z > 1) {
            pen.changed.put(new At(x, 0, z), Kind.TALL);
            pen.kept.add(new At(x, 0, z));
        }
        var plan = pen.plan(0, 0, 0, 0);
        assertTrue(plan.open());
        assertTrue(plan.steps().stream().noneMatch(step -> step.cuts().stream().anyMatch(pen.kept::contains)));
        assertEquals(0, plan.steps().getLast().to().y());
        // One block down it goes on, not back up into the pen.
        pen.changed.put(new At(0, -1, 1), Kind.OPEN);
        plan = pen.plan(0, -1, 1, 0);
        assertTrue(plan.open());
        assertTrue(plan.steps().stream().noneMatch(step -> step.to().y() == 0 && step.to().x() == 0));
    }

    @Test
    void theWatchNoticesPacingInAHollow() {
        var stay = new HoleWatch.Stay();
        int now = 1000;
        for (int i = 0; i < 280; i++, now++) {
            stay.feet(i / 5 % 8, i / 40 % 3, now);
            stay.wish(now);
        }
        assertFalse(stay.pacing(now));
        for (int i = 0; i < 40; i++, now++) {
            stay.feet(i / 5 % 8, 0, now);
            stay.wish(now);
        }
        assertTrue(stay.pacing(now));
        // In the open it may still be a walk that feels its way round a wall.
        assertFalse(stay.lost(now));
        for (int i = 0; i < 290; i++, now++) {
            stay.feet(i / 5 % 8, 0, now);
            stay.wish(now);
        }
        assertTrue(stay.lost(now));
        // Somebody who gets on is left alone.
        for (int i = 0; i < 40; i++, now++) {
            stay.feet(i / 4, 0, now);
            stay.wish(now);
        }
        assertFalse(stay.pacing(now));
    }

    @Test void theWatchWaitsForVainWalkingOrAFailure() {
        var stay = new HoleWatch.Stay();
        for (int t = 0; t < 200; t++) {
            stay.feet(t % 2, 0, t);
            stay.job(true);
        }
        assertFalse(stay.vain(199) || stay.restless(199), "a job that asks for no walk");
        for (int t = 200; t < 230; t++) {
            stay.feet(0, 0, t);
            stay.job(true);
            stay.wish(t);
        }
        assertTrue(stay.vain(229));
        assertFalse(stay.vain(300), "long over");
        // Somebody who gets about is never stuck.
        for (int t = 230; t < 330; t++) {
            stay.feet(t, 0, t);
            stay.wish(t);
        }
        assertFalse(stay.vain(329));
        stay.feet(330, 0, 330);
        stay.failed(330);
        stay.job(false);
        assertTrue(stay.restless(330));
    }

    @Test void walksRefusedAgainAndAgainFromTheSamePlaceCount() {
        var stay = new HoleWatch.Stay();
        int now = 0;
        for (; now <= 240; now++) {
            stay.feet(now / 50 % 3, 0, now);
            stay.job(true);
            if (now % 60 == 0) for (int leg = 0; leg < 5; leg++) stay.refused(now);
            if (now == 200) assertFalse(stay.balked(now), "four of them, not long enough");
        }
        assertFalse(stay.vain(240), "none of them took any time");
        assertTrue(stay.balked(240));
        assertFalse(stay.balked(400), "long over");
        stay.arrived();
        assertFalse(stay.balked(240), "the next one got there");
        for (int t = 500; t < 800; t++) {
            stay.feet(t / 20, 0, t);
            if (t % 60 == 0) stay.refused(t);
        }
        assertFalse(stay.balked(799), "on its way");
        // The ten that fail in half a second are one plan.
        stay = new HoleWatch.Stay();
        for (int t = 0; t < 10; t++) {
            stay.feet(0, 0, t);
            stay.refused(t);
        }
        assertFalse(stay.balked(10));
    }

    @Test void walkingToAndFroInsideTheHoleIsNoHeadway() {
        var headway = new HolePlan.Headway();
        int now = 0, lost = 0;
        for (; now <= 600; now += 10) if (!headway.made(new At(now / 10 % 2, 0, 0), 0, now)) lost++;
        assertEquals(1, lost, "once in each 300 ticks, counted from the last new cell");
        assertTrue(headway.made(new At(0, 0, 0), 1, 700), "a block was cut");
        assertTrue(headway.made(new At(0, 0, 0), 1, 1000), "not longer than 300 ticks");
        assertFalse(headway.made(new At(0, 0, 0), 1, 1001));
        assertTrue(headway.made(new At(5, 0, 0), 1, 1400), "a cell further on");
    }

    @Test void slowAlternatingEscapesResetButReturningToTheSameHoleStillCounts() {
        // Observed recovery positions, with 35/50 seconds expressed at nominal 20 TPS.
        // These are hole starts, not the origins of compass walks.
        var alternating = new HoleWatch.Rounds();
        var same = new HoleWatch.Rounds();
        int tick = 0;
        for (int i = 0; i < 4; i++) {
            boolean first = i % 2 == 0;
            assertFalse(first ? alternating.begins(18, 64, 325, tick) : alternating.begins(14, 68, 328, tick));
            assertEquals(0, alternating.count);
            assertEquals(i > 0, same.begins(18, 64, 325, tick));
            assertEquals(i, same.count);
            tick += first ? 700 : 1000;
        }
    }

    @Test void twoPitsThatLeadIntoEachOtherAreOnePlace() {
        var rounds = new HoleWatch.Rounds();
        // As seen on seed 100: 3, 86, -10 and 7, 85, -10 took the same agent sixteen times in turn.
        assertFalse(rounds.begins(3, 86, -10, 1000));
        for (int i = 1; i <= 3; i++) {
            assertTrue(rounds.begins(i % 2 == 1 ? 7 : 3, i % 2 == 1 ? 85 : 86, -10, 1000 + 80 * i));
            assertEquals(i, rounds.count);
        }
        // Much later the hole beside it is another one, and the very same is still the same.
        assertFalse(rounds.begins(3, 86, -10, 3000));
        assertTrue(rounds.begins(4, 86, -10, 9000));
        // One pit after the other along the way is progress.
        for (int i = 0; i < 6; i++) assertEquals(i > 0 && i % 2 == 1, rounds.begins(100 + 6 * i, 70, 0, 20_000 + 100 * i));
        // Out of a world that has just begun its clock again.
        assertFalse(rounds.begins(130, 70, 0, 5));
    }

    @Test void vainWalkingDoesNotCountAfterARespawnElsewhere() {
        var stay = new HoleWatch.Stay();
        for (int now = 0; now < 240; now++) {
            stay.feet(36, 2, now);
            stay.wish(now);
            stay.refused(now);
        }
        assertTrue(stay.vain(240) && stay.futile(240) && stay.balked(240));
        stay.feet(55, 3, 240);
        assertFalse(stay.vain(240) || stay.futile(240) || stay.balked(240) || stay.pacing(240));
        assertEquals(0, stay.length(240));
    }

    @Test void jobsThatAllEndInTheSamePlaceCountLikeWalks() {
        var stay = new HoleWatch.Stay();
        for (int now = 0; now <= 240; now++) {
            stay.feet(0, 0, now);
            boolean ends = now % 40 == 0;
            stay.job(ends);
            if (ends) stay.failed(now);
            if (now == 160) assertFalse(stay.balked(now), "five of them, not long enough");
        }
        assertTrue(stay.balked(240));
        assertTrue(stay.hopeless(240));
        // One that failed says nothing about the place. Whoever rests until morning goes on doing so.
        stay = new HoleWatch.Stay();
        stay.feet(0, 0, 0);
        stay.failed(0);
        for (int now = 1; now < 400; now++) stay.feet(0, 0, now);
        assertFalse(stay.balked(399));
        // A builder on a scaffold whose walks for supplies are refused still has the one job.
        stay = new HoleWatch.Stay();
        for (int now = 0; now <= 240; now++) {
            stay.feet(0, 0, now);
            if (now % 40 == 0) stay.refused(now);
        }
        assertTrue(stay.balked(240));
        assertFalse(stay.hopeless(240));
    }
}
