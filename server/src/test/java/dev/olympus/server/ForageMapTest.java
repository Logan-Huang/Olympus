package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ForageMapTest {
    @Test void oneDirectionUntilDepartureThenRotateAcrossTheTeam() {
        var map = new ForageMap();
        assertEquals(3, map.heading("pink_tulip", -1));
        assertEquals(3, map.heading("pink_tulip", -1));
        map.departed("pink_tulip", 3);
        assertEquals(0, map.heading("pink_tulip", 2));
        assertEquals(2, map.heading("spruce_log", 2));
        map.departed("pink_tulip", 0);
        assertEquals(1, map.heading("pink_tulip", 3));
    }

    @Test void nobodyGoesTwiceAsFarBeforeAllFourDirectionsWereEmpty() {
        var map = new ForageMap();
        for (int i = 0; i < 4; i++) {
            assertEquals(256, map.reach("spruce_log"));
            map.departed("spruce_log", i);
        }
        assertEquals(512, map.reach("spruce_log"));
        assertEquals(256, map.reach("sand"));
        for (int i = 0; i < 40; i++) map.departed("spruce_log", i);
        assertEquals(MaterialTrip.RANGE, map.reach("spruce_log"));
        map.found("spruce_log");
        assertEquals(256, map.reach("spruce_log"));
    }

    @Test void seekExactSpeciesFirstThenNearbyHabitatWithoutRevivingAnEmptyPatch() {
        var map = new ForageMap();
        map.remember("oak_leaves", 3, 70, 0, 100);
        map.remember("spruce_log", 24, 70, 0, 100);
        map.remember("spruce_leaves", 36, 70, -8, 100);
        var best = map.lead("spruce_leaves", 0, 0, 0, 0, 96, 101);
        assertEquals(36, best.x());
        map.checked("spruce_leaves", best, 102);
        var tree = map.lead("spruce_leaves", 0, 0, 0, 0, 96, 103);
        assertEquals("spruce_log", tree.item());
        map.checked("spruce_leaves", tree, 104);
        assertNull(map.lead("spruce_leaves", 0, 0, 0, 0, 96, 105));
        assertEquals(best, map.lead("spruce_leaves", 0, 0, 0, 0, 96, 3000));
    }

    @Test void relatedFlowerAndMossSightingsHelpButDoNotOutliveExpiryOrRange() {
        var map = new ForageMap();
        map.remember("red_tulip", -125, 73, 50, 220);
        map.remember("moss_block", 150, 73, 0, 220);
        map.remember("white_wool", 50, 73, 0, 220);
        assertEquals("red_tulip", map.lead("pink_tulip", 0, 0, 0, 0, 256, 221).item());
        assertEquals("moss_block", map.lead("flowering_azalea", 0, 0, 0, 0, 256, 221).item());
        assertNull(map.lead("flowering_azalea", 150, 0, 0, 0, 100, 221));
        assertNull(map.lead("white_wool", 0, 0, 0, 0, 256, 3900));
        assertNull(map.lead("azalea", 0, 0, 0, 0, 256, 36500));
    }
}
