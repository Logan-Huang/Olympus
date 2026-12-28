package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StonePitsTest {
    private static final BlockPos SITE = new BlockPos(0, 70, 0);

    /** The pond beside the lodge stopped one pit from the east and the next one from the north. */
    @Test void waterThatOneHasMetIsThereFromEverySide() {
        var pits = new StonePits();
        var pond = new BlockPos(20, 68, 0);
        pits.water(pond);
        assertTrue(pits.isWet(new StonePit(new BlockPos(12, 70, 0), Direction.EAST)));
        assertTrue(pits.isWet(new StonePit(new BlockPos(20, 70, 14), Direction.NORTH)));
        assertTrue(pits.isWet(new StonePit(new BlockPos(12, 70, 4), Direction.EAST)), "right beside the room");
        assertFalse(pits.isWet(new StonePit(new BlockPos(24, 70, 0), Direction.EAST)), "it leads away from there");
        assertFalse(pits.isWet(new StonePit(new BlockPos(12, 70, 0), Direction.WEST)));
        assertFalse(pits.isWet(new StonePit(new BlockPos(12, 90, 0), Direction.EAST)), "a pond far below is nobody's trouble");
    }

    @Test void twoBeginPitsAndTheNextOneWhenAStairIsDown() {
        var pits = new StonePits();
        assertEquals(Integer.MAX_VALUE, pits.places(SITE, 0, 100), "there may be bare rock all round");
        pits.bare(new BlockPos(20, 70, -25), 100);
        assertEquals(2, pits.places(SITE, 0, 100), "the first two pits");
        assertEquals(Integer.MAX_VALUE, pits.places(new BlockPos(400, 70, 0), 0, 100), "nobody has looked over there");
        assertEquals(2, pits.places(SITE, 90, 100));
        assertEquals(3, pits.places(SITE, 100, 100), "half a stack each is home sooner");
        assertEquals(8, pits.places(SITE, 300, 100), "a lodge");
        assertEquals(8, pits.places(SITE, 600, 100), "level ground for more is scarce");

        var first = new StonePit(new BlockPos(12, 70, 0), Direction.EAST);
        pits.add(first, SITE);
        first.enter(new UUID(0, 1), 100);
        assertEquals(2, pits.places(SITE, 0, 100), "its stair is not down yet, and one more begins beside it");
        first.foot(5);
        for (int step = 1; step <= 5; step++) for (var pos : first.cells(step)) first.opened(pos);
        assertTrue(first.ready());
        assertEquals(3, pits.places(SITE, 0, 100), "the one in it, and two more begin. Nobody waits in a room as narrow as this for a second place");
        for (int step = 6; step <= 8; step++) for (int lane = 0; lane <= 1; lane++) for (int up = 0; up <= 1; up++) first.opened(first.tread(step, lane).above(up));
        assertTrue(first.stances().size() >= 4 && first.stances().size() < 8, "wide enough for one: " + first.stances().size());
        assertEquals(3, pits.places(SITE, 0, 100), "two would stand in each other's way");
        for (int step = 9; step <= 10; step++) for (int lane = 0; lane <= 1; lane++) for (int up = 0; up <= 1; up++) first.opened(first.tread(step, lane).above(up));
        assertTrue(first.stances().size() >= 8 && first.stances().size() < 12, "wide enough for two: " + first.stances().size());
        assertEquals(4, pits.places(SITE, 0, 100), "a second one finds stone there");
        first.enter(new UUID(0, 2), 100);
        assertEquals(4, pits.places(SITE, 0, 100), "and a third one has no place yet");
        // A hole that is given up is no place, and neither is one far away.
        first.close("water");
        assertEquals(2, pits.places(SITE, 0, 100));
        pits.add(new StonePit(new BlockPos(200, 70, 0), Direction.EAST), SITE);
        assertEquals(2, pits.places(SITE, 0, 100));
    }

    /** While the first pickaxes are made somebody digs through the earth by hand, and nobody else without one goes where only rock is left. */
    @Test void withoutAPickaxeOnlyAStairInTheEarthIsWorthTheWay() {
        var pits = new StonePits();
        var pit = new StonePit(new BlockPos(12, 70, 0), Direction.EAST);
        pits.add(pit, SITE);
        var hand = new UUID(0, 7);
        assertSame(pit, pits.near(hand, SITE, pos -> true, true, 100));
        for (int step = 1; step <= 3; step++) for (var pos : pit.cells(step)) pit.opened(pos);
        assertSame(pit, pits.near(hand, SITE, pos -> true, true, 100));
        pit.hard(4);
        assertNull(pits.near(hand, SITE, pos -> true, true, 100), "the fourth step begins with rock");
        assertSame(pit, pits.near(hand, SITE, pos -> true, 100), "that is for whoever has a pickaxe");
        // Under the rock there is earth again.
        for (var pos : pit.cells(4)) pit.opened(pos);
        assertSame(pit, pits.near(hand, SITE, pos -> true, true, 100));
        pit.foot(9);
        for (int step = 5; step <= 9; step++) for (var pos : pit.cells(step)) pit.opened(pos);
        assertTrue(pit.ready());
        assertNull(pits.near(hand, SITE, pos -> true, true, 100), "stones are all that is left to do there");
    }
}
