package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BeachDigTest {
    @Test void digsOneLayerAfterTheOtherAndNeverItsOwnGround() {
        var feet = new BlockPos(3, 63, -2);
        var cells = BeachDig.cells(feet);
        assertEquals(48 * BeachDig.LAYERS, cells.size());
        assertEquals(cells.size(), new HashSet<>(cells).size());
        assertTrue(cells.subList(0, 48).stream().allMatch(at -> at.getY() == 62), "the ground around first");
        assertTrue(cells.subList(48, 96).stream().allMatch(at -> at.getY() == 61));
        assertEquals(1, cells.getFirst().distManhattan(feet.below()));
        assertFalse(cells.stream().anyMatch(at -> at.getX() == 3 && at.getZ() == -2), "the pillar stays");
    }
}
