package dev.olympus.server;

import dev.olympus.server.StonePool.Pack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StonePoolTest {
    @Test void theOneWithTheMostGathersWhatTheOthersHave() {
        assertEquals(List.of("Atlas"), StonePool.gather(List.of(new Pack("Hermes", 3), new Pack("Atlas", 5), new Pack("Iris", 4)), 9, 0));
        assertEquals(List.of("Atlas"), StonePool.gather(List.of(new Pack("Hermes", 6), new Pack("Atlas", 6)), 9, 0), "One of the two, and always the same one");
    }

    /** Forty-five stones in nine packs are three furnaces at once, and not one after the other. */
    @Test void oneForEachFurnaceThatAllOfThemPayFor() {
        var packs = List.of(new Pack("A", 7), new Pack("B", 7), new Pack("C", 6), new Pack("D", 6), new Pack("E", 5), new Pack("F", 5), new Pack("G", 4), new Pack("H", 3), new Pack("I", 2));
        assertEquals(List.of("A", "B", "C"), StonePool.gather(packs, 9, 0));
        assertEquals(List.of("A", "B"), StonePool.gather(packs, 2, 0), "The house is worth two more");
        assertEquals(List.of("A", "B"), StonePool.gather(packs, 9, 12), "Three empty ones take four stones each");
        assertEquals(List.of(), StonePool.gather(packs, 0, 0));
        assertEquals(List.of(), StonePool.gather(packs, -2, 0));
    }

    @Test void tooFewStonesOrEnoughInOnePackMoveNobody() {
        assertEquals(List.of(), StonePool.gather(List.of(), 9, 0));
        assertEquals(List.of(), StonePool.gather(List.of(new Pack("Atlas", 7), new Pack("Hermes", 4)), 9, 0));
        assertEquals(List.of(), StonePool.gather(List.of(new Pack("Atlas", 8), new Pack("Hermes", 5)), 9, 0), "Atlas makes the furnace alone, and Hermes has the first load");
        assertEquals(List.of(), StonePool.gather(List.of(new Pack("Atlas", 0), new Pack("Hermes", 7)), 9, 0));
    }

    /** Somebody back from the pit makes furnaces out of one pack, and the few of the others are one more. */
    @Test void theOthersMakeOneBesideAFullPack() {
        assertEquals(List.of("Hermes"), StonePool.gather(List.of(new Pack("Atlas", 30), new Pack("Hermes", 6), new Pack("Iris", 6)), 9, 0));
        assertEquals(List.of(), StonePool.gather(List.of(new Pack("Atlas", 30), new Pack("Hermes", 6), new Pack("Iris", 6)), 2, 0));
        assertEquals(List.of(), StonePool.gather(List.of(new Pack("Atlas", 30), new Pack("Hermes", 6)), 9, 0), "Six are no furnace");
    }

    /** Each hand-over is one that {@link CrewStock#joins} allows, and it comes to an end. */
    @Test void oneAfterTheOtherUntilItIsAFurnace() {
        int mine = 5;
        var others = new java.util.ArrayList<>(List.of(2, 4, 3));
        int turns = 0;
        while (mine < SmeltPlan.ROCK) {
            int whole = StonePool.next(mine, others), had = mine;
            var donor = others.stream().filter(held -> CrewStock.joins(had, held, whole)).findFirst().orElseThrow();
            others.remove(donor);
            mine += donor;
            assertTrue(++turns <= 3);
        }
        assertEquals(2, others.getFirst(), "The largest pack first");
        assertEquals(0, StonePool.next(5, List.of()));
    }
}
