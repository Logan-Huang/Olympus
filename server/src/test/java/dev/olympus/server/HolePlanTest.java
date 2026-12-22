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
    /** Flat ground with its surface at feet height 0. Everything is in view unless it is said not to be. */
    private static final class Land implements HolePlan.Ground {
        final Map<At, Kind> changed = new HashMap<>();
        final Set<At> kept = new HashSet<>(), falling = new HashSet<>();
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

        HolePlan.Plan plan(int x, int y, int z, int supply) {
            var start = new At(x, y, z);
            return new HolePlan(this, supply, 0, 0, 0).find(start, HolePlan.pocket(this, start));
        }

        boolean hole(int x, int y, int z) { return HolePlan.pocket(this, new At(x, y, z)).hole(); }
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

    @Test void aBlockFromThePackIsTheQuickestWayUp() {
        assertEquals(List.of(Act.PILLAR, Act.CLIMB), acts(new Land().dig(2, TWO).plan(0, -2, 0, 5)));
        assertEquals(List.of(Act.PILLAR, Act.PILLAR, Act.CLIMB), acts(new Land().dig(3, TWO).plan(0, -3, 0, 5)));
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
        // The top of the fence is out of the pen already. From there it is a hop down.
        assertEquals(List.of(Act.PILLAR, Act.WALK), acts(land.plan(0, 0, 0, 1)));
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

    @Test void breakingTimeIsVanillas() {
        assertEquals(17, HolePlan.effort(0.5f, 1, true));
        assertEquals(152, HolePlan.effort(1.5f, 1, false));
        assertEquals(14, HolePlan.effort(1.5f, 4, true));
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
}
