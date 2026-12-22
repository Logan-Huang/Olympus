package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WheatScoutTest {
    @Test void skipReportsAboveTheBuildLimit() {
        var scout = new WheatScout((x,z) -> new LiveTerrain.Cell(x,320,z,"grass_block"),new Point(0,319,0));
        for (int i = 0; i < 90; i++) scout.ready(pos -> true);
        assertNull(scout.lead());
    }

    @Test void preferFlatReportedSoilOutsideTheCourtyard() {
        var scout = new WheatScout((x,z) -> {
            if (Math.abs(z) > 1) return null;
            if (Math.abs(x-5) <= 1 || Math.abs(x-10) <= 1 || Math.abs(x-16) <= 1)
                return new LiveTerrain.Cell(x,x == 10 ? 102 : 100,z,"grass_block");
            return new LiveTerrain.Cell(x,100,z,"stone");
        },new Point(0,101,0));
        int steps = 0;
        while (!scout.ready(pos -> pos.x() >= 8)) assertTrue(++steps < 100);
        assertEquals(new Point(16,101,0),scout.lead());
    }

    @Test void cannotInferAFieldFromOneReport() {
        var scout = new WheatScout((x,z) -> x == 9 && z == 1
                ? new LiveTerrain.Cell(x,101,z,"short_grass") : null,new Point(0,101,0));
        for (int i = 0; i < 90; i++) scout.ready(pos -> true);
        assertNull(scout.lead());
    }
}
