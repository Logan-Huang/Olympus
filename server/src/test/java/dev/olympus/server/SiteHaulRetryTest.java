package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteHaulRetryTest {
    private static final BlockPos YARD = new BlockPos(-47, 107, 12);
    private static final BlockPos FIRST = new BlockPos(-16, 84, 137), SECOND = new BlockPos(-15, 84, 136);

    @Test void oneEmptySlotAllowsTheBankCheckButDoesNotAuthorizeTheMineExit() {
        var pack = new LoadedReturn.Evidence(211, 72, 1, false, true);
        assertTrue(LoadedReturn.Evidence.inHaulRange(23, FIRST.atY(107).distSqr(YARD)));
        assertFalse(pack.atRim(1, 0));
        assertTrue(pack.atRim(2, 0));
        assertFalse(pack.stranded(2, 0));
        assertFalse(new LoadedReturn.Evidence(211, 72, 0, false, true).atRim(2, 0));
        assertFalse(new LoadedReturn.Evidence(211, 72, 1, false, false).atRim(2, 0));
    }

    @Test void twoBlockedWalksDoNotRestartOnTheOtherCornerAtTheNextRally() {
        var retry = new LoadedReturn.SiteRetry();
        assertFalse(retry.waiting(FIRST, YARD, 100, false, 20, 18));
        retry.blocked(FIRST, FIRST, YARD, 100);
        assertTrue(retry.waiting(SECOND, YARD, 180, false, 20, 18));
        assertTrue(retry.waiting(FIRST, YARD, 501, false, 20, 18));
        assertFalse(retry.waiting(FIRST, YARD, 700, false, 20, 18));
        assertFalse(new LoadedReturn.SiteRetry().waiting(FIRST, YARD, 180, false, 20, 18));
    }

    @Test void progressChangedDestinationAndUrgentReturnsRemainOpen() {
        var retry = new LoadedReturn.SiteRetry();
        retry.blocked(FIRST, FIRST.above(), YARD, 100);
        assertFalse(retry.waiting(FIRST.above(), YARD, 180, false, 20, 18));
        retry.blocked(FIRST, SECOND, YARD, 200);
        assertTrue(retry.waiting(FIRST, YARD, 280, false, 20, 18));
        assertFalse(retry.waiting(SECOND.above(), YARD, 280, false, 20, 18));
        assertFalse(retry.waiting(SECOND.north(2), YARD, 280, false, 20, 18));
        assertFalse(retry.waiting(FIRST, YARD.above(), 280, false, 20, 18));
        assertFalse(retry.waiting(FIRST, YARD, 280, true, 20, 18));
        assertFalse(retry.waiting(FIRST, YARD, 280, false, 12, 18));
        assertFalse(retry.waiting(FIRST, YARD, 280, false, 20, 6));
    }
}
