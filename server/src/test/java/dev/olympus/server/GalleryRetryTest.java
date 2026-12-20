package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class GalleryRetryTest {
    @Test void backOffAndLimitAttemptsUntilANewPlacementIsVerified() {
        var pauses = new GalleryRetry();
        for (int attempt = 1; attempt <= 3; ++attempt) {
            assertNotNull(pauses.schedule(33, "failed", "unsafe return route to framing"));
            assertEquals(120 * attempt, pauses.delay());
        }
        assertNull(pauses.schedule(33, "failed", "unsafe return route to framing"));
        assertNotNull(pauses.schedule(34, "failed", "unsafe return route to framing"));
        assertEquals(120, pauses.delay());
        assertNotNull(pauses.schedule(34, "failed", "gather 1/5 no reachable unclaimed trunk in surveyed area"));
        pauses.reset();
        assertNotNull(pauses.schedule(5, "failed", "timed out gathering materials. Apollo needs 17 logs."));
        assertEquals(120, pauses.delay());
    }

    @Test void aNightOfRepeatedAttacksDoesNotExhaustTheConstructionBudget() {
        var pauses = new GalleryRetry();
        for (int i=0; i<12; ++i) {
            assertNotNull(pauses.schedule(195, "cancelled", "safety interruption during checking the existing entrance"));
            assertEquals(120, pauses.delay());
        }
        assertNull(pauses.schedule(195, "cancelled", "checking the existing entrance"));
        assertNotNull(pauses.schedule(195, "failed", "unsafe return route to framing"));
    }

    @Test void regroupFromAFinishedSlopeOnlyAfterExplicitTeammateLoss() {
        var pauses = new GalleryRetry();
        assertNull(pauses.schedule(168, "succeeded", "my section is finished"));
        assertNotNull(pauses.afterRoof(168));
        assertEquals(120, pauses.delay());
        assertNotNull(pauses.afterRoof(168));
        assertNotNull(pauses.afterRoof(168));
        assertNull(pauses.afterRoof(168));
    }

    @Test void neverRetryAnOwnerStopOrAnAmbiguousPlacement() {
        var pauses = new GalleryRetry();
        assertNull(pauses.schedule(30, "cancelled", "gather 1/5 no reachable unclaimed trunk in surveyed area"));
        assertNull(pauses.schedule(30, "cancelled", "returning to framing"));
        assertNull(pauses.schedule(30, "failed", "place birch_log placement unconfirmed"));
        assertNull(pauses.schedule(30, "failed", "dimension changed or inside protected area"));
        assertNull(pauses.schedule(30, "failed", "unexpected interaction error"));
    }
}
