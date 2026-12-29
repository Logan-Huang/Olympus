package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MossApproachTest {
    private static final ForageMap.Patch BED = new ForageMap.Patch("moss_block", 163, -50, 80, 361);
    private static final BlockPos NEAR = new BlockPos(146, -51, 77);
    private static final BlockPos SOUTH = new BlockPos(146, -51, 98), NORTH = new BlockPos(146, -51, 70);

    private static MaterialTrip.MossApproach aroundBank() {
        var approach = new MaterialTrip.MossApproach();
        // Dry starts from the sealed channel. Regaining five blocks on the northward
        // leg keeps clearing the ordinary three-stall counter.
        for (var feet : new BlockPos[]{new BlockPos(181, -51, 80), new BlockPos(155, -51, 61),
                NEAR, SOUTH, NORTH, SOUTH, SOUTH, NORTH})
            assertFalse(approach.circling(BED, feet));
        return approach;
    }

    @Test void theSameTwoLandingsCannotRenewTheTripByRegainingLostGround() {
        assertTrue(BED.distance(146, 98) - BED.distance(146, 70) > 3);
        assertTrue(BED.distance(146, 70) > BED.distance(146, 77));
        assertTrue(aroundBank().circling(BED, SOUTH));
    }

    @Test void aNewBestOrAnotherReportStartsItsOwnWindow() {
        var route = aroundBank();
        assertFalse(route.circling(BED, NEAR.east()));
        assertFalse(route.circling(BED, SOUTH));
        assertFalse(aroundBank().circling(new ForageMap.Patch("moss_block", 163, -50, 80, 400), SOUTH));
        assertFalse(aroundBank().circling(new ForageMap.Patch("moss_block", 163, -49, 80, 361), SOUTH));
    }

    @Test void aLongDetourAndTheOpenStepRemainUsable() {
        var route = new MaterialTrip.MossApproach();
        for (int i = 0; i < 16; i++) assertFalse(route.circling(BED, NEAR.west(i)));
        assertFalse(route.circling(BED, NEAR.west(14)));
        assertFalse(aroundBank().circling(BED, SOUTH.above()));

        var open = new MaterialTrip.MossApproach();
        for (int z : new int[]{230, 207, 184, 161, 138})
            assertFalse(open.circling(BED, new BlockPos(163, z >= 184 ? -51 : -49, z)));
    }
}
