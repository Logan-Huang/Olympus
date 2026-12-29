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

    /** A hedge with a gap in the west, and straight ahead a cut three blocks deep. It is in view for so many blocks. */
    private static RoutePlan.Ground cut(int length, LandRoute.Look end, boolean slope) {
        return new RoutePlan.Ground() {
            @Override public boolean slopes(Cell cell, double from) { return slope; }
            @Override public Surface at(Cell cell) { return cell.z() > 0 ? Surface.UNKNOWN : new Surface(0, true); }
            @Override public LandRoute.Look across(Cell cell, double from) {
                if (cell.z() <= 0) return cell.z() < -3 || Math.abs(cell.x()) > 9 || from < -1 ? LandRoute.Look.BARRIER : LandRoute.Look.floor(new Surface(0, true, true));
                if (cell.x() == 4) return cell.z() > length ? end : LandRoute.Look.floor(new Surface(-3, true, true));
                return cell.x() == -5 && from > -1 ? LandRoute.Look.UNSEEN : LandRoute.Look.BARRIER;
            }
            @Override public double eyes() { return 1.62; }
        };
    }

    private static boolean jumpsIn(int length) { return jumpsIn(length, LandRoute.Look.UNSEEN, -3, false); }

    /** Within two pieces: where the first ends at the edge of the cut, somebody looks over it from there. */
    private static boolean jumpsIn(int length, LandRoute.Look end, double goal, boolean slope) {
        var plan = new RoutePlan(4.5, goal, 20.5, 1, true);
        var from = new Cell(0, 0);
        for (int piece = 0; piece < 2; piece++) {
            plan.begin(from, new Surface(0, true), null);
            for (int i = 0; i < 500 && !plan.advance(from.x() + 0.5, from.z() + 0.5, cut(length, end, slope), 12); i++) assertTrue(plan.searching());
            var steps = plan.take();
            if (steps.stream().anyMatch(step -> step.y() < -1)) return true;
            if (steps.isEmpty()) return false;
            from = steps.getLast().cell();
        }
        return false;
    }

    @Test void nobodyJumpsIntoAPitWhereAnotherWayMayLeadOn() {
        assertFalse(jumpsIn(1), "two cells, and nothing in view behind them");
        assertFalse(jumpsIn(4), "five");
        assertTrue(jumpsIn(12), "the cut is in view for twelve blocks");
        assertTrue(jumpsIn(30), "the goal itself is in view");
    }

    @Test void aHillsideThatGoesOnDownwardsIsNoPit() {
        assertTrue(jumpsIn(4, LandRoute.Look.BELOW, -9, true), "the ground ends because it falls on, and the goal lies down there");
        assertFalse(jumpsIn(4, LandRoute.Look.BELOW, -9, false), "from the edge nothing shows behind it that somebody can walk down to");
        assertFalse(jumpsIn(4, LandRoute.Look.BELOW, -3, true), "the goal lies no lower, so whoever goes on down has to come up again");
        assertFalse(jumpsIn(4, LandRoute.Look.UNSEEN, -9, true), "nobody knows what comes behind it");
    }
}
