package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerchLeapTest {
    private static final Vec3 PILLAR = new Vec3(.5, 2, .5), EAST = new Vec3(1.5, 0, .5), WEST = new Vec3(-.5, 0, .5), NORTH = new Vec3(.5, 0, -.5);

    private static double score(Vec3 feet, Vec3 outward, Vec3... foes) { return Footwork.landing(PILLAR, feet, List.of(foes), outward); }

    @Test void theFarSideFromOneCreeper() {
        var creeper = new Vec3(9, 0, .5);
        assertTrue(score(WEST, Vec3.ZERO, creeper) > score(EAST, Vec3.ZERO, creeper));
    }

    @Test void theNearestOfSeveralCounts() {
        var east = new Vec3(9, 0, .5);
        var west = new Vec3(-6, 0, .5);
        assertTrue(score(NORTH, Vec3.ZERO, east, west) > score(WEST, Vec3.ZERO, east, west));
    }

    @Test void ratherOffTheWallThanAgainstIt() {
        var creeper = new Vec3(.5, 0, -8);
        var outward = new Vec3(1, 0, 0);
        assertTrue(score(EAST, outward, creeper) > score(WEST, outward, creeper));
    }

    @Test void neverDownNextToOneThatIsStillFurtherOffUpHere() {
        var creeper = new Vec3(4.5, 0, .5);
        assertEquals(-Double.MAX_VALUE, score(EAST, Vec3.ZERO, creeper));
        assertTrue(score(WEST, Vec3.ZERO, creeper) > 0);
    }
}
