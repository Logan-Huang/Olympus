package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FishingLineTest {
    @Test void distantCastsAllowForGravityAndShallowerAim() {
        double near = FishingLine.slope(4, 1.75);
        double far = FishingLine.slope(7, 1.75);
        assertTrue(near > far && far > 0);
        assertTrue(near < 1.75 / 4 && far < 1.75 / 7);
        assertTrue(FishingLine.slope(4, 2.75) > near);
    }

    @Test void ignoreLandingAndSmallChangesInTheWater() {
        assertFalse(FishingLine.bite(12, -0.4));
        assertFalse(FishingLine.bite(400, -0.08));
        assertFalse(FishingLine.bite(400, 0.3));
        assertTrue(FishingLine.bite(400, -0.29));
    }
}
