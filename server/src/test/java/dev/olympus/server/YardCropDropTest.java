package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Step;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class YardCropDropTest {
    // West stair and lower aisle from the split-worker trace. At x=100.821 the body overlaps the wheat.
    private static final Cell STAIR = new Cell(99, -49, 101), AISLE = new Cell(100, -51, 101),
            WHEAT = new Cell(101, -51, 101), PATH = new Cell(99, -51, 102), TURN = new Cell(100, -51, 102);
    private static final Cell MIN = new Cell(99, -51, 101), MAX = new Cell(101, -49, 102);

    private static final class Yard implements SchematicRoute.Ground {
        final Map<Cell, Double> heights = Map.of(STAIR, -49.0, PATH, -50.0625, TURN, -51.0, AISLE, -51.0,
                WHEAT, -50.0625, WHEAT.offset(0, 0, 1), -50.0);
        Set<Cell> hidden = Set.of();
        @Override public boolean known(Cell at) { return !hidden.contains(at); }
        @Override public boolean clear(Cell at) { return known(at) && at.y() > -51; }
        @Override public double stand(Cell at) { return known(at) ? heights.getOrDefault(at, Double.NaN) : Double.NaN; }
        @Override public boolean planted(Cell soil) {
            assertTrue(known(soil) && known(soil.offset(0, 1, 0)), "Unobserved crop read");
            return soil.equals(WHEAT);
        }
    }

    @Test void stepsDownViaThePathInsteadOfFallingAgainstThePlantedEdge() {
        var yard = new Yard();
        var route = SchematicRoute.find(yard, STAIR, AISLE, MIN, MAX, 20);
        assertEquals(List.of(STAIR, PATH, TURN, AISLE), route.stream().map(Step::feet).toList());
        assertEquals(4, SchematicRoute.reach(yard, Map.of(STAIR, 0.0), -49, MIN, MAX, 20, false).get(AISLE).cost());
        for (int i = 1; i < route.size(); i++) assertTrue(SchematicRoute.intact(yard, route.get(i - 1), route.get(i)));
        yard.hidden = Set.of(PATH);
        assertTrue(SchematicRoute.find(yard, STAIR, AISLE, MIN, MAX, 20).isEmpty());
    }

    @Test void rechecksTheForwardCropBeforeTakingAnOldDrop() {
        var yard = new Yard();
        for (var hidden : List.of(WHEAT, WHEAT.offset(0, 1, 0))) {
            yard.hidden = Set.of(hidden);
            var old = SchematicRoute.find(yard, STAIR, AISLE, MIN, MAX, 20);
            assertEquals(2, old.size());
            yard.hidden = Set.of();
            assertFalse(SchematicRoute.intact(yard, old.getFirst(), old.getLast()));
        }
    }

    @Test void protectsDirectFallsButKeepsLevelTravelAndDropsParallelToTheBed() {
        var yard = new Yard();
        assertFalse(SchematicRoute.canStep(yard, AISLE.offset(0, 2, 0), -49, WHEAT, yard.stand(WHEAT)));
        assertTrue(SchematicRoute.canStep(yard, WHEAT.offset(0, 0, 1), -50, WHEAT, yard.stand(WHEAT)));
        assertTrue(SchematicRoute.canStep(yard, TURN.offset(0, 2, 0), -49, AISLE, -51));
        assertTrue(SchematicRoute.canStep(yard, STAIR.offset(0, -1, 0), -50, AISLE, -51));
    }
}
