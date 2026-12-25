package dev.olympus.server;

import static dev.olympus.server.ToolTurn.Has.NOTHING;
import static dev.olympus.server.ToolTurn.Has.TOOL;
import static dev.olympus.server.ToolTurn.Has.WOOD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ToolTurnTest {
    @Test
    void leavesTheStoneFaceToTheMateWithThePickaxe() {
        // The five at the cottage: two with a pickaxe, two with logs, one with nothing who asked first.
        assertFalse(ToolTurn.mine(NOTHING, List.of(TOOL, TOOL, WOOD, WOOD), false, 0));
        assertFalse(ToolTurn.mine(WOOD, List.of(TOOL, NOTHING), false, 0));
        assertTrue(ToolTurn.mine(TOOL, List.of(TOOL, WOOD), false, 0));
    }

    @Test
    void sendsWhoeverHasTheWoodBeforeAnybodyFellsATree() {
        assertFalse(ToolTurn.mine(NOTHING, List.of(NOTHING, WOOD), false, 0));
        assertTrue(ToolTurn.mine(WOOD, List.of(NOTHING, WOOD), false, 0));
        assertTrue(ToolTurn.mine(NOTHING, List.of(NOTHING), false, 0));
    }

    @Test
    void waitsForNobodyWhoDoesNotCome() {
        assertFalse(ToolTurn.mine(NOTHING, List.of(TOOL), false, ToolTurn.PATIENCE - 1));
        assertTrue(ToolTurn.mine(NOTHING, List.of(TOOL), false, ToolTurn.PATIENCE));
        assertTrue(ToolTurn.mine(WOOD, List.of(TOOL), true, ToolTurn.PATIENCE));
    }

    @Test
    void onlyOneSetsOutForATool() {
        assertFalse(ToolTurn.mine(NOTHING, List.of(), true, ToolTurn.PATIENCE));
        // Somebody who has got one meanwhile does not wait for the one on the way.
        assertTrue(ToolTurn.mine(TOOL, List.of(), true, 0));
        assertTrue(ToolTurn.mine(WOOD, List.of(NOTHING), true, 0));
    }

    @Test
    void theToolCountsBeforeTheWoodForOne() {
        assertEquals(TOOL, ToolTurn.has(true, true));
        assertEquals(WOOD, ToolTurn.has(false, true));
        assertEquals(NOTHING, ToolTurn.has(false, false));
    }
}
