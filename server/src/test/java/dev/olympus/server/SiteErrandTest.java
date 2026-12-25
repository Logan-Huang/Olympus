package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SiteErrandTest {
    @Test void somebodyCountsTheLoadThatIsBeingFetched() {
        var loads = new KilnLoads();
        Cell lodge = new Cell(0, 64, 0), stand = new Cell(4, 64, 5);
        var kiln = loads.learn(new Cell(5, 64, 5), lodge, stand, false, 0);
        loads.closed(kiln, "glass", 0, 8, stand, 0);
        assertEquals(8, loads.smelting(lodge, "glass", 1000));
        loads.visit(kiln, new Object());
        // The furnace leaves them to the visitor, and an errand sent to empty it was asked for nothing in particular.
        assertEquals(0, loads.smelting(lodge, "glass", 1000));
        assertEquals(8, SiteErrand.due(0, kiln.total()));
        // Not once more on top of what it was sent for.
        assertEquals(12, SiteErrand.due(12, kiln.total()));
        loads.closed(kiln, null, 0, 0, stand, 1700);
        assertEquals(0, SiteErrand.due(0, kiln.total()));
    }
}
