package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AisleTurnsTest {
    private final AisleTurns turns = new AisleTurns();
    private final UUID first = new UUID(0, 1), second = new UUID(0, 2), third = new UUID(0, 3);
    private int looks;

    private Boolean ask(UUID who, long feet, long place, int now, boolean refused) {
        return turns.ask(who, feet, place, true, now, () -> {
            looks++;
            return refused;
        });
    }

    @Test void oneQuestionATickAndTheNextPlaceInTheNextOne() {
        assertEquals(true, ask(first, 7, 1, 100, true));
        assertNull(ask(first, 7, 2, 100, false));
        assertEquals(true, ask(first, 7, 1, 101, false), "refused a moment ago, and no look for it");
        assertEquals(false, ask(first, 7, 2, 101, false));
        assertEquals(2, looks);
    }

    @Test void twoOfTheCrewInOneTick() {
        assertEquals(false, ask(first, 7, 1, 100, false));
        assertEquals(false, ask(second, 8, 1, 100, false));
        assertNull(ask(third, 9, 1, 100, false));
        assertEquals(false, ask(third, 9, 1, 101, false));
    }

    @Test void aRefusalHoldsForAWhileAndFromThatPlace() {
        ask(first, 7, 1, 100, true);
        assertEquals(false, ask(first, 8, 1, 101, false), "from another place");
        ask(first, 7, 1, 102, true);
        assertEquals(true, ask(first, 7, 1, 142, false));
        assertEquals(false, ask(first, 7, 1, 143, false));
    }

    /** At the click somebody asks anew: a mate may have set one down since. */
    @Test void aPlaceThatWasFreeIsLookedAtAgain() {
        assertEquals(false, ask(first, 7, 1, 100, false));
        assertEquals(true, ask(first, 7, 1, 101, true));
    }
}
