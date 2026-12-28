package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LatePiecesTest {
    @Test void whateverComesOutOfAFurnaceCanBeLate() {
        for (var item : Set.of("stone_bricks", "stone", "glass", "terracotta", "bricks", "smooth_stone", "stone_brick_stairs")) assertTrue(LatePieces.burnt(item), item);
        for (var item : Set.of("spruce_planks", "cobblestone", "sandstone", "dirt")) assertFalse(LatePieces.burnt(item), item);
    }

    @Test void stonesFromTheFurnaceCountAsBricks() {
        assertEquals(0, LatePieces.held("stone_bricks", Map.of("cobblestone", 40)));
        assertEquals(11, LatePieces.held("stone_bricks", Map.of("stone", 9, "stone_bricks", 3)));
        assertEquals(5, LatePieces.held("glass", Map.of("glass", 5, "sand", 9)));
        assertEquals(7, LatePieces.held("spruce_planks", Map.of("spruce_planks", 7)));
    }

    private static final int[] ORDER = IntStream.range(0, 40).toArray();

    private static BitSet cells(int... cells) {
        var set = new BitSet();
        for (int cell : cells) set.set(cell);
        return set;
    }

    @Test void thePiecesAtHandGoUnderThePostsFirst() {
        var posts = Set.of(7, 21, 30);
        assertEquals(new BitSet(), LatePieces.next(ORDER, 0, 0, t -> true, posts::contains));
        assertEquals(cells(7, 21), LatePieces.next(ORDER, 0, 2, t -> true, posts::contains));
        assertEquals(cells(7, 21, 30, 0, 2), LatePieces.next(ORDER, 0, 5, t -> t != 1, posts::contains));
    }

    @Test void withAllPiecesThereEveryCellWaitsForItsOwn() {
        assertEquals(40, LatePieces.next(ORDER, 0, 64, t -> true, t -> false).cardinality());
        assertEquals(30, LatePieces.next(ORDER, 10, 64, t -> true, t -> false).cardinality());
    }

    @Test void onlyPartOfAHugePlanIsLookedThrough() {
        int[] looks = {0};
        LatePieces.next(IntStream.range(0, 100_000).toArray(), 0, 10, t -> { looks[0]++; return false; }, t -> false);
        assertEquals(2 * LatePieces.MOST, looks[0]);
    }

    @Test void whoeverHasABrickGoesToOneOfTheHighestColumns() {
        // Blocks that wait for each cell: the middle of the gable, a corner under a post, two rows and the sill of a window.
        int[] rows = {2, 19, 1_004, 7, 12};
        var cells = List.of(0, 1, 2, 3, 4);
        assertEquals(List.of(2, 1), LatePieces.highest(cells, t -> rows[t], 3, 2));
        assertEquals(List.of(2, 1, 4, 3), LatePieces.highest(cells, t -> rows[t], 3, 25));
        assertEquals(List.of(), LatePieces.highest(cells, t -> rows[t], 3, 0));
    }

    @Test void ofColumnsOfTheSameHeightTheFirstInTheOrderComesFirst() { assertEquals(List.of(5, 3), LatePieces.highest(List.of(5, 3, 9), t -> 8, 3, 2)); }
}
