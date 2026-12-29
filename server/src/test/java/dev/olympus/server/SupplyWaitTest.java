package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SupplyWaitTest {
    private static final String STAIRS = "cobbled_deepslate_stairs", SUPPORTS = "waiting for supports";
    private static final String RETRY = "waiting to retry sourcing " + STAIRS;
    private static final String HURT = RETRY + " · health too low for a field trip";

    @Test void apronReleaseAndSubsequentSupportedSkipsExplainTheBuyersOwnWait() {
        var wait = new SchematicBuild.SupplyWait();
        assertEquals(HURT, wait.released(STAIRS, 599, 8));
        for (int turn = 200; turn < 599; turn++) {
            wait.skipped(STAIRS, 599, turn);
            assertEquals(HURT, wait.idle(SUPPORTS, turn, 8));
        }
        assertEquals(SUPPORTS, wait.idle(SUPPORTS, 599, 8));
        assertEquals(SUPPORTS, new SchematicBuild.SupplyWait().idle(SUPPORTS, 219, 8));
    }

    @Test void noSupportedCandidateOrASpecificBlockerKeepsTheRealReason() {
        var wait = new SchematicBuild.SupplyWait();
        wait.released(STAIRS, 599, 8);
        assertEquals(SUPPORTS, wait.idle(SUPPORTS, 200, 8));
        wait.skipped(STAIRS, 599, 201);
        assertEquals(HURT, wait.idle(null, 201, 8));
        String permission = "waiting for build permission at 4, 6, 8";
        assertEquals(permission, wait.idle(permission, 201, 8));
        assertEquals(SUPPORTS, wait.idle(SUPPORTS, 202, 8));
        assertEquals("waiting for the next course", wait.idle(null, 202, 8));
    }

    @Test void differentMaterialOrChangedDeadlineCannotReviveAnOldFetchMiss() {
        var wait = new SchematicBuild.SupplyWait();
        wait.released(STAIRS, 599, 8);
        wait.skipped("dirt", 599, 201);
        wait.skipped(STAIRS, 620, 201);
        assertEquals(SUPPORTS, wait.idle(SUPPORTS, 201, 8));
        wait.skipped(STAIRS, 599, 202);
        assertEquals("waiting to retry sourcing glass", wait.released("glass", 602, 20));
        assertEquals(SUPPORTS, wait.idle(SUPPORTS, 202, 20));
    }

    @Test void healthWarningTracksTheCurrentFieldLimitWithoutChangingTheRetry() {
        var wait = new SchematicBuild.SupplyWait();
        assertEquals(RETRY, wait.released(STAIRS, 599, 20));
        wait.skipped(STAIRS, 599, 597);
        assertEquals(HURT, wait.idle(SUPPORTS, 597, 10));
        wait.skipped(STAIRS, 599, 598);
        assertEquals(RETRY, wait.idle(SUPPORTS, 598, 10.1f));
        wait.skipped(STAIRS, 599, 599);
        assertEquals(SUPPORTS, wait.idle(SUPPORTS, 599, 10));
    }
}
