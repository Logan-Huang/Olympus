package dev.olympus.server;

import dev.olympus.server.SchematicBuild.TripOrder;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExpeditionRecallTest {
    @Test void peerPayingTheLastDirtCannotRecallTheSpruceScout() {
        var bill = new HashMap<>(Map.of("dirt", 1, "spruce_log", 98));
        assertEquals("spruce_log", TimberSearch.next(bill, item -> 0, List.of(), 3).item());
        assertEquals(TripOrder.CONTINUE, TripOrder.check(true, "dirt", bill, false));
        bill.put("dirt", 0);
        assertEquals(TripOrder.CONTINUE, TripOrder.check(true, "dirt", bill, false));
        assertEquals(TripOrder.CONTINUE, TripOrder.check(true, null, bill, false));
        assertEquals(TripOrder.RECALL, TripOrder.check(false, "dirt", bill, false));
    }

    @Test void stairsStillNeedTimberAfterTheLastPost() {
        var bill = Map.of("spruce_log", 0, "spruce_stairs", 4);
        assertEquals(new TimberSearch.Load("spruce_log", 2), TimberSearch.next(bill, item -> 0, List.of(), 3));
        assertEquals(TripOrder.CONTINUE, TripOrder.check(true, "spruce_log", bill, false));
        assertEquals(TripOrder.CONTINUE, TripOrder.check(false, "spruce_stairs", bill, false));
        assertEquals(TripOrder.RECALL, TripOrder.check(false, "spruce_log", bill, false));
    }

    @Test void recipeFetchFollowsTheFinishedItemAndRequiresAnExplicitBalance() {
        var bill = Map.of("sand", 8, "glass_pane", 0);
        assertEquals(TripOrder.RECALL, TripOrder.check(false, "glass_pane", bill, false));
        assertEquals(TripOrder.CONTINUE, TripOrder.check(false, "sand", bill, false));
        assertEquals(TripOrder.CONTINUE, TripOrder.check(false, "glass", bill, false));
        assertEquals(TripOrder.CONTINUE, TripOrder.check(false, null, bill, false));
    }

    @Test void finishedHouseReleasesBothAssignmentsIndependentlyOfTheLastItem() {
        var bill = Map.of("dirt", 0, "spruce_log", 0);
        assertEquals(TripOrder.FINISH, TripOrder.check(true, null, bill, true));
        assertEquals(TripOrder.FINISH, TripOrder.check(true, "dirt", bill, true));
        assertEquals(TripOrder.FINISH, TripOrder.check(false, "spruce_log", bill, true));
    }
}
