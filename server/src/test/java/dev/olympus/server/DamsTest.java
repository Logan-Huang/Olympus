package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DamsTest {
    private static final BlockPos AT = new BlockPos(171, -10, 108);
    private static final UUID ORION = new UUID(0, 1), HADES = new UUID(0, 2);

    @Test void onlyAStoneAgainstWaterComesOutAndOnlyAfterHalfAMinute() {
        var dams = new Dams();
        dams.laid(AT, true, 100);
        dams.laid(AT.east(5), false, 100);
        assertFalse(dams.opens(AT, ORION, 100 + Dams.DRAINED - 1));
        assertTrue(dams.opens(AT, ORION, 100 + Dams.DRAINED));
        assertFalse(dams.opens(AT.east(5), ORION, 100_000));
        assertFalse(dams.opens(AT.east(9), ORION, 100_000));
    }

    @Test void onePersonAtATimeIsAtADam() {
        var dams = new Dams();
        dams.laid(AT, true, 0);
        dams.laid(AT.above(), true, 0);
        dams.opening(AT, ORION, 1_000);
        assertTrue(dams.opens(AT.above(), ORION, 1_001));
        assertFalse(dams.opens(AT.above(), HADES, 1_001));
        assertTrue(dams.opens(AT.above(), HADES, 1_000 + Dams.TURN));
    }

    @Test void aDamWithWaterBehindItStaysShutForEverybody() {
        var dams = new Dams();
        dams.laid(AT, true, 0);
        dams.laid(AT.above(), true, 0);
        dams.laid(AT.east(6), true, 0);
        dams.holds(AT);
        assertTrue(dams.tight(AT.above()));
        assertFalse(dams.opens(AT.above(), HADES, 100_000));
        assertTrue(dams.opens(AT.east(6), HADES, 100_000));
        // The stone that goes back in, and one more beside it, belong to the same dam.
        dams.laid(AT, true, 2_000);
        dams.laid(AT.north(), true, 2_000);
        assertTrue(dams.tight(AT));
        assertTrue(dams.tight(AT.north()));
        assertFalse(dams.opens(AT, ORION, 100_000));
    }

    /** Eight stones around one body are all near each other. */
    @Test void whoeverIsWalledInTriesOneStoneAfterTheOther() {
        var dams = new Dams();
        dams.laid(AT, true, 0);
        dams.laid(AT.above(), true, 0);
        dams.laid(AT.north(), false, 0);
        assertTrue(dams.runs(AT));
        assertFalse(dams.runs(AT.north()), "nobody knows against what");
        assertFalse(dams.runs(AT.south()), "no dam at all");
        dams.leaks(AT);
        dams.leaks(AT.south());
        assertFalse(dams.runs(AT));
        assertTrue(dams.runs(AT.above()));
    }

    @Test void theOldestStonesAreForgottenFirst() {
        var dams = new Dams();
        for (int i = 0; i <= Dams.KEPT; i++) dams.laid(AT.east(10 * i), true, i);
        assertFalse(dams.has(AT));
        assertTrue(dams.has(AT.east(10)));
        assertTrue(dams.has(AT.east(10 * Dams.KEPT)));
    }
}
