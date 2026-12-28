package dev.olympus.server;

import dev.olympus.server.MinerCall.Miner;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class MinerCallTest {
    private static final List<Miner<String>> DOWN = List.of(new Miner<>("deep", 320), new Miner<>("near", 40), new Miner<>("middle", 180));

    @Test void theNearestComeFirstAndNoMoreThanTheHouseCanUse() {
        assertEquals(List.of("near", "middle", "deep"), MinerCall.whom(19, 0, 6, 1_240, DOWN));
        assertEquals(List.of("near", "middle"), MinerCall.whom(2, 0, 6, 1_240, DOWN));
        assertEquals(List.of("near"), MinerCall.whom(3, 2, 6, 1_240, DOWN), "two are on their way already");
        assertEquals(List.of(), MinerCall.whom(3, 5, 6, 1_240, DOWN));
        assertEquals(List.of(), MinerCall.whom(0, 0, 6, 1_240, DOWN));
    }

    /** A hut of 150 blocks is done before somebody has climbed 320 steps, and nobody comes up for the last blocks of a lodge. */
    @Test void nobodyClimbsForAHouseThatIsDoneBefore() {
        assertEquals(List.of("near", "middle"), MinerCall.whom(9, 0, 8, 150, DOWN));
        assertEquals(List.of(), MinerCall.whom(9, 0, 8, 15, DOWN));
        assertEquals(List.of("near", "middle", "deep"), MinerCall.whom(9, 0, 0, 25, DOWN), "nobody else builds it");
    }

    @Test void theOwnerHearsHowManyAreComing() {
        assertEquals("One more is coming up from the mines to help.", MinerCall.news(1));
        assertEquals("17 more are coming up from the mines to help.", MinerCall.news(17));
    }

    @Test void seventeenMinersComeUpForALodge() {
        var down = IntStream.range(0, 17).mapToObj(i -> new Miner<>(i, 200 + 10 * i)).toList();
        assertEquals(17, MinerCall.whom(19, 0, 6, 1_240, down).size());
        assertEquals(17, MinerCall.whom(19, 0, 8, 1_000, down).size());
    }

    /** In two runs one was called 102 times and one 38 times from the same cave, 60 ticks apart, and dug on in between. */
    @Test void whoeverMakesNoHeadwayIsCalledLessAndLessOften() {
        var calls = new MinerCall.Calls();
        var before = new java.util.ArrayList<Integer>();
        for (int tick = 1_000; tick < 6_000; tick += 20) if (calls.ready(3, tick)) {
            before.add(calls.called(3));
            tick += 40;
        }
        assertEquals(List.of(0, 1, 2, 3, 4), before.subList(0, 5));
        assertTrue(before.size() <= 8, before.size() + " calls in 5,000 ticks");
        assertEquals(List.of(0, 0, 100, 200, 400, 1_600, 1_600), IntStream.of(0, 1, 2, 3, 4, 6, 40).mapToObj(MinerCall.Calls::pause).toList());
    }

    /** The way up may end at a higher cave, and there the next one begins. */
    @Test void headwayCountsAndTheWayItselfIsNoPause() {
        var calls = new MinerCall.Calls();
        for (int i = 0; i < 4; i++) calls.called(-40);
        assertFalse(calls.ready(-40, 500));
        assertFalse(calls.ready(-36, 520));
        assertTrue(calls.ready(-32, 540), "eight blocks higher");
        assertEquals(0, calls.called(-32));
        assertEquals(MinerCall.FAR, calls.reach());
        assertEquals(MinerCall.NEAR, new MinerCall.Calls().reach(), "nobody comes from far away who was not called before");
        assertTrue(calls.ready(-32, 5_000), "the first ways took 4,000 ticks");
    }

    /** bot16 of r3-n94: the entrance lay 40 blocks from the house, the face 133. The way failed, the trail was gone, and nobody asked again for 6,900 ticks. */
    @Test void whoeverWasCalledOnceAndLostTheWayIsAskedAgainFartherOff() {
        var calls = new MinerCall.Calls();
        assertTrue(calls.ready(-58, 12_000));
        assertEquals(237, MinerCall.way(197, 40, calls.reach()), "by the entrance of the trail");
        assertEquals(0, calls.called(-58));
        assertTrue(calls.ready(-53, 12_800), "the way has failed");
        int way = MinerCall.lost(63 + 53, 133, calls.reach());
        assertTrue(way > 0 && MinerCall.worth(way, 9, 1_100));
        assertEquals(1, calls.called(-53));
        assertEquals(-1, MinerCall.lost(63 + 53, 133, new MinerCall.Calls().reach()), "a stranger so far off is left alone");
        assertEquals(-1, MinerCall.lost(63 + 53, 200, calls.reach()));
    }

    @Test void aStairOfOnesOwnTakesLonger() {
        assertEquals(395, MinerCall.lost(75, 20, MinerCall.NEAR));
        assertEquals(20, MinerCall.lost(-3, 20, MinerCall.NEAR));
        assertTrue(MinerCall.worth(MinerCall.lost(120, 96, MinerCall.NEAR), 25, 1_240));
    }

    /** Ares had cut a stair to the open and then walked all the way down to the entrance of the trail, in a cave 27 blocks lower. */
    @Test void whoeverIsUpAlreadyDoesNotGoDownToTheEntrance() {
        var here = new net.minecraft.core.BlockPos(218, 64, 157);
        assertTrue(MineTrail.emerged(here, new net.minecraft.core.BlockPos(216, 37, 180), 15));
        assertFalse(MineTrail.emerged(here, new net.minecraft.core.BlockPos(216, 37, 180), 4), "a high cave");
        assertFalse(MineTrail.emerged(here, new net.minecraft.core.BlockPos(210, 60, 160), 15), "the entrance is up here as well");
        assertFalse(MineTrail.emerged(here.atY(30), new net.minecraft.core.BlockPos(216, 12, 180), 15), "at the bottom of a ravine");
    }

    /** Y -23 between two digs, and the job of a house at Y 65: 1,430 ticks of walking under the ground. */
    @Test void whoeverIsDownAMineComesUpBeforeTheyJoin() {
        assertTrue(MinerCall.below(-23, 65, 0, () -> false));
        assertTrue(MinerCall.below(48, 65, 3, () -> false), "in the stair below the entrance");
        assertFalse(MinerCall.below(48, 65, 12, () -> true), "under the trees of a valley");
        assertFalse(MinerCall.below(60, 65, 0, () -> true), "in a cellar beside the house");
        // The call takes them although no way out is known.
        assertTrue(MinerCall.lost(65 + 23, 40, MinerCall.NEAR) > 0);
    }

    /** bot25 stood before a shut tread two steps below the grass, and went for five old furnaces while the house waited. */
    @Test void nothingComesBetweenTheWayUpAndTheHouse() {
        assertEquals(MinerCall.First.CLIMB, MinerCall.first(true, true, true, 0));
        assertEquals(MinerCall.First.CLIMB, MinerCall.first(true, true, false, 2), "twice at the tread and once beside it");
        assertEquals(MinerCall.First.JOIN, MinerCall.first(true, true, false, 3));
        assertEquals(MinerCall.First.OWN, MinerCall.first(true, true, true, 3), "down there somebody else looks for another way");
        assertEquals(MinerCall.First.OWN, MinerCall.first(true, false, true, 0), "a meal and a pickaxe come first");
        assertEquals(MinerCall.First.JOIN, MinerCall.first(true, false, false, 3), "both can be had at the house");
        assertEquals(MinerCall.First.OWN, MinerCall.first(false, true, false, 3));
        var calls = new MinerCall.Calls();
        calls.ready(-36, 100);
        assertFalse(calls.came(), "asked about, not called");
        calls.called(-36);
        assertTrue(calls.came());
    }

    /** The trail of bot16 ended in a cave at Y 51, 15 blocks below the house. That counted as out in four houses of four. */
    @Test void aCaveRightBelowTheGrassIsNotOutYet() {
        assertTrue(MinerCall.below(51, 66, 0, () -> true));
        assertTrue(MinerCall.below(59, 66, 2, () -> true));
        assertFalse(MinerCall.below(59, 66, 2, () -> false), "in a hut down in the valley");
        assertFalse(MinerCall.below(59, 66, 15, () -> { throw new AssertionError("nobody has to look up in daylight"); }));
        assertFalse(MinerCall.out(51, 66, true));
        assertTrue(MinerCall.out(51, 66, false), "in a valley");
        assertTrue(MinerCall.out(61, 66, true), "in the cellar");
        assertFalse(MinerCall.out(49, 66, false));
        assertEquals(68 + 5 * 15 + 40, MinerCall.cave(68, 15, 40, MinerCall.NEAR));
        assertEquals(-1, MinerCall.cave(68, 15, 100, MinerCall.NEAR));
    }
}
