package dev.olympus.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WaysideCommitmentTest {
    private static final String CLAY = "clay_ball";

    private static Wayside trip() {
        return new Wayside(null, List.of(new WayWant(CLAY, 8), new WayWant("poppy", 1)), null, null);
    }

    private static Wayside.Stop bank(Wayside trip, int index, int held) {
        return trip.stop(CLAY, new OutcropSight.Find(new BlockPos(24 * index, 61, 0), null, null), held);
    }

    private static void settle(Wayside trip, Wayside.Stop stop, int picked) {
        trip.left(stop, picked, stop.find().pos().above(2));
    }

    private static void miss(Wayside trip, int n) {
        for (int i = 0; i < n; i++) settle(trip, bank(trip, i, 0), 0);
    }

    private static Map<String, Integer> covered(Wayside trip, int clay, boolean searching) {
        var pack = clay > 0 ? Map.of(CLAY, clay) : Map.<String, Integer>of();
        var held = new HashMap<>(pack);
        trip.reserve(held, pack, searching);
        return held;
    }

    @Test void lastStopReservesOnlyItsOwnUnpaidPickupUntilSettlement() {
        var trip = trip();
        miss(trip, 7);
        assertEquals(Map.of(CLAY, 8, "poppy", 1), covered(trip, 0, true));
        var stop = bank(trip, 7, 0);
        assertEquals(Map.of(CLAY, 8), covered(trip, 0, true));
        assertEquals(Map.of(CLAY, 8), covered(trip, 4, true));
        settle(trip, stop, 4);
        assertEquals(Map.of(CLAY, 4), covered(trip, 4, true));
    }

    @Test void eightEmptyStopsReleaseTheWholePromiseIncludingOtherMaterials() {
        var trip = trip();
        miss(trip, 8);
        assertEquals(Map.of(), covered(trip, 0, true));
    }

    @Test void partialPickupCountsOnceAndTheLastEmptyStopReleasesTheRemainder() {
        var trip = trip();
        miss(trip, 6);
        var seventh = bank(trip, 6, 0);
        settle(trip, seventh, 4);
        assertEquals(8, covered(trip, 4, true).get(CLAY));
        var last = bank(trip, 7, 4);
        assertEquals(4, last.count());
        assertEquals(Map.of(CLAY, 8), covered(trip, 4, true));
        settle(trip, last, 0);
        assertEquals(Map.of(CLAY, 4), covered(trip, 4, true));
    }

    @Test void aPaidBatchDoesNotCoverAnotherBatchOrSpendPreexistingStockTwice() {
        var trip = trip();
        var first = bank(trip, 0, 2);
        assertEquals(10, covered(trip, 6, true).get(CLAY));
        assertEquals(10, covered(trip, 10, true).get(CLAY));
        settle(trip, first, 8);
        assertEquals(Map.of(CLAY, 10, "poppy", 1), covered(trip, 10, true));
    }

    @Test void recallReleasesFutureStopsButKeepsACutInProgress() {
        var trip = trip();
        var first = bank(trip, 0, 0);
        assertEquals(Map.of(CLAY, 8), covered(trip, 4, false));
        settle(trip, first, 4);
        assertEquals(Map.of(CLAY, 4), covered(trip, 4, false));
        assertEquals(Map.of(CLAY, 8, "poppy", 1), covered(trip, 4, true));
    }
}
