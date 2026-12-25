package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GivenUpTreesTest {
    private static final BlockPos TREE = new BlockPos(6, 94, 71);
    private static final UUID ATLAS = new UUID(0, 1), ATHENA = new UUID(0, 2), IRIS = new UUID(0, 3);
    private final GivenUpTrees trees = new GivenUpTrees();

    @Test void everyoneHearsHowManyGaveATreeUp() {
        assertEquals(0, trees.times(TREE, 100));
        trees.add(TREE, 100, ATLAS);
        assertEquals(1, trees.times(TREE, 101));
        // The next one came from above and saw another log of the same trunk.
        trees.add(TREE.offset(0, 1, 0), 300, ATHENA);
        assertEquals(2, trees.times(TREE, 301));
        assertEquals(0, trees.times(TREE.offset(4, 1, 1), 301), "the tree beside it is another one");
    }

    @Test void oneFailureClosesItForThatResidentAndTwoForEveryone() {
        trees.add(TREE, 100, ATLAS);
        assertTrue(trees.closed(TREE, 101, ATLAS));
        assertFalse(trees.closed(TREE, 101, IRIS));
        // The same one failing again says nothing new to the others.
        trees.add(TREE, 200, ATLAS);
        assertFalse(trees.closed(TREE, 201, IRIS));
        trees.add(TREE, 300, ATHENA);
        assertTrue(trees.closed(TREE, 301, IRIS));
    }

    @Test void aPlaceNobodyCouldGetToStandsForTheWoodAroundIt() {
        trees.add(TREE, 100, ATLAS);
        var neighbour = TREE.offset(-20, 3, 24);
        assertFalse(trees.closed(neighbour, 101, ATLAS));
        assertTrue(trees.closed(neighbour, 101, ATLAS, 24));
        assertFalse(trees.closed(neighbour, 101, IRIS, 24));
        // Two residents who failed at two places of the same wood are two who say so.
        trees.add(TREE.offset(10, 0, 0), 102, ATHENA);
        assertTrue(trees.closed(TREE.offset(5, 0, 5), 103, IRIS, 24));
        assertFalse(trees.closed(TREE.offset(5, 0, 5), 103, IRIS));
        assertFalse(trees.closed(TREE.offset(0, 0, 25), 103, ATLAS, 24));
    }

    @Test void aLookRoundCountsForEverybodyBesideIt() {
        trees.add(TREE, 100, ATLAS);
        assertTrue(trees.noted(TREE.offset(24, 0, -24), 101, 24));
        assertFalse(trees.noted(TREE.offset(25, 0, 0), 101, 24));
        assertFalse(trees.noted(TREE, 100 + GivenUpTrees.LASTING, 24));
    }

    @Test void aNoteFadesAndCountsFromTheBeginningAgain() {
        trees.add(TREE, 100, ATLAS);
        trees.add(TREE, 200, ATHENA);
        assertTrue(trees.closed(TREE, 200 + GivenUpTrees.LASTING - 1, IRIS));
        assertFalse(trees.closed(TREE, 200 + GivenUpTrees.LASTING, ATLAS));
        trees.add(TREE, 200 + GivenUpTrees.LASTING, IRIS);
        assertEquals(1, trees.times(TREE, 201 + GivenUpTrees.LASTING));
    }

    @Test void aNoteAboutAPlaceOutlastsTheNextTrip() {
        var places = new GivenUpTrees(12_000);
        places.add(TREE, 100, ATLAS);
        assertTrue(places.closed(TREE, 12_099, ATLAS, 24));
        assertFalse(places.closed(TREE, 12_100, ATLAS, 24));
    }

    @Test void whoeverArrivesOpensTheWoodForEveryone() {
        trees.add(TREE, 100, ATLAS);
        trees.add(TREE.offset(8, 0, 8), 101, ATHENA);
        var far = TREE.offset(60, 0, 0);
        trees.add(far, 102, ATLAS);
        trees.cut(TREE.offset(20, 0, 16), 24);
        for (var who : new UUID[]{ATLAS, ATHENA, IRIS}) assertFalse(trees.closed(TREE, 103, who, 24));
        assertTrue(trees.closed(far, 103, ATLAS, 24), "another wood");
    }

    @Test void theFirstCutTakesTheNoteAway() {
        trees.add(TREE, 100, ATLAS);
        trees.add(TREE, 101, ATHENA);
        trees.cut(TREE.above());
        assertFalse(trees.closed(TREE, 102, ATLAS));
    }

    @Test void theOldestNoteMakesRoom() {
        for (int i = 0; i <= GivenUpTrees.MAX; i++) trees.add(TREE.offset(i * 5, 0, 0), 100, ATLAS);
        assertEquals(0, trees.times(TREE, 101));
        assertEquals(1, trees.times(TREE.offset(5, 0, 0), 101));
        // One more try at a tree that is already in the note costs no other one its place.
        trees.add(TREE.offset(10, 0, 0), 102, ATHENA);
        assertEquals(1, trees.times(TREE.offset(5, 0, 0), 103));
    }
}
