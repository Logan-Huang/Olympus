package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class ClearingTest {
    @Test void comparesVisiblePatchesWithoutInventingGroundAcrossWater() {
        var seen = new HashMap<Cell, Surface>();
        var meadow = new Surface(70, true);
        for (int x = -4; x <= 4; ++x) for (int z = -4; z <= 4; ++z) {
            seen.put(new Cell(x, z), meadow);
            seen.put(new Cell(x + 10, z), z == 0 ? meadow : Surface.UNKNOWN);
            seen.put(new Cell(x + 20, z), z == 0 ? meadow : new Surface(70, false));
            seen.put(new Cell(x + 30, z), new Surface(70 + z, true));
            seen.put(new Cell(x + 40, z), new Surface(z <= 0 ? 70 : 71, true));
        }
        var previous = Map.copyOf(seen);
        double grass = Clearing.score(new Cell(0, 0), meadow, seen);
        double beach = Clearing.score(new Cell(10, 0), meadow, seen);
        double grove = Clearing.score(new Cell(20, 0), meadow, seen);
        double cliff = Clearing.score(new Cell(30, 0), meadow, seen);
        double terrace = Clearing.score(new Cell(40, 0), meadow, seen);
        assertTrue(grass > terrace && terrace > 0 && terrace > cliff);
        assertTrue(beach < 0 && grove < 0 && cliff < 0);
        assertEquals(0, Clearing.score(new Cell(99, 99), meadow, seen));
        assertEquals(previous, seen);
    }

    @Test void keepsTheWholeGalleryBothLanesAndAllFiveStationPads() {
        var seen = new HashSet<Integer>();
        for (int n = 0; n < 104; n++) assertTrue(seen.add(Clearing.slot(n, 11, 3)));
        for (int n = 0; n < 110; ++n) {
            assertEquals(n >= 11 || n >= 3 && n <= 7, seen.contains(n));
            assertEquals(n, Clearing.slot(n, 11, 0));
        }
    }
}
