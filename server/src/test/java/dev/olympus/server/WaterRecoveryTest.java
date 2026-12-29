package dev.olympus.server;

import dev.olympus.server.EmergencyExit.WaterRecovery;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterRecoveryTest {
    private static final BlockPos START = new BlockPos(-45, 55, 423);

    @Test void shortReleasesKeepTheOriginalPositionAndCountOnlyObservedWetTicks() {
        var recovery = new WaterRecovery();
        for (int t = 0; t < 600; t += 2) {
            var feet = t == 200 ? START.east(7) : START.above(t % 3);
            assertNull(recovery.sample(t, feet, t % 6 == 0));
        }
        var report = recovery.sample(600, START, false);
        assertEquals(START, report.from);
        assertEquals(300, report.wet);
        assertEquals(100, report.submerged);
        assertEquals(299, report.gaps);
        assertEquals(7, report.range);
    }

    @Test void continuousSubmersionReportsOncePerSixHundredTicksPerSwimmer() {
        var one = new WaterRecovery();
        var two = new WaterRecovery();
        for (int t = 0; t <= 1800; t++) {
            var report = one.sample(t, START, true);
            if (t > 0 && t % 600 == 0) {
                assertEquals(t - 600, report.since);
                assertEquals(600, report.wet);
                assertEquals(600, report.submerged);
                assertEquals(0, report.gaps);
                assertEquals(0, report.range);
            } else assertNull(report);
            if (t >= 100) assertEquals(t == 700 || t == 1300, two.sample(t, START, false) != null);
        }
    }

    @Test void completedSwimsLongBreaksAndVerticalProgressEndTheObservation() {
        var recovery = new WaterRecovery();
        for (int t = 0; t < 518; t++) assertNull(recovery.sample(t, START, false));
        recovery.landed();
        for (int t = 518; t < 900; t++) assertNull(recovery.sample(t, START, false));
        for (int t = 960; t < 1300; t++) assertNull(recovery.sample(t, START, false));
        for (int t = 1300; t < 1900; t++) assertNull(recovery.sample(t, START.above(3), false));
        assertEquals(1300, recovery.sample(1900, START.above(3), false).since);
    }

    @Test void sparseWetSamplesDoNotProduceAnIncident() {
        var recovery = new WaterRecovery();
        for (int t = 0; t <= 1800; t += 20) assertNull(recovery.sample(t, START, false));
    }
}
