package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class WalledCellsTest {
    @BeforeAll static void blocks() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    /** The wall behind a beam: the post in front, boards on both sides, stone above and below, the upper floor behind. */
    private static final Cell BEAM = new Cell(4, 4, 1);
    private static final List<Cell> SIDES = List.of(new Cell(4, 5, 1), new Cell(4, 3, 1), new Cell(3, 4, 1), new Cell(5, 4, 1), new Cell(4, 4, 0), new Cell(4, 4, 2));

    /** Nothing lies side by side. */
    private static final java.util.function.IntFunction<int[]> NONE = t -> new int[0];

    private static BitSet bits(int... at) {
        var out = new BitSet();
        for (int i : at) out.set(i);
        return out;
    }

    @Test void onlyVerifiedBlocksOnAllSixSidesWallACellIn() {
        assertTrue(WalledCells.shut(BEAM, Set.copyOf(SIDES)::contains));
        for (var unverified : SIDES) {
            var others = new HashSet<>(SIDES);
            others.remove(unverified);
            assertFalse(WalledCells.shut(BEAM, others::contains), "still looked for: " + unverified);
        }
        assertFalse(WalledCells.shut(BEAM, c -> false));
    }

    /** The step in front of the house stands with its back to the floor. */
    @Test void onlyAWholeSideWithNothingToSeeThroughCovers() {
        var step = Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        assertTrue(WalledCells.covers(step, Direction.SOUTH));
        assertFalse(WalledCells.covers(step, Direction.NORTH));
        assertTrue(WalledCells.covers(step, Direction.DOWN));
        var slab = Blocks.OAK_SLAB.defaultBlockState();
        assertTrue(WalledCells.covers(slab, Direction.DOWN));
        assertFalse(WalledCells.covers(slab, Direction.UP));
        assertFalse(WalledCells.covers(slab, Direction.EAST));
        assertTrue(WalledCells.covers(slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE), Direction.EAST));
        assertTrue(WalledCells.covers(Blocks.COBBLESTONE.defaultBlockState(), Direction.UP));
        for (var open : List.of(Blocks.GLASS, Blocks.CHEST, Blocks.OAK_FENCE, Blocks.OAK_DOOR, Blocks.TORCH, Blocks.AIR, Blocks.OAK_LEAVES))
            for (var side : Direction.values()) assertFalse(WalledCells.covers(open.defaultBlockState(), side), open + " " + side);
    }

    /** Two unseen cells beside each other vouch for nothing. */
    @Test void aWalledCellIsNoWallForTheNext() {
        var next = SIDES.get(3);
        var walls = new HashSet<Cell>();
        for (int x = 2; x < 8; x++) for (int y = 3; y < 6; y++) for (int z = 0; z < 3; z++) walls.add(new Cell(x, y, z));
        walls.remove(BEAM);
        walls.remove(next);
        assertFalse(WalledCells.shut(BEAM, walls::contains));
        assertFalse(WalledCells.shut(next, walls::contains));
    }

    @Test void theyAreNeverOnTheReceiptAndNeverCountAsStanding() {
        var walled = new WalledCells();
        walled.add(3);
        walled.add(7);
        var done = bits(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        assertEquals(bits(0, 1, 2, 4, 5, 6, 8, 9), walled.seen(done));
        assertEquals(8, walled.seen(done).cardinality());
        assertEquals(10, done.cardinality(), "the crew's own list stays as it is");
        var site = new SchematicArchive.Site("0123456789abcdef", "house", 0, 64, 0, 5, 5, 5, 10, SchematicArchive.encode(walled.seen(done)), List.of(), true);
        assertEquals(8, site.done().cardinality());
        assertFalse(site.done().get(3) || site.done().get(7));
        assertTrue(site.stands());
    }

    /** The corner of the floor of the resume house. It has a wall on it, and nobody sees the ground under any floor. */
    @Test void theGroundUnderTheFloorMayBeTheSixthSideAndAHoleMayNot() {
        var corner = new Cell(1, 0, 1);
        var walls = Set.of(new Cell(1, 1, 1), new Cell(0, 0, 1), new Cell(2, 0, 1), new Cell(1, 0, 0), new Cell(1, 0, 2));
        assertTrue(WalledCells.shut(corner, c -> walls.contains(c) || c.y() < 0));
        assertFalse(WalledCells.shut(corner, walls::contains), "a hole under it, or a house on a bridge");
    }

    @Test void thePlayerReadsWhereTheyAre() {
        // Seven wide and nine deep, as x + 7 * z + 63 * y.
        java.util.function.IntFunction<String> place = t -> WalledCells.place(t % 7, t / 63, t / 7 % 9, 7, 9);
        var walled = new WalledCells();
        assertEquals("", walled.told(place));
        walled.add(1 + 7);
        assertEquals(" One floor block in the northwest corner is covered on every side, so nobody can check it.", walled.told(place));
        walled.add(3 + 7 + 63);
        assertEquals(" One floor block in the northwest corner and one wall block on the north side are covered on every side, so nobody can check them.", walled.told(place));
        walled.add(3 + 7 + 126);
        walled.add(6 + 28);
        assertEquals(" One floor block in the northwest corner, one floor block on the east side and 2 wall blocks on the north side are covered on every side, so nobody can check them.",
                walled.told(place));
        walled.add(3 + 28);
        assertEquals(" 5 blocks inside the house are covered on every side, so nobody can check them.", walled.told(place));
    }

    /** The masonry of a megabase is not read out. */
    @Test void aThickWallIsOnlyCounted() {
        var walled = new WalledCells();
        for (int t = 0; t <= WalledCells.NAMED; t++) walled.add(t);
        assertEquals(" 65 blocks inside the house are covered on every side, so nobody can check them.", walled.told(t -> { throw new AssertionError("named " + t); }));
    }

    @Test void oneWithAnOpenSideIsUnseenAgain() {
        var walled = new WalledCells();
        for (int t : new int[]{3, 7, 9, 20}) walled.add(t);
        assertEquals(List.of(), walled.opened(8, t -> true, NONE));
        assertEquals(List.of(7), walled.opened(8, t -> t != 7, NONE));
        assertFalse(walled.has(7));
        assertEquals(3, walled.count());
        assertEquals(bits(7), walled.seen(bits(3, 7, 9, 20)));
        assertEquals(List.of(), walled.opened(8, t -> t != 7, NONE));
    }

    @Test void eachOfThemHasItsTurn() {
        var walled = new WalledCells();
        for (int t = 0; t < 40; t++) walled.add(t);
        List<Integer> found = List.of();
        for (int turn = 0; turn < 5 && found.isEmpty(); turn++) found = walled.opened(8, t -> t != 33, NONE);
        assertEquals(List.of(33), found);
    }

    /** The row under a wall of a house on the ground, this long, with everything round it but the ground below. */
    private static Set<Cell> foundation(int length) {
        var round = new HashSet<Cell>();
        for (int x = 0; x < length; x++) round.addAll(List.of(new Cell(x, 1, 1), new Cell(x, 0, 0), new Cell(x, 0, 2)));
        round.addAll(List.of(new Cell(-1, 0, 1), new Cell(length, 0, 1)));
        return round;
    }

    /** @param dark so many cells of the row are drawn */
    private static WalledCells.Group row(Set<Cell> walls, int dark) {
        return WalledCells.group(new Cell(3, 0, 1), new WalledCells.Sides() {
            @Override public boolean verified(Cell cell, Cell side) { return side.y() < 0 || walls.contains(side); }
            @Override public boolean dark(Cell cell) { return cell.y() == 0 && cell.z() == 1 && cell.x() >= 0 && cell.x() < dark; }
        });
    }

    @Test void aRowUnderAWallIsCoveredWhenEverySideThatLeadsOutIs() {
        var round = foundation(11);
        var group = row(round, 11);
        assertTrue(group.closed());
        assertEquals(11, group.cells().size());
        for (var side : round) {
            var others = new HashSet<>(round);
            others.remove(side);
            assertFalse(row(others, 11).closed(), "nobody has seen " + side);
        }
        assertFalse(row(round, 9).closed(), "a cell in between that no drawing names may be anything");
    }

    @Test void moreThanAFewStayOpenAndTheOrderSaysSo() {
        assertTrue(row(foundation(WalledCells.GROUP), WalledCells.GROUP).cells().size() <= WalledCells.GROUP);
        var large = row(foundation(40), 40);
        assertTrue(large.closed());
        assertTrue(large.cells().size() > WalledCells.GROUP);
        assertEquals(" 40 blocks side by side, floor on the north side, are covered on every side. Nobody can check or lay them, so they stay open.",
                WalledCells.told(40, WalledCells.place(3, 0, 1, 7, 9)));
        assertEquals("", WalledCells.told(0, ""));
    }

    @Test void theSearchEndsInAHouseThatNobodyHasSeenAtAll() {
        var asked = new int[1];
        var group = WalledCells.group(BEAM, new WalledCells.Sides() {
            @Override public boolean verified(Cell cell, Cell side) { asked[0]++; return false; }
            @Override public boolean dark(Cell cell) { return true; }
        });
        assertFalse(group.closed());
        assertTrue(asked[0] <= 256 * 6, asked[0] + " questions");
    }

    @Test void oneOpenSideOpensTheWholeRowAndNoOther() {
        var walled = new WalledCells();
        for (int t : new int[]{3, 4, 5, 6, 20, 21}) walled.add(t);
        var open = walled.opened(8, t -> t != 5, t -> new int[]{t - 1, t + 1, -1});
        assertEquals(Set.of(3, 4, 5, 6), Set.copyOf(open));
        assertEquals(2, walled.count());
        assertTrue(walled.has(20) && walled.has(21));
    }
}
