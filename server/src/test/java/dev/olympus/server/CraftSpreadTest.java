package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CraftSpreadTest {
    private static final List<String> STAIRS = List.of("oak_planks", "", "", "oak_planks", "oak_planks", "", "oak_planks", "oak_planks", "oak_planks");
    private static final List<String> FENCE = List.of("oak_planks", "stick", "oak_planks", "oak_planks", "stick", "oak_planks");

    private static CraftSpread of(List<String> inputs, int yield, int wanted, List<Stack> pack) {
        return CraftSpread.of(inputs, yield, wanted, pack, false);
    }

    @Test void aFullPackSpendsWholeStacksOnly() {
        var stone = List.of("stone", "stone", "stone", "stone");
        var pack = List.of(new Stack("stone", 62), new Stack("stone", 64), new Stack("stone", 32));
        assertEquals(1, CraftSpread.of(stone, 4, 16, pack, true).lays().getFirst().from());
        assertEquals(2, CraftSpread.of(stone, 4, 10, pack, true).lays().getFirst().from());
        assertNull(CraftSpread.of(stone, 4, 6, pack, true));
        assertNotNull(CraftSpread.of(stone, 4, 6, pack, false));
    }

    @Test void aStackOfBoardsGoesOverTheWholeGridInOneDrag() {
        var spread = of(STAIRS, 4, 10, List.of(new Stack("dirt", 3), new Stack("oak_planks", 64)));
        assertEquals(List.of(new CraftSpread.Lay(1, List.of(0, 3, 4, 6, 7, 8), 10)), spread.lays());
        assertEquals(10, spread.runs());
        assertTrue(spread.all());
    }

    @Test void neverMakesMoreThanAskedOrThanOneStackHolds() {
        var boards = List.of(new Stack("oak_planks", 64));
        var few = of(STAIRS, 4, 3, boards);
        assertEquals(3, few.runs());
        assertFalse(few.all());
        assertEquals(16, of(List.of("oak_log"), 4, 60, List.of(new Stack("oak_log", 64))).runs());
        assertEquals(10, of(List.of("oak_planks", "oak_planks", "oak_planks"), 6, 16, boards).runs());
    }

    @Test void theScarcerIngredientSetsTheNumberOfRuns() {
        var spread = of(FENCE, 3, 8, List.of(new Stack("oak_planks", 40), new Stack("stick", 9)));
        assertEquals(4, spread.runs());
        assertTrue(spread.all());
        assertEquals(2, spread.lays().size());
        assertEquals(List.of(1, 4), spread.lays().get(1).cells());
    }

    @Test void usesTheSmallestStackThatIsEnough() {
        var pack = List.of(new Stack("oak_log", 64), new Stack("oak_log", 8), new Stack("oak_log", 3));
        assertEquals(1, of(List.of("oak_log"), 4, 8, pack).lays().getFirst().from());
        assertEquals(0, of(List.of("oak_log"), 4, 16, pack).lays().getFirst().from());
    }

    @Test void singleRunsScatteredPiecesAndBucketsGoInOneByOne() {
        assertNull(of(STAIRS, 4, 1, List.of(new Stack("oak_planks", 64))));
        assertNull(of(STAIRS, 4, 4, List.of(new Stack("oak_planks", 5), new Stack("oak_planks", 5), new Stack("oak_planks", 5))));
        assertNull(of(STAIRS, 4, 4, List.of(new Stack("reserved:minecraft:oak_planks", 64))));
        assertNull(of(List.of("milk_bucket", "sugar"), 1, 4, List.of(new Stack("milk_bucket", 16), new Stack("sugar", 16))));
        assertNull(of(List.of("", ""), 1, 4, List.of(new Stack("sugar", 16))));
    }
}
