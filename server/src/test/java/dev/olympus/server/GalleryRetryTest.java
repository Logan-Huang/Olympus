package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class GalleryRetryTest {
    @Test void packedMillWorkersCanBeRelievedButUnrelatedFailuresAndCancellationsStop() {
        var retry = new GalleryRetry();
        String detail = "supplying MILL No room for output (planks 0/8)";
        assertNull(retry.schedule(79, "cancelled", detail));
        assertNull(retry.schedule(79, "failed", "roof No room for output"));
        for (int i = 0; i < 3; i++) assertNotNull(retry.schedule(79, "failed", detail));
        assertNull(retry.schedule(79, "failed", detail));
        assertNotNull(retry.schedule(80, "failed", detail));
    }

    @Test void aLostBenchCanCallAnotherCrewButNeverReplayAnUnconfirmedClick() {
        var retries = new GalleryRetry();
        String lost = "crafting architectural details no visible unclaimed crafting table";
        assertNull(retries.schedule(5, "cancelled", lost));
        assertNotNull(retries.schedule(5, "failed", lost));
        assertNotNull(retries.schedule(5, "failed", "missing yard workbench"));
        assertNull(retries.schedule(5, "failed", "workbench placement unconfirmed"));
    }

    @Test void alternateYardApproachesAllowTheSameRecoveryAsTheOriginalRoute() {
        var retries = new GalleryRetry();
        String detail = "crafting architectural details no progress after a second approach";
        assertNotNull(retries.schedule(79, "failed", detail));
        assertNull(retries.schedule(79, "cancelled", detail));
        assertFalse(GalleryRetry.blockedApproach("crafting architectural details material unavailable"));
    }

    @Test void aStrandedLumberjackCanBeRelievedBeforeTheFirstPlacement() {
        var pauses = new GalleryRetry();
        String reason = "supplying MILL bringing timber home no visible footing";
        assertNull(pauses.schedule(0, "cancelled", reason));
        assertNull(pauses.schedule(0, "failed", "placing roof no visible footing"));
        for (int i = 0; i < 3; i++) assertNotNull(pauses.schedule(0, "failed", reason));
        assertNull(pauses.schedule(0, "failed", reason));
        assertNotNull(pauses.schedule(1, "failed", "supplying MILL bringing timber home left the uphill route"));
    }

    @Test void missingRoofStockAllowsBoundedResupplyWithoutRetryingOwnerStops() {
        var pauses = new GalleryRetry();
        String missing = "raising ridge 11/41 place oak_planks material unavailable";
        assertNull(pauses.schedule(50, "cancelled", missing));
        for (int i = 0; i < 3; i++) assertNotNull(pauses.schedule(50, "failed", missing));
        assertNull(pauses.schedule(50, "failed", missing));
        assertNotNull(pauses.schedule(51, "failed", "raising ridge 0/28 missing boards for ROOF"));
    }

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
