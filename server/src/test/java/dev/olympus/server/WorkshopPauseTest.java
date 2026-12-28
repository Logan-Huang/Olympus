package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopPauseTest {
    private final WorkshopPause pause = new WorkshopPause();
    private final WorkshopPause.Key oven = new WorkshopPause.Key(new UUID(0, 1), true);

    @Test void pausesGrowToACap() {
        int now = 100;
        for (int expected : new int[]{200, 400, 800, 1600, 3200, 3200, 3200}) {
            assertEquals(expected, pause.refused(oven, now, 0, 0));
            assertTrue(pause.waiting(oven, now));
            assertTrue(pause.waiting(oven, now + expected - 1));
            assertFalse(pause.waiting(oven, now + expected));
            now += expected;
        }
    }

    @Test void refusalsInAnHourAreFew() {
        int tries = 0;
        for (int now = 0; now < 72_000; now++) if (!pause.waiting(oven, now)) {
            pause.refused(oven, now, 0, 0);
            tries++;
        }
        assertTrue(tries <= 27, "tries=" + tries);
    }

    @Test void aBenchOutOfReachIsNoneForAWhile() {
        var bot = new UUID(0, 1);
        pause.missed(bot, 146, 63, 213, 100);
        assertTrue(pause.beyond(bot, 146, 63, 213, 100 + WorkshopPause.BEYOND - 1));
        assertFalse(pause.beyond(bot, 146, 63, 213, 100 + WorkshopPause.BEYOND));
        assertFalse(pause.beyond(bot, 172, 65, 218, 101), "another one");
        assertFalse(pause.beyond(new UUID(0, 2), 146, 63, 213, 101), "somebody else");
        assertFalse(pause.beyond(bot, 146, 63, 213, 5), "a new server");
    }

    @Test void nobodyLooksAlongTheSameYardAllTheTime() {
        var bot = new UUID(0, 1);
        assertFalse(pause.rimless(bot, 100));
        pause.bare(bot, 100);
        assertTrue(pause.rimless(bot, 100 + WorkshopPause.BARE - 1));
        assertFalse(pause.rimless(bot, 100 + WorkshopPause.BARE));
        assertFalse(pause.rimless(new UUID(0, 2), 101));
        assertFalse(pause.rimless(bot, 5), "a new server");
    }

    @Test void newGroundEndsThePause() {
        pause.refused(oven, 100, 145, 181);
        pause.at(oven, 150, 190);
        assertTrue(pause.waiting(oven, 150));
        pause.at(oven, 150, 197);
        assertFalse(pause.waiting(oven, 150));
        assertTrue(pause.travel(oven, 150));
    }

    @Test void tripsWithoutAStationEndInAPause() {
        for (int i = 0; i < WorkshopPause.TRIPS; i++) assertTrue(pause.travel(oven, i));
        assertFalse(pause.travel(oven, 3));
        assertEquals(WorkshopPause.FIRST, pause.refused(oven, 3, 0, 0));
        assertFalse(pause.travel(oven, 4));
        assertTrue(pause.travel(oven, 3 + WorkshopPause.FIRST));
    }

    @Test void theFirstRefusalIsFreeUntilAStationStands() {
        assertFalse(pause.again(oven));
        assertTrue(pause.again(oven));
        assertTrue(pause.again(oven));
        assertFalse(pause.waiting(oven, 0));
        assertTrue(pause.travel(oven, 0));
        pause.cleared(oven);
        assertFalse(pause.again(oven));
    }

    @Test void aStationStartsAfreshAndNobodyElseWaits() {
        pause.refused(oven, 0, 0, 0);
        pause.refused(oven, 200, 0, 0);
        assertFalse(pause.waiting(new WorkshopPause.Key(new UUID(0, 1), false), 201));
        assertFalse(pause.waiting(new WorkshopPause.Key(new UUID(0, 2), true), 201));
        pause.cleared(oven);
        assertFalse(pause.waiting(oven, 201));
        assertEquals(WorkshopPause.FIRST, pause.refused(oven, 201, 0, 0));
    }

    @Test void aRefusalCountsForTheGroundAroundIt() {
        assertFalse(pause.here(oven, 0, 0));
        pause.refused(oven, 0, 10, -20);
        assertTrue(pause.here(oven, 10 + WorkshopPause.AROUND, -20 - WorkshopPause.AROUND));
        assertFalse(pause.here(oven, 10 + WorkshopPause.AROUND + 1, -20));
        assertFalse(pause.here(oven, 0, 0));
    }

    @Test void aNewServerCountsFromZero() {
        pause.refused(oven, 50_000, 0, 0);
        assertFalse(pause.waiting(oven, 10));
    }
}
