package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayFirstTest {
    /** The lodge of seed 1 at order tick 2,000: 30 places for boards, 2 for logs, 18 for bricks, and logs in the packs. */
    private static final Map<String, Integer> LODGE = Map.of("oak_planks", 30, "oak_log", 2, "stone_bricks", 18);

    private static boolean wood(String item) { return item.startsWith("oak_"); }

    @Test void whoeverHasWoodLaysTheFreeFloorBeforeDiggingOn() {
        assertTrue(LayFirst.goes(LODGE, LayFirstTest::wood, 0));
        assertTrue(LayFirst.goes(LODGE, LayFirstTest::wood, 1));
    }

    @Test void theOthersStayAtTheGround() {
        assertFalse(LayFirst.goes(LODGE, LayFirstTest::wood, 2), "32 places for three");
        assertFalse(LayFirst.goes(LODGE, item -> false, 0), "nothing in the pack for it");
    }

    @Test void nobodyWalksAcrossThePlotForAHandful() {
        assertFalse(LayFirst.goes(Map.of("oak_planks", 11), LayFirstTest::wood, 0));
        assertFalse(LayFirst.goes(Map.of(), item -> true, 0));
    }

    /** Whoever digs has earth in the pack, and would lay the lawn instead of clearing the house. */
    @Test void theLawnAndTheFlowersWait() {
        assertFalse(LayFirst.counts("dirt"));
        assertFalse(LayFirst.counts("grass_block"));
        assertFalse(LayFirst.counts("white_carpet"));
        assertTrue(LayFirst.counts("oak_planks"));
        assertTrue(LayFirst.counts("stone_bricks"));
    }
}
