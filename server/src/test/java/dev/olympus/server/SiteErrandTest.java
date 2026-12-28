package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SiteErrandTest {
    /** A lodge of the 26th: two filled, one made, five emptied on the way, and the bearer left the row with 28 stones and a furnace in the pack. */
    @Test void whoeverGetsSomethingDoneAtTheFurnacesGoesOnUntilThePackIsEmpty() {
        assertEquals(0, SiteErrand.tries(false, 1, 0));
        assertEquals(7, SiteErrand.tries(false, 8, 0), "nothing has worked yet");
        assertEquals(3, SiteErrand.tries(true, 9, 0));
        assertEquals(3, SiteErrand.tries(true, 2, 1), "less than eight go in, too");
        assertEquals(8, SiteErrand.tries(true, 12, 8), "eight in a row for nothing");
        assertEquals(32, SiteErrand.most(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "stone", 60)));
        assertEquals(16, SiteErrand.most(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "stone", 0)), "for those who only empty");
        assertEquals(16, SiteErrand.most(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "furnace", 4)));
    }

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

    @Test void nobodyGoesBackDownForTheLastStones() {
        assertTrue(SiteErrand.most(1, 64));
        assertTrue(SiteErrand.most(16, 32));
        assertFalse(SiteErrand.most(17, 32));
    }
}
