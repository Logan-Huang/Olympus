package dev.olympus.server;

import dev.olympus.server.MaterialTrip.Turn;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScoutPocketsTest {
    // Logged west pocket and failed trail check, used here as synthetic
    // replan origins. The log does not say exactly where each Walk began.
    private static final BlockPos LIP = new BlockPos(-248, 71, 64);
    private static final BlockPos LOW = new BlockPos(-243, 67, 59);

    @Test void replacingWalksCannotCountTheSameClimbAsFreshProgressForever() {
        for (var bottom : new BlockPos[]{LOW, LOW.below()}) {
            var pockets = new ScoutPockets();
            for (int leg = 0; leg < 10; leg++) {
                var from = leg % 2 == 0 ? LIP : bottom;
                int retry = pockets.start(leg % 4 < 2 ? from : from.east(), 214);
                assertEquals(Math.max(0, leg - 3), retry);
                assertEquals(leg == 9 ? Turn.BLOCKED_ROUTE : null, Turn.noTarget(0, retry, false));
            }
        }
    }

    @Test void aRidgeCanSwitchBackAtEveryNewElevationForTheWholeSearch() {
        var pockets = new ScoutPockets();
        for (int range = 16; range < MaterialTrip.RANGE; range += 16) {
            for (int rise = 0; rise < 12; rise++) {
                var from = (rise % 2 == 0 ? LIP : LOW.atY(LIP.getY())).above(rise).west(range);
                assertEquals(0, pockets.start(from, range));
            }
        }
    }

    @Test void distantHistoryDoesNotChargeAnOldSeriesOfLandingsAgain() {
        var pockets = new ScoutPockets();
        for (int lap = 0; lap < 2; lap++)
            for (int i = 0; i < 9; i++)
                assertEquals(0, pockets.start(LIP.north(3 * i), 214));
    }

    @Test void aDetourThatGainsGroundOrFindsANewLandingBreaksTheCycle() {
        for (boolean gained : new boolean[]{false, true}) {
            var pockets = new ScoutPockets();
            for (int leg = 0; leg < 9; leg++)
                assertEquals(Math.max(0, leg - 3), pockets.start(leg % 2 == 0 ? LIP : LOW, 214));
            int range = gained ? 217 : 214;
            assertEquals(0, pockets.start(gained ? LOW : LOW.north(6), range));
            assertEquals(0, pockets.start(LIP, range));
            assertEquals(0, pockets.start(LOW, range));
        }
    }
}
