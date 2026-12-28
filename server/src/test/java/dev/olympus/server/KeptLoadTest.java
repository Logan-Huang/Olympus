package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeptLoadTest {
    @Test void onlyWorkThatOthersWaitForOrABlockAtHandComesBeforeTheLoad() {
        assertFalse(KeptLoad.before(false, true, true), "any cell of ground, even right here");
        assertTrue(KeptLoad.before(true, true, false), "ground on which a row waits");
        assertTrue(KeptLoad.before(true, false, false), "a brick with a column on top");
        assertTrue(KeptLoad.before(false, false, true), "a block from where they stand");
        assertFalse(KeptLoad.before(false, false, false), "a block somewhere else");
    }

    @Test void nobodyHoldsOnToAnOldPlan() {
        var kept = new KeptLoad();
        assertFalse(kept.holds(10));
        kept.goes("SMELT stone 21", false, true, 100);
        assertTrue(kept.holds(180), "off the pillar");
        kept.goes("SMELT stone 21", false, true, 180);
        assertTrue(kept.holds(300), "the way down does not count");
        assertTrue(kept.holds(300 + KeptLoad.HOLD));
        assertFalse(kept.holds(301 + KeptLoad.HOLD));
        kept.first("clear");
        kept.first("place");
        assertEquals("load=\"SMELT stone 21\" way=200 bottom=201 end=late first=clear", kept.end(KeptLoad.End.LATE, 501));
        assertFalse(kept.open());
        assertEquals("", kept.end(KeptLoad.End.CALLED, 502));
        kept.goes("STONES", false, false, 1_000);
        for (int leg = 1; leg <= 6; leg++) {
            assertTrue(kept.holds(1_000 + 100 * leg));
            kept.goes("STONES", false, false, 1_000 + 100 * leg);
        }
        assertFalse(kept.holds(1_001 + KeptLoad.MOST), "whoever finds no way down does something else");
        kept.end(KeptLoad.End.LATE, 1_601);
        kept.goes("GATHER oak_log 16", false, false, 600);
        assertEquals("load=\"GATHER oak_log 16\" way=40 bottom=0 end=called first=-", kept.end(KeptLoad.End.CALLED, 640), "a new one begins anew");
    }

    /** Five people set out for the same three stones within seventy ticks. */
    @Test void whoeverGoesForWhatIsDoneIsKnownOnTheWay() {
        var kept = new KeptLoad();
        assertFalse(kept.takes(100));
        kept.goes("SMELT stone 0", true, false, 100);
        assertTrue(kept.takes(100 + KeptLoad.MOST));
        assertFalse(kept.takes(101 + KeptLoad.MOST), "stuck somewhere, and another one goes");
        kept.end(KeptLoad.End.GONE, 200);
        assertFalse(kept.takes(200));
        kept.goes("SMELT stone 16", false, true, 300);
        assertFalse(kept.takes(310), "that one brings some");
        assertTrue(kept.brings(310));
        assertFalse(kept.brings(301 + KeptLoad.MOST), "the furnace is free for another one");
    }
}
