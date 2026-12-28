package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.Jostle.Body;
import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.Set;

class JostleTest {
    private static final Body HERE = new Body(24.5, 11, 3.5, 0, 0);

    /** Up one block, from the third row to the fourth. */
    private static boolean jump(Body other) { return Jostle.meets(HERE, 0, 1, Jostle.FLIGHT, other); }

    @Test void aJumpWaitsForSomebodyWhoComesAcross() {
        assertTrue(jump(new Body(26.5, 12, 4.5, -0.28, 0)));
        assertTrue(jump(new Body(24.7, 12, 4.4, 0, 0)), "in the way");
    }

    @Test void nobodyWaitsForThoseWhoGoOrStayElsewhere() {
        assertFalse(jump(new Body(26.5, 12, 4.5, 0.28, 0)), "goes away");
        assertFalse(jump(new Body(25.5, 12, 4.5, 0, 0)), "works on the next block");
        assertFalse(jump(new Body(24.5, 7, 4.5, 0, 0)), "a floor below");
        assertFalse(jump(new Body(28.5, 12, 4.5, -0.1, 0)), "is not there before the landing");
    }

    @Test void frictionIsNoPace() {
        // At a run a body goes 0.28 a tick, and 0.153 of that is left for the next one.
        assertTrue(jump(Body.of(27, 12, 4.5, -0.153, 0, true)));
        assertFalse(jump(new Body(27, 12, 4.5, -0.153, 0)));
    }

    /** A roof that ends at x = 25, eleven blocks over the ground, and a step of two blocks at x = 20. */
    private static final SchematicRoute.Ground ROOF = new SchematicRoute.Ground() {
        @Override public boolean clear(Cell c) { return c.y() >= (c.x() >= 25 ? 0 : c.x() < 20 ? 9 : 11); }
        @Override public double stand(Cell c) { return Double.NaN; }
    };

    @Test void onlyADeepEdgeCounts() {
        assertTrue(Jostle.edge(ROOF, new Cell(24, 11, 3), new Cell(24, 11, 4)));
        assertFalse(Jostle.edge(ROOF, new Cell(22, 11, 3), new Cell(22, 11, 4)));
        assertFalse(Jostle.edge(ROOF, new Cell(20, 11, 3), new Cell(20, 11, 4)), "two blocks hurt nobody");
    }

    @Test void aBodyBrakesOnlyBeforeItSlidesOver() {
        assertTrue(Jostle.slides(ROOF, 25.1, 11, 3.5, 0.15, 0));
        assertFalse(Jostle.slides(ROOF, 25.1, 11, 3.5, 0.02, 0), "stands");
        assertFalse(Jostle.slides(ROOF, 24.5, 11, 3.5, 0.15, 0), "comes to rest on the last block");
        assertFalse(Jostle.slides(ROOF, 25.1, 11, 3.5, -0.15, 0), "goes back");
        assertFalse(Jostle.slides(ROOF, 19.9, 11, 3.5, -0.15, 0), "two blocks hurt nobody");
    }

    /** From a log: somebody waits on a wall one block wide, a mate jumps down beside, and eight ticks later the feet are over the edge. */
    @Test void aPushOnAWallIsStoppedInTime() {
        double[][] ticks = {{24.87, 0.04}, {24.90, 0.09}, {24.99, 0.12}, {25.11, 0.10}, {25.21, 0.06}, {25.27, 0.03}, {25.30, 0.02}};
        int first = 0;
        while (first < ticks.length && !Jostle.slides(ROOF, ticks[first][0], 11, 3.5, ticks[first][1], 0)) first++;
        assertTrue(first < ticks.length - 2, "crouches at tick " + first);
    }
}
