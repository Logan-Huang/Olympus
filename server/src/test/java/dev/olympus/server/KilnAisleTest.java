package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class KilnAisleTest {
    private static final int[] YARD = {0, 0, 29, 29};
    /** Water, or what nobody has seen. */
    private static final int NONE = -1;
    private static final IntBinaryOperator LEVEL = (x, z) -> 64;

    /** Ground whose feet are at the given height in each column. */
    private record Land(IntBinaryOperator feet) implements SchematicRoute.Ground {
        @Override public double stand(Cell at) { return feet.applyAsInt(at.x(), at.z()) == at.y() ? at.y() : Double.NaN; }
        @Override public boolean clear(Cell at) {
            int y = feet.applyAsInt(at.x(), at.z());
            return y != NONE && at.y() >= y;
        }
    }

    private static boolean closes(IntBinaryOperator land, List<Cell> furnaces, Cell at, Cell feet) { return closes(land, YARD, furnaces, List.of(), at, feet); }
    private static boolean closes(IntBinaryOperator land, int[] yard, List<Cell> furnaces, List<Cell> others, Cell at, Cell feet) {
        return KilnAisle.closes(new Land(land), yard, furnaces, others, at, feet, true);
    }
    private static Cell at(int x, int z) { return new Cell(x, 64, z); }

    @Test void twoCellsBehindTheFirstLineStayFree() {
        assertFalse(KilnAisle.kept(YARD, 0, 5), "the path itself is refused elsewhere");
        assertFalse(KilnAisle.kept(YARD, -1, 5), "the first line");
        assertTrue(KilnAisle.kept(YARD, -2, 5));
        assertTrue(KilnAisle.kept(YARD, -3, 5));
        assertFalse(KilnAisle.kept(YARD, -4, 5), "the second line, opposite");
        assertTrue(KilnAisle.kept(YARD, -1, -1), "the corner, where two lines would meet");
        assertTrue(KilnAisle.kept(YARD, -3, 32));
        assertFalse(KilnAisle.kept(YARD, 33, 5));
    }

    @Test void oneLineAlongThePathShutsNobodyIn() {
        var row = new ArrayList<Cell>();
        for (int z = 0; z < 30; z++) {
            assertFalse(closes(LEVEL, row, at(-1, z), at(0, z)), "place " + z);
            row.add(at(-1, z));
        }
    }

    @Test void norDoesASecondLineOpposite() {
        var both = new ArrayList<Cell>();
        for (int z = 4; z < 12; z++) both.add(at(-1, z));
        for (int z = 4; z < 12; z++) {
            assertFalse(closes(LEVEL, both, at(-4, z), at(-3, z)), "place " + z);
            both.add(at(-4, z));
        }
    }

    /**
     * An order of the 26th: two lines along the west side, a hollow south of them that nobody walks through both ways, and the north end built over
     * but for one cell. Whoever worked between the lines was shut in by the last furnace.
     */
    @Test void theLastWayOutStaysOpen() {
        IntBinaryOperator hollow = (x, z) -> x < 0 && z > 8 ? 60 : 64;
        var rows = new ArrayList<Cell>();
        for (int z = 0; z <= 8; z++) rows.add(at(-1, z));
        for (int z = 0; z <= 8; z++) rows.add(at(-4, z));
        assertFalse(closes(hollow, rows, at(-2, 0), at(-2, 1)), "one cell of the end is still open");
        rows.add(at(-2, 0));
        assertTrue(closes(hollow, rows, at(-3, 0), at(-3, 1)), "from inside");
        assertTrue(closes(hollow, rows, at(-3, 0), at(-3, -1)), "set down from outside, and those inside have no way left");
    }

    @Test void aLongWayRoundIsNoWayOut() {
        var rows = new ArrayList<Cell>();
        for (int z = 0; z <= 11; z++) {
            rows.add(at(-1, z));
            rows.add(at(-4, z));
        }
        assertFalse(closes(LEVEL, rows, at(-3, 11), at(-3, 12)));
        rows.add(at(-3, 11));
        assertTrue(closes(LEVEL, rows, at(-2, 11), at(-2, 12)), "twelve blocks back to the other end");
    }

    @Test void nobodySetsAFurnaceIntoTheirOwnWayOut() {
        IntBinaryOperator shelf = (x, z) -> x >= 0 || x >= -6 && z == 5 ? 64 : NONE;
        assertTrue(closes(shelf, List.of(), at(-3, 5), at(-4, 5)));
        assertFalse(closes(shelf, List.of(), at(-6, 5), at(-5, 5)));
    }

    @Test void onTopOfAnotherItTakesNothing() {
        IntBinaryOperator shelf = (x, z) -> x >= 0 || x >= -6 && z == 5 ? 64 : NONE;
        assertFalse(closes(shelf, List.of(at(-3, 5)), new Cell(-3, 65, 5), at(-4, 5)));
    }

    @Test void farFromThePlotTheOpenGroundIsTheWayOut() {
        assertFalse(closes(LEVEL, List.of(), at(-30, 5), at(-29, 5)));
        IntBinaryOperator tunnel = (x, z) -> z == 5 && x <= -28 ? 64 : NONE;
        assertTrue(closes(tunnel, List.of(), at(-30, 5), at(-29, 5)), "the only way to anywhere");
        assertFalse(closes(tunnel, List.of(), at(-28, 5), at(-29, 5)), "its end");
    }

    /** The yard of a lodge of the 26th, and the ground that its crew stood on north of it. */
    private static final int[] LODGE = {144, 199, 178, 220};
    private static int lodge(int x, int z) { return z <= 193 && x >= 151 && x <= 153 && !(z == 193 && x != 152) ? 65 : x >= 150 && z <= 194 || x >= 154 && z <= 195 ? 66 : 67; }
    private static List<Cell> row() {
        return new ArrayList<>(List.of(new Cell(150, 66, 193), new Cell(153, 65, 192), new Cell(151, 65, 192), new Cell(152, 65, 193), new Cell(153, 65, 191),
                new Cell(154, 66, 194), new Cell(154, 67, 194), new Cell(152, 67, 194), new Cell(152, 68, 194), new Cell(153, 66, 194), new Cell(152, 66, 194)));
    }
    private static final List<Cell> TABLES = List.of(new Cell(153, 66, 193), new Cell(154, 66, 195), new Cell(147, 67, 195));

    /** Somebody set two furnaces down from the same place, stood between four of them and a table, and seven panes lay in one behind them for 2,700 ticks. */
    @Test void nobodyShutsThemselvesInAtTheLodge() {
        var row = row();
        var feet = new Cell(154, 66, 193);
        assertFalse(closes(KilnAisleTest::lodge, LODGE, row, TABLES, new Cell(154, 66, 192), feet), "the east side is open");
        row.add(new Cell(154, 66, 192));
        assertTrue(closes(KilnAisleTest::lodge, LODGE, row, TABLES, new Cell(155, 66, 193), feet));
    }

    /** The crew had seen eight blocks round the plot, and the furnaces stood nine to twelve blocks away from it. */
    @Test void groundThatNobodyHasSeenIsNoWayOut() {
        IntBinaryOperator seen = (x, z) -> z >= 195 || x == 154 && z == 193 || x == 154 && z == 192 || x == 155 && z == 193 ? lodge(x, z) : NONE;
        var row = row();
        assertTrue(closes(seen, LODGE, row, TABLES, new Cell(155, 66, 193), new Cell(154, 66, 193)));
        assertFalse(closes(seen, LODGE, row.subList(0, 3), TABLES, new Cell(155, 66, 193), new Cell(154, 66, 193)), "the first ones wait for no better place");
    }

    /** Two ways lead out, and a table stands in one of them. Somebody could hop over it, and the next furnace goes on top of it or beside it. */
    @Test void aTableIsAWall() {
        IntBinaryOperator lanes = (x, z) -> x >= 0 || x >= -6 && (z == 5 || z == 8) || x == -6 && z > 5 && z < 8 ? 64 : NONE;
        assertFalse(closes(lanes, YARD, List.of(), List.of(), at(-3, 8), at(-6, 6)));
        assertTrue(closes(lanes, YARD, List.of(), List.of(at(-3, 5)), at(-3, 8), at(-6, 6)));
    }

    /** Its one open side is the place where the next one would stand. */
    @Test void noFurnaceLosesItsLastSide() {
        IntBinaryOperator bay = (x, z) -> x == -5 && z != 5 || x == -6 ? NONE : 64;
        assertTrue(closes(bay, YARD, List.of(at(-5, 5)), List.of(), at(-4, 5), at(-3, 5)));
        assertFalse(closes(LEVEL, YARD, List.of(at(-5, 5)), List.of(), at(-4, 5), at(-3, 5)), "it has three others");
    }
}
