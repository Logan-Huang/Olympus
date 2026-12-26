package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MossCarpetScoutTest {
    private static final String MOSS = "moss_block", CARPET = "moss_carpet";
    private final ForageMap map = new ForageMap();
    private final ForageMap.Dispatch first = new ForageMap.Dispatch(), second = new ForageMap.Dispatch();

    private ForageMap.Patch lead(int tick, ForageMap.Dispatch trip) {
        return map.lead(MOSS, 163, 225, 163, 225, 4096, tick, trip);
    }

    @Test void theSecondQuickErrandKeepsItsOwnBearingUntilAnotherHintAppears() {
        map.remember(CARPET, 260, -51, 104, 172);
        var hint = map.lead(MOSS, 153, 235, 153, 235, 4096, 200, first);
        assertNotNull(hint);
        assertNull(lead(210, second));
        assertEquals(hint, map.lead(MOSS, 163, 225, 163, 225, 4096, 211));
        assertTrue(map.sighted(MOSS, 163, 225, 4096, 212));
        map.remember(CARPET, 261, -51, 104, 400);
        assertNull(lead(610, second), "a refreshed report in the same square is still occupied");
        map.remember(CARPET, -300, 70, 220, 700);
        assertEquals(-300, lead(1010, second).x());
        map.release(first);
        assertEquals(261, lead(1011, new ForageMap.Dispatch()).x());
    }

    @Test void aCarpetNeverLocksDirectMossOrOtherPlants() {
        map.remember(CARPET, 260, -51, 104, 100);
        var hint = lead(101, first);
        assertEquals(hint, map.lead("flowering_azalea", 163, 225, 163, 225, 4096, 102, second));
        map.remember("azalea", 262, -51, 105, 103);
        assertEquals("azalea", lead(104, second).item());
        map.remember(MOSS, 261, -51, 104, 105);
        for (int i = 0; i < 4; i++) assertEquals(MOSS, lead(106 + i, new ForageMap.Dispatch()).item());
        assertEquals(MOSS, lead(110, first).item());
    }

    @Test void aMissingWorkerExpiresAndLateReleaseCannotDisplaceItsReplacement() {
        map.remember(CARPET, 260, -51, 104, 99);
        var hint = lead(100, first);
        assertNotNull(hint);
        assertNull(lead(1699, second));
        assertEquals(hint, lead(1700, second));
        map.release(first);
        assertNull(lead(1701, new ForageMap.Dispatch()));
        map.release(second);
        assertEquals(hint, lead(1702, first));
        map.checked(MOSS, hint, 1710);
        map.release(first);
        assertNull(lead(4109, second), "a real miss still rests");
        assertEquals(hint, lead(4110, second));
    }

    @Test void onlyNewGroundExtendsALongApproachAndTheOldScoutYieldsOnResume() {
        map.remember(CARPET, 1600, 65, 0, 99);
        var hint = lead(100, first);
        assertTrue(map.approachCarpet(first, 1300, 1350, false));
        assertNull(lead(1700, second));
        assertTrue(map.approachCarpet(first, 1320, 2000, false));
        assertTrue(map.approachCarpet(first, 1300, 2500, false));
        assertNull(lead(2949, second));
        assertEquals(hint, lead(2950, second));
        assertFalse(map.approachCarpet(first, 1000, 2951, false));
        assertNull(lead(2952, new ForageMap.Dispatch()));
        assertTrue(map.approachCarpet(second, 1230, 2953, false));
    }

    @Test void aBlockedApproachLeavesTheUnvisitedCarpetOpenForAnotherWorker() {
        map.remember(CARPET, 260, -51, 104, 99);
        var hint = lead(100, first);
        assertNotNull(hint);
        assertFalse(map.approachCarpet(first, 141, 700, true));
        assertEquals(hint, lead(701, second));
        assertNull(lead(702, first));
    }

    @Test void theNotebookCannotHoldMoreScoutsThanItsCarpetHistory() {
        map.remember(CARPET, 260, -51, 104, 99);
        assertNotNull(lead(100, first));
        for (int i = 1; i <= 24; i++) {
            map.remember(CARPET, 260 + i * 8, -51, 104, 100 + i);
            assertEquals(260 + i * 8, lead(100 + i, new ForageMap.Dispatch()).x());
        }
        assertFalse(map.approachCarpet(first, 145, 125, false));
        assertNull(lead(126, second));
    }
}
