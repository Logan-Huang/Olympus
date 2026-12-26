package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.olympus.server.GrassRoute.Cell.*;
import static dev.olympus.server.GrassRoute.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class GrassRouteTest {
    private static final BlockPos LAWN = new BlockPos(3, 82, -5);

    @Test void preferExistingSoilIncludingVanillaDiagonalAndHeightSteps() {
        var cells = Map.of(LAWN.east(), GAP, LAWN.east(2), GRASS,
                LAWN.offset(-1, -1, -1), SOIL, LAWN.offset(-2, 2, -2), GRASS);
        var route = GrassRoute.find(LAWN, p -> cells.getOrDefault(p, BLOCKED));
        assertEquals(SPREADING, route.status());
        assertNull(route.next());
        assertEquals(ISOLATED, GrassRoute.find(LAWN, p -> p.equals(LAWN.offset(0,-2,1)) ? GRASS : BLOCKED).status());
    }

    @Test void onlyProposeTheNextSupportedStepAndReplanAsItGrows() {
        var cells = new java.util.HashMap<>(Map.of(LAWN.east(), GAP, LAWN.east(2), GAP, LAWN.east(3), GRASS));
        for (int i = 1; i <= 2; i++) {
            var route = GrassRoute.find(LAWN, p -> cells.getOrDefault(p, BLOCKED));
            assertEquals(BRIDGE, route.status());
            assertEquals(LAWN.east(i), route.next());
            cells.put(route.next(), SOIL);
        }
        assertEquals(SPREADING, GrassRoute.find(LAWN, p -> cells.getOrDefault(p, BLOCKED)).status());
    }

    @Test void doNotOrderSilkOnAnIncompleteSurveyOrBridgeThroughAClosedWall() {
        assertEquals(SURVEY, GrassRoute.find(LAWN, p -> UNKNOWN).status());
        assertEquals(ISOLATED, GrassRoute.find(LAWN, p -> p.equals(LAWN.east(2)) ? GRASS : BLOCKED).status());
        var calls = new AtomicInteger();
        var result = GrassRoute.find(LAWN, p -> { calls.incrementAndGet(); return SOIL; });
        assertEquals(SURVEY, result.status());
        assertTrue(calls.get() <= 192 * 40);
    }
}
