package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StonePitsTest {
    private static final BlockPos SITE = new BlockPos(0, 70, 0);

    @Test void twoBeginPitsAndTheNextOneWhenAStairIsDown() {
        var pits = new StonePits();
        assertEquals(Integer.MAX_VALUE, pits.places(SITE, 0, 100), "there may be bare rock all round");
        pits.bare(new BlockPos(20, 70, -25), 100);
        assertEquals(2, pits.places(SITE, 0, 100), "the first two pits");
        assertEquals(Integer.MAX_VALUE, pits.places(new BlockPos(400, 70, 0), 0, 100), "nobody has looked over there");
        assertEquals(2, pits.places(SITE, 100, 100));
        assertEquals(3, pits.places(SITE, 150, 100), "a house of stone is worth a third stair at once");
        assertEquals(4, pits.places(SITE, 370, 100), "level ground for more is scarce");

        var first = new StonePit(new BlockPos(12, 70, 0), Direction.EAST);
        pits.add(first, SITE);
        first.enter(new UUID(0, 1), 100);
        assertEquals(2, pits.places(SITE, 0, 100), "its stair is not down yet, and one more begins beside it");
        first.foot(5);
        for (int step = 1; step <= 5; step++) for (var pos : first.cells(step)) first.opened(pos);
        assertTrue(first.ready());
        assertEquals(3, pits.places(SITE, 0, 100), "the one in it, and two more begin. Nobody waits in a room as narrow as this for a second place");
        for (int step = 6; step <= 11; step++) for (int lane = 0; lane <= 1; lane++) for (int up = 0; up <= 1; up++) first.opened(first.tread(step, lane).above(up));
        assertTrue(first.stances().size() >= 12 && first.stances().size() < 24, "wide enough for one: " + first.stances().size());
        assertEquals(3, pits.places(SITE, 0, 100), "two would stand in each other's way");
        for (int step = 7; step < 12; step++) for (int lane = -2; lane <= 2; lane++) for (int up = 0; up <= 1; up++) first.opened(first.tread(step, lane).above(up));
        assertTrue(first.stances().size() >= 24 && first.stances().size() < 36, "wide enough for two: " + first.stances().size());
        assertEquals(4, pits.places(SITE, 0, 100), "a second one finds stone there");
        first.enter(new UUID(0, 2), 100);
        assertEquals(4, pits.places(SITE, 0, 100), "and a third one has no place yet");
        // A hole that is given up is no place, and neither is one far away.
        first.close("water");
        assertEquals(2, pits.places(SITE, 0, 100));
        pits.add(new StonePit(new BlockPos(200, 70, 0), Direction.EAST), SITE);
        assertEquals(2, pits.places(SITE, 0, 100));
    }
}
