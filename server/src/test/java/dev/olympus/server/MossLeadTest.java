package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class MossLeadTest {
    private static final String MOSS = "moss_block";
    private final ForageMap map = new ForageMap();

    private ForageMap.Patch lead(int now) {
        return map.lead(MOSS, 0, 0, 0, 0, 512, now);
    }

    @ParameterizedTest
    @ValueSource(strings = {"azalea", "flowering_azalea", "azalea_leaves", "flowering_azalea_leaves", "moss_carpet"})
    void aLaterMossSightingReopensOnlyTheObservedBlock(String plant) {
        map.remember(plant, 320, 74, 0, 100);
        var hint = lead(101);
        assertEquals(plant, hint.item());
        map.checked(MOSS, hint, 1800);
        map.remember(plant, 321, 75, 0, 1810);
        assertNull(lead(1811));

        map.remember(MOSS, 322, 62, 0, 1820);
        assertEquals(new ForageMap.Patch(MOSS, 322, 62, 0, 1820), lead(1821));
        assertFalse(map.sighted(MOSS, 0, 0, 321, 1821));
        assertNull(lead(37821));
    }

    @Test void theFirstNewObservationSurvivesCoalescingButOldAndSameTickOnesStayClosed() {
        map.remember("azalea", 320, 74, 0, 100);
        var hint = lead(101);
        map.remember(MOSS, 321, 62, 0, 149);
        map.checked(MOSS, hint, 150);
        map.remember(MOSS, 322, 63, 0, 150);
        assertNull(lead(151));

        map.remember(MOSS, 323, 64, 0, 152);
        map.remember(MOSS, 324, 65, 0, 153);
        assertEquals(new ForageMap.Patch(MOSS, 323, 64, 0, 152), ForageMapTest.one(lead(154)));
    }

    @Test void aLateHintFailureCannotShortenTheDirectMissOrReopenOtherHints() {
        map.remember("flowering_azalea", 320, 75, 0, 100);
        var hint = lead(101);
        map.remember(MOSS, 322, 62, 0, 200);
        var direct = lead(201);
        assertEquals(MOSS, direct.item());
        map.checked(MOSS, direct, 300);
        map.checked(MOSS, hint, 350);
        map.remember(MOSS, 323, 63, 0, 400);
        assertNull(lead(2699));
        assertEquals(new ForageMap.Patch(MOSS, 323, 63, 0, 400), ForageMapTest.one(lead(2700)));
        assertFalse(map.sighted(MOSS, 0, 0, 320, 2749));
        assertTrue(map.sighted(MOSS, 0, 0, 320, 2750));
    }
}
