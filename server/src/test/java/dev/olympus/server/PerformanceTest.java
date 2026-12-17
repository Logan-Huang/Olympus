package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class PerformanceTest {
    @Test void autoReducesWorkAfterSustainedPressureAndRecoversSlowly() {
        var tuning = new Performance("auto", 30);
        tuning.sample(50, 0.7);
        tuning.sample(50, 0.7);
        assertSame(Performance.BALANCED, tuning.active());
        tuning.sample(50, 0.7);
        assertSame(Performance.ECO, tuning.active());
        for (int i = 0; i < 19; ++i) tuning.sample(10, 0.5);
        assertSame(Performance.ECO, tuning.active());
        tuning.sample(10, 0.5);
        assertSame(Performance.BALANCED, tuning.active());
        for (int i = 0; i < 3; ++i) tuning.sample(10, 0.93);
        assertSame(Performance.ECO, tuning.active());
    }

    @Test void explicitModesStaySelectedAndTimingsResetAtEachSnapshot() {
        var tuning = new Performance("maximum", 38);
        for (int i = 0; i < 50; ++i) tuning.sample(51, 0.96);
        assertSame(Performance.MAXIMUM, tuning.active());
        assertThrows(IllegalArgumentException.class, () -> tuning.configure("fast"));
        assertEquals("maximum", tuning.profile());
        assertThrows(IllegalArgumentException.class, () -> new Performance("auto", 0));
        tuning.recordRoute(1_500_000);
        tuning.recordRoute(500_000);
        assertEquals(2, tuning.consumePathMillis());
        assertEquals(0, tuning.consumePathMillis());
    }
}
