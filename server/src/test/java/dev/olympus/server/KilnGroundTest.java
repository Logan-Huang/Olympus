package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class KilnGroundTest {
    private static final int[] YARD = {0, 0, 29, 29};
    private static final Cell HOUSE = new Cell(15, 64, 15);
    /** Water, or what nobody has seen. */
    private static final int NONE = -1;

    /** Ground whose feet are at the given height in each column. */
    private record Land(IntBinaryOperator feet) implements SchematicRoute.Ground {
        @Override public double stand(Cell at) { return feet.applyAsInt(at.x(), at.z()) == at.y() ? at.y() : Double.NaN; }
        @Override public boolean clear(Cell at) {
            int y = feet.applyAsInt(at.x(), at.z());
            return y != NONE && at.y() >= y;
        }
    }

    private static Cell choose(Cell from, IntBinaryOperator feet) {
        var land = new Land(feet);
        var ways = SchematicRoute.reach(land, Map.of(from, 0.0), from.y(), new Cell(0, 50, 0), new Cell(29, 90, 29), YardReach.MOST, true);
        return new KilnGround(land, YARD, ways, at -> true).choose();
    }

    @Test void onLevelGroundItIsAnEdgeOfTheYard() {
        var at = choose(HOUSE, (x, z) -> 64);
        assertTrue(at.x() == 0 || at.x() == 29 || at.z() == 0 || at.z() == 29, at.toString());
    }

    /** The lodge of the 25th: the corner in the south west lies behind an arm of the pond, and there is a hill in the north and in the east. */
    @Test void notBehindAnArmOfThePond() {
        IntBinaryOperator lodge = (x, z) -> x >= 4 && x <= 7 && z >= 20 || x < 8 && z == 20 || x < 0 && z < 24 ? NONE : z < 0 ? 69 : x > 29 ? 68 : 64;
        var at = choose(HOUSE, lodge);
        assertEquals(29, at.z(), "the south side: " + at);
        assertTrue(at.x() > 7, "this side of the arm: " + at);
    }

    /** The shore of that lodge again: furnaces stood at 150 to 152 and from 156 on, with an arm of the pond between them. */
    @Test void theRowEndsAtAnArmOfTheWater() {
        var land = new Land((x, z) -> x >= 9 && x <= 10 && z >= 24 ? NONE : 64);
        var at = new Cell(16, 64, 29);
        var row = KilnGround.row(at, SchematicRoute.reach(land, Map.of(at, 0.0), 64, new Cell(0, 50, 0), new Cell(29, 90, 29), YardReach.MOST, true));
        assertTrue(row.contains(new Cell(11, 64, 29)));
        assertTrue(row.contains(new Cell(29, 64, 29)));
        assertTrue(row.contains(new Cell(29, 64, 20)), "round the corner of the yard");
        assertFalse(row.contains(new Cell(8, 64, 29)), "six blocks back and six down to the water again");
        assertFalse(row.contains(new Cell(6, 64, 29)));
    }

    @Test void notUpAndDownAHillside() {
        var at = choose(new Cell(15, 64, 27), (x, z) -> z >= 26 ? 64 : 64 + (28 - z) / 3 + Math.floorMod(x, 2));
        assertEquals(29, at.z(), "the shore: " + at);
    }

    @Test void aStepIsNoHindranceAndACliffIs() {
        assertEquals(0, choose(new Cell(1, 64, 5), (x, z) -> x >= 2 || z < 0 || z > 29 ? NONE : z < 9 ? 64 : 65).x(), "one step");
        assertNull(choose(new Cell(1, 64, 5), (x, z) -> x < 0 ? 70 : x < 2 ? 64 : NONE), "the ground outside is a bank");
    }

    /** Six places near the house are better than thirteen that are a long way off. */
    @Test void somePlacesNearByAreBetterThanAllOfThemFarAway() {
        IntBinaryOperator land = (x, z) -> x < 0 ? z >= 12 && z <= 17 ? 64 : NONE : x > 29 ? 64 : z < 0 || z > 29 ? NONE : 64;
        assertEquals(0, choose(new Cell(2, 64, 15), (x, z) -> x > 29 && (z < 24) ? NONE : land.applyAsInt(x, z)).x());
        assertEquals(29, choose(HOUSE, land).x(), "just as near");
    }

    @Test void whatNobodyHasSeenIsNoGround() {
        assertNull(choose(HOUSE, (x, z) -> x < 0 || z < 0 || x > 29 || z > 29 ? NONE : 64));
        assertNull(choose(HOUSE, (x, z) -> x < 0 || z < 0 || x > 29 || z > 29 ? Math.floorMod(x + z, 2) == 0 ? 64 : NONE : 64));
    }

    @Test void theYardOfOthersStaysFree() {
        var land = new Land((x, z) -> 64);
        var ways = SchematicRoute.reach(land, Map.of(HOUSE, 0.0), 64, new Cell(0, 50, 0), new Cell(29, 90, 29), YardReach.MOST, true);
        assertEquals(29, new KilnGround(land, YARD, ways, at -> at.x() > 29).choose().x());
    }
}
