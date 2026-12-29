package dev.olympus.server;

import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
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
        final Set<At> kept = new HashSet<>(), falling = new HashSet<>(), inside = new HashSet<>(), laid = new HashSet<>();
        int cut = 17;
        boolean gifts = true, places = true;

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
        @Override public boolean place(At pos) { return places; }
        @Override public int sink(At pos) { return laid.contains(pos) && !kept.contains(pos) ? 17 : HolePlan.NEVER; }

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

    private static Land tower(int high, boolean own) {
        var land = new Land();
        for (int y = 0; y < high; y++) {
            land.set(Kind.FIRM, 0, y, 0);
            if (own) land.laid.add(new At(0, y, 0));
            else land.kept.add(new At(0, y, 0));
        }
        return land;
    }

    /** One was lifted 27 blocks that way. */
    @Test void nobodyRaisesATowerInTheOpen() {
        for (int high : new int[] {4, 5, 10, 27}) {
            assertTrue(tower(high, false).hole(0, high, 0));
            assertNull(tower(high, false).plan(0, high, 0, 6), "from " + high);
        }
    }

    @Test void theOwnTowerIsTakenApartFromAbove() {
        for (int high : new int[] {4, 5, 10, 27}) for (int supply : new int[] {0, 6}) {
            var land = tower(high, true);
            int y = high, dug = 0;
            // Three blocks down to the ground anybody steps.
            for (; y > 3; dug++) {
                var step = land.plan(0, y, 0, supply).first();
                assertTrue(HolePlan.sinks(step), "at " + y + " " + step);
                assertEquals(new At(0, y - 1, 0), step.to());
                y--;
                land.set(Kind.OPEN, 0, y, 0).laid.remove(new At(0, y, 0));
            }
            assertEquals(high - 3, dug);
            assertFalse(land.hole(0, y, 0));
        }
    }

    /** Ground seen through something else says the same. One wrapper kept quiet about the own blocks, and everybody stayed up on the tower. */
    @Test void whateverStandsBeforeTheGroundPassesEverythingOn() {
        for (var type : List.of(DryGround.class, HoleExit.Shut.class, HoleExit.Behind.class)) for (var asked : HolePlan.Ground.class.getMethods())
            assertDoesNotThrow(() -> type.getDeclaredMethod(asked.getName(), asked.getParameterTypes()), type.getSimpleName() + " says nothing of " + asked.getName());
    }

    /** The edge of the block under the feet hides what lies more than three blocks lower right beside it. */
    @Test void theGroundBesideATallTowerIsHiddenAndItIsTakenApartAllTheSame() {
        for (int y = 27; y > 3; y--) {
            var land = tower(y, true);
            for (var side : HolePlan.Side.values()) for (int down = y - 4; down >= -2; down--) {
                var at = new At(0, down, 0).relative(side);
                land.set(Kind.UNKNOWN, at.x(), at.y(), at.z());
            }
            assertFalse(HolePlan.pocket(land, new At(0, y, 0)).brink(), "at " + y);
            var plan = land.plan(0, y, 0, 0);
            assertNotNull(plan, "at " + y);
            assertTrue(HolePlan.sinks(plan.first()), "at " + y);
        }
        // On one step in a hole whose bottom beside it is not in view nobody takes that step out again.
        var hole = new Land().dig(4, new int[]{0, 0}, new int[]{1, 0});
        hole.set(Kind.FIRM, 0, -4, 0).laid.add(new At(0, -4, 0));
        hole.set(Kind.UNKNOWN, 1, -4, 0);
        assertFalse(HolePlan.steep(hole, new At(0, -3, 0)));
    }

    /** A block that is not the crew's, or one whose floor is not known any more, stays, and with it whoever stands on it. */
    @Test void nobodyDigsUnderTheOwnFeetWithoutKnowingTheFloor() {
        var land = tower(10, true);
        land.laid.remove(new At(0, 9, 0));
        assertNull(land.plan(0, 10, 0, 0));
        land = tower(10, true);
        land.kept.add(new At(0, 9, 0));
        assertNull(land.plan(0, 10, 0, 0));
    }

    @Test void inADeepShaftTheFloorIsStillRaised() {
        for (int depth : new int[] {8, 12, 30}) {
            var land = new Land().dig(depth, new int[] {0, 0});
            land.cut = HolePlan.NEVER;
            assertEquals(List.of(Act.PILLAR, Act.PILLAR, Act.PILLAR), acts(land.plan(0, -depth, 0, 6)), "depth " + depth);
            // The own blocks below are no reason to go down again.
            land.set(Kind.FIRM, 0, -depth, 0).laid.add(new At(0, -depth, 0));
            assertEquals(Act.PILLAR, land.plan(0, 1 - depth, 0, 6).first().act());
        }
    }

    /** On steps of the own in a hole, over water that has come in behind them, with an empty pack and nothing to cut. Down is the wrong way. */
    @Test void inAHoleNobodyTakesTheStepOutFromUnderTheOwnFeet() {
        for (int wide = 2; wide <= 5; wide++) for (int steps = 1; steps <= 5; steps++) for (var below : new Kind[] {Kind.OPEN, Kind.WET, Kind.BAD}) {
            var land = new Land();
            for (int x = 0; x < wide; x++) land.dig(8, new int[] {x, 0});
            land.cut = HolePlan.NEVER;
            land.gifts = false;
            for (int y = -8; y < steps - 8; y++) land.set(Kind.FIRM, 0, y, 0).laid.add(new At(0, y, 0));
            for (int x = 1; x < wide; x++) land.set(below, x, -8, 0);
            var start = new At(0, steps - 8, 0);
            assertFalse(HolePlan.airy(land, start));
            var plan = land.plan(0, start.y(), 0, 0);
            assertTrue(plan == null || plan.steps().stream().noneMatch(HolePlan::sinks), wide + " wide, " + steps + " steps over " + below);
        }
    }

    /** Down from a tower that stands in the sea or beside a pool, and not into it. */
    @Test void theWayDownFromATowerEndsAboveTheWater() {
        for (var water : new Kind[] {Kind.WET, Kind.BAD}) {
            var land = tower(12, true);
            for (int x = -9; x <= 9; x++) for (int z = -9; z <= 9; z++) if (x != 0 || z != 0) for (int y = 0; y < 3; y++) land.set(water, x, y, z);
            int y = 12;
            for (; y > 0; y--) {
                var plan = land.plan(0, y, 0, 0);
                if (plan == null || !HolePlan.sinks(plan.first())) break;
                land.set(Kind.OPEN, 0, y - 1, 0).laid.remove(new At(0, y - 1, 0));
            }
            assertTrue(y >= 4 && y <= 6, water + " " + y);
        }
    }

    /** Once begun it goes on between walls as well, as in a yard that is narrow at the bottom. */
    @Test void aTowerThatStandsBetweenWallsBelowIsTakenApartToTheEnd() {
        var land = tower(12, true);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (Math.max(Math.abs(x), Math.abs(z)) == 2) for (int y = 0; y < 6; y++) land.set(Kind.FIRM, x, y, z).kept.add(new At(x, y, z));
        land.gifts = false;
        assertTrue(HolePlan.airy(land, new At(0, 12, 0)));
        assertFalse(HolePlan.airy(land, new At(0, 5, 0)));
        for (int y = 12; y > 4; y--) {
            var start = new At(0, y, 0);
            var plan = new HolePlan(land, 0, 0, 0, 0).sinking(y < 12).find(start, HolePlan.pocket(land, start));
            assertTrue(HolePlan.sinks(plan.first()), "at " + y);
            land.set(Kind.OPEN, 0, y - 1, 0).laid.remove(new At(0, y - 1, 0));
        }
    }

    /** In the middle of a wider one the tower would end beside the rim. So it stands at the wall. */
    @Test void inAWideShaftTheTowerStandsAtTheWall() {
        var cells = new ArrayList<int[]>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) cells.add(new int[] {x, z});
        var land = new Land().dig(12, cells.toArray(int[][]::new));
        land.cut = HolePlan.NEVER;
        var plan = land.plan(0, -12, 0, 6);
        assertEquals(List.of(Act.WALK, Act.PILLAR, Act.PILLAR, Act.PILLAR), acts(plan));
    }

    /** On a ledge in a cave with walls on three sides or two. The others are a deep fall. With a single wall behind it nobody raises a post without an end in view. */
    @Test void onALedgeInACaveTheFloorIsStillRaised() {
        for (int walls = 1; walls <= 3; walls++) {
            var land = new Land();
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = -10; y < 0; y++) land.set(Kind.OPEN, x, y, z);
            land.set(Kind.FIRM, 0, -1, 0).kept.add(new At(0, -1, 0));
            int[][] sides = {{-1, 0}, {0, -1}, {0, 1}};
            for (int i = 0; i < walls; i++) for (int y = -10; y < 12; y++) land.set(Kind.FIRM, sides[i][0], y, sides[i][1]);
            land.cut = HolePlan.NEVER;
            if (walls == 1) assertNull(land.plan(0, 0, 0, 6));
            else assertEquals(List.of(Act.PILLAR, Act.PILLAR, Act.PILLAR), acts(land.plan(0, 0, 0, 6)), walls + " walls");
        }
    }

    /** In a corner without a top to step on nobody goes up again once on the way down. Beside a single wall the tower comes down at once. */
    @Test void onTheWayDownNobodyRaisesTheTowerAgain() {
        var land = tower(8, true);
        for (int y = 0; y < 30; y++) land.set(Kind.FIRM, 1, y, 0).kept.add(new At(1, y, 0));
        var start = new At(0, 8, 0);
        assertTrue(HolePlan.sinks(new HolePlan(land, 6, 0, 0, 0).find(start, HolePlan.pocket(land, start)).first()));
        for (int y = 0; y < 30; y++) land.set(Kind.FIRM, 0, y, 1).kept.add(new At(0, y, 1));
        var pocket = HolePlan.pocket(land, start);
        assertEquals(Act.PILLAR, new HolePlan(land, 6, 0, 0, 0).find(start, pocket).first().act());
        assertTrue(HolePlan.sinks(new HolePlan(land, 6, 0, 0, 0).sinking(true).find(start, pocket).first()));
        // Without a block in the pack there is no way up, and the tower gives some back.
        assertTrue(HolePlan.sinks(new HolePlan(land, 0, 0, 0, 0).find(start, pocket).first()));
    }

    /** In a gap of a gable under the finished ridge, ten blocks up. The three other sides are shut at the head, the fourth is a deep fall. */
    @Test void oneBlockUnderTheFeetLeadsOutOfAGapUnderTheRidge() {
        var land = new Land();
        land.gifts = false;
        for (int x = -8; x <= 0; x++) for (int z = -4; z <= 4; z++) land.set(Kind.FIRM, x, 11, z).kept.add(new At(x, 11, z));
        land.set(Kind.OPEN, 0, 11, 0);
        for (int y = 0; y < 10; y++) land.set(Kind.FIRM, 0, y, 0).kept.add(new At(0, y, 0));
        land.set(Kind.FIRM, 0, 10, -1).kept.add(new At(0, 10, -1));
        assertTrue(land.hole(0, 10, 0));
        var plan = land.plan(0, 10, 0, 7);
        assertTrue(plan != null && plan.open());
        assertEquals(List.of(Act.PILLAR, Act.CLIMB), acts(plan).subList(0, 2));
        assertEquals(0, blocks(plan));
        // Without a block, or where nobody may lay one, there is no way, as for a resident in the yard of others.
        assertFalse(land.plan(0, 10, 0, 0) != null && land.plan(0, 10, 0, 0).open());
        land.places = false;
        assertFalse(land.plan(0, 10, 0, 7) != null && land.plan(0, 10, 0, 7).open());
    }

    @Test void onlyWallsTwoBlocksHighMakeAHole() {
        assertFalse(new Land().hole(0, 0, 0));
        assertFalse(new Land().dig(1, TWO).hole(0, -1, 0));
        assertTrue(new Land().dig(2, TWO).hole(0, -2, 0));
        // One low side is enough.
        assertFalse(new Land().dig(2, TWO).dig(1, new int[]{1, 0}).hole(0, -2, 0));
    }

    /** Two blocks into the bank before a doorway, three deep. The first one out goes ahead of a whole crew. */
    @Test void aStairThroughTheBankLeavesTheDoorwayOpen() {
        var land = new Land().dig(3, new int[]{0, 0}).set(Kind.FIRM, 0, -1, 0);
        // The house behind it stays.
        for (int x = -9; x <= 9; x++) for (int y = -3; y < 5; y++) land.set(Kind.FIRM, x, y, 1).kept.add(new At(x, y, 1));
        assertTrue(acts(land.plan(0, -3, 0, 6)).contains(Act.PILLAR), "Alone a block under the feet is quicker");
        land.places = false;
        var plan = land.plan(0, -3, 0, 6);
        assertTrue(plan.open());
        assertFalse(acts(plan).contains(Act.PILLAR) || acts(plan).contains(Act.GATHER));
        for (var step : plan.steps()) assertTrue(step.to().y() - step.from().y() <= 1, "One step at a time, for everybody");
        assertEquals(0, plan.steps().getLast().to().y());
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

    /** A spring at the head of a stair runs down over its steps and along the gallery. */
    @Test
    void whoeverStandsInAStreamWadesToWhereItIsDry() {
        var stair = new Land();
        for (int x = 0; x >= -14; x--) {
            int floor = Math.max(-6, -4 + x);
            for (int y = floor; y <= floor + 2; y++) stair.set(Kind.OPEN, x, y, 0);
            if (x >= -8) stair.set(Kind.WET, x, floor, 0);
        }
        var steps = HolePlan.away(stair, new At(0, -4, 0), 1, 0);
        assertFalse(steps.isEmpty());
        assertEquals(Kind.OPEN, stair.kind(steps.getLast().to()));
        for (var step : steps.subList(0, steps.size() - 1)) assertEquals(Kind.WET, stair.kind(step.to()), "the nearest dry place is the end");
        // Dry feet stay dry, and nobody swims round in a lake without a shore.
        assertTrue(HolePlan.away(stair, new At(-9, -6, 0), 1, 0).stream().allMatch(step -> stair.kind(step.to()) == Kind.OPEN));
        var lake = new Land();
        for (int x = -20; x <= 20; x++) for (int z = -20; z <= 20; z++) lake.set(Kind.WET, x, -1, z);
        assertEquals(List.of(), HolePlan.away(lake, new At(0, -1, 0), 1, 0));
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

    /** Whoever had dug down first once was taken for somebody on the way down from a tower, and never climbed anything again. */
    @Test
    void whoeverDigsDownFirstStillClimbsAfterIt() {
        var pen = new Land();
        pen.gifts = false;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 2; z++) if (x != 0 || z < 0 || z > 1) {
            pen.changed.put(new At(x, 0, z), Kind.TALL);
            pen.kept.add(new At(x, 0, z));
        }
        var dug = pen.plan(0, 0, 0, 0).steps().stream().filter(step -> step.act() == Act.DROP && step.cuts().contains(step.to())).findFirst().orElseThrow();
        assertFalse(HolePlan.sinks(dug), dug.toString());
        assertTrue(HolePlan.sinks(Act.DROP, new At(0, 3, 0), new At(0, 2, 0)));

        var shaft = new Land().dig(30, TWO);
        for (int y = -27; y < 0; y++) for (int z = 0; z < 2; z++) shaft.set(Kind.FIRM, 0, y, z);
        var foot = new At(0, -30, 0);
        var pocket = HolePlan.pocket(shaft, foot);
        assertEquals(Act.CLIMB, new HolePlan(shaft, 0, 0, 0, 0).sinking(HolePlan.sinks(dug)).find(foot, pocket).first().act());
        assertNull(new HolePlan(shaft, 0, 0, 0, 0).sinking(true).find(foot, pocket));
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

    /** A hollow 23 blocks long, with the goal four blocks behind its end wall. Nobody paces there, they run. */
    @Test void theWatchNoticesRunningFromEndToEndOfALongPit() {
        var stay = new HoleWatch.Stay();
        int now = 1000;
        for (int i = 0; i < 400; i++, now++) {
            int x = Math.abs(i / 4 % 44 - 22);
            stay.feet(x, 0, now);
            stay.wish(now);
            stay.heads(26 + i % 2, 0, 26 - x);
            assertFalse(stay.pacing(now));
            if (i < 300) assertFalse(stay.astray(now));
        }
        assertTrue(stay.astray(now));
        stay.sought();
        assertFalse(stay.astray(now));
        // Whoever gets there, or has a long way and gains on it, is not astray.
        for (int i = 0; i < 1_000; i++, now++) {
            stay.wish(now);
            stay.heads(400, 0, 400 - i / 5.0);
            assertFalse(stay.astray(now));
        }
        for (int trip = 0; trip < 20; trip++, stay.arrived()) for (int i = 0; i < 40; i++, now++) {
            stay.wish(now);
            stay.heads(400, 0, 12 - i / 4.0);
            assertFalse(stay.astray(now));
        }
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

    @Test void aLeafOpenedOnTheWayGivesTheNextWalkItsOwnTime() {
        var stay = new HoleWatch.Stay();
        int now = 1000;
        // Push up to the leaves, open one, push on, open the next. That is work and no hole.
        for (int leaf = 0; leaf < 5; leaf++) {
            for (int i = 0; i < HoleWatch.Stay.VAIN - 1; i++) {
                stay.feet(0, 0, ++now);
                stay.wish(now);
                assertFalse(stay.vain(now), "At leaf " + leaf);
            }
            stay.headway();
        }
        // The last one opens and it still gets nowhere, or there is none that can be opened: found as soon as anywhere else.
        for (int i = 0; i < HoleWatch.Stay.VAIN; i++) {
            assertFalse(stay.vain(now));
            stay.feet(0, 0, ++now);
            stay.wish(now);
        }
        assertTrue(stay.vain(now));
    }

    @Test void openingLeafAfterLeafWithoutGettingAnywhereIsStillNoticed() {
        var stay = new HoleWatch.Stay();
        int now = 1000, walked = 0;
        while (!stay.pacing(now)) {
            stay.feet(walked % 3, 0, ++now);
            stay.wish(now);
            if (++walked % 20 == 0) stay.headway();
            assertFalse(stay.vain(now));
            assertTrue(walked <= HoleWatch.Stay.PACING, "Nobody has noticed after " + walked);
        }
        assertTrue(walked == HoleWatch.Stay.PACING);
    }

    @Test void aKnownWayOutBuysTimeButNotForEver() {
        var stay = new HoleWatch.Stay();
        int now = 1000;
        for (int i = 1; i < HoleWatch.Stay.FUTILE; i++) {
            stay.feet(0, 0, ++now);
            stay.job(true);
            stay.wish(now);
            assertTrue(stay.lets(now));
        }
        assertTrue(stay.vain(now), "Without a known way it would be a hole by now");
        stay.feet(0, 0, ++now);
        stay.wish(now);
        assertFalse(stay.lets(now), "Known or not, nobody gets out here");
        // Walks refused one after the other end it sooner.
        stay = new HoleWatch.Stay();
        for (int t = 0; t <= 240; t++) {
            stay.feet(0, 0, t);
            stay.job(true);
            if (t % 60 == 0) stay.refused(t);
        }
        assertFalse(stay.lets(240));
        // Between two jobs nobody has to leave a place that has a way out.
        stay = new HoleWatch.Stay();
        for (int t = 0; t < HoleWatch.Stay.UNSURE; t++) {
            stay.feet(0, 0, t);
            stay.job(false);
        }
        assertTrue(stay.lets(HoleWatch.Stay.UNSURE - 1));
        assertFalse(stay.lets(HoleWatch.Stay.UNSURE));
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
