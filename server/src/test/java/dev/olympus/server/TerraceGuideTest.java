package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class TerraceGuideTest {
    @Test void seenTerraceBeatsRoofAndCliffWithoutTurningAReportIntoABuildOrder() {
        var reads = new AtomicInteger();
        var guide = new TerraceGuide((x,z) -> {
            reads.incrementAndGet();
            if (x > 0) return new LiveTerrain.Cell(x,104,z,"oak_planks");
            if (z > 0) return new LiveTerrain.Cell(x,z%2==0 ? 98 : 105,z,"grass_block");
            if (x < -17 || x > -11 || z < -15 || z > -6) return null;
            return new LiveTerrain.Cell(x, z == -10 ? 104 : 103,z,z == -10 ? "short_grass" : "grass_block");
        }, new Point(0,104,0),7,7);
        for (int tick = 1; tick <= 105; tick++) {
            int start = reads.get();
            boolean done = guide.ready(tick);
            assertEquals(tick == 105,done);
            assertTrue(reads.get() - start <= 12*71);
            int count = reads.get();
            assertEquals(done,guide.ready(tick));
            assertEquals(count,reads.get());
        }
        assertEquals(new Point(-14,104,-10), guide.lead());
    }

    @Test void aFewKnownCellsDoNotJustifyASeparateScoutingTrip() {
        var guide = new TerraceGuide((x,z) -> x%4 == 0 ? new LiveTerrain.Cell(x,80,z,"dirt") : null,
                new Point(0,81,0),11,7);
        for (int tick=0; tick<105; tick++) guide.ready(tick);
        assertNull(guide.lead());
        assertNull(guide.lookout(0));
    }

    @Test void coverBothElevationsEvenWhenTheSlopeCrossesTheShortSide() {
        var guide = new TerraceGuide((x,z) -> x < -19 || x > -9 || z < -15 || z > -6 ? null
                : new LiveTerrain.Cell(x, z <= -12 ? 103 : 101,z,"grass_block"), new Point(0,104,0), 11,7);
        for (int tick=0; tick<105; tick++) guide.ready(tick);
        assertEquals(new Point(-14,102,-10), guide.lead());
        assertEquals(104, guide.lookout(0).y());
        assertEquals(102, guide.lookout(1).y());
        assertTrue(guide.lookout(0).x() > guide.lookout(1).x());
    }
}
