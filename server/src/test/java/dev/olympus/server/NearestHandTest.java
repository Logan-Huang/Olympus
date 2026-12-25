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
