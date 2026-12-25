package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoutePlanTest {
    /** Level ground that ends in a wall two blocks high, seen from the top: down is one step, back up is none. */
    private static final RoutePlan.Ground LEDGE = new RoutePlan.Ground() {
        private double floor(Cell cell) { return cell.x() < 6 ? 0 : -2; }
        @Override public Surface at(Cell cell) { return new Surface(floor(cell), true); }
        @Override public LandRoute.Look across(Cell cell, double from) {
            return Math.abs(cell.z()) > 5 || cell.x() < -5 ? LandRoute.Look.BARRIER : floor(cell) > from + 1.25 ? LandRoute.Look.BARRIER
                    : LandRoute.Look.floor(new Surface(floor(cell), true, true));
        }
        @Override public double eyes() { return 1.62; }
    };

    private static boolean jumpsDown(double height) {
        var plan = new RoutePlan(12.5, height, 0.5, 1, true);
        plan.begin(new Cell(0, 0), new Surface(0, true), null);
        for (int i = 0; i < 500 && !plan.advance(0.5, 0.5, LEDGE, 12); i++) assertTrue(plan.searching());
        return plan.take().stream().anyMatch(step -> step.y() < -1);
    }

    @Test void nobodyJumpsDownAWallForAPlaceOfUnknownHeight() {
        assertTrue(jumpsDown(-2), "the place lies down there");
        assertFalse(jumpsDown(0), "the place lies up here");
        assertFalse(jumpsDown(Double.NaN), "any ground in that column will do");
    }
}
