package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class ShallowCutTest {
    private final Set<Cell> dug = new HashSet<>();

    private boolean open(Cell pos) { return pos.y() >= 0 || dug.contains(pos); }
    private boolean may(int x, int y, int z) {
        return ShallowCut.leavesAWayOut(new Cell(x, y, z), this::open, pos -> !open(pos));
    }

    @Test
    void theTopLayerMayGoButNotASecondOneBelowIt() {
        assertTrue(may(0, -1, 0));
        dug.add(new Cell(0, -1, 0));
        assertFalse(may(0, -2, 0), "Two deep with straight walls");
        dug.add(new Cell(1, -1, 0));
        assertTrue(may(0, -2, 0), "The block next door is a step now");
        dug.add(new Cell(0, -2, 0));
        assertFalse(may(1, -2, 0) && may(0, -3, 0), "The step itself stays");
    }
}
