package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LavaWatchTest {
    /** The tread somebody stands on, three high, and the three cells cut over the next one. Lava or water lies over the last of them. */
    private static final BlockPos FEET = new BlockPos(0, 10, 0), TOP = new BlockPos(1, 13, 0);
    private static final Set<BlockPos> OPEN = Set.of(FEET, FEET.above(), FEET.above(2), new BlockPos(1, 11, 0), new BlockPos(1, 12, 0), TOP);

    private static Vec3 eye(double back) { return new Vec3(0.5 - back, 10 + 1.62, 0.5); }

    /** Whether nothing but open cells lies between the eye and this point over the opening. */
    private static boolean free(Vec3 eye, Vec3 point) {
        for (int i = 0; i < 2_000; i++) {
            var at = BlockPos.containing(eye.add(point.subtract(eye).scale(i / 2_000.0)));
            if (at.equals(TOP.above())) return true;
            if (!OPEN.contains(at)) return false;
        }
        return true;
    }

    @Test void whatIsOverheadShowsFromTheMiddleOfTheTread() {
        assertTrue(free(eye(0), LavaWatch.through(eye(0), TOP, Direction.UP).getFirst()));
    }

    @Test void itsFarPartShowsFromALittleBack() {
        var points = LavaWatch.through(eye(0.3), TOP, Direction.UP);
        assertFalse(free(eye(0.3), points.getFirst()), "the edge of the roof is in the way");
        assertTrue(free(eye(0.3), points.get(1)));
        for (var point : points) assertEquals(TOP.above(), BlockPos.containing(point));
    }

    @Test void fromBesideTheTreadToo() {
        var eye = eye(0.3).add(0, 0, 0.25);
        assertTrue(free(eye, LavaWatch.through(eye, TOP, Direction.UP).get(1)));
        assertEquals(TOP.above(), BlockPos.containing(LavaWatch.through(eye, TOP, Direction.UP).get(1)));
    }

    @Test void theOtherSidesTakeOneLook() {
        for (var side : Direction.values()) if (side != Direction.UP) assertEquals(1, LavaWatch.through(eye(0.3), TOP, side).size());
    }
}
