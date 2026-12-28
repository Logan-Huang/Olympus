package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class RowReachTest {
    @Test void fourteenStandWithinTheArmOfOneSpot() {
        assertEquals(14, new HashSet<>(RowReach.SPOTS).size());
        for (var spot : RowReach.SPOTS) assertTrue(Math.sqrt(spot.along() * spot.along() + 1 + 1.12 * 1.12) < SchematicPlace.REACH, "out of reach: " + spot);
    }

    @Test void theGroundComesBeforeTheTop() {
        for (int i = 0; i < 7; i++) assertEquals(0, RowReach.SPOTS.get(i).up());
        assertEquals(new RowReach.Spot(0, 1), RowReach.SPOTS.getLast(), "the one in front hides the others");
    }

    @Test void theRowEndsAtTheWaterAndAtALedge() {
        assertEquals(3, RowReach.open(64, new Integer[] {64, 63, 62}));
        assertEquals(1, RowReach.open(64, new Integer[] {64, null, 64}), "an arm of the pond");
        assertEquals(1, RowReach.open(64, new Integer[] {65, 67, 67}));
        assertEquals(0, RowReach.open(64, new Integer[] {null, 64, 64}));
    }
}
