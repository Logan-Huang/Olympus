package dev.olympus.server;

import dev.olympus.server.SeenEarth.Kind;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeenEarthTest {
    private static final BlockPos FROM = new BlockPos(0, 64, 0), TO = new BlockPos(25, 64, 13);

    /** A hill from the east wall on, one block higher for every two, with earth on it. Rock everywhere else. */
    private static Kind hill(BlockPos at) {
        int top = 63 + Math.max(0, (at.getX() - 26) / 2);
        return at.getY() > top ? Kind.FREE : at.getX() > 26 ? Kind.SOIL : Kind.OTHER;
    }

    private static List<BlockPos> all(Function<BlockPos, Kind> seen) {
        var earth = new SeenEarth(FROM, TO, EarthLoad.FARTHEST);
        int ticks = 1;
        while (!earth.look(seen)) assertTrue(++ticks <= 8, "a bounded number of columns a tick");
        return earth.found();
    }

    @Test void findsTheEarthOnTheHillAtItsOwnHeight() {
        var found = all(SeenEarthTest::hill);
        assertTrue(found.contains(new BlockPos(34, 67, 4)), () -> "" + found);
        assertTrue(found.stream().allMatch(at -> at.getX() > 26));
    }

    @Test void whatNobodyHasSeenIsNotThere() {
        assertTrue(all(at -> Kind.UNSEEN).isEmpty());
        // Only the ground itself is known and nothing about the cell over it.
        assertTrue(all(at -> at.getY() <= 63 ? Kind.SOIL : Kind.UNSEEN).isEmpty());
        var north = all(at -> at.getZ() < 0 ? at.getY() > 63 ? Kind.FREE : Kind.SOIL : Kind.UNSEEN);
        assertFalse(north.isEmpty());
        assertTrue(north.stream().allMatch(at -> at.getZ() < 0));
    }

    @Test void goesThroughACrownButNotThroughWhatStandsOnTheGround() {
        Function<BlockPos, Kind> wood = at -> at.getY() <= 63 ? Kind.SOIL : at.getX() == -5 && at.getY() < 68 ? Kind.OTHER : at.getY() == 68 ? Kind.LEAVES : Kind.FREE;
        assertEquals(new BlockPos(-6, 63, 0), SeenEarth.ground(-6, 0, 64, wood));
        assertNull(SeenEarth.ground(-5, 0, 64, wood), "a trunk");
    }

    @Test void nobodyDigsUnderWater() {
        assertNotEquals(Kind.SOIL, hill(new BlockPos(5, 63, 5)));
        Function<BlockPos, Kind> pond = at -> at.getY() <= 62 ? Kind.SOIL : at.getY() == 63 ? Kind.OTHER : Kind.FREE;
        assertTrue(all(pond).isEmpty());
    }
}
