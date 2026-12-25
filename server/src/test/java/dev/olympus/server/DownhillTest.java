package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DownhillTest {
    private static final double FREE = 99;

    /** Walks down one block after the other until the limit stops it. Returns the height it ended at. */
    private static int leg(Downhill trip, int y, boolean open) {
        trip.leg(y, () -> open);
        int floor = trip.start();
        while (y - 1 >= floor) floor = trip.floor(--y, floor, () -> open);
        return y;
    }

    @Test void anOpenSlopeIsFollowedForNineteenBlocks() {
        assertTrue(Downhill.open(false, FREE, FREE, FREE));
        assertTrue(Downhill.open(false, FREE, 2, FREE), "along a hillside");
        assertEquals(64 - 19, leg(new Downhill(), 64, true));
    }

    @Test void aCaveARavineAndAGullyAreNot() {
        assertFalse(Downhill.open(true, FREE, FREE, FREE), "a stair into a cave");
        assertFalse(Downhill.open(false, 7, FREE, FREE), "the far wall of a ravine");
        assertFalse(Downhill.open(false, FREE, 2, 3), "between two walls");
        assertEquals(64 - 3, leg(new Downhill(), 64, false));
    }

    /** Whether the look is above the ground on every block of the way. The feet stand at 0. */
    private static boolean over(int most, java.util.function.IntUnaryOperator ground) {
        var eye = new Vec3(0.5, 1.62, 0.5);
        var end = Downhill.look(eye, new Vec3(1, 0, 0), most);
        for (int x = 1; x <= most; x++) if (eye.lerp(end, (x + 0.5) / (most + 1)).y <= ground.applyAsInt(x)) return false;
        return true;
    }

    @Test void theFirstStepIntoARavineShowsItsFarSide() {
        // One step down: the rim is one block above the feet, and eight blocks on the far side goes on at the same height.
        assertFalse(over(Downhill.AHEAD, x -> x < 8 ? -4 : 1));
        assertFalse(over(Downhill.ASIDE, x -> x < 2 ? 0 : 1), "beside a gully");
        assertTrue(over(Downhill.AHEAD, x -> 0), "flat");
        assertTrue(over(Downhill.AHEAD, x -> -x / 3), "a slope");
        assertTrue(over(Downhill.AHEAD, x -> -x / 3 + (x == 5 ? 1 : 0)), "with a bump on it");
        assertTrue(over(Downhill.ASIDE, x -> 0), "along a hillside");
    }

    @Test void theNextLegHasANewLimitOnOpenGround() {
        var trip = new Downhill();
        int y = 64;
        for (int i = 0; i < 3; i++) y = leg(trip, y, true);
        assertEquals(64 - 3 * 19, y);
    }

    @Test void nobodyCreepsIntoARavineLegByLeg() {
        var trip = new Downhill();
        int y = 64;
        for (int i = 0; i < 9; i++) y = leg(trip, y, false);
        assertEquals(64 - 3, y);
        // Out of it on the other side, higher up.
        assertEquals(70 - 3, leg(trip, 70, false));
        // Farther down than that already, after a fall: no deeper, and no reason to give up on the spot.
        trip.leg(50, () -> false);
        assertEquals(50, trip.start());
    }

    @Test void nobodyLooksRoundOnTheWayUpOrOnFlatGround() {
        var way = new Downhill();
        way.leg(64, () -> fail("the first leg"));
        way.leg(66, () -> fail("higher up"));
        assertEquals(63, way.floor(66, 63, () -> fail("flat")));
        assertEquals(63, way.floor(70, 63, () -> fail("up")));
    }
}
