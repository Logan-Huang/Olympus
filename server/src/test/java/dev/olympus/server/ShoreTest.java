package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ShoreTest {
    private static final double NONE = Double.POSITIVE_INFINITY;

    /** Forty blocks of water, five more to the goal. What the eyes see of the way round is short. */
    private static Shore.Stand stand(double x) { return new Shore.Stand(x, 64, 0, 40, 51, 5); }

    @Test void swimsWhenNothingLeadsOnByLand() {
        var shore = new Shore();
        assertNull(shore.worth(0, 0, NONE), "no water in sight");
        shore.note(stand(0));
        assertNotNull(shore.worth(0, 0, NONE));
        // The end of the lake is thirty blocks on. From there it is still worth going back.
        assertNotNull(shore.worth(30, 0, NONE));
        shore.forget();
        assertNull(shore.worth(0, 0, NONE));
    }

    @Test void comparesFromWhereTheBodyStands() {
        var shore = new Shore();
        shore.note(stand(0));
        // The swim costs 99 and the way by land 120: right at the water, but not from thirty blocks on.
        assertNotNull(shore.worth(0, 0, 120));
        assertNull(shore.worth(30, 0, 120));
        // The plan turns to the other end and back again. Only what is planned now counts.
        assertNull(shore.worth(0, 0, 95));
        assertNotNull(shore.worth(0, 0, 130));
    }

    @Test void theLongerOfTwoWaysRoundCounts() {
        var shore = new Shore();
        shore.note(stand(0));
        assertNull(shore.worth(0, 0, 60), "neither is long");
        assertNotNull(shore.worth(0, 0, 140), "the plan knows a longer one than the eyes");
        shore.note(new Shore.Stand(0, 64, 0, 40, 130, 5));
        assertNotNull(shore.worth(0, 0, 60), "water to both sides as far as the eyes see");
        assertNull(shore.worth(10, 0, 60), "seen from somewhere else");
    }

    @Test void nobodySwimsToSaveAFewSteps() {
        var shore = new Shore();
        shore.note(new Shore.Stand(0, 64, 0, 10, 20, 5));
        // Ten blocks of water cost 33 to the goal.
        assertNull(shore.worth(0, 0, 33));
        assertNotNull(shore.worth(0, 0, 34));
        shore.forget();
        shore.note(new Shore.Stand(0, 64, 0, 65, 80, 5));
        assertNull(shore.worth(0, 0, NONE), "too far to swim");
    }

    @Test void keepsTheBetterPlace() {
        var shore = new Shore();
        shore.note(new Shore.Stand(0, 64, 0, 20, 30, 5));
        shore.note(new Shore.Stand(10, 64, 0, 50, 60, 5));
        assertEquals(0, shore.worth(10, 0, NONE).x());
        shore.note(new Shore.Stand(20, 64, 0, 22, 30, 5));
        assertEquals(20, shore.worth(20, 0, NONE).x());
    }

    @Test void looksOnlyNowAndThenAndOnlyOnADetour() {
        var shore = new Shore();
        assertFalse(shore.looks(50, 46, 0), "nearly straight");
        assertTrue(shore.looks(60, 46, 1));
        assertFalse(shore.looks(NONE, 46, 1 + Shore.EVERY - 1));
        assertTrue(shore.looks(NONE, 46, 1 + Shore.EVERY));
    }
}
