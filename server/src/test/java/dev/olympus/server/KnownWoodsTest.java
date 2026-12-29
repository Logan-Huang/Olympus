package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class KnownWoodsTest {
    private final KnownWoods woods = new KnownWoods();

    private void look(String leaves, int chunkX, int chunkZ, int columns) {
        for (int i = 0; i < columns; i++) woods.seen(leaves, chunkX * 16 + (i & 15), 70, chunkZ * 16 + (i >> 4));
    }

    /** The chart has the leaves and people have seen of which tree they are, some of them twice and none of them all. */
    @Test void theLeavesOfAChunkAreSharedOut() {
        look("oak_leaves", 0, 0, 30);
        look("oak_leaves", 0, 0, 30);
        look("birch_leaves", 0, 0, 10);
        assertEquals(Map.of("oak", 30, "birch", 10), woods.logs(8, 8, 64, (x, z) -> x == 0 && z == 0 ? 160 : 99));
    }

    @Test void onlyWhatSomebodyHasSeenAroundTheSiteCounts() {
        look("oak_leaves", 1, 0, 5);
        look("birch_leaves", 6, 0, 5);
        look("birch_leaves", -40, -40, 5);
        assertEquals(Map.of("oak", 25), woods.logs(0, 0, 64, (x, z) -> 100));
        assertEquals(Map.of("birch", 25), woods.logs(-632, -632, 64, (x, z) -> 100));
    }

    /** A wood that has been felled is off the chart. Whoever saw it there has not forgotten it. */
    @Test void aFelledWoodIsGone() {
        look("oak_leaves", 0, 0, 40);
        assertEquals(Map.of(), woods.logs(0, 0, 64, (x, z) -> 0));
    }

    /** On seed 4 551 of 580 columns with leaves had snow on top. From below people see the lower leaves of a crown. */
    @Test void snowLiesOnACrownWhereSomebodyHasSeenLeaves() {
        woods.seen("spruce_leaves", -20, 70, 35);
        woods.seen("spruce_leaves", -20, 68, 35);
        assertTrue(woods.under(-20, 71, 35) && woods.under(-20, 76, 35));
        assertFalse(woods.under(-20, 77, 35), "a hill or a roof");
        assertFalse(woods.under(-20, 65, 35), "the tree is gone and the snow lies on the ground");
        assertFalse(woods.under(-21, 71, 35), "nobody has seen leaves there");
        assertFalse(new KnownWoods().under(0, -64, 0));
    }

    @Test void leavesWithoutWoodAreNoTree() {
        assertEquals("oak", KnownWoods.wood("oak_leaves"));
        assertEquals("dark_oak", KnownWoods.wood("dark_oak_leaves"));
        assertNull(KnownWoods.wood("azalea_leaves"));
        assertNull(KnownWoods.wood("oak_log"), "a beam in a house is no tree");
    }

    @Test void theChunkNobodyLooksAtIsForgottenFirst() {
        look("oak_leaves", 0, 0, 4);
        for (int i = 1; i <= KnownWoods.LIMIT; i++) {
            look("birch_leaves", i, 9, 1);
            if (i == KnownWoods.LIMIT / 2) look("oak_leaves", 0, 0, 1);
        }
        assertEquals(1, woods.logs(8, 8, 8, (x, z) -> 100).size());
        assertEquals(Map.of(), woods.logs(24, 152, 8, (x, z) -> 100));
    }
}
