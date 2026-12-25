package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CrownStepTest {
    private static final BlockPos ROOT = new BlockPos(-1, 94, 75);

    @Test void theLeafOverTheStepComesBeforeTheOneAtTheFeet() {
        // Seventeen of them stood here, one block below the trunk and two blocks north of it.
        assertEquals(List.of(new BlockPos(-1, 95, 73), new BlockPos(-1, 95, 74), new BlockPos(-1, 94, 74)), CrownStep.over(-0.5, 93, 73.5, ROOT));
    }

    @Test void aSlantingWayNeedsTheCellsBesideItToo() {
        var cells = CrownStep.over(-2.5, 93, 73.7, ROOT);
        assertEquals(new BlockPos(-3, 95, 73), cells.getFirst());
        assertTrue(cells.contains(new BlockPos(-2, 95, 74)), cells.toString());
        assertTrue(cells.size() <= 10, cells.toString());
        assertTrue(cells.stream().noneMatch(at -> at.getX() == ROOT.getX() && at.getZ() == ROOT.getZ()), "the trunk itself is no leaf: " + cells);
    }

    @Test void onlyOneStepAtATimeOnASteepBank() {
        assertTrue(CrownStep.over(-0.5, 90, 71.5, ROOT).stream().allMatch(at -> at.getY() <= 92));
    }

    @Test void nothingIsInTheWayOnLevelGround() {
        assertEquals(List.of(), CrownStep.over(-0.5, 94, 72.5, ROOT));
        // A farmland or a path is a little lower and still no step.
        assertEquals(List.of(), CrownStep.over(-0.5, 95, 72.5, ROOT));
    }
}
