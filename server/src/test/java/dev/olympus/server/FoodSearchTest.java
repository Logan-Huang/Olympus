package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class FoodSearchTest {
    @Test void aLongEmptySearchEndsEarlierWhenTheReturnMealIsAtRisk() {
        assertFalse(FoodSearch.turnBack(3, 1499));
        assertTrue(FoodSearch.turnBack(3, 1500));
        assertFalse(FoodSearch.turnBack(4, 1500));
        assertFalse(FoodSearch.turnBack(6, 2999));
        assertTrue(FoodSearch.turnBack(6, 3000));
        assertTrue(FoodSearch.turnBack(2, 2600));
        assertFalse(FoodSearch.turnBack(8, 8999));
    }

    @Test void checksObservedFirstStepsOnLowFlatGroundAndHighPillars() {
        var origin = new NavigationRoute.Cell(-30, 186);
        var flat = new NavigationRoute.Surface(-60, true);
        var seen = new java.util.HashSet<NavigationRoute.Cell>();
        assertTrue(FoodSearch.canLeave(origin, -60, cell -> {
            assertTrue(seen.add(cell));
            return flat;
        }));
        assertTrue(seen.contains(new NavigationRoute.Cell(-29, 187)), "open diagonal");
        assertTrue(seen.size() <= 9);

        var pillar = new NavigationRoute.Surface(318, false);
        var east = new NavigationRoute.Cell(-29, 186);
        assertFalse(FoodSearch.canLeave(origin, 318, cell ->
                cell.equals(origin) ? pillar : NavigationRoute.Surface.UNKNOWN));
        assertFalse(FoodSearch.canLeave(origin, 318, cell ->
                cell.equals(origin) ? pillar : new NavigationRoute.Surface(107, true)));
        assertFalse(FoodSearch.canLeave(origin, 318, cell ->
                cell.equals(origin) ? pillar : new NavigationRoute.Surface(319, true)), "low ceiling");
        assertTrue(FoodSearch.canLeave(origin, 318, cell -> cell.equals(origin) ? pillar
                : cell.equals(east) ? new NavigationRoute.Surface(317, true) : NavigationRoute.Surface.DANGER));
    }

    @Test void rejectsReportsFarAboveOrBelowTheWalker() {
        var herd = new HerdMemory.Sighting("cow", -27, 107, 249, 4, 0);
        assertFalse(FoodSearch.inRange(herd, -30, 318, 186));
        assertFalse(FoodSearch.inRange(herd, -30, -60, 186));
        assertTrue(FoodSearch.inRange(herd, -30, 114, 186));
        assertTrue(FoodSearch.inRange(herd, -27, 107, 129));
    }

    private static List<FoodSearch.Point> all(FoodSearch search, FoodSearch.Usable usable) {
        var points = new ArrayList<FoodSearch.Point>();
        for (var p = search.next(usable); p != null; p = search.next(usable)) points.add(p);
        return points;
    }

    @Test void spiralsOutwardFromTheWorkersBearingToTheLimit() {
        var points = all(new FoodSearch(100, -40, 0, true, 120), (x, z) -> true);
        var first = points.getFirst();
        // Yaw 0 faces south (+Z). The first look-out is one short walk out from the door.
        assertEquals(100, first.x());
        assertEquals(-20, first.z());
        assertEquals(FoodSearch.FIRST, first.radius());
        int previous = 0;
        for (var p : points) {
            double r = Math.hypot(p.x() - 100, p.z() + 40);
            assertTrue(r <= 121, "inside the limit: " + r);
            assertTrue(p.radius() >= previous, "never turns back inward");
            previous = p.radius();
        }
        assertTrue(points.getLast().radius() >= 110, "reaches about a hundred blocks: " + points.getLast().radius());
        // Short legs, no doorstep circling: each stride is under 40 blocks and later
        // points sit well away from home.
        for (int i = 1; i < points.size(); i++) assertTrue(FoodSearch.gap(points.get(i - 1), points.get(i)) < 40);
        long near = points.stream().filter(p -> p.radius() < 40).count();
        assertTrue(near <= 6, "only the first turn stays near home: " + near);
        assertTrue(points.size() < 60, "bounded number of stops: " + points.size());
    }

    @Test void neighboursSweepDifferentWaysAndSkipBlockedGround() {
        var west = new FoodSearch(0, 0, 90, true, 60).next((x, z) -> true);
        assertEquals(-20, west.x());
        assertEquals(0, west.z());
        var clockwise = new FoodSearch(0, 0, 0, true, 60);
        var counter = new FoodSearch(0, 0, 0, false, 60);
        clockwise.next((x, z) -> true);
        counter.next((x, z) -> true);
        // From south, clockwise yaw turns west (−X); the other sweep turns east.
        assertTrue(clockwise.next((x, z) -> true).x() < 0);
        assertTrue(counter.next((x, z) -> true).x() > 0);
        var skipping = new FoodSearch(0, 0, 0, true, 120);
        var points = all(skipping, (x, z) -> x < 0 || z > 30);
        assertFalse(points.isEmpty());
        assertTrue(points.stream().allMatch(p -> p.x() < 0 || p.z() > 30));
        assertTrue(skipping.exhausted());
        assertNull(skipping.next((x, z) -> true));
    }

    @Test void rejectsUnboundedSearches() {
        assertThrows(IllegalArgumentException.class, () -> new FoodSearch(0, 0, 0, true, 500));
        assertThrows(IllegalArgumentException.class, () -> new FoodSearch(0, 0, 0, true, 5));
        // A refusing predicate still ends: every call checks a bounded number of points.
        var refused = new FoodSearch(0, 0, 0, true, 120);
        int calls = 0;
        while (refused.next((x, z) -> false) == null && !refused.exhausted() && calls < 100) calls++;
        assertTrue(refused.exhausted());
        assertTrue(calls < 100);
    }
}
