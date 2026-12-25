package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeamTest {
    @Test void looksAtTheNearestCellsFirstAndNeverBelowTheFloor() {
        var last = new BlockPos(3, 10, -2);
        var cells = Seam.round(last, 9);
        assertEquals(26, cells.size());
        assertEquals(26, new HashSet<>(cells).size());
        assertFalse(cells.contains(last));
        assertEquals(1, cells.getFirst().distManhattan(last));
        assertTrue(cells.subList(17, 26).stream().allMatch(at -> at.getY() == 9), "the own floor comes last");
        assertEquals(17, Seam.round(last, 10).size());
    }

    @Test void aBedOnTheFloorIsDugSidewaysOnly() {
        var cells = Seam.round(new BlockPos(0, 9, 0), 9);
        assertTrue(cells.stream().allMatch(at -> at.getY() >= 9));
        assertEquals(17, cells.size());
    }
}
