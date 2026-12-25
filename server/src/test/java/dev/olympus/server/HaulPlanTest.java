package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HaulPlanTest {
    private static final int FREE = 27;

    @Test void oneBlockIsOneTripForOnePerson() {
        assertEquals(1, HaulPlan.travellers(Map.of("quartz", 4), 10));
        assertEquals(Map.of("quartz", 4), HaulPlan.next(Map.of("quartz", 4), List.of(), 10, FREE));
        assertTrue(HaulPlan.next(Map.of("quartz", 4), List.of(Map.of("quartz", 4)), 10, FREE).isEmpty());
    }

    @Test void twoHundredQuartzBlocksSendPartOfTheCrewAndCoverTheBill() {
        var need = Map.of("quartz", 800);
        assertEquals(5, HaulPlan.travellers(need, 10), "never more than half of the crew");
        assertEquals(2, HaulPlan.travellers(need, 4), "half of a small crew keeps building");
        assertEquals(1, HaulPlan.travellers(need, 1));
        var out = new ArrayList<Map<String, Integer>>();
        while (true) {
            var load = HaulPlan.next(need, out, 10, FREE);
            if (load.isEmpty()) break;
            assertTrue(HaulPlan.work(load) <= HaulPlan.WORK + HaulPlan.pace("quartz"), "a trip has to end: " + load);
            out.add(load);
        }
        assertEquals(5, out.size());
        assertEquals(5 * 37, out.stream().mapToInt(l -> l.get("quartz")).sum());
        // The first ones back leave again for what is still open.
        assertEquals(Map.of("quartz", 37), HaulPlan.next(Map.of("quartz", 700), out.subList(1, 5), 10, FREE));
    }

    @Test void aLoadFitsThePackAndKeepsEveryMaterialInIt() {
        var need = Map.of("netherrack", 4000, "quartz", 40, "nether_wart", 20);
        var load = HaulPlan.next(need, List.of(), 1, 14);
        assertTrue(HaulPlan.slots(load) <= 14 - HaulPlan.SPARE, load.toString());
        assertTrue(load.containsKey("quartz") && load.containsKey("nether_wart"), load.toString());
        // One slot is still a trip, for whatever is needed most.
        assertEquals(1, HaulPlan.slots(HaulPlan.next(need, List.of(), 1, 1)));
    }

    @Test void repeatedTripsFinishAnyBill() {
        var need = new HashMap<String, Integer>();
        for (var raw : List.of("quartz", "gold_nugget", "netherrack", "blackstone", "basalt", "magma_block", "soul_sand", "soul_soil", "glowstone_dust",
                "shroomlight", "crimson_stem", "warped_stem", "nether_wart_block", "warped_wart_block", "nether_wart")) need.put(raw, 300);
        int trips = 0;
        while (!need.isEmpty()) {
            var load = HaulPlan.next(need, List.of(), 6, FREE);
            assertFalse(load.isEmpty());
            for (var e : load.entrySet()) need.computeIfPresent(e.getKey(), (k, n) -> n > e.getValue() ? n - e.getValue() : null);
            assertTrue(++trips < 60, "still missing " + need);
        }
    }

    @Test void theRockAroundAVeinWearsThePickaxeMost() {
        assertEquals(1500, HaulPlan.uses(Map.of("quartz", 100)));
        assertEquals(64, HaulPlan.uses(Map.of("blackstone", 64, "crimson_stem", 64)));
        assertEquals(0, HaulPlan.uses(Map.of("glowstone_dust", 64)));
    }

    @Test void nobodyIsSentForWhatAWallMayBeMadeOf() {
        for (var raw : List.of("blackstone", "basalt", "glowstone_dust", "shroomlight", "magma_block", "soul_sand", "soul_soil", "netherrack",
                "crimson_stem", "warped_stem", "nether_wart_block", "warped_wart_block", "nether_wart")) {
            assertFalse(HaulPlan.fetched(raw, false), raw);
            assertTrue(HaulPlan.fetched(raw, true), raw);
            assertFalse(HaulPlan.fetched(raw), raw + " stays unless somebody turns it on");
        }
        for (boolean walls : new boolean[]{false, true}) {
            assertTrue(HaulPlan.fetched("quartz", walls));
            assertTrue(HaulPlan.fetched("gold_nugget", walls));
            assertFalse(HaulPlan.fetched("oak_log", walls));
        }
        System.setProperty(HaulPlan.WALLS, "true");
        try { assertTrue(HaulPlan.fetched("blackstone")); }
        finally { System.clearProperty(HaulPlan.WALLS); }
    }

    @Test void nothingMissingSendsNobody() {
        assertTrue(HaulPlan.next(Map.of(), List.of(), 10, FREE).isEmpty());
        assertTrue(HaulPlan.next(Map.of("quartz", 0), List.of(), 10, FREE).isEmpty());
    }
}
