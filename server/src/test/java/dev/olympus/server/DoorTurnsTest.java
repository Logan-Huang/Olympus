package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.DoorTurns.Pass;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

class DoorTurnsTest {
    private static Pass at(double along, int waited, int id) { return new Pass(along, 0, waited, id); }

    @Test void waitsForWhoeverIsInTheDoorway() {
        assertTrue(DoorTurns.waits(at(-1.5, 0, 1), List.of(at(-0.5, 0, 2))));
        assertTrue(DoorTurns.waits(at(-1.5, 0, 1), List.of(at(0.7, 0, 2))), "not out of it yet");
        assertFalse(DoorTurns.waits(at(-1.5, 0, 1), List.of(at(1.2, 0, 2))), "through");
        assertFalse(DoorTurns.waits(at(-1.5, 0, 1), List.of()));
        assertFalse(DoorTurns.waits(at(-0.5, 0, 1), List.of(at(-0.5, 0, 2))), "nobody goes back out of a doorway");
    }

    @Test void theNearerOneGoesFirst() {
        assertFalse(DoorTurns.waits(at(-1.5, 0, 1), List.of(at(-2.5, 0, 2))));
        assertTrue(DoorTurns.waits(at(-2.5, 0, 2), List.of(at(-1.5, 0, 1))));
        assertFalse(DoorTurns.waits(at(-1.5, 0, 1), List.of(at(-6, 0, 2))), "far away yet");
    }

    /** However two groups come together, there is always somebody who does not wait, and never two who go from both sides while the doorway is free. */
    @Test void somebodyAlwaysGoes() {
        var random = new Random(5);
        for (int round = 0; round < 20_000; round++) {
            int left = 1 + random.nextInt(4), right = 1 + random.nextInt(4), id = 0;
            var in = new java.util.ArrayList<Pass>();
            var out = new java.util.ArrayList<Pass>();
            for (int i = 0; i < left; i++) in.add(at(-DoorTurns.IN - 0.01 - random.nextInt(20) / 10.0, random.nextInt(3) * 20, id++));
            for (int i = 0; i < right; i++) out.add(at(-DoorTurns.IN - 0.01 - random.nextInt(20) / 10.0, random.nextInt(3) * 20, id++));
            boolean goesIn = in.stream().anyMatch(p -> !DoorTurns.waits(p, out)), goesOut = out.stream().anyMatch(p -> !DoorTurns.waits(p, in));
            assertTrue(goesIn != goesOut, in + " " + out);
        }
    }

    @Test void nobodyWaitsForever() {
        assertTrue(DoorTurns.waits(at(-2, 10, 1), List.of(at(-1, 0, 2))));
        assertFalse(DoorTurns.waits(at(-2, DoorTurns.TURN, 1), List.of(at(-1, 0, 2))), "the stream lets one through");
        assertTrue(DoorTurns.waits(at(-1, 0, 2), List.of(at(-2, DoorTurns.TURN, 1))));
        assertFalse(DoorTurns.waits(at(-2, DoorTurns.PATIENCE, 1), List.of(at(-0.5, 0, 2))));
    }
}
