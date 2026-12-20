package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.olympus.server.GardenLayout.*;
import static org.junit.jupiter.api.Assertions.*;

final class GardenLayoutTest {
    @Test void mirroredBedsReachTheWaterAndTheWalkingAisle() {
        assertEquals(25, TILES.stream().map(t -> List.of(t.right(), t.forward())).distinct().count());
        assertEquals(6, ROWS.size());
        assertEquals(7, SEEDS);
        assertEquals(ROWS.size(), HOE);
        for (var row : ROWS) {
            assertEquals(1, Math.abs(row.right()));
            assertTrue(TILES.contains(new Tile(-row.right(), row.forward(), Kind.WHEAT)));
            assertTrue(TILES.contains(new Tile(0, row.forward(), Kind.PATH)));
            assertTrue(Math.abs(row.forward() - 3) <= 4);
        }
    }

    @Test void completeTheBorderAndPathBeforeTilling() {
        assertEquals(6, TRIM);
        assertEquals(9, SHOVEL);
        assertTrue(TILES.subList(0, TRIM).stream().allMatch(t -> t.kind() == Kind.TRIM));
        assertTrue(TILES.subList(TRIM, TRIM + SHOVEL).stream().allMatch(t -> t.kind() == Kind.PATH));
        assertEquals(ROWS, TILES.subList(TRIM + SHOVEL, TRIM + SHOVEL + HOE));
        assertEquals(4, TILES.stream().filter(t -> t.kind() == Kind.GRASS).count());
    }
}
