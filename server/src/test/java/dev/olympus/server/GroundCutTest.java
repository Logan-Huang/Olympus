package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundCutTest {
    private static BlockPos at(int x, int y, int z) { return new BlockPos(x, y, z); }

    private static GroundCut plot(int crew, BlockPos... ground) { return cut(List.of(ground), crew); }

    private static GroundCut cut(java.util.Collection<BlockPos> ground, int crew) { return new GroundCut(ground, crew, 0, pos -> false, pos -> false); }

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
        assertEquals(8, cut(ground, 4).lowest());
        assertEquals(6, cut(ground, 12).lowest());
        assertEquals(5, cut(ground, 20).lowest());
        assertEquals(0, cut(ground, 100).lowest());
    }

    /** The bank at a lodge at order tick 2,400, 199 cells. Five were ordered and twenty had joined them. */
    @Test void aCrewOfTwentyFiveOpensMoreThanTheFirstFiveNeed() {
        int[] layers = {84, 65, 37, 5, 5, 1, 0, 0, 0, 2};
        var ground = new ArrayList<BlockPos>();
        for (int y = 0; y < layers.length; y++) for (int x = 0; x < layers[y]; x++) ground.add(at(x, y, 0));
        assertEquals(3, cut(ground, 5).lowest());
        var all = cut(ground, 25);
        assertEquals(2, all.lowest());
        assertEquals(50, ground.stream().filter(pos -> pos.getY() >= all.lowest()).count());
    }

    /** Site tick 2,400 of a lodge: 61 open cells, all of them rock at height one, and the sand of the lowest layer shut under it. */
    @Test void aLayerOfRockDoesNotKeepTheSandFromThoseWithoutAPickaxe() {
        var ground = new ArrayList<BlockPos>();
        for (int x = 0; x < 61; x++) ground.add(at(x, x < 5 ? 2 : 1, 0));
        for (int x = 0; x < 144; x++) ground.add(at(x, 0, 5));
        assertEquals(1, new GroundCut(ground, 25, 25, pos -> pos.getY() > 0, pos -> false).lowest());
        assertEquals(0, new GroundCut(ground, 25, 5, pos -> pos.getY() > 0, pos -> false).lowest());
    }

    @Test void theGroundUnderATreeDoesNotWaitForItsLeaves() {
        var leaf = at(1, 6, 0);
        var cut = new GroundCut(List.of(leaf, at(1, 0, 0)), 1, 0, pos -> false, leaf::equals);
        assertEquals(at(1, 0, 0), cut.next(at(1, 5, 0), pos -> false));
        assertEquals(leaf, cut.next(at(1, 5, 0), at(1, 0, 0)::equals));
    }

    /** Two trees with 300 leaves over a hillside, crew of four. The leaves had fallen by tick 5,000, the hill was shut, and everybody stood about. */
    @Test void leavesThatHaveFallenDoNotShutTheGroundBelow() {
        var ground = new ArrayList<BlockPos>();
        var leaves = new HashSet<BlockPos>();
        for (int x = 0; x < 9; x++) for (int y = 0; y < 5; y++) ground.add(at(x, y, 0));
        for (int x = 0; x < 9; x++) for (int y = 8; y < 13; y++) leaves.add(at(x, y, 0));
        ground.addAll(leaves);
        assertEquals(3, new GroundCut(ground, 4, 0, pos -> false, leaves::contains).lowest());
        // They have turned to air, and nobody can tell any more that this was a tree.
        assertEquals(11, new GroundCut(ground, 4, 0, pos -> false, pos -> false).lowest());
        GroundCut.fallen(ground, leaves::contains);
        assertEquals(45, ground.size());
        assertEquals(3, new GroundCut(ground, 4, 0, pos -> false, pos -> false).lowest());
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
            var cut = cut(ground, 1).next(here, pos -> left.contains(pos.above()));
            assertNotNull(cut);
            int top = ground.stream().mapToInt(BlockPos::getY).max().orElseThrow();
            assertTrue(cut.getY() >= top - 1, cut + " below " + top);
            ground.remove(cut);
            here = cut;
        }
    }
}
