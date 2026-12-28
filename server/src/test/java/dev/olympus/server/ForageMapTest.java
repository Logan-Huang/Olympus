package dev.olympus.server;

import net.minecraft.core.BlockPos;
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

    @Test void aPlaceThatWasGivenUpIsLeftAloneAndTheNextOneTaken() {
        var map = new ForageMap();
        var notes = new GivenUpTrees();
        java.util.UUID athena = new java.util.UUID(0, 1), apollo = new java.util.UUID(0, 2), ares = new java.util.UUID(0, 3);
        map.remember("oak_log", 98, 70, 1, 10);
        map.remember("oak_log", 200, 64, 0, 10);
        java.util.function.Function<java.util.UUID, ForageMap.Patch> asks = who -> map.lead("oak_log", 0, 0, 0, 0, 256, 500, p -> notes.closed(new BlockPos(p.x(), 0, p.z()), 500, who, 24));
        assertEquals(98, asks.apply(athena).x());
        notes.add(ForageMap.square(98, 1), 400, athena);
        assertEquals(200, asks.apply(athena).x());
        assertEquals(98, asks.apply(apollo).x(), "one failure is not enough for the others");
        // Somebody sees the next tree of the same wood.
        map.remember("oak_log", 113, 72, 16, 420);
        assertEquals(200, asks.apply(athena).x());
        notes.add(ForageMap.square(113, 16), 450, apollo);
        assertEquals(200, asks.apply(ares).x());
    }

    /** One came home from a beach with nine of 105 sandstones, went there again for eleven, and again for one. */
    @Test void nobodyGoesAgainWhereThereWasNextToNothing() {
        var map = new ForageMap();
        map.remember("sandstone", 60, 64, 0, 100);
        map.remember("sandstone", 60, 64, 20, 100);
        map.remember("sandstone", 60, 64, 60, 100);
        map.remember("sand", 64, 64, 0, 100);
        map.spend("sandstone", new BlockPos(61, 63, 2), 200);
        assertEquals(60, map.lead("sandstone", 0, 0, 0, 0, 200, 300).z(), "what lies close to it is the same place");
        assertNotNull(map.lead("sand", 0, 0, 0, 0, 200, 300), "nobody has asked it for sand");
        map.spend("sandstone", new BlockPos(60, 64, 60), 400);
        assertFalse(map.sighted("sandstone", 0, 0, 200, 500), "nor the sand beside it, so somebody looks for another place");
        assertFalse(map.sighted("sandstone", 0, 0, 200, 20_000), "it does not grow back");
    }

    @Test void aThirdOfALoadIsWorthAnotherWay() {
        assertTrue(MaterialTrip.little(1, 105, 16) && MaterialTrip.little(1, 9, 64) && MaterialTrip.little(4, 31, 64) && MaterialTrip.little(21, 420, 64));
        assertFalse(MaterialTrip.little(30, 54, 64) || MaterialTrip.little(2, 3, 64) || MaterialTrip.little(8, 20, 64));
        assertFalse(MaterialTrip.little(9, 105, 16) || MaterialTrip.little(36, 420, 64), "more than half a stack of sand is a load");
    }
}
