package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundCutTest {
    private static BlockPos at(int x, int y, int z) { return new BlockPos(x, y, z); }

    private static GroundCut plot(int crew, BlockPos... ground) { return new GroundCut(List.of(ground), crew, pos -> false); }

    /** The list is in the order in which the crew saw the ground. A high cell at its front must not hide the near ones. */
    @Test void theOrderInWhichTheGroundWasSeenDoesNotMatter() {
        assertEquals(at(1, 4, 0), plot(1, at(20, 5, 0), at(18, 0, 0), at(1, 4, 0)).next(at(0, 0, 0), pos -> false));
    }

    /** And neither must a low one: the crew would dig a pit where it saw the ground first. */
    @Test void aLowCellSeenFirstIsNotTheHighestLayer() {
        assertEquals(at(9, 5, 0), plot(1, at(11, 0, 0), at(9, 5, 0), at(4, 4, 0), at(12, 5, 0)).next(at(12, 0, 0), pos -> pos.equals(at(12, 5, 0))));
    }

    @Test void thereIsWorkForEverybody() {
        var ground = new ArrayList<BlockPos>();
        for (int y = 0; y < 10; y++) for (int x = 0; x < 3 * (10 - y); x++) ground.add(at(x, y, 0));
        // Three cells in the highest layer, six in the next one, nine in the third.
        assertEquals(8, new GroundCut(ground, 4, pos -> false).lowest());
        assertEquals(6, new GroundCut(ground, 12, pos -> false).lowest());
        assertEquals(5, new GroundCut(ground, 20, pos -> false).lowest());
        assertEquals(0, new GroundCut(ground, 100, pos -> false).lowest());
    }

    @Test void theGroundUnderATreeDoesNotWaitForItsLeaves() {
        var leaf = at(1, 6, 0);
        var cut = new GroundCut(List.of(leaf, at(1, 0, 0)), 1, leaf::equals);
        assertEquals(at(1, 0, 0), cut.next(at(1, 5, 0), pos -> false));
        assertEquals(leaf, cut.next(at(1, 5, 0), at(1, 0, 0)::equals));
    }

    @Test void nothingLeftIsNoWork() {
        assertNull(plot(1).next(at(0, 0, 0), pos -> false));
        assertNull(plot(1, at(1, 0, 0)).next(at(0, 0, 0), pos -> true));
    }

    /** A hillside of ten layers, seen in any order. Every cell goes, and nothing is ever dug out under something else. */
    @Test void aHillsideGoesDownLayerByLayer() {
        var ground = new ArrayList<BlockPos>();
        for (int x = 0; x < 12; x++) for (int z = 0; z < 6; z++) for (int y = 0; y < Math.min(10, x); y++) ground.add(at(x, y, z));
        Collections.shuffle(ground, new Random(7));
        var here = at(-1, 0, 0);
        while (!ground.isEmpty()) {
            var left = new HashSet<>(ground);
            // Whoever cannot get at a covered cell takes the one on top.
            var cut = new GroundCut(ground, 1, pos -> false).next(here, pos -> left.contains(pos.above()));
            assertNotNull(cut);
            int top = ground.stream().mapToInt(BlockPos::getY).max().orElseThrow();
            assertTrue(cut.getY() >= top - 1, cut + " below " + top);
            ground.remove(cut);
            here = cut;
        }
    }
}
