package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StonePitTest {
    private static final BlockPos MOUTH = new BlockPos(100, 70, -30);

    private static StonePit dug(Direction ahead, int foot) {
        var pit = new StonePit(MOUTH, ahead);
        pit.foot(foot);
        for (int step = 1; step <= foot; step++) for (var pos : pit.cells(step)) pit.opened(pos);
        return pit;
    }

    @Test void theStairGoesDownOneBlockWithEachStepInEveryDirection() {
        for (var ahead : Direction.Plane.HORIZONTAL) {
            var pit = dug(ahead, 7);
            assertTrue(pit.ready());
            for (int step = 1; step <= 7; step++) {
                var tread = pit.tread(step, 0);
                assertEquals(step, pit.step(tread));
                assertEquals(0, pit.lane(tread));
                assertEquals(pit.tread(step - 1, 0).relative(ahead).below(), tread);
                // Whoever goes up jumps, so there is free height over each tread and nothing is cut away below it.
                for (int h = 0; h < StonePit.HEAD; h++) assertTrue(pit.isOpen(tread.above(h)));
                assertFalse(pit.isOpen(tread.below()));
            }
        }
    }

    @Test void homeIsTheGroundBesideTheSite() {
        var site = new BlockPos(161, 63, 209);
        var pit = new StonePit(new BlockPos(171, 64, 200), Direction.EAST);
        assertTrue(PitLoad.home(new BlockPos(161, 64, 200), site, pit), "before the door");
        assertTrue(PitLoad.home(pit.mouth(), site, pit), "at the mouth of the pit");
        assertFalse(PitLoad.home(pit.tread(2, 0), site, pit), "on its stair");
        assertTrue(PitLoad.home(pit.tread(2, 0), site, null), "the same place without a pit");
        assertFalse(PitLoad.home(new BlockPos(161, 73, 209), site, pit), "on the roof");
        assertFalse(PitLoad.home(new BlockPos(155, 71, 216), site, pit), "on the bank as high as the eaves");
        assertFalse(PitLoad.home(new BlockPos(180, 64, 209), site, pit), "nineteen blocks away");
    }

    @Test void theRoomNeverUndercutsTheStairOrTheTurf() {
        var pit = dug(Direction.EAST, 6);
        var all = new HashSet<BlockPos>();
        for (int round = 0; round < 60; round++) {
            var face = pit.face();
            if (face.isEmpty()) break;
            for (var pos : face) {
                assertTrue(pit.inRoom(pos));
                assertTrue(pos.getY() < MOUTH.getY() - 1, "rock is left under the turf");
                all.add(pos);
                pit.opened(pos);
            }
        }
        assertEquals(StonePit.LENGTH * (StonePit.RIGHT - StonePit.LEFT + 1) * StonePit.HEIGHT, all.size());
        for (int step = 1; step <= 6; step++) for (int lane = 0; lane < 2; lane++) assertFalse(all.contains(pit.tread(step, lane).below()));
        assertTrue(pit.stances().contains(pit.tread(6, 0)));
    }

    @Test void oneDigsTheStairAndASecondWaitsForTheStone() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
        var fresh = new StonePit(MOUTH, Direction.NORTH);
        assertTrue(fresh.joins(a));
        fresh.enter(a, 0);
        assertTrue(fresh.joins(a));
        // A stair of their own is no slower than the wait for this one.
        assertFalse(fresh.joins(b));
        fresh.leave(a);
        assertTrue(fresh.joins(b));
        // Neither is a place in a room where one reaches everything.
        var pit = dug(Direction.NORTH, 6);
        pit.enter(a, 0);
        assertFalse(pit.joins(b));
        room(pit, 7);
        assertFalse(pit.joins(b), "both would stand in each other's way");
        // Some twenty stones later. A stair of their own takes 550 ticks.
        room(pit, 8);
        assertTrue(pit.joins(b));
        pit.enter(b, 0);
        assertFalse(pit.joins(c));
        assertTrue(pit.joins(a));
        pit.close("dug out");
        assertFalse(pit.joins(a));
    }

    @Test void aBenchStandsBesideTheLaneAndOneIsEnough() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        var pit = dug(Direction.EAST, 6);
        pit.enter(a, 0);
        assertTrue(pit.niches().isEmpty());
        // Nobody reaches a bench under the ceiling. The lane will do as long as nobody else wants to get past.
        for (int h = 0; h < 2; h++) pit.opened(pit.tread(7, 0).above(h));
        pit.opened(pit.tread(7, 1).above(2));
        assertEquals(java.util.Set.of(pit.tread(7, 0), pit.tread(7, 0).above()), java.util.Set.copyOf(pit.niches()));
        pit.enter(b, 0);
        assertTrue(pit.niches().isEmpty());
        pit.opened(pit.tread(7, 1).above());
        assertEquals(List.of(pit.tread(7, 1).above()), pit.niches());
        assertFalse(pit.benched(b, 0));
        pit.bench(a, 0);
        assertTrue(pit.benched(b, 10));
        assertFalse(pit.benched(a, 10));
        pit.unbenched(b);
        assertTrue(pit.benched(b, 10));
        pit.unbenched(a);
        assertFalse(pit.benched(b, 10));
        // Whoever is called away does not keep the others from theirs.
        pit.bench(a, 20);
        pit.leave(a);
        assertFalse(pit.benched(b, 30));
    }

    /** Up to this step, five lanes wide and two high. */
    /** At the lodge three went down one after the other to the same block at the eighth step, each with a pickaxe that did not take it. */
    @Test void theRoomBeginsAboveABlockThatNobodyGetsOut() {
        var pit = new StonePit(MOUTH, Direction.WEST);
        for (int step = 1; step < 8; step++) for (int h = 0; h < StonePit.HEAD; h++) pit.opened(pit.tread(step, 0).above(h));
        var ore = pit.tread(8, 0);
        for (int h = 1; h < StonePit.HEAD; h++) pit.opened(ore.above(h));
        pit.foot(8);
        assertFalse(pit.ready());
        assertTrue(pit.shorten(8));
        assertTrue(pit.ready());
        assertEquals(7, pit.foot());
        assertFalse(pit.inRoom(ore));
        assertFalse(pit.face().contains(ore));
        // What is open over it already is part of the room, and the stone beside that is the next to come out.
        assertTrue(pit.inRoom(ore.above()));
        assertTrue(pit.stances().contains(ore.above()));
        assertTrue(pit.face().contains(ore.above().relative(Direction.NORTH)));
    }

    @Test void theRoomNeverBeginsUnderAThinCeiling() {
        var pit = new StonePit(MOUTH, Direction.WEST);
        assertFalse(pit.shorten(StonePit.ROOF));
        assertEquals(0, pit.foot());
        assertTrue(pit.shorten(StonePit.ROOF + 1));
        var low = new StonePit(MOUTH, Direction.WEST);
        // Where the ground over the room lies three lower, it begins three deeper.
        assertTrue(low.under(MOUTH.getY() - 3));
        assertFalse(low.shorten(StonePit.ROOF + 3));
        assertTrue(low.shorten(StonePit.ROOF + 4));
    }

    private static void room(StonePit pit, int last) {
        for (int step = 7; step <= last; step++) for (int lane = -2; lane <= 2; lane++) for (int h = 0; h < 2; h++) pit.opened(pit.tread(step, lane).above(h));
    }

    /** Whoever stood at the front edge of a tread tried the same cut for 700 ticks and went home with nothing. */
    @Test void aBodyAtTheEdgeOfATreadIsInTheWayOfItsOwnCut() {
        var pit = new StonePit(new BlockPos(0, 64, 0), Direction.EAST);
        BlockPos tread = pit.tread(3, 0), next = pit.tread(4, 0);
        for (double off : new double[] {0.28, 0.21, 0.15, 0, -0.28}) {
            var feet = net.minecraft.world.phys.Vec3.atBottomCenterOf(tread).add(off, 0, 0);
            var body = new net.minecraft.world.phys.AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3);
            assertEquals(off > 0.2, Excavate.over(body, next), off + " beside the middle");
        }
    }

    /** Two people found no way from the foot of the stair to a place two lanes beside it, where they had dug before. */
    /** The bank of a pond lies over the stair, and what has been cut under it is stopped up again. */
    @Test void theRoofOfAStepMayStayShut() {
        var pit = new StonePit(new BlockPos(0, 64, 0), Direction.EAST);
        for (int step = 1; step <= 5; step++) pit.cells(step).forEach(pit::opened);
        var roof = pit.tread(6, 0).above(StonePit.HEAD - 1);
        assertTrue(pit.roof(roof));
        assertFalse(pit.roof(roof.below()));
        assertFalse(pit.roof(roof.south()));
        var air = pit.tread(1, 0).above(StonePit.HEAD - 1);
        assertTrue(pit.spare(air), "a leaf may hide it");
        assertFalse(pit.roof(air), "over the grass");
        assertFalse(pit.roof(pit.tread(StonePit.HEAD, 0).above(StonePit.HEAD - 1)), "that is the turf");
        pit.shut(roof);
        pit.shut(roof.below());
        assertEquals(StonePit.HEAD - 1, pit.cells(6).size(), "only the highest one is no part of the step any more");
        pit.cells(6).forEach(pit::opened);
        assertEquals(7, pit.front());
    }

    /** Two at one lodge of the 26th lost 600 and 1,400 ticks in rooms of diorite. */
    @Test void throughGraniteLeadsANarrowWayStraightOn() {
        var pit = dug(Direction.NORTH, 8);
        BlockPos on = pit.tread(9, 0);
        assertTrue(pit.detour(on) < pit.detour(on.above(2)), "two high is enough");
        assertEquals(pit.detour(on), pit.detour(on.above()));
        assertTrue(pit.detour(pit.tread(11, 0)) < pit.detour(pit.tread(9, 1)), "straight on before to the side");
        assertTrue(pit.high(on.above(2)), "it waits for the two below it");
        pit.opened(on);
        pit.opened(on.above());
        assertFalse(pit.high(on.above(2)));
        assertFalse(pit.high(pit.tread(10, 0)));
        assertTrue(pit.shows(pit.tread(10, 0)));
        pit.opened(pit.tread(10, 0));
        assertFalse(pit.shows(pit.tread(11, 0)), "behind a hole of one block");
        assertTrue(pit.shows(pit.tread(10, 0).above()), "the next one for the way");
        pit.opened(pit.tread(10, 0).above());
        assertTrue(pit.shows(pit.tread(11, 0)));
        assertFalse(pit.shows(pit.tread(10, 0).above(2)), "over the head in a way two high");
    }

    /** Two fell into the water of a cave under the room. */
    @Test void nobodyDigsOrWalksOnOverACave() {
        var pit = dug(Direction.NORTH, 8);
        for (int step = 9; step <= 11; step++) for (int h = 0; h < 2; h++) pit.opened(pit.tread(step, 0).above(h));
        assertTrue(pit.onStair(pit.tread(11, 0)));
        var gap = pit.tread(10, 0);
        pit.hollow(gap);
        assertFalse(pit.stances().contains(gap));
        assertFalse(pit.stances(pit.tread(9, 0), at -> false).contains(pit.tread(11, 0)), "the way there leads over the cave");
        assertTrue(pit.way(pit.tread(11, 0)).isEmpty());
        assertFalse(pit.onStair(pit.tread(11, 0)));
        assertTrue(pit.onStair(pit.tread(9, 0)));
        assertFalse(pit.face().contains(pit.tread(10, 1)), "the last block beside it stays in");
        assertTrue(pit.face().contains(pit.tread(10, 1).above()), "the stone over that falls on it");
        assertTrue(pit.face().contains(pit.tread(12, 0)));
    }

    @Test void theWayThroughARoomLeadsThroughOpenCells() {
        var pit = dug(Direction.EAST, 6);
        room(pit, 9);
        BlockPos foot = pit.tread(6, 0), corner = pit.tread(9, 2);
        var way = pit.way(foot, corner::equals);
        assertEquals(corner, way.getLast());
        assertEquals(5, way.size());
        for (int i = 0; i < way.size(); i++) {
            assertTrue(pit.isOpen(way.get(i)) && pit.isOpen(way.get(i).above()));
            assertEquals(1, way.get(i).distManhattan(i == 0 ? foot : way.get(i - 1)));
        }
        // Something has come down there.
        pit.filled(corner);
        assertTrue(pit.way(foot, corner::equals).isEmpty());
    }

    /** Somebody dug through diorite for 2,000 ticks with 24 stones in the pack. */
    @Test void nobodyLeavesTheWallToCloseAPit() {
        assertFalse(PitLoad.spare(false, 0, 13));
        assertFalse(PitLoad.spare(false, 59, 13));
        assertTrue(PitLoad.spare(false, 60, 13), "nothing else to do");
        assertTrue(PitLoad.spare(true, 0, 40), "the house has all its blocks");
        assertTrue(PitLoad.spare(false, 0, 8), "in the way of the crew");
    }

    @Test void aLoadEndsWhereNoMoreStoneComes() {
        assertFalse(PitLoad.poor(300, 64));
        assertFalse(PitLoad.poor(301, 15));
        assertTrue(PitLoad.poor(301, 16));
        assertFalse(PitLoad.poor(600, 0));
        assertTrue(PitLoad.poor(601, 0));
    }

    /** A load of 43 stones took 900 ticks to come up, because a colleague worked at the foot of the stair. */
    @Test void nobodyIsCalledUpWithTwoStones() {
        assertFalse(PitLoad.leaves(0, () -> false));
        assertFalse(PitLoad.leaves(2, () -> true));
        assertFalse(PitLoad.leaves(SupplyPlan.HANDFUL - 1, () -> true));
        assertTrue(PitLoad.leaves(SupplyPlan.HANDFUL, () -> { throw new AssertionError("nobody has to ask"); }));
        // Others have brought them meanwhile.
        assertTrue(PitLoad.leaves(2, () -> false));
    }

    @Test void whoeverStandsBetweenSomebodyAndTheStairMakesWay() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        var pit = dug(Direction.EAST, 6);
        room(pit, 9);
        pit.enter(a, 0);
        pit.enter(b, 0);
        BlockPos foot = pit.tread(6, 0), lane = pit.tread(8, 0);
        assertFalse(pit.blocks(b, foot, 0));
        pit.rises(a, lane, 5);
        assertTrue(pit.blocks(b, foot, 10));
        assertTrue(pit.blocks(b, lane, 10));
        assertFalse(pit.blocks(b, pit.tread(9, 0), 10), "behind them");
        assertFalse(pit.blocks(b, pit.tread(7, 1), 10), "beside the lane");
        assertFalse(pit.blocks(a, foot, 10));
        assertFalse(pit.blocks(b, foot, 40), "long ago");
        pit.leave(a);
        assertFalse(pit.blocks(b, foot, 10));
    }

    @Test void aWideRoomHasWorkForAThird() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), d = new UUID(0, 4);
        var pit = dug(Direction.EAST, 6);
        pit.enter(a, 0);
        pit.enter(b, 0);
        assertFalse(pit.joins(c));
        for (int step = 7; step < 14; step++) for (int lane = -2; lane <= 2; lane++) for (int h = 0; h < 2; h++) pit.opened(pit.tread(step, lane).above(h));
        assertTrue(pit.joins(c));
        pit.enter(c, 0);
        assertFalse(pit.joins(d));
    }

    @Test void oneAtATimeUsesTheNarrowStairButNobodyKeepsIt() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        var pit = dug(Direction.NORTH, 6);
        assertTrue(pit.pass(a, 100));
        assertFalse(pit.pass(b, 110));
        assertTrue(pit.pass(a, 120));
        pit.passed(a);
        assertTrue(pit.pass(b, 121));
        assertFalse(pit.pass(a, 200));
        assertTrue(pit.pass(a, 121 + 160));
        pit.leave(a);
        assertTrue(pit.pass(b, 282));
    }

    @Test void everybodyFindsTheStairFromTheGrassTheRoomAndBesideIt() {
        for (var ahead : Direction.Plane.HORIZONTAL) {
            var pit = dug(ahead, 7);
            for (int step = 0; step <= 7; step++) {
                assertTrue(pit.onStair(pit.tread(step, 0)));
                assertFalse(pit.onStair(pit.tread(step, 1)));
                assertFalse(pit.onStair(pit.tread(step, 0).above()));
                assertEquals(step, pit.joint(pit.tread(step, 1)));
            }
            assertFalse(pit.onStair(pit.tread(8, 0)));
            // On the grass over the room, and in the room.
            assertEquals(0, pit.joint(pit.tread(10, 2).atY(MOUTH.getY() + 1)));
            assertEquals(7, pit.joint(pit.tread(11, -2)));
            // Straight on behind the foot as far as the lane is open, so that a colleague on the foot shuts nobody in.
            for (int step = 8; step <= 10; step++) for (int h = 0; h < 2; h++) pit.opened(pit.tread(step, 0).above(h));
            assertTrue(pit.onStair(pit.tread(10, 0)));
            assertFalse(pit.onStair(pit.tread(11, 0)));
            assertEquals(9, pit.joint(pit.tread(9, -1)));
            assertEquals(10, pit.joint(pit.tread(12, 1)));
        }
    }

    @Test void aTorchStandsWhereItLightsMostOfTheDarkAndNotInTheWay() {
        var pit = dug(Direction.EAST, 6);
        var room = new java.util.ArrayList<BlockPos>();
        for (int step = 7; step <= 6 + StonePit.LENGTH; step++) for (int lane = -1; lane <= 1; lane++) room.add(pit.tread(step, lane));
        room.add(pit.tread(6, 0));
        // Nothing is lit. One in the middle of the way reaches the most.
        var first = PitLight.spots(pit, room, room).getFirst();
        assertTrue(pit.lane(first) != 0);
        assertTrue(room.stream().filter(at -> at.distManhattan(first) <= 8).count() >= room.size() * 4 / 5, "lights only a corner from " + first);
        // Only the far end is dark, and nobody sets a torch far from there.
        var end = List.of(pit.tread(6 + StonePit.LENGTH, 0), pit.tread(6 + StonePit.LENGTH, 1));
        for (var spot : PitLight.spots(pit, room, end)) assertTrue(spot.distManhattan(end.getFirst()) <= 9);
        // A lane one block wide leaves no choice, but the stair stays free.
        var lane = List.of(pit.tread(6, 0), pit.tread(7, 0), pit.tread(8, 0));
        assertEquals(List.of(pit.tread(7, 0), pit.tread(8, 0)), PitLight.spots(pit, lane, lane));
        assertTrue(PitLight.spots(pit, room, List.of()).isEmpty());
    }

    @Test void otherRockIsKnownButNobodyWantsItAndSandThatCameDownIsDugAgain() {
        var pit = dug(Direction.EAST, 6);
        for (int h = 0; h < StonePit.HEAD; h++) pit.opened(pit.tread(6, 0).above(h));
        var first = List.of(pit.tread(7, 0), pit.tread(7, 0).above(), pit.tread(7, 0).above(2));
        assertEquals(3, pit.face().size());
        for (var pos : first) pit.vein(pos);
        assertTrue(pit.face().isEmpty());
        assertEquals(java.util.Set.copyOf(first), java.util.Set.copyOf(pit.veins()));
        // Through one of them more rock shows.
        pit.opened(first.getFirst());
        assertEquals(2, pit.veins().size());
        assertTrue(pit.face().contains(pit.tread(8, 0)));
        assertTrue(pit.ready());
        pit.filled(pit.tread(4, 0));
        assertFalse(pit.ready());
        assertEquals(4, pit.front());
        assertEquals(List.of(pit.tread(4, 0)), pit.cells(4));
    }

    @Test void aPitThatTwoLeaveWithNothingIsNoGood() {
        var pit = dug(Direction.EAST, 6);
        assertFalse(pit.spent(true));
        assertFalse(pit.spent(false));
        assertFalse(pit.spent(true));
        assertTrue(pit.spent(true));
    }

    @Test void twoBlocksOfGroundStayOverTheRoom() {
        var pit = new StonePit(MOUTH, Direction.EAST);
        // Bare rock right under the grass.
        pit.foot(4);
        assertEquals(0, pit.foot());
        pit.foot(5);
        assertEquals(5, pit.foot());
        // Ceiling, two blocks of ground, and somebody's feet.
        assertEquals(MOUTH.getY(), pit.tread(6, 0).getY() + StonePit.HEIGHT + 2);
        var slope = new StonePit(MOUTH, Direction.EAST);
        assertTrue(slope.under(MOUTH.getY() - 3));
        slope.foot(7);
        assertEquals(0, slope.foot());
        slope.foot(8);
        assertEquals(8, slope.foot());
        assertFalse(new StonePit(MOUTH, Direction.EAST).under(MOUTH.getY() - 8));
    }

    @Test void aWoodenPickaxeIsReplacedAsSoonAsThereIsStone() {
        assertFalse(PitPick.wanted(1, 2));
        assertTrue(PitPick.wanted(1, 3));
        assertTrue(PitPick.wanted(0, 3));
        assertFalse(PitPick.wanted(2, 64));
    }

    @Test void theWayOutLeadsThroughTheOpenCellsOfTheRoom() {
        var pit = dug(Direction.EAST, 6);
        for (int[] cell : new int[][] {{7, 0}, {7, 1}, {8, 1}, {9, 1}, {9, 0}, {11, 0}}) for (int h = 0; h < 2; h++) pit.opened(pit.tread(cell[0], cell[1]).above(h));
        // Straight ahead is rock, so the way goes round it.
        assertEquals(List.of(pit.tread(9, 1), pit.tread(8, 1), pit.tread(7, 1), pit.tread(7, 0)), pit.way(pit.tread(9, 0)));
        assertTrue(pit.way(pit.tread(11, 0)).isEmpty());
        assertTrue(pit.way(pit.tread(3, 0)).isEmpty());
    }

    @Test void nobodyCutsWhatOthersWalkOn() {
        var pits = new StonePits();
        var pit = dug(Direction.NORTH, 6);
        pits.add(pit, MOUTH);
        for (int step = 0; step <= 6; step++) assertTrue(pits.carries(pit.tread(step, 0).below(), pit.tread(step, 0).getY()));
        assertTrue(pits.carries(pit.tread(9, 2).below(), pit.tread(9, 2).getY()));
        assertFalse(pits.carries(pit.tread(9, 2), pit.tread(9, 2).getY()));
        assertFalse(pits.carries(pit.tread(3, 1).below(), pit.tread(3, 0).getY()));
        // From under it.
        assertFalse(pits.carries(pit.tread(4, 0).below(), pit.tread(4, 0).getY() - 3));
        // The next pit is not looked for in the same ground.
        var place = pits.place(MOUTH, pos -> true, pos -> true);
        assertTrue(pits.apart(new StonePit(place, Direction.SOUTH)) || pits.apart(new StonePit(place, Direction.EAST)) || pits.apart(new StonePit(place, Direction.WEST)), place.toShortString());
    }

    @Test void sandThatCameDownLeavesAHoleThatIsClosedToo() {
        var pit = dug(Direction.EAST, 8);
        for (int step = 1; step <= 4; step++) pit.uncovered(pit.turf(step));
        pit.hole(pit.turf(6));
        pit.hole(pit.turf(6));
        assertEquals(5, pit.lid().size());
        // From the far end, and from beside the stair.
        assertEquals(pit.turf(6), pit.lid().getFirst());
        assertEquals(MOUTH.offset(6, 0, 2), pit.bank(pit.turf(6)));
    }

    /** From where one stands on the stair the far side of the hole is in sight and in reach, even when only the first four steps and this one are open. */
    @Test void thePiecesOverTheLowerStepsGoInFromTheStair() {
        assertEquals(0, StonePit.stance(3, -1));
        assertEquals(1, StonePit.stance(4, -1));
        assertEquals(-1, StonePit.stance(8, -1));
        // The ground behind the first steps may lie higher than the mouth, with no way up to it.
        assertEquals(4, StonePit.stance(5, 1));
        assertEquals(-1, StonePit.stance(5, 2));
        assertEquals(-1, StonePit.stance(6, 1));
        for (int step = 5; step <= 7; step++) for (int above = -1; above <= 6 - step; above++) {
            var pit = dug(Direction.EAST, 9);
            var air = new java.util.HashSet<BlockPos>();
            for (int s = 1; s <= 9; s++) for (int h = 0; h < StonePit.HEAD; h++) air.add(pit.tread(s, 0).above(h));
            // Sand has come down through all of this.
            for (var at = pit.tread(step, 0); at.getY() <= MOUTH.getY() + above; at = at.above()) air.add(at);
            int stance = StonePit.stance(step, above);
            var eye = net.minecraft.world.phys.Vec3.atBottomCenterOf(pit.tread(stance, 0)).add(0, 1.62, 0);
            var face = net.minecraft.world.phys.Vec3.atCenterOf(pit.turf(step).above(above + 1)).add(0.499, 0, 0);
            assertTrue(eye.distanceTo(face) < 4.4, step + " is " + eye.distanceTo(face) + " away");
            for (double part = 0; part <= 1; part += 0.01) {
                var at = BlockPos.containing(eye.lerp(face, part));
                assertTrue(air.contains(at) || at.getY() >= MOUTH.getY() && pit.step(at) <= 4, step + " is hidden by " + at.toShortString());
            }
        }
    }

    /** The fourth piece did not go in from the first step, the three over that did, and then there was no step to stand on. */
    @Test void whatDoesNotGoInFromTheStairGoesInFromTheGrass() {
        int fourth = StonePit.stance(4, -1);
        assertFalse(StonePit.fromBank(fourth, 0));
        assertTrue(StonePit.fromBank(fourth, 1));
        assertTrue(StonePit.fromBank(StonePit.stance(5, 1), 1));
        assertTrue(StonePit.fromBank(StonePit.stance(8, -1), 0), "out of reach from the stair");
        assertFalse(StonePit.fromBank(StonePit.stance(3, -1), 2), "that is the grass already");
    }

    /** The turf over the fifth step was noted at the height of the mouth. At the lodge the ground there was two blocks higher, so the hole
     * lay at the bottom of a shaft, and at other houses it was lower, and no block holds in the air. */
    @Test void theLidLiesAsHighAsTheGroundBesideTheHole() {
        var pit = dug(Direction.EAST, 9);
        assertEquals(pit.turf(9).above(3), pit.heights(9).getFirst());
        assertEquals(7, pit.heights(9).size());
        assertEquals(pit.turf(5).below(2), pit.heights(5).getLast(), "whoever stands on the step fits under it");
        assertEquals(StonePit.RISE, StonePit.rim(ground(0), ground(0)), "level ground");
        assertEquals(StonePit.RISE - 2, StonePit.rim(ground(2), ground(2)), "level with the grass");
        assertEquals(StonePit.RISE - 1, StonePit.rim(ground(3), ground(1)), "with the lower side");
        assertEquals(StonePit.RISE + 1, StonePit.rim(ground(-1), ground(-1)));
        assertEquals(StonePit.RISE, StonePit.rim(ground(3), ground(-4)), "not up on the cliff");
        assertEquals(-1, StonePit.rim(ground(-4), ground(-4)), "the stair comes out of the hill");
        for (int step = 1; step <= 4; step++) pit.uncovered(pit.turf(step));
        pit.hole(pit.turf(6).above(2));
        pit.hole(pit.turf(6));
        assertEquals(5, pit.lid().size(), "one piece for each step");
        assertEquals(pit.turf(6).above(2), pit.lid().getFirst());
        assertEquals(pit.turf(6).above(3).south(2), pit.bank(pit.turf(6).above(2)), "on the grass beside it");
        assertEquals(pit.turf(6).above(3).north(2), pit.bank(pit.turf(6).above(2), true));
        pit.uncovered(pit.tread(7, 0).above(3));
        assertEquals(5, pit.lid().size(), "a cut further down is no hole in the grass");
    }

    /** Which of the seven heights are ground when it is so much higher than at the mouth. */
    private static List<Boolean> ground(int rise) {
        return java.util.stream.IntStream.rangeClosed(-StonePit.RISE, StonePit.RISE).mapToObj(down -> -down <= rise).toList();
    }

    @Test void aHoleThatNobodyClosesRestsForLongerEachTime() {
        UUID a = new UUID(0, 1);
        var pits = new StonePits();
        var pit = dug(Direction.EAST, 6);
        pit.uncovered(pit.turf(1));
        pits.add(pit, MOUTH);
        pit.visited(false, 100);
        assertNull(pits.left(a, MOUTH, site -> true, 1200));
        assertSame(pit, pits.left(a, MOUTH, site -> true, 1300));
        pit.visited(false, 1300);
        assertNull(pits.left(a, MOUTH, site -> true, 3600));
        for (int i = 0; i < 20; i++) pit.visited(false, 0);
        assertSame(pit, pits.left(a, MOUTH, site -> true, 9600), "eight minutes at most");
        pit.visited(true, 9600);
        assertSame(pit, pits.left(a, MOUTH, site -> true, 9600), "one piece is in, so somebody gets on with it");
    }

    @Test void whoeverStandsInAnOpenPitIsFoundThere() {
        var pits = new StonePits();
        var pit = dug(Direction.EAST, 6);
        pit.uncovered(pit.turf(1));
        pits.add(pit, MOUTH);
        assertSame(pit, pits.holding(pit.tread(3, 0)), "on the stair");
        assertSame(pit, pits.holding(pit.tread(6, 0)), "at its foot");
        assertNull(pits.holding(MOUTH), "on the grass in front of it");
        assertNull(pits.holding(pit.tread(3, 0).atY(MOUTH.getY())), "on the grass over it");
        assertNull(pits.holding(MOUTH.offset(0, -3, 40)), "in a cave somewhere else");
        // Nobody walks up a stair with a lid on it.
        pit.covered(pit.turf(1));
        assertNull(pits.holding(pit.tread(3, 0)));
    }

    @Test void theLidIsMadeOfWhatThereIs() {
        assertEquals("dirt", StonePit.lid(4, 4, 40));
        assertEquals("cobblestone", StonePit.lid(4, 0, 4));
        assertEquals("dirt", StonePit.lid(4, 1, 3));
        assertNull(StonePit.lid(4, 1, 2));
        assertEquals("dirt", StonePit.lid(1, 1, 0));
        // Eight cells under sand are too many for one pack of soil. Half of them is worth it.
        assertEquals("dirt", StonePit.lid(8, 4, 0));
        assertNull(StonePit.lid(8, 3, 0));
    }

    @Test void anOpenHoleIsForgottenLast() {
        UUID a = new UUID(0, 1);
        var pits = new StonePits();
        var open = dug(Direction.EAST, 6);
        open.uncovered(open.tread(1, 0));
        pits.add(open, MOUTH);
        for (int i = 1; i <= 100; i++) pits.add(new StonePit(MOUTH.offset(0, 0, 100 * i), Direction.EAST), MOUTH);
        assertEquals(open, pits.left(a, MOUTH, site -> true, 0));
    }

    @Test void onlyTheOldestCoveredPitIsForgottenAndNoneWithAHoleOrSomebodyInIt() {
        UUID a = new UUID(0, 1);
        var pits = new StonePits();
        var all = new java.util.ArrayList<StonePit>();
        for (int i = 0; i < StonePits.MOST; i++) {
            var pit = new StonePit(MOUTH.offset(0, 0, 100 * i), Direction.EAST);
            for (var pos : pit.cells(1)) pit.opened(pos);
            pit.uncovered(pit.turf(1));
            pits.add(pit, MOUTH);
            all.add(pit);
        }
        // All of them have a hole, so nobody begins another until one is closed.
        assertNull(pits.place(MOUTH, pos -> true, pos -> true));
        for (int i : new int[] {2, 4, 6}) all.get(i).covered(all.get(i).turf(1));
        all.get(2).enter(a, 0);
        assertNotNull(pits.place(MOUTH, pos -> true, pos -> true));
        pits.add(new StonePit(MOUTH.offset(0, 0, -100), Direction.EAST), MOUTH);
        assertTrue(pits.owns(all.get(2).tread(1, 0)), "somebody is in it");
        assertFalse(pits.owns(all.get(4).tread(1, 0)), "the oldest covered one");
        for (int i = 0; i < all.size(); i++) if (i != 4) assertTrue(pits.owns(all.get(i).tread(1, 0)));
        // Several may have begun in the same moment. The new ones stay, and the save has room for all.
        for (int i = 2; i <= 9; i++) pits.add(dug(new BlockPos(0, 64, -100 * i)), MOUTH);
        assertTrue(PitArchive.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, new PitArchive(pits.holes())).isSuccess());
        for (int i = 2; i <= 9; i++) assertTrue(pits.owns(new BlockPos(1, 63, -100 * i)));
    }

    private static StonePit dug(BlockPos mouth) {
        var pit = new StonePit(mouth, Direction.EAST);
        for (var pos : pit.cells(1)) pit.opened(pos);
        pit.uncovered(pit.turf(1));
        return pit;
    }

    @Test void whoeverNeverGotInDoesNotComeUpTheStair() {
        var pit = dug(Direction.EAST, 6);
        // A bank four blocks lower, eighteen blocks away. From there somebody was sent to the foot of the stair and up again, for 3,400 ticks.
        var bank = MOUTH.offset(-18, -4, 5);
        assertFalse(pit.below(bank, false));
        assertTrue(pit.below(bank, true), "out of the pit by some other way, as before");
        assertTrue(pit.below(pit.tread(3, 0), false), "on the stair already");
        assertFalse(pit.below(MOUTH, true));
    }

    @Test void whoeverStandsBesideTheStairOnLowGroundIsNotDownThere() {
        var pit = dug(Direction.EAST, 6);
        assertTrue(pit.holds(pit.tread(3, 0)));
        assertTrue(pit.holds(pit.tread(6, 0)));
        assertFalse(pit.holds(MOUTH), "on the grass before it");
        assertFalse(pit.holds(MOUTH.offset(5, -3, 2)), "on the slope beside it");
        var corner = pit.tread(7, 1);
        assertFalse(pit.holds(corner), "nobody has dug there");
        pit.opened(corner);
        assertTrue(pit.holds(corner));
    }

    @Test void whoeverCutsATreeOnTheLowerGroundAheadDoesNotKeepTheHoleOpen() {
        var pit = dug(Direction.EAST, 3);
        var mate = java.util.UUID.randomUUID();
        // The ground falls away ahead of the stair. Thirteen steps further somebody walks two blocks lower than the mouth, over all that has been dug.
        assertFalse(pit.shuts(mate, pit.mouth().relative(Direction.EAST, 13).below(2)));
        assertFalse(pit.shuts(mate, pit.mouth().relative(Direction.EAST, 6).relative(Direction.SOUTH).below(2)));
        assertTrue(pit.shuts(mate, pit.tread(2, 0)), "on the stair");
        assertTrue(pit.shuts(mate, pit.mouth().relative(Direction.EAST, 6).below(9)), "in a cave under it");
        pit.enter(mate, 0);
        assertTrue(pit.shuts(mate, pit.mouth().relative(Direction.EAST, 6).relative(Direction.SOUTH).below(2)), "a digger who went astray in there");
        assertFalse(pit.shuts(mate, pit.mouth()), "on the grass");
    }

    @Test void nobodyIsSentToAPlaceBehindRockOrBehindSomebodyElse() {
        var pit = dug(Direction.EAST, 5);
        var foot = pit.tread(5, 0);
        // A corridor of three ahead, and a hollow that nothing leads to.
        for (int step = 6; step <= 8; step++) for (int h = 0; h < 2; h++) pit.opened(pit.tread(step, 0).above(h));
        for (int h = 0; h < 2; h++) pit.opened(pit.tread(7, 3).above(h));
        assertEquals(5, pit.stances().size());
        assertEquals(java.util.Set.of(foot, pit.tread(6, 0), pit.tread(7, 0), pit.tread(8, 0)), java.util.Set.copyOf(pit.stances(foot, at -> false)));
        assertEquals(List.of(foot), pit.stances(foot, pit.tread(6, 0)::equals));
        // Whoever stands behind the other one keeps that side.
        assertEquals(java.util.Set.of(pit.tread(7, 0), pit.tread(8, 0)), java.util.Set.copyOf(pit.stances(pit.tread(8, 0), pit.tread(6, 0)::equals)));
    }

    @Test void nobodyElseTakesTheRockThatHoldsTheStair() {
        var pits = new StonePits();
        var pit = dug(Direction.EAST, 7);
        pits.add(pit, MOUTH);
        for (int step = 1; step <= 7; step++) {
            assertTrue(pits.owns(pit.tread(step, 0).below()));
            assertTrue(pits.owns(pit.tread(step, 1)));
        }
        assertFalse(pits.owns(pit.tread(3, 8)));
        assertFalse(pits.owns(pit.tread(-3, 0)));
    }

    @Test void twoPitsNeverRunIntoEachOther() {
        var pit = new StonePit(MOUTH, Direction.EAST);
        assertFalse(pit.apart(new StonePit(MOUTH.offset(20, 0, -10), Direction.SOUTH)));
        assertFalse(pit.apart(new StonePit(MOUTH.offset(0, 0, 9), Direction.EAST)));
        assertTrue(pit.apart(new StonePit(MOUTH.offset(0, 0, 10), Direction.EAST)));
        assertTrue(pit.apart(new StonePit(MOUTH.offset(-3, 0, 0), Direction.WEST)));
        // Once its stair is down, everybody knows how far the room goes.
        var before = new StonePit(MOUTH.offset(18, 0, 0), Direction.EAST);
        assertFalse(pit.apart(before));
        pit.foot(6);
        assertTrue(pit.apart(before));
        assertTrue(before.apart(pit));
        // Water on the third step: the ground behind it is free again.
        var wet = new StonePit(MOUTH, Direction.EAST);
        for (int step = 1; step <= 3; step++) wet.cells(step).forEach(wet::opened);
        var behind = new StonePit(MOUTH.offset(6, 0, 0), Direction.EAST);
        assertFalse(wet.apart(behind));
        wet.close("water");
        assertTrue(wet.apart(behind));
        assertFalse(wet.apart(new StonePit(MOUTH.offset(4, 0, 0), Direction.EAST)));
        for (var a : Direction.Plane.HORIZONTAL) for (var b : Direction.Plane.HORIZONTAL) for (int d = 1; d < 40; d += 7) {
            var one = new StonePit(MOUTH, a);
            var two = new StonePit(MOUTH.offset(d, 0, 12 - d), b);
            assertEquals(one.apart(two), two.apart(one));
            boolean meet = false;
            for (int step = 0; step <= StonePit.DEEPEST + StonePit.LENGTH; step++) for (int lane = StonePit.LEFT; lane <= StonePit.RIGHT; lane++) {
                var at = one.tread(step, lane);
                int s = two.step(at), l = two.lane(at);
                meet |= s >= 0 && s <= StonePit.DEEPEST + StonePit.LENGTH && l >= StonePit.LEFT && l <= StonePit.RIGHT;
            }
            if (meet) assertFalse(one.apart(two));
        }
    }

    @Test void twoDoNotWalkToTheSamePlace() {
        var pits = new StonePits();
        UUID one = new UUID(0, 1), two = new UUID(0, 2);
        var place = new StonePit(MOUTH, Direction.EAST);
        pits.book(one, place, 100);
        assertTrue(pits.apart(place, one, 100), "it is their own");
        assertFalse(pits.apart(new StonePit(MOUTH.offset(3, 0, 2), Direction.EAST), two, 700));
        assertTrue(pits.apart(new StonePit(MOUTH.offset(0, 0, 12), Direction.EAST), two, 700), "beside it there is room");
        assertTrue(pits.apart(place, two, 800), "nobody keeps it for good");
        pits.book(one, new StonePit(MOUTH.offset(40, 0, 0), Direction.EAST), 200);
        assertTrue(pits.apart(place, two, 200), "one place for each");
        pits.unbook(one);
        assertTrue(pits.apart(new StonePit(MOUTH.offset(40, 0, 0), Direction.EAST), two, 200));
    }

    @Test void theNextStairGoesWhereOneHasMetRock() {
        var pits = new StonePits();
        assertEquals(1, pits.doubt(MOUTH));
        var dry = new StonePit(MOUTH, Direction.EAST);
        pits.add(dry, MOUTH);
        assertEquals(1, pits.doubt(MOUTH.offset(10, 0, 0)), "nobody knows yet");
        dry.close("no rock");
        assertEquals(2, pits.doubt(MOUTH.offset(10, 0, 0)));
        var good = new StonePit(MOUTH.offset(20, 0, 0), Direction.EAST);
        good.foot(6);
        pits.add(good, MOUTH);
        assertEquals(0, pits.doubt(MOUTH.offset(10, 0, 0)));
        assertEquals(1, pits.doubt(MOUTH.offset(60, 0, 0)));
    }

    @Test void whatIsNotStoneStaysAndHidesWhatIsBehindIt() {
        var pit = dug(Direction.SOUTH, 5);
        for (var pos : pit.face()) pit.shut(pos);
        assertTrue(pit.face().isEmpty());
    }

    @Test void onlyTheTurfOverTheFirstStepsGoesBackFromTheFarEnd() {
        var pit = new StonePit(MOUTH, Direction.WEST);
        for (int step = 1; step <= 6; step++) for (var pos : pit.cells(step)) if (pos.getY() < MOUTH.getY()) {
            pit.uncovered(pos);
            pit.opened(pos);
        }
        var lid = pit.lid();
        assertEquals(List.of(4, 3, 2, 1), lid.stream().map(pit::step).toList());
        assertTrue(lid.stream().allMatch(pos -> pos.getY() == MOUTH.getY() - 1));
        pit.covered(lid.getFirst());
        assertEquals(3, pit.lid().size());
    }

    @Test void theNextPlaceLiesOutsideAndAwayFromTheLastOne() {
        var from = new BlockPos(0, 64, 18);
        java.util.function.Predicate<BlockPos> free = pos -> Math.abs(pos.getX()) > 20 || Math.abs(pos.getZ()) > 20;
        var first = StonePit.outside(from, free, pos -> true, List.of());
        assertTrue(first.stream().allMatch(free));
        // Nobody walks round the site for it.
        assertTrue(StonePit.flat(from, first.getFirst()) <= 4);
        var next = StonePit.outside(from, free, pos -> true, List.of(first.getFirst()));
        assertTrue(StonePit.flat(first.getFirst(), next.getFirst()) >= StonePit.APART);
        assertEquals(new BlockPos(0, 64, 30), StonePit.outside(new BlockPos(0, 64, 30), free, pos -> true, List.of()).getFirst());
        assertTrue(StonePit.outside(from, pos -> false, pos -> true, List.of()).isEmpty());
        // Free ground close by with no room for a whole pit is no place to go to. One lost 1,090 ticks at three of them.
        var roomy = StonePit.outside(from, free, pos -> pos.getZ() >= 40, List.of()).getFirst();
        assertTrue(free.test(roomy) && roomy.getZ() >= 40, roomy.toShortString());
    }

    @Test void aWorkerUsesTheNearestOpenPitAndLeavesAClosedOne() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
        var pits = new StonePits();
        var near = dug(Direction.EAST, 6);
        var far = new StonePit(MOUTH.offset(0, 0, 30), Direction.EAST);
        pits.add(far, MOUTH);
        pits.add(near, MOUTH);
        assertSame(near, pits.near(a, MOUTH.offset(-10, 0, 0), pos -> true, 0));
        near.enter(a, 0);
        assertSame(far, pits.near(b, MOUTH.offset(-10, 0, 0), pos -> true, 0), "one alone until there is room");
        room(near, 8);
        assertSame(near, pits.near(b, MOUTH.offset(-10, 0, 0), pos -> true, 0));
        near.enter(b, 0);
        assertSame(far, pits.near(c, MOUTH.offset(-10, 0, 0), pos -> true, 0));
        room(near, 11);
        assertTrue(near.joins(c));
        assertSame(far, pits.near(c, MOUTH.offset(-10, 0, 0), pos -> true, 0), "a third one only where there is no other");
        far.close("water");
        assertSame(near, pits.near(c, MOUTH.offset(-10, 0, 0), pos -> true, 0));
        far = new StonePit(MOUTH.offset(0, 0, 30), Direction.EAST);
        pits.add(far, MOUTH);
        near.close("dug out");
        assertSame(far, pits.near(a, MOUTH.offset(-10, 0, 0), pos -> true, 0));
        assertNull(pits.near(a, MOUTH.offset(300, 0, 0), pos -> true, 0));
        assertNull(pits.near(a, MOUTH, pos -> false, 0));
        // A closed one still has a room under the grass.
        assertFalse(pits.apart(new StonePit(MOUTH.offset(4, 0, 0), Direction.EAST)));
    }

    @Test void anOpenHoleIsClosedByWhoeverHasNotTriedInVain() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        var pits = new StonePits();
        var pit = dug(Direction.EAST, 6);
        pits.add(pit, MOUTH);
        assertNull(pits.left(a, MOUTH, at -> true, 0));
        for (int step = 1; step <= 3; step++) pit.uncovered(pit.tread(step, 0).atY(MOUTH.getY() - 1));
        assertEquals(pit, pits.left(a, MOUTH, at -> true, 0));
        // Somebody is still down there.
        pit.enter(b, 0);
        assertNull(pits.left(a, MOUTH, at -> true, 0));
        pit.leave(b);
        pit.lost(a, 0);
        assertNull(pits.left(a, MOUTH, at -> true, 0));
        assertFalse(pit.joins(a));
        assertEquals(pit, pits.left(b, MOUTH, at -> true, 0));
        assertNull(pits.left(b, MOUTH.offset(200, 0, 0), at -> true, 0));
        // Alone at the site they try again after two minutes.
        assertNull(pits.left(a, MOUTH, at -> true, 2399));
        assertEquals(pit, pits.left(a, MOUTH, at -> true, 2400));
    }

    @Test void anIdleResidentWaitsUntilTheSiteIsDoneAndNobodyWaitsForTheDead() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        var pits = new StonePits();
        var pit = dug(Direction.EAST, 6);
        pits.add(pit, MOUTH.offset(30, 0, 0));
        pit.uncovered(pit.tread(1, 0));
        assertNull(pits.left(a, MOUTH, site -> !site.equals(MOUTH.offset(30, 0, 0)), 0));
        assertEquals(pit, pits.left(a, MOUTH, MOUTH.offset(30, 0, 0)::equals, 0));
        // Somebody went down and has not been heard of since.
        pit.enter(b, 1000);
        assertNull(pits.left(a, MOUTH, site -> true, 1400));
        assertEquals(pit, pits.left(a, MOUTH, site -> true, 1401));
        assertEquals(0, pit.users());
    }

    @Test void anOpenHoleIsStillKnownAfterARestartAndNobodyDigsOnThere() {
        UUID a = new UUID(0, 1);
        var before = new StonePits();
        var pit = dug(Direction.SOUTH, 6);
        before.add(pit, MOUTH.offset(0, 0, -30));
        before.add(new StonePit(MOUTH.offset(60, 0, 0), Direction.EAST), MOUTH);
        for (int step = 1; step <= 4; step++) pit.uncovered(pit.tread(step, 0).atY(MOUTH.getY() - 1));
        pit.covered(pit.tread(4, 0).atY(MOUTH.getY() - 1));
        var archive = new PitArchive(List.of());
        archive.holes(before.holes());
        assertTrue(archive.isDirty());
        var saved = PitArchive.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, archive).getOrThrow();
        var after = new StonePits();
        after.restore(PitArchive.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, saved).getOrThrow().holes());
        after.restore(before.holes());
        assertEquals(before.holes(), after.holes());
        assertNull(after.near(a, MOUTH, pos -> true, 0));
        var left = after.left(a, MOUTH, site -> true, 0);
        assertEquals(3, left.lid().size());
        // The way to the first step, from where the last cells are closed, is known as well.
        assertTrue(left.onStair(pit.tread(1, 0)));
        for (var pos : left.lid()) left.covered(pos);
        // Closed, it is no hole any more, but still no cave.
        assertNull(after.left(a, MOUTH, site -> true, 0));
        assertEquals(1, after.holes().size());
        assertTrue(after.holes().getFirst().open().isEmpty());
        assertTrue(after.owns(pit.tread(3, 0)));
    }

    @Test void aClosedPitKeepsItsStairUntilTheHoleIsCoveredAlsoAfterARestart() {
        var before = new StonePits();
        var pit = dug(Direction.EAST, 8);
        before.add(pit, MOUTH.offset(0, 0, 30));
        for (int step = 1; step <= 4; step++) pit.uncovered(pit.turf(step));
        // Sand has come down over the whole stair. More holes than the first four steps have.
        for (int step = 5; step <= StonePit.DEEPEST; step++) pit.hole(pit.turf(step));
        pit.close("dug out");
        var saved = PitArchive.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, new PitArchive(before.holes())).getOrThrow();
        var after = new StonePits();
        after.restore(PitArchive.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, saved).getOrThrow().holes());
        for (var pits : List.of(before, after)) {
            for (int step = 0; step <= 8; step++) assertTrue(pits.carries(pit.tread(step, 0).below(), pit.tread(step, 0).getY()));
            assertTrue(pits.carries(pit.tread(11, 2).below(), pit.tread(11, 2).getY()));
            assertTrue(pits.owns(pit.tread(2, 0)));
            var one = pits.left(new UUID(0, 1), MOUTH, site -> true, 0);
            for (var pos : one.lid()) one.covered(pos);
            // Nobody gets down there now. A later house may have its cellar here, but no mine begins and no cave is reported.
            assertFalse(pits.carries(pit.tread(3, 0).below(), pit.tread(3, 0).getY()));
            assertTrue(pits.owns(pit.tread(2, 0)));
        }
    }

    @Test void whatSomebodyHasMadeIsToldFromWhatGrows() {
        for (var made : List.of("oak_planks", "farmland", "wheat", "dirt_path", "cobblestone", "stone_bricks", "spruce_stairs", "oak_fence", "white_bed",
                "wall_torch", "glass", "white_stained_glass_pane", "cobblestone_wall", "chest")) assertTrue(StonePits.made(made), made);
        for (var wild : List.of("grass_block", "dirt", "stone", "oak_log", "oak_leaves", "short_grass", "poppy", "water", "snow", "gravel", "andesite",
                "infested_stone_bricks", "coal_ore", "mossy_cobblestone", "crafting_table", "furnace")) assertFalse(StonePits.made(wild), wild);
        // Eight blocks around the hole in the grass, and two around everything over the room.
        var pit = new StonePit(MOUTH, Direction.EAST);
        for (var part : List.of("oak_planks", "stone_bricks", "cobblestone", "white_bed", "chest", "smooth_stone", "polished_andesite", "cobblestone_wall"))
            assertTrue(StonePits.house(part), part);
        for (var part : List.of("farmland", "wheat", "dirt_path", "oak_fence", "oak_fence_gate", "wall_torch", "torch", "oak_wall_sign", "powered_rail", "hay_block"))
            assertTrue(StonePits.field(part) && !StonePits.house(part), part);
        assertFalse(StonePits.made("smooth_basalt"));
        // A house may have a cellar.
        assertTrue(pit.disturbs(MOUTH.offset(20, 0, StonePit.RIGHT + 8), true));
        assertTrue(pit.disturbs(MOUTH.offset(20, -9, StonePit.LEFT - 8), true));
        assertFalse(pit.disturbs(MOUTH.offset(20, 0, StonePit.RIGHT + 9), true));
        assertTrue(pit.disturbs(MOUTH.offset(2, 1, 8), false));
        assertFalse(pit.disturbs(MOUTH.offset(2, 1, 9), false));
        assertFalse(pit.disturbs(MOUTH.offset(-9, 0, 0), false));
        assertTrue(pit.disturbs(MOUTH.offset(20, 0, StonePit.RIGHT + 2), false));
        assertFalse(pit.disturbs(MOUTH.offset(20, 0, StonePit.RIGHT + 3), false));
        // Eight blocks beyond the far end and beyond both sides, and as deep as the pit goes.
        var ground = new StonePit(MOUTH, Direction.EAST).ground(8);
        assertTrue(ground.contains(MOUTH.getX() + StonePit.DEEPEST + StonePit.LENGTH + 8.5, MOUTH.getY(), MOUTH.getZ() + 0.5));
        assertFalse(ground.contains(MOUTH.getX() + StonePit.DEEPEST + StonePit.LENGTH + 9.5, MOUTH.getY(), MOUTH.getZ() + 0.5));
        assertTrue(ground.contains(MOUTH.getX() - 8.5, MOUTH.getY(), MOUTH.getZ() + 0.5));
        assertFalse(ground.contains(MOUTH.getX() - 9.5, MOUTH.getY(), MOUTH.getZ() + 0.5));
    }

    @Test void aLookAroundInVainIsGoodForAWhileAndForThePlaceWhereItWasMade() {
        var pits = new StonePits();
        pits.bare(MOUTH, 1000);
        assertTrue(pits.isBare(MOUTH, 1001));
        assertFalse(pits.isBare(MOUTH.offset(20, 0, 0), 1001));
        assertFalse(pits.isBare(MOUTH, 1000 + 6000));
    }
}
