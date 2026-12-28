package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class SiteWalksTest {
    private final Set<BlockPos> done = new HashSet<>();
    /** A plot from 100, 100 to 110, 120. */
    private final SiteWalks walks = new SiteWalks(new BlockPos(100, 64, 100), 10, 20, (kind, pos) -> done.contains(pos));
    private final SiteWalks.Walker one = walks.new Walker();
    private int now;

    private boolean pack = true;

    private SiteWalks.Round at(Object walk, String kind, BlockPos cell, double x, double z) { return one.tick(now++, walk, false, kind, cell, kind == null ? null : () -> pack, "walking to 1, 2, 3", x, 64, z); }

    @Test void aWayTakesAllRoutesUntilTheBuilderStops() {
        var cell = new BlockPos(98, 64, 103);
        for (int i = 0; i < 5; i++) at("route", "PLACE", cell, 97, 101 + 0.25 * i);
        for (int i = 5; i < 8; i++) at("last block", "PLACE", cell, 97, 102.25);
        at(null, "PLACE", cell, 97, 102.25);
        one.did("PLACE", cell);
        at(null, null, null, 97, 102.25);
        assertEquals("ways=\"place: 1/8 stood=3 blocks=1/1 round=0/0 corner=0/0 across=0/0 inout=0/0\" jobs=\"place: laid=1/8/0\" putOff=\"\" left=\"\"", walks.line());
    }

    @Test void aCornerBelongsToBothSidesOfThePlot() {
        // Along the west side to its corner, on from there to the north side, then from the west to the east.
        double[][] legs = {{97, 110, 97, 97}, {97, 97, 105, 97}, {97, 105, 105, 97}, {97, 110, 113, 110}, {97, 110, 105, 110}};
        for (var leg : legs) {
            var walk = new Object();
            at(walk, null, null, leg[0], leg[1]);
            at(null, null, null, leg[2], leg[3]);
        }
        assertTrue(walks.line().contains("free walking to *: 5/5 "), walks.line());
        assertTrue(walks.line().contains(" corner=1/1 across=1/1 inout=1/1\""), walks.line());
    }

    @Test void aWayRoundSomethingIsHalfAsLongAgain() {
        var walk = new Object();
        for (double[] at : new double[][]{{90, 100}, {90, 104}, {94, 104}, {94, 100}}) at(walk, "CLEAR", BlockPos.ZERO, at[0], at[1]);
        at(null, "CLEAR", BlockPos.ZERO, 94, 100);
        assertTrue(walks.line().contains("clear: 1/4 stood=1 blocks=12/4 round=1/4 "), walks.line());
    }

    @Test void aLongWayRoundIsToldWhenItEndsAndAShortOneIsNot() {
        var walk = new Object();
        for (int i = 0; i < 60; i++) assertNull(at(walk, "PLACE", BlockPos.ZERO, 90 + 0.2 * i, 100));
        for (int i = 60; i > 0; i--) assertNull(at(walk, "PLACE", BlockPos.ZERO, 90 + 0.2 * i, 101));
        var round = at(null, null, null, 90, 101);
        assertEquals("place", round.aim());
        assertEquals(new BlockPos(90, 64, 100), new BlockPos(round.fromX(), round.fromY(), round.fromZ()));
        assertEquals(120, round.ticks());
        assertNull(at(null, null, null, 90, 101));
        for (int i = 0; i < 40; i++) at(walk, "PLACE", BlockPos.ZERO, 90 + 0.2 * (i % 20), 100);
        assertNull(at(null, null, null, 90, 100));
    }

    @Test void aJobWithoutItsBlockIsToldFromOneThatLosesIt() {
        var cell = new BlockPos(1, 1, 1);
        pack = false;
        at("way", "PLACE", cell, 90, 90);
        pack = true;
        at(null, "PLACE", cell, 90, 90);
        at("way", "PLACE", cell, 90, 90);
        one.did("PLACE", cell);
        at("way", "PLACE", cell.above(), 90, 90);
        at(null, "PLACE", cell.above(), 90, 90);
        pack = false;
        at("way", "PLACE", cell.above(), 90, 90);
        at(null, null, null, 90, 90);
        assertTrue(walks.line().contains("jobs=\"place lacking the block: laid=1/2/0; place losing the block: left=1/2/0\""), walks.line());
    }

    @Test void tellsWhatCameOfTheWay() {
        var mine = new BlockPos(1, 1, 1);
        var theirs = new BlockPos(2, 1, 1);
        var hard = new BlockPos(3, 1, 1);
        var other = new BlockPos(4, 1, 1);
        for (var cell : new BlockPos[]{mine, theirs, hard, other}) {
            at("way", "PLACE", cell, 90, 90);
            if (cell == mine) one.did("PLACE", cell);
            if (cell == theirs) done.add(cell);
            if (cell == hard) one.putOff("PLACE", cell, "cannot reach 3, 1, 1");
            at(null, null, null, 90, 90);
        }
        assertTrue(walks.line().endsWith("jobs=\"place: laid=1/1/0 others=1/1/0 put_off=1/1/0 left=1/1/0\" putOff=\"place cannot reach *=1/1/0\" left=\"place walking to *=1/1/0\""), walks.line());
    }

    @Test void aBlockThatIsPutOffAfterAllCountsAsPutOffAndOneOfAnotherCellDoesNotCount() {
        var cell = new BlockPos(1, 1, 1);
        at("way", "PLACE", cell, 90, 90);
        one.did("PLACE", cell);
        one.putOff("PLACE", cell, "cannot fix 1, 1, 1");
        one.did("PLACE", cell.above());
        at(null, null, null, 90, 90);
        assertTrue(walks.line().contains("jobs=\"place: put_off=1/1/0\""), walks.line());
    }

    @Test void aJobWithoutAWayAndAPauseDoNotCount() {
        at(null, "PLACE", BlockPos.ZERO, 90, 90);
        at("way", null, null, 90, 90);
        now += 40;
        at("way", null, null, 120, 90);
        at(null, null, null, 120.2, 90);
        assertEquals("ways=\"free walking to *: 2/1 stood=0 blocks=0/0 round=0/0 corner=0/0 across=0/0 inout=0/0\" jobs=\"\" putOff=\"\" left=\"\"", walks.line());
    }

    @Test void theNextBlockOnTheSameWayDoesNotBreakIt() {
        var first = new BlockPos(1, 1, 1);
        at("way", "PLACE", first, 90, 90);
        one.did("PLACE", first);
        at("way", "PLACE", first.above(), 90.2, 90);
        at(null, "PLACE", first.above(), 90.4, 90);
        assertTrue(walks.line().contains("place: 1/2 stood=0") && walks.line().contains("jobs=\"place: laid=1/1/0\""), walks.line());
    }
}
