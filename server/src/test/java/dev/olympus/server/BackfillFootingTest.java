package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static dev.olympus.server.AgentManager.backfillNeedsLanding;
import static org.junit.jupiter.api.Assertions.*;

class BackfillFootingTest {
    @Test void aCrestBetweenStrokesCannotClaimTheDistantVacancy() {
        var feet = new BlockPos(-45, 55, 423);
        var rally = new BlockPos(-47, 107, 12);
        assertTrue(backfillNeedsLanding(feet, rally, false, true));
        assertTrue(backfillNeedsLanding(feet, rally, false, false));
        assertTrue(backfillNeedsLanding(feet, rally, true, true));
        assertFalse(backfillNeedsLanding(feet, rally, true, false));
    }

    @Test void onlyApproachesBeyondTheDispatchRadiusNeedDryFooting() {
        var here = BlockPos.ZERO;
        assertFalse(backfillNeedsLanding(here, null, false, true));
        assertFalse(backfillNeedsLanding(here, here.north(32), false, true));
        assertTrue(backfillNeedsLanding(here, here.north(32).above(), false, true));
        assertFalse(backfillNeedsLanding(here, here.above(52), true, false));
    }
}
