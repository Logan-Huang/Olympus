package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WaysideTest {
    private static final BlockPos BANK = new BlockPos(9, 63, -210);

    private static Wayside trip() {
        return new Wayside(null, List.of(new WayWant("clay_ball", 8), new WayWant("poppy", 1)), null, null);
    }

    private static Wayside.Stop clay(BlockPos feet, int count) {
        return new Wayside.Stop("clay_ball", count, new OutcropSight.Find(feet.north().below(2), null, null));
    }

    @Test void anEmptyBankLeavesTheScoutFreeToPickOtherMaterialsOnTheWayOut() {
        var trip = trip();
        trip.left(clay(BANK, 8), 0, BANK);
        for (var feet : List.of(BANK, BANK.north(), BANK.above(22), BANK.west(19))) {
            assertEquals(0, trip.wanted("clay_ball", feet));
            assertEquals(1, trip.wanted("poppy", feet));
        }
        assertEquals(8, trip.wanted("clay_ball", BANK.west(20)));
        assertEquals(8, trip().wanted("clay_ball", BANK));
    }

    @Test void aPayingBedCanFinishTheBatchAndAnEmptyStopKeepsPartialCredit() {
        var trip = trip();
        trip.left(clay(BANK, 8), 4, BANK);
        assertEquals(4, trip.wanted("clay_ball", BANK));
        trip.left(clay(BANK.east(), 4), 0, BANK.east());
        assertEquals(0, trip.wanted("clay_ball", BANK));
        var next = BANK.east(30);
        assertEquals(4, trip.wanted("clay_ball", next));
        trip.left(clay(next, 4), 4, next);
        assertEquals(0, trip.wanted("clay_ball", next));
    }
}
