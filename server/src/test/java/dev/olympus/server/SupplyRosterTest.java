package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.UUID;

import static dev.olympus.server.SupplyRoster.Duty.*;
import static org.junit.jupiter.api.Assertions.*;

class SupplyRosterTest {
    private static final SupplyRoster.Needs EMPTY = new SupplyRoster.Needs(25, 0, 0, 0, 0, 0, false);

    @Test void emptyTownReservesOtherHandsForFoodAndSightings() {
        var board = new SupplyRoster();
        for (int i = 1; i <= 25; i++) {
            var worker = new Agent("bot" + i, "bot" + i);
            for (var duty : new SupplyRoster.Duty[]{TIMBER, FOOD, SURVEY, STONE, STOCK}) {
                if (!board.open(EMPTY, duty)) continue;
                board.start(worker, worker.id(), duty);
                break;
            }
        }
        assertEquals(4, board.count(TIMBER));
        assertEquals(5, board.count(FOOD));
        assertEquals(3, board.count(SURVEY));
        assertEquals(3, board.count(STONE));
        assertEquals(2, board.count(STOCK));
        assertEquals(13, board.supporting());
    }

    @Test void fullReservesAndActiveHouseScoutsReduceSearches() {
        assertEquals(2, new SupplyRoster.Needs(25, 0, 0, 0, 0, 2, false).limit(TIMBER));
        assertEquals(2, new SupplyRoster.Needs(25, 200, 0, 0, 0, 0, false).limit(TIMBER));
        assertEquals(2, new SupplyRoster.Needs(25, 0, 0, 9, 0, 0, false).limit(TIMBER));
        var stocked = new SupplyRoster.Needs(25, 300, 50, 0, 100, 3, false);
        assertEquals(1, stocked.limit(TIMBER));
        assertEquals(0, stocked.limit(FOOD));
        assertEquals(0, stocked.limit(STONE));
        assertEquals(3, new SupplyRoster.Needs(3, 0, 0, 0, 0, 0, false).limit(TIMBER));
        for (int joining = 1; joining <= 25; joining++)
            assertTrue(new SupplyRoster.Needs(joining, 0, 0, 0, 0, 0, false).limit(TIMBER) <= 4);
    }

    @Test void sandstoneSurveyLeavesTwoOpeningsUntilTheCrewSendsItsOwnScouts() {
        for (int scouts = 0; scouts <= 3; scouts++)
            assertEquals(Math.max(0, 2 - scouts), new SupplyRoster.Needs(25, 0, 0, 0, 0, scouts, true).limit(TIMBER));
    }

    @Test void releaseOnlyTheOwningJobAfterAReplacementOrCancel() {
        var worker = new Agent("Atlas", "bot1");
        var board = new SupplyRoster();
        UUID first = UUID.randomUUID(), replacement = UUID.randomUUID();
        board.start(worker, first, TIMBER);
        board.start(worker, replacement, FOOD);
        board.finish(worker, first);
        assertEquals(0, board.count(TIMBER));
        assertEquals(1, board.supporting());
        board.finish(worker, replacement);
        assertEquals(0, board.supporting());
    }

    @Test void staggerCostlyFallbackSearchesAndRotateResidents() {
        var first = new Agent("Atlas", "bot1");
        var next = new Agent("Athena", "bot2");
        var board = new SupplyRoster();
        assertTrue(board.check(first, 100));
        assertFalse(board.check(next, 100));
        assertTrue(board.check(next, 101));
        assertFalse(board.check(first, 199));
        assertTrue(board.check(first, 200));
    }
}
