package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ForageCircuitTest {
    private static final BlockPos FEET = new BlockPos(40, 67, 8);
    private static final Cell HERE = new Cell(40, 8), CROWN = new Cell(34, 4);

    @Test void unchangedLandingSkipsTwoRepeatedFailuresButEventuallyRetriesTheOnlyLead() {
        var circuit = new ForageCircuit();
        circuit.exploring(HERE, 125, false);
        circuit.remember(CROWN);
        circuit.obstructed(FEET, CROWN, FEET, 125, 126, () -> 0);
        for (int tick : new int[]{1336, 2547, 3725}) {
            circuit.exploring(HERE, tick, false);
            circuit.reconsider(FEET, tick, () -> 0);
            assertFalse(circuit.fresh(34, 4));
            assertTrue(circuit.fresh(35, 4));
        }
        circuit.reconsider(FEET, 3726, () -> 0);
        assertTrue(circuit.fresh(34, 4));
    }

    @Test void newFootingReopensOnlyFailedSearchesEvenBeforeCircuitExpiry() {
        var circuit = new ForageCircuit();
        circuit.exploring(HERE, 125, false);
        circuit.remember(new Cell(46, 8));
        circuit.remember(CROWN);
        circuit.obstructed(FEET, CROWN, FEET, 125, 125, () -> 3);
        circuit.reconsider(FEET, 165, () -> 1);
        assertFalse(circuit.fresh(34, 4));
        circuit.reconsider(FEET, 255, () -> 5);
        assertTrue(circuit.fresh(34, 4));
        assertFalse(circuit.fresh(46, 8));
    }

    @Test void movingHorizontallyOrVerticallyReopensTheBearingWithoutAnotherSurvey() {
        for (var landing : new BlockPos[]{FEET.east(), FEET.above()}) {
            var circuit = new ForageCircuit();
            circuit.remember(CROWN);
            circuit.obstructed(FEET, CROWN, FEET, 125, 126, () -> 0);
            circuit.reconsider(landing, 166, () -> fail("Already moved"));
            assertTrue(circuit.fresh(34, 4));
        }
    }

    @Test void slowerOrMovingFailuresKeepOnlyTheOrdinarySearchHistory() {
        var circuit = new ForageCircuit();
        circuit.exploring(HERE, 125, false);
        circuit.remember(CROWN);
        circuit.obstructed(FEET, CROWN, FEET, 125, 127, () -> fail("Late failure"));
        circuit.obstructed(FEET, CROWN, FEET.north(), 125, 126, () -> fail("Made a step"));
        circuit.exploring(HERE, 1336, false);
        circuit.reconsider(FEET, 1336, () -> fail("No delayed bearing"));
        assertTrue(circuit.fresh(34, 4));
    }

    @Test void onlyTheSixteenMostRecentFailedBearingsPersistAcrossCircuits() {
        var circuit = new ForageCircuit();
        for (int i = 0; i < 17; i++)
            circuit.obstructed(FEET, new Cell(32 + i, 1), FEET, i, i + 1, () -> 0);
        circuit.reconsider(FEET, 1300, () -> 0);
        assertTrue(circuit.fresh(32, 1));
        assertFalse(circuit.fresh(33, 1));
        assertFalse(circuit.fresh(48, 1));
    }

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
