package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HoleChoreTest {
    /** One column, from the top down. */
    private static Map<BlockPos, String> column(String... blocks) {
        var cells = new LinkedHashMap<BlockPos, String>();
        for (int i = 0; i < blocks.length; i++) cells.put(new BlockPos(0, 68 - i, 0), blocks[i]);
        return cells;
    }

    /** Nobody leaves town for one block of grass. Whoever has the earth fills it on the way. */
    @Test void onlyWithTheBlocksInThePack() {
        assertTrue(HoleChore.enough(column("grass_block"), Map.of("dirt", 1)));
        assertFalse(HoleChore.enough(column("grass_block"), Map.of("cobblestone", 64)));
        assertTrue(HoleChore.enough(column("stone"), Map.of("cobblestone", 1)));
        assertFalse(HoleChore.enough(column("stone"), Map.of()));
    }

    /** One piece of earth is for the top, however the cells are listed. Stone will do under it. */
    @Test void theEarthIsKeptForTheTop() {
        var hole = column("grass_block", "dirt", "dirt");
        assertTrue(HoleChore.enough(hole, Map.of("dirt", 1, "cobblestone", 2)));
        assertFalse(HoleChore.enough(hole, Map.of("dirt", 1, "cobblestone", 1)));
        var upward = new LinkedHashMap<BlockPos, String>();
        hole.entrySet().stream().sorted(java.util.Comparator.comparingInt(e -> e.getKey().getY())).forEach(e -> upward.put(e.getKey(), e.getValue()));
        assertTrue(HoleChore.enough(upward, Map.of("dirt", 1, "cobblestone", 2)));
    }

    @Test void aLargeHoleIsWorthATripAndNeedsNoCount() {
        assertFalse(HoleChore.enough(column("dirt", "dirt", "dirt", "dirt", "dirt", "dirt", "dirt"), Map.of("dirt", 64)));
    }

    /** From the bottom of the mine the hole is near on the map only. Somebody on a lower terrace walks up to it. */
    @Test void notOutOfTheMine() {
        assertTrue(HoleChore.below(58, false, 69));
        assertFalse(HoleChore.below(58, true, 69));
        assertFalse(HoleChore.below(66, false, 69));
    }

    @Test void theSameReasonTwiceIsALongRest() {
        var hole = new Craters.Crater(new BlockPos(0, 69, 0), CraterPlan.Kind.FOUND, 0);
        hole.free(0, "footing");
        assertEquals(600, hole.retryAt);
        hole.free(1_000, "fill");
        assertEquals(1_000 + 1_200, hole.retryAt);
        hole.free(3_000, "fill");
        assertEquals(3_000 + 12_000, hole.retryAt);
        // Called away for a house: at once on offer for the next one.
        hole.free(20_000, null);
        assertEquals(20_100, hole.retryAt);
    }

    /** What a creeper tore open is tried as often as before. */
    @Test void aCraterOfACreeperDoesNotWaitLonger() {
        var crater = new Craters.Crater(new BlockPos(0, 69, 0), CraterPlan.Kind.BLAST, 0);
        crater.free(0, "footing");
        crater.free(0, "footing");
        assertEquals(1_200, crater.retryAt);
        assertFalse(crater.chore());
    }

    /** A fight or a stranger at the hole says nothing about the hole. */
    @Test void aReasonOutsideTheHoleDoesNotCount() {
        var hole = new Craters.Crater(new BlockPos(0, 69, 0), CraterPlan.Kind.DUG, 0);
        hole.free(0, "");
        hole.free(0, "");
        assertEquals(1_200, hole.retryAt);
    }
}
