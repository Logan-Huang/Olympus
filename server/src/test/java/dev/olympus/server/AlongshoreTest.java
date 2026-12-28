package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class AlongshoreTest {
    private static final Vec3 SOUTH = new Vec3(0, 0, 1);

    /** Swims at a wall south of z 10 from x 0. @return where it is after so many blocks */
    private static double swim(Alongshore along, double x, int blocks, double west, double east) {
        for (int i = 0; i < blocks; i++) {
            double at = x;
            Predicate<Vec3> free = to -> to.z < 0.1 && at + to.x > west && at + to.x < east;
            var on = along.turn(SOUTH, free);
            if (on == null) return x;
            x += on.x;
        }
        return x;
    }

    @Test void alongTheWallAndNotToAndFro() { assertEquals(8, Math.abs(swim(new Alongshore(), 0, 8, -50, 50)), 1e-6); }

    @Test void backFromACornerThatLeadsNowhere() {
        var along = new Alongshore();
        double first = swim(along, 0, 1, -50, 50);
        double after = swim(along, 0, 12, first > 0 ? -50 : -3.5, first > 0 ? 3.5 : 50);
        assertTrue(Math.signum(first) != Math.signum(after) && Math.abs(after) > 4, "ended at " + after);
    }

    @Test void theOtherSideForTheNextShore() {
        var along = new Alongshore();
        double first = swim(along, 0, 5, -50, 50);
        along.other();
        assertEquals(-first, swim(along, 0, 5, -50, 50), 1e-6);
    }

    @Test void aGentleTurnBeforeASharpOne() { assertEquals(Math.sqrt(0.5), new Alongshore().turn(SOUTH, to -> to.z < 0.9).z, 1e-6); }

    @Test void nowhereToGo() { assertNull(new Alongshore().turn(SOUTH, to -> false)); }
}
