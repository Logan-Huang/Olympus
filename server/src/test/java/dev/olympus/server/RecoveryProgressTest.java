package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RecoveryProgressTest {
    @Test void shortInterruptionsNeitherEraseNorAdvanceTheSearch() {
        var progress = new RecoveryProgress();
        for (int t = 1; t <= 300; t++) assertEquals(t - 1, progress.observe(t, 0, 9));
        assertEquals(300, progress.observe(541, 0, 8));
        assertEquals(300, progress.observe(541, 0, 8));
        assertFalse(progress.report());
        for (int t = 542; t <= 841; t++) progress.observe(t, 0, 8);
        assertTrue(progress.report());
        assertFalse(progress.report());
        assertEquals(0, progress.observe(842, 0, 9));
        assertEquals(1, progress.observe(843, 0, 8));
        assertEquals(0, progress.observe(844, 5, 8));
        assertEquals(0, progress.observe(1500, 4, 8));
    }
}
