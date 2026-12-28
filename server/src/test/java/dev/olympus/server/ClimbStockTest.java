package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClimbStockTest {
    @Test void whoeverHasNoWorkGivesAllItsEarthAndTheOthersKeepAColumn() {
        // Twelve with every second builder of a crew, and a climb of nine. Four from each of them would have paid for no climb at all.
        assertEquals(12, ClimbStock.spare(12, true));
        assertEquals(4, ClimbStock.spare(12, false));
        assertEquals(0, ClimbStock.spare(5, false));
    }

    @Test void onlyWhatIsShortIsAskedFor() {
        assertEquals(6, ClimbStock.lacks(9, 3));
        assertEquals(9, ClimbStock.lacks(9, 0));
        // One face is one block, also after a climb that was paid for.
        assertEquals(1, ClimbStock.lacks(1, 0));
        assertEquals(1, ClimbStock.lacks(4, 6));
    }

    /** Somebody beside the house with six stairs for the eaves stood 324 ticks for one board of a mate. */
    @Test void aBlockOrTwoComeOutOfTheGroundBesideTheHouse() {
        assertTrue(ClimbStock.scoops(1, true, 3, false));
        assertTrue(ClimbStock.scoops(2, true, 1, false));
        // A mate has a column of it, and digging that takes longer than the way of two.
        assertFalse(ClimbStock.scoops(3, true, 3, false));
        assertTrue(ClimbStock.scoops(3, true, 3, true), "three for one of the last cells");
        assertFalse(ClimbStock.scoops(4, true, 3, true));
        // In the house, on it and on a pillar there is no earth that may go.
        assertFalse(ClimbStock.scoops(1, true, 0, false));
        assertFalse(ClimbStock.scoops(1, false, 3, false));
    }

    @Test void amongTheLastCellsOnlyLogsBeyondTheWallAreSawn() {
        assertEquals(0, ClimbStock.logs(3, 3, true));
        assertEquals(0, ClimbStock.logs(1, 3, true));
        assertEquals(2, ClimbStock.logs(5, 3, true));
        // Before that a trip for more is under way anyway.
        assertTrue(ClimbStock.logs(0, 200, false) > 64);
    }

    @Test void aPlannedPillarLeavesTheBoardsForTheWallInThePack() {
        assertEquals(Map.of("oak_planks", 21, "spruce_planks", 4), ClimbStock.boards(
                Map.of("oak_planks", 37, "spruce_planks", 4, "birch_planks", 16, "spruce_log", 8, "dirt", 30), Map.of("oak_planks", 5, "birch_planks", 1)));
        assertEquals(Map.of(), ClimbStock.boards(Map.of("spruce_planks", 16), Map.of("spruce_planks", 60)));
    }

    /** The pack of Ares at r1-n64a, and the climb of five that nobody brought the earth for. The lodge lacked boards and logs at that time. */
    @Test void whoeverHasManyBoardsClimbsOnThemWhileTheHouseLacksWood() {
        var left = Map.of("oak_planks", 260, "oak_log", 90);
        assertEquals(List.of("dirt", "oak_planks", "oak_planks", "oak_planks", "oak_planks"), ClimbStock.steps(Map.of("dirt", 1), Map.of("oak_planks", 84, "dirt", 1), left, 5));
        assertEquals(Collections.nCopies(12, "oak_planks"), ClimbStock.steps(Map.of(), Map.of("oak_planks", 28), left, 12));
        assertNull(ClimbStock.steps(Map.of(), Map.of("oak_planks", 28), left, 13), "sixteen stay for the wall");
        assertNull(ClimbStock.steps(Map.of("dirt", 2), Map.of("oak_planks", 12, "oak_log", 20), left, 3), "and logs are not sawn for it here");
    }

    /** A pillar of earth and three boards, one of which is out already, and a board of the wall beside it. */
    @Test void theBoardsInAPillarAreCountedOnce() {
        var foot = new BlockPos(4, 0, 4);
        var blocks = Map.of(foot, "dirt", foot.above(1), "spruce_planks", foot.above(2), "spruce_planks", foot.above(3), "air", foot.above(4), "spruce_planks");
        var steps = java.util.Set.of(foot.above(1), foot.above(2), foot.above(3));
        assertEquals(Map.of("spruce_planks", 2), ClimbStock.standing(BlockPos.betweenClosed(foot, foot.above(5)), steps::contains, at -> blocks.getOrDefault(at.immutable(), "air")));
    }
}
