package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;

class EarthColumnTest {
    private static final BiPredicate<String, Integer> ANY = (kind, count) -> true;

    private static List<String> steps(Map<String, Integer> pack, boolean lacksStone, int height, int existing, BiPredicate<String, Integer> down) {
        return EarthColumn.steps(EarthColumn.order(lacksStone), height, existing, kind -> pack.getOrDefault(kind, 0), down);
    }

    @Test void earthThatIsNotEnoughForAllOfItGoesInFirst() {
        assertEquals(List.of("dirt", "dirt", "dirt", "dirt", "cobbled_deepslate"), steps(Map.of("dirt", 4, "cobbled_deepslate", 30), false, 5, 0, ANY));
        assertEquals(List.of("dirt", "dirt"), steps(Map.of("dirt", 4, "cobblestone", 30), false, 2, 0, ANY));
    }

    @Test void cobblestoneComesBeforeDeepslateUnlessTheHouseLacksStone() {
        var pack = Map.of("cobblestone", 2, "cobbled_deepslate", 30);
        assertEquals(List.of("cobblestone", "cobblestone", "cobbled_deepslate"), steps(pack, false, 3, 0, ANY));
        assertEquals(List.of("cobbled_deepslate", "cobbled_deepslate", "cobbled_deepslate"), steps(pack, true, 3, 0, ANY));
        // With nothing else in the pack it still gets the builder up, as before.
        assertEquals(List.of("cobblestone", "cobblestone"), steps(Map.of("cobblestone", 9), true, 2, 0, ANY));
    }

    @Test void whatThePackHasNoMoreOfEndsTheColumn() {
        assertEquals(3, steps(Map.of("dirt", 1, "cobblestone", 2), false, 7, 0, ANY).size());
        assertEquals(List.of(), steps(Map.of("dirt", -3), false, 7, 0, ANY), "the house takes more earth than the pack has");
    }

    @Test void aWornPickaxeStopsTheRockAndNotTheEarth() {
        BiPredicate<String, Integer> four = (kind, count) -> kind.equals("dirt") || count <= 4;
        assertEquals(List.of("dirt", "dirt", "dirt", "dirt", "dirt", "cobblestone", "cobblestone", "cobblestone", "cobblestone"),
                steps(Map.of("dirt", 5, "cobblestone", 20, "cobbled_deepslate", 20), false, 9, 0, four).subList(0, 9));
        // Both kinds of rock come down with the same pickaxe.
        assertEquals(4, steps(Map.of("cobblestone", 3, "cobbled_deepslate", 20), false, 9, 0, four).size());
        // Three steps stand already.
        assertEquals(1, steps(Map.of("cobblestone", 20), false, 9, 3, four).size());
        assertEquals(5, steps(Map.of("dirt", 5), false, 5, 9, four).size());
    }
}
