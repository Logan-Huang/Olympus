package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteRingTest {
    private static final SiteRing RING = new SiteRing(new BlockPos(0, 0, 0), new BlockPos(25, 8, 13));

    @Test void nothingInBetweenIsAStraightWalk() {
        assertNull(RING.next(new BlockPos(-20, 0, 7), -60, 7));
        assertNull(RING.next(new BlockPos(-20, 0, -30), 60, -30));
        assertEquals(40, RING.way(-20, 7, -60, 7), 0.01);
    }

    @Test void nobodyInsideIsSentToACorner() {
        assertNull(RING.next(new BlockPos(12, 0, 7), 60, 7));
        assertNull(RING.next(new BlockPos(60, 0, 7), 28, 7), "a tree right beside the wall");
    }

    @Test void theOtherSideIsReachedByTheCorners() {
        var feet = new BlockPos(-15, 0, 5);
        double left = RING.way(feet.getX(), feet.getZ(), 60, -2);
        assertTrue(left > 75 && left < 85, "a little more than the straight line: " + left);
        int legs = 0;
        for (BlockPos corner; (corner = RING.next(feet, 60, -2)) != null; feet = corner.offset(-2, 0, 2)) {
            assertTrue(++legs <= 2);
            assertEquals(-8, corner.getZ(), "round the near side");
            double now = RING.way(corner.getX() - 2, corner.getZ() + 2, 60, -2);
            assertTrue(now < left, "every corner is nearer, also when one stops short of it");
            left = now;
        }
        assertEquals(2, legs);
    }

    @Test void fromEverywhereOutsideThereIsAWay() {
        for (int x = -40; x <= 65; x += 5) for (int z = -40; z <= 53; z += 3) for (int gx = -30; gx <= 55; gx += 17) for (int gz = -30; gz <= 43; gz += 9)
            assertTrue(Double.isFinite(RING.way(x, z, gx, gz)), x + " " + z + " to " + gx + " " + gz);
    }
}
