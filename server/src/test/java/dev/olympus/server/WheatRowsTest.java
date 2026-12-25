package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class WheatRowsTest {
    @Test void everyPlantHasWaterAndTwoFreeSides() {
        var tiles = WheatRows.TILES;
        assertEquals(80, tiles.size());
        assertEquals(WheatRows.PLANTS, tiles.stream().filter(WheatRows.Tile::sown).count());
        var sown = new HashSet<Integer>();
        for (var tile : tiles) {
            assertTrue(Math.abs(tile.x()) <= 4 && Math.abs(tile.z()) <= 4 && (tile.x() != 0 || tile.z() != 0), "out of reach of the water");
            if (tile.sown()) sown.add(tile.x());
        }
        assertEquals(java.util.Set.of(-3, -1, 1, 3), sown);
    }

    @Test void theWalkNeverJumpsAcrossTheField() {
        for (int i = 1; i < WheatRows.TILES.size(); i++) {
            var a = WheatRows.TILES.get(i - 1);
            var b = WheatRows.TILES.get(i);
            assertTrue(Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) <= 2, a + " to " + b);
        }
    }

    @Test void aLargeOrderGetsThreeFieldsAtMost() {
        assertEquals(1, WheatRows.fields(1));
        assertEquals(1, WheatRows.fields(36));
        assertEquals(2, WheatRows.fields(64));
        assertEquals(3, WheatRows.fields(1000));
    }

    @Test void grainAndSeedsAreRawMaterials() {
        var sources = FieldMaterials.sources();
        assertTrue(sources.contains("wheat") && sources.contains("wheat_seeds"));
        assertTrue(WildSource.of("wheat_seeds").chance());
    }
}
