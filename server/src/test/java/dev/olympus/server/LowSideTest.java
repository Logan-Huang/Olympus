package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LowSideTest {
    private static final BlockPos EARTH = new BlockPos(0, 0, 1), WALL = EARTH.above(), FLOOR = EARTH.south();

    /** Neither the wall nor the floor behind it stops the look at this point. */
    private static boolean shows(Vec3 eye, Vec3 point) {
        return new AABB(WALL).clip(eye, point).isEmpty() && new AABB(FLOOR).clip(eye, point).isEmpty() && new AABB(EARTH).clip(eye, point).isPresent();
    }

    @Test void aBlockUnderAWallShowsItsSideToWhoeverStandsRightBeforeIt() {
        var eye = new Vec3(0.5, 1.62, 0.5);
        assertFalse(shows(eye, Vec3.atCenterOf(EARTH)));
        assertFalse(shows(eye, SchematicSupply.top(EARTH)));
        assertTrue(LowSide.points(EARTH).stream().anyMatch(at -> shows(eye, at)));
    }

    @Test void fromOneBlockFurtherBackTheMiddleShows() { assertTrue(shows(new Vec3(0.5, 1.62, -0.5), Vec3.atCenterOf(EARTH))); }

    @Test void fromBehindTheWallNothingOfItShows() {
        // Up on the floor behind it, where one of the two is always in between.
        assertTrue(LowSide.points(EARTH).stream().noneMatch(at -> shows(new Vec3(0.5, 2.62, 2.5), at)));
    }
}
