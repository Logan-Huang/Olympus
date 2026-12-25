package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GlancesTest {
    private final Glances glances = new Glances();
    private final Surface floor = new Surface(64, true);

    @Test void forgetsWithinFiveTicks() {
        for (int x = 0; x < 20; x++) glances.keep(new Cell(x, 3), floor, 64, 100);
        for (int x = 0; x < 20; x++) {
            assertEquals(floor, glances.recall(new Cell(x, 3), 6, 64, 102));
            assertNull(glances.recall(new Cell(x, 3), 6, 64, 105));
        }
    }

    @Test void neverRemembersTheGroundRightAhead() {
        glances.keep(new Cell(1, 0), floor, 64, 100);
        assertNull(glances.recall(new Cell(1, 0), 1.7, 64, 101));
    }

    @Test void looksAgainFromAnotherHeight() {
        glances.keep(new Cell(5, 0), floor, 64, 100);
        assertNull(glances.recall(new Cell(5, 0), 5, 64.5, 101));
    }

    /** The clock of a world that was loaded again may stand lower than before. */
    @Test void aClockSetBackForgets() {
        glances.keep(new Cell(5, 0), floor, 64, 100_000);
        assertNull(glances.recall(new Cell(5, 0), 5, 64, 20));
    }
}
