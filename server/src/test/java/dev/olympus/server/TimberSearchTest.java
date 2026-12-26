package dev.olympus.server;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TimberSearchTest {
    @Test void chooseAnotherSpeciesThatThisWorkerCanTake() {
        var bill = Map.of("spruce_log", 117, "mangrove_slab", 2);
        assertEquals(new TimberSearch.Load("mangrove_log", 1),
                TimberSearch.next(bill, s -> 0, List.of(), 6, 1, log -> !log.equals("spruce_log")));
        assertEquals(new TimberSearch.Load("spruce_log", 39),
                TimberSearch.next(bill, s -> 0, List.of("spruce_log"), 6, 1, log -> log.equals("spruce_log")));
        assertNull(TimberSearch.next(bill, s -> 0, List.of(), 6, 0, log -> false));
        assertNull(TimberSearch.next(bill, s -> s.equals("mangrove_planks") ? 3 : 0,
                List.of(), 6, 0, log -> log.equals("mangrove_log")));
    }

    @Test void localErrandsUseCrewSlotsWithoutCoveringAWholeSpecies() {
        var bill = Map.of("mangrove_slab", 2);
        assertEquals(new TimberSearch.Load("mangrove_log", 1),
                TimberSearch.next(bill, s -> 0, List.of(), 5, 1, log -> true));
        assertNull(TimberSearch.next(bill, s -> 0, List.of(), 5, 2, log -> true));
        assertNull(TimberSearch.next(bill, s -> 0, List.of("mangrove_log"), 5, 1, log -> true));
        assertNull(TimberSearch.next(bill, s -> 0, List.of(), 2, 0, log -> true));
    }

    @Test void wrenstepCoversBothWoodsBeforeRepeatingAndStopsAtTheShortfall() {
        var bill = Map.of("spruce_log", 149, "mangrove_slab", 2);
        var trips = new java.util.ArrayList<String>();
        var spruce = new TimberSearch.Load("spruce_log", 37);
        for (var expected : List.of(new TimberSearch.Load("spruce_log", 38),
                new TimberSearch.Load("mangrove_log", 1), spruce, spruce, spruce)) {
            var load = TimberSearch.next(bill, s -> 0, trips, 16, trips.size() + 2, log -> true);
            assertEquals(expected, load);
            trips.add(load.item());
        }
        assertNull(TimberSearch.next(bill, s -> 0, trips, 16, trips.size() + 2, log -> true));
    }

    @Test void spreadBulkAcrossTripsAndReplaceAPartialReturnFromActualStock() {
        var bill = Map.of("spruce_log", 117, "spruce_stairs", 52, "spruce_trapdoor", 14,
                "spruce_fence", 20, "spruce_door", 1, "spruce_planks", 1, "spruce_slab", 3);
        var stock = new java.util.HashMap<>(Map.of("spruce_log", 6, "spruce_slab", 6, "spruce_planks", 4));
        var out = new java.util.ArrayList<String>();
        int total = 0;
        for (int i = 0; i < 4; i++) {
            var load = TimberSearch.next(bill, id -> stock.getOrDefault(id, 0), out, 16);
            assertEquals("spruce_log", load.item());
            assertTrue(load.count() >= 37 && load.count() <= 38);
            total += load.count();
            out.add(load.item());
        }
        assertEquals(149, total);
        assertNull(TimberSearch.next(bill, id -> stock.getOrDefault(id, 0), out, 16));
        out.removeLast();
        stock.merge("spruce_log", 4, Integer::sum);
        assertEquals(36, TimberSearch.next(bill, id -> stock.getOrDefault(id, 0), out, 16).count());
        stock.merge("spruce_log", 145, Integer::sum);
        assertNull(TimberSearch.next(bill, id -> stock.getOrDefault(id, 0), List.of(), 16));
    }

    @Test void oneScoutPerMissingSpeciesBeforeSendingDuplicates() {
        var bill = Map.of("spruce_log", 117, "mangrove_slab", 2);
        assertEquals(new TimberSearch.Load("spruce_log", 39), TimberSearch.next(bill, s -> 0, List.of(), 4));
        assertEquals(new TimberSearch.Load("mangrove_log", 1),
                TimberSearch.next(bill, s -> 0, List.of("spruce_log"), 4));
        assertNull(TimberSearch.next(bill, s -> 0, List.of("spruce_log", "mangrove_log"), 4));
        assertEquals(new TimberSearch.Load("spruce_log", 39),
                TimberSearch.next(bill, s -> s.equals("mangrove_planks") ? 3 : 0, List.of("spruce_log"), 4));
    }

    @Test void distributeBulkOrdersWithoutAbandoningTheSite() {
        var bill = Map.of("spruce_log", 197, "spruce_stairs", 52);
        assertEquals(new TimberSearch.Load("spruce_log", 48), TimberSearch.next(bill, s -> 0,
                java.util.Collections.nCopies(3, "spruce_log"), 25));
        assertNull(TimberSearch.next(bill, s -> 0, java.util.Collections.nCopies(4, "spruce_log"), 25));
        assertNull(TimberSearch.next(bill, s -> 0, List.of("clay_ball"), 3));
    }

    @Test void rotateFreeBearingsAndDiscountCompletedParts() {
        var map = new ForageMap();
        assertEquals(0f, map.expeditionOffset("spruce_log"));
        for (int d = 0; d < 4; d++) map.departed("spruce_log", d);
        assertEquals(2, map.freeHeading("spruce_log", 1, 0b1011));
        assertNotEquals(0f, map.expeditionOffset("spruce_log"));
        assertEquals(0f, map.expeditionOffset("oak_log"));
        var bill = Map.of("spruce_log", 1, "spruce_stairs", 5, "spruce_slab", 2);
        var held = Map.of("spruce_stairs", 1, "spruce_slab", 2, "spruce_log", 1, "spruce_planks", 2);
        assertEquals(new TimberSearch.Load("spruce_log", 1),
                TimberSearch.next(bill, s -> held.getOrDefault(s, 0), List.of(), 8));
        assertNull(TimberSearch.next(bill, s -> bill.getOrDefault(s, 0), List.of(), 8));
    }

    @Test void exactSpeciesAndParts() {
        var bill = Map.of("mangrove_slab", 2, "spruce_door", 1);
        assertEquals(new TimberSearch.Load("mangrove_log", 1), TimberSearch.next(bill,
                s -> s.equals("spruce_planks") ? 6 : 0, List.of(), 6));
        assertNull(TimberSearch.next(bill, s -> s.endsWith("_log") ? 4 : 0, List.of(), 6));
        assertNull(TimberSearch.next(Map.of("oak_log", 1), s -> 0, List.of("oak_log"), 10));
    }
}
