package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DecisionTurnsTest {
    @Test void recurringStairOrDeliveryWorkLeavesRoomForOthers() {
        assertEquals(3, DecisionTurns.personal(15, Performance.BALANCED, false, false));
        assertEquals(2, DecisionTurns.personal(15, Performance.BALANCED, true, false));
        assertEquals(1, DecisionTurns.personal(15, Performance.BALANCED, true, true));
        assertEquals(1, DecisionTurns.personal(15, Performance.ECO, true, true));
    }

    @Test void scalesLocalStartsWhileRespectingServerPressure() {
        assertEquals(1, DecisionTurns.launches(3, Performance.BALANCED));
        assertEquals(2, DecisionTurns.launches(10, Performance.BALANCED));
        assertEquals(3, DecisionTurns.launches(15, Performance.BALANCED));
        assertEquals(3, DecisionTurns.launches(15, Performance.MAXIMUM));
        assertEquals(1, DecisionTurns.launches(15, Performance.ECO));
    }

    @Test void firstReturningWorkerCannotStarveTheEndOfTheRoster() {
        var roster = IntStream.range(0, Roster.SLOTS.size()).mapToObj(i -> new Agent("slot" + i, "Member" + i)).toList();
        var turns = new DecisionTurns();
        for (int i = 0; i < roster.size() * 2; i++) {
            Agent next = turns.order(roster,roster).getFirst();
            assertEquals(roster.get(i % roster.size()), next);
            turns.dispatched(next);
        }
        turns.dispatched(roster.get(5));
        var remaining = List.of(roster.get(0),roster.get(4),roster.get(8));
        assertEquals(List.of(roster.get(8),roster.get(0),roster.get(4)), turns.order(roster,remaining));
    }
}
