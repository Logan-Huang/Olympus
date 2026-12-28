package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class NearestHandTest {
    @Test void onlySomebodyClearlyNearerGetsIt() {
        assertEquals(1, NearestHand.of(25, new double[]{12, 9, Double.NaN, 11}));
        assertEquals(-1, NearestHand.of(16, new double[]{9, 10}));
        assertEquals(0, NearestHand.of(17, new double[]{9, 10}));
        assertEquals(-1, NearestHand.of(25, new double[]{Double.NaN}));
        // No way known for the one who asks. Then the search for one decides and not a distance.
        assertEquals(-1, NearestHand.of(Double.NaN, new double[]{3}));
    }

    @Test void whoeverIsUpThereWithTheBlockInReachGoesFirst() {
        assertEquals(1, NearestHand.of(6, new double[]{1, NearestHand.IN_REACH}));
        assertEquals(-1, NearestHand.of(NearestHand.IN_REACH, new double[]{1, NearestHand.IN_REACH}));
    }

    @Test void aMateWhoIsClearlyNearerByNowTakesItFromTheOneOnTheWay() {
        assertTrue(NearestHand.nearer(3, 25));
        assertFalse(NearestHand.nearer(3, 10.9), "not worth the change");
        assertFalse(NearestHand.nearer(25, 3));
        assertFalse(NearestHand.nearer(Double.NaN, 25), "no way there");
        // Whoever has taken it keeps it, unless the next one is as much nearer again.
        assertFalse(NearestHand.nearer(25, 3) || NearestHand.nearer(1, 3));
    }

    @Test void theFirstLookIsShortAndTheSameBlockIsNotLeftOverAndOver() {
        var hands = new NearestHand<String>();
        assertTrue(hands.may(7, 100));
        hands.leave(7, "Athena", 100);
        assertFalse(hands.may(7, 101));
        assertEquals(7, hands.of("Athena"));
        assertEquals(-1, hands.of("Ares"));
        List<Integer> free = new ArrayList<>();
        hands.lapsed(139, free::add);
        assertEquals(List.of(), free);
        hands.lapsed(140, free::add);
        assertEquals(List.of(7), free);
        assertEquals(-1, hands.of("Athena"));
        assertFalse(hands.may(7, 299));
        assertTrue(hands.may(7, 300));
    }

    @Test void aMateAtWorkHasTimeToFinishWhatItLays() {
        var hands = new NearestHand<String>();
        hands.leave(7, "Athena", 100, NearestHand.BUSY);
        List<Integer> free = new ArrayList<>();
        hands.lapsed(100 + NearestHand.BUSY - 1, free::add);
        assertEquals(List.of(), free);
        assertEquals(7, hands.of("Athena"));
        hands.lapsed(100 + NearestHand.BUSY, free::add);
        assertEquals(List.of(7), free);
        // The next one asks for a piece, and only after that it may be left to somebody again.
        assertFalse(hands.may(7, 100 + NearestHand.BUSY));
        assertTrue(hands.may(7, 100 + NearestHand.BUSY + NearestHand.AGAIN));
    }

    /** 158, 70, 213 at tick 4,469: from one to the other and back every 60 ticks. */
    @Test void whoeverHasTakenItOverKeepsIt() {
        assertTrue(NearestHand.changes(null, 4_469));
        assertFalse(NearestHand.changes(4_469, 4_529));
        assertFalse(NearestHand.changes(4_469, 4_868));
        assertTrue(NearestHand.changes(4_469, 4_869), "that one has not got there");
    }

    @Test void aLookInVainOpensItForEverybody() {
        var hands = new NearestHand<String>();
        hands.leave(7, "Athena", 100);
        hands.settled(7);
        List<Integer> free = new ArrayList<>();
        hands.lapsed(500, free::add);
        assertEquals(List.of(), free);
    }

    @Test
    void saysInWordsWhatIsNoDistance() {
        assertEquals("\"in reach\"", NearestHand.shown(NearestHand.IN_REACH));
        assertEquals("\"no way\"", NearestHand.shown(Double.NaN));
        assertEquals("12", NearestHand.shown(12.7));
    }
}
