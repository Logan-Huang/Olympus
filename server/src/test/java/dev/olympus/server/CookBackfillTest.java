package dev.olympus.server;

import dev.olympus.server.AgentManager.CookTurn;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static dev.olympus.server.Performance.*;
import static org.junit.jupiter.api.Assertions.*;

class CookBackfillTest {
    private static final Agent COOK = new Agent("Hephaestus", "Hephaestus");
    private static final Agent PATIENT = new Agent("Apollo", "Apollo");
    private static final Agent OTHER = new Agent("Athena", "Athena");
    private final CookTurn turn = new CookTurn();

    private static Tasks.Completion release(String status) {
        return new Tasks.Completion(UUID.randomUUID(), COOK, status, "field shift");
    }

    @Test void onlyTheReturningCookGetsTheFirstSharedDecision() {
        turn.after(release("succeeded"), PATIENT, 896, BALANCED, () -> true);
        turn.interrupt(OTHER);
        assertEquals(COOK, turn.advance(900, BALANCED));
        assertNull(turn.advance(920, BALANCED));
        turn.after(release("succeeded"), PATIENT, 900, BALANCED, () -> true);
        assertEquals(COOK, turn.advance(900, BALANCED));
        assertNull(turn.advance(900, BALANCED));
    }

    @Test void ecoLeavesTheCookAvailableThroughInterveningMaintenanceAndOnePlanningTurn() {
        turn.after(release("succeeded"), PATIENT, 1025, ECO, () -> true);
        for (int tick = 1025; tick <= 1100; tick++)
            assertEquals(COOK, turn.advance(tick, ECO), "tick " + tick);
        assertNull(turn.advance(1101, ECO));
        assertNull(turn.advance(1120, ECO));
    }

    @Test void aDecisionWithoutBackfillOrAMissedDeadlineCannotBeReused() {
        turn.after(release("succeeded"), PATIENT, 889, MAXIMUM, () -> true);
        turn.advance(890, MAXIMUM); // Planning only.
        assertNull(turn.advance(900, MAXIMUM));
        turn.after(release("succeeded"), PATIENT, 919, ECO, () -> true);
        assertNull(turn.advance(1001, ECO));
    }

    @Test void changingCadenceCannotPostponeOrReviveAnOffer() {
        turn.after(release("succeeded"), PATIENT, 919, ECO, () -> true);
        assertEquals(COOK, turn.advance(920, ECO));
        turn.cadence(BALANCED);
        assertNull(turn.advance(940, ECO));
        turn.after(release("succeeded"), PATIENT, 959, BALANCED, () -> true);
        assertNull(turn.advance(960, ECO));
    }

    @Test void stoppingEitherParticipantEndsTheOpportunity() {
        for (var participant : new Agent[]{COOK, PATIENT}) {
            turn.after(release("succeeded"), PATIENT, 919, ECO, () -> true);
            turn.interrupt(participant);
            assertNull(turn.advance(920, ECO));
        }
    }

    @Test void aFailedShiftOrLostOpportunityLeavesBackfillOpen() {
        for (var status : new String[]{"cancelled", "failed"}) {
            turn.after(release(status), PATIENT, 896, BALANCED, () -> true);
            assertNull(turn.advance(900, BALANCED));
        }
        turn.after(release("succeeded"), PATIENT, 896, BALANCED, () -> false);
        assertNull(turn.advance(900, BALANCED));
        var requested = new AtomicBoolean(true);
        turn.after(release("succeeded"), PATIENT, 919, ECO, requested::get);
        assertEquals(COOK, turn.advance(920, ECO));
        requested.set(false);
        assertNull(turn.advance(925, ECO)); // Lost between maintenance passes.
        requested.set(true);
        assertNull(turn.advance(940, ECO));
    }
}
