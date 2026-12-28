package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlotQuarryTest {
    private static final BlockPos ORIGIN = new BlockPos(100, 60, 200);
    /** All of the hill, and what the crew has seen of it. */
    private final Map<BlockPos, PlotQuarry.Kind> hill = new HashMap<>(), seen = new HashMap<>();
    private final PlotQuarry quarry = new PlotQuarry(ORIGIN, 8, 4);

    private static BlockPos at(int x, int y, int z) { return ORIGIN.offset(x, y, z); }

    /** A column of stone with so much soil on it. */
    private void column(int x, int z, int high, int soil, PlotQuarry.Kind top) {
        for (int y = 0; y < high; y++) hill.put(at(x, y, z), y == high - 1 ? top : y >= high - soil ? PlotQuarry.Kind.OTHER : PlotQuarry.Kind.STONE);
        see(at(x, high - 1, z));
    }

    private void see(BlockPos pos) { if (hill.containsKey(pos)) seen.put(pos, hill.get(pos)); }

    private void look() { quarry.look(new ArrayList<>(seen.keySet()), seen::get); }

    private void cut(BlockPos pos) {
        assertNotNull(seen.remove(pos));
        hill.remove(pos);
        see(pos.below());
        look();
    }

    @Test void highGrassPromisesStoneAndSandDoesNot() {
        column(0, 0, 5, 2, PlotQuarry.Kind.GRASS);
        column(3, 0, 3, 2, PlotQuarry.Kind.GRASS);
        column(5, 0, 2, 2, PlotQuarry.Kind.GRASS);
        column(7, 0, 5, 5, PlotQuarry.Kind.OTHER);
        look();
        assertEquals(0, quarry.stones());
        assertEquals(3 + 1, quarry.hopes());
        assertTrue(quarry.covers(at(0, 4, 0)));
        assertFalse(quarry.covers(at(5, 1, 0)));
        assertFalse(quarry.covers(at(7, 4, 0)));
    }

    @Test void theColumnWithTheMostStoneComesFirstUnlessItIsFar() {
        column(0, 0, 5, 2, PlotQuarry.Kind.GRASS);
        column(3, 0, 3, 2, PlotQuarry.Kind.GRASS);
        look();
        assertEquals(at(0, 4, 0), quarry.next(at(4, 0, 1), pos -> false));
        assertEquals(at(3, 2, 0), quarry.next(at(4, 0, 1), at(0, 4, 0)::equals));
        assertEquals(at(3, 2, 0), quarry.next(at(3, 0, 60), pos -> pos.getX() == ORIGIN.getX()));
    }

    /** A column that has been begun is finished: the earth under the grass, then the stones. */
    @Test void whatIsBegunGoesOnToTheStone() {
        column(0, 0, 4, 2, PlotQuarry.Kind.GRASS);
        look();
        assertEquals(2, quarry.hopes());
        cut(at(0, 3, 0));
        assertEquals(2, quarry.hopes());
        assertTrue(quarry.covers(at(0, 2, 0)));
        cut(at(0, 2, 0));
        assertEquals(0, quarry.hopes());
        assertEquals(1, quarry.stones());
        assertTrue(quarry.open(at(0, 1, 0)));
        assertFalse(quarry.covers(at(0, 1, 0)));
    }

    /** The bank of a hill of nothing but earth. The crew looks into four columns and goes to the pits after that. */
    @Test void nobodyHopesOnAfterFourDryColumns() {
        for (int x = 0; x < 8; x++) column(x, 0, 6, 6, PlotQuarry.Kind.GRASS);
        look();
        assertTrue(quarry.hopes() > 0);
        for (int x = 0; x < 4; x++) {
            assertTrue(quarry.hopes() > 0);
            for (int y = 5; y >= 3; y--) cut(at(x, y, 0));
        }
        assertEquals(0, quarry.hopes());
        assertNull(quarry.next(at(6, 6, 0), pos -> false));
    }

    /** Nobody digs himself into a hole that he does not get out of with one step. */
    @Test void aColumnDoesNotBecomeAPit() {
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) column(x, z, 6, 2, PlotQuarry.Kind.GRASS);
        look();
        assertTrue(quarry.open(at(1, 5, 1)));
        cut(at(1, 5, 1));
        assertFalse(quarry.open(at(1, 4, 1)));
        // At the open side one goes down as far as one likes.
        cut(at(2, 5, 1));
        cut(at(2, 4, 1));
        assertTrue(quarry.open(at(2, 3, 1)));
        assertTrue(quarry.open(at(1, 4, 1)));
    }

    /** Sand with a stone seen in its side counts, but not one that lies under a whole dune. */
    @Test void aStoneInTheSideCountsUnderALittleSoil() {
        column(0, 0, 5, 2, PlotQuarry.Kind.OTHER);
        see(at(0, 2, 0));
        column(2, 0, 8, 5, PlotQuarry.Kind.OTHER);
        see(at(2, 2, 0));
        for (int y = 3; y < 8; y++) see(at(2, y, 0));
        see(at(0, 3, 0));
        look();
        assertEquals(1, quarry.stones());
        assertTrue(quarry.covers(at(0, 4, 0)));
        assertFalse(quarry.covers(at(2, 7, 0)));
    }
}
