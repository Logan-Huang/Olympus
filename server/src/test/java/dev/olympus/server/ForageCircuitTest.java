package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ForageCircuitTest {
    @Test void exhaustedBearingsExpireEvenBeforeTheFirstHouseIsFinished() {
        var circuit = new ForageCircuit();
        var hill = new Cell(11, -30);
        assertFalse(circuit.exploring(hill, 48_000, false));
        circuit.remember(new Cell(9, -31));
        assertFalse(circuit.exploring(hill, 49_199, false));
        assertFalse(circuit.fresh(9, -31));
        assertFalse(circuit.exploring(hill, 49_200, false));
        assertTrue(circuit.fresh(9, -31));
    }

    @Test void checksFreshGroundUntilReturnIsDue() {
        var circuit = new ForageCircuit();
        var door = new Cell(-6, 20);
        var grove = new Cell(-6, 27);
        assertFalse(circuit.exploring(grove, 10, false));
        assertTrue(circuit.exploring(door, 100, true));
        assertTrue(circuit.fresh(-6, 27));
        circuit.remember(grove);
        assertTrue(circuit.exploring(grove, 180, false));
        assertFalse(circuit.fresh(-6, 20));
        assertFalse(circuit.fresh(-5, 28));
        assertTrue(circuit.fresh(-6, 33));
        assertFalse(circuit.fresh(-6, 69));
        assertFalse(circuit.exploring(new Cell(-6, 61), 250, false));
        assertFalse(circuit.exploring(grove, 1300, false));
        assertTrue(circuit.fresh(-6, 27));
    }
}
