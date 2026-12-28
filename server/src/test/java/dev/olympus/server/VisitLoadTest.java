package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisitLoadTest {
    private static final int PLACES = 36;

    private record Grab(String item, int count) {}

    private static Grab grab(String item, int count) { return new Grab(item, count); }

    /** Goes from box to box in this order until the visit ends, and returns what is in the pack then. */
    private static Map<String, Integer> visit(Map<String, Integer> pack, List<Grab> boxes) {
        var held = new LinkedHashMap<>(pack);
        var load = new VisitLoad(PLACES - places(held));
        for (var grab : boxes) {
            if (load.full(PLACES - places(held))) break;
            held.merge(grab.item(), grab.count(), Integer::sum);
            load.grabbed();
        }
        return held;
    }

    private static int places(Map<String, Integer> pack) { return pack.values().stream().mapToInt(count -> Math.ceilDiv(count, 64)).sum(); }

    /** The boxes in the order of s09-dealold2, and the stairs in the last one. */
    @Test void theStairsInTheLastBoxComeAlong() {
        var boxes = List.of(grab("glass", 40), grab("stone_bricks", 24), grab("glass", 24), grab("stone_bricks", 40), grab("crafting_table", 1), grab("oak_log", 64), grab("chest", 4),
                grab("oak_planks", 22), grab("oak_planks", 64), grab("furnace", 2), grab("oak_stairs", 36));
        var brought = visit(Map.of(), boxes);
        assertEquals(36, brought.get("oak_stairs"), brought.toString());
        assertEquals(2, brought.get("furnace"));
        assertEquals(9, places(brought), "a stack of bricks out of two half boxes is one place");
    }

    @Test void nineKindsFitInOneVisitAndNoTenth() {
        var kinds = List.of(grab("a", 64), grab("b", 64), grab("c", 1), grab("d", 64), grab("e", 3), grab("f", 64), grab("g", 64), grab("h", 8), grab("i", 36), grab("j", 64));
        assertEquals(9, visit(Map.of(), kinds).size());
        assertEquals(9 + 3, places(visit(Map.of("dirt", 192), kinds)), "what was in the pack before does not count");
    }

    @Test void aFullPackEndsIt() {
        var brought = visit(Map.of("cobblestone", 29 * 64), List.of(grab("a", 64), grab("b", 64), grab("c", 64), grab("d", 64), grab("e", 64)));
        assertEquals(PLACES - HouseTrip.SPARE, places(brought), "some places stay empty for what is picked up on the way");
    }

    /** Crumbs of one kind in many boxes. */
    @Test void nobodyStandsThereForAMinute() {
        var crumbs = java.util.Collections.nCopies(60, grab("oak_planks", 1));
        assertEquals(VisitLoad.GRABS, visit(Map.of(), crumbs).get("oak_planks"));
        assertTrue(VisitLoad.GRABS * 14 < 300, "at 14 ticks for each");
    }
}
