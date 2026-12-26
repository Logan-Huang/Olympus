package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class YardCargoReturnTest {
    private static final Map<String, Integer> BILL = Map.of("spruce_log", 98, "bricks", 2, "brick_wall", 1);
    private static final Map<String, Integer> STAGED = Map.of("brick", 16, "clay_ball", 16);

    @Test void fourPaidCutsCloseOnlyTheUnfundedHalfOfTheBrickOrder() {
        assertTrue(YardFiring.paidStop(16, 16, 16, 16, 0, false));
        assertTrue(YardFiring.closesBatch("clay_ball", 16, BILL, STAGED));
        assertFalse(YardFiring.closesBatch("clay_ball", 16, Map.of("bricks", 4), STAGED));
        assertFalse(YardFiring.closesBatch("clay_ball", 16, BILL, Map.of("brick", 16, "clay_ball", 32)));
        assertFalse(YardFiring.closesBatch("clay_ball", 16, BILL, Map.of("brick", 16, "clay_ball", 16, "brick_wall", 1)));
        assertFalse(YardFiring.closesBatch("clay_ball", 16, Map.of("bricks", 10), STAGED));
        assertFalse(YardFiring.closesBatch("clay_ball", 16, BILL, Map.of("brick", 16)));
    }

    @Test void noReceiptPartialCreditOrPrimaryLoadDoesNotTurnTheScout() {
        assertFalse(YardFiring.paidStop(16, 0, 0, 0, 0, false));
        assertFalse(YardFiring.paidStop(16, 12, 12, 12, 0, false));
        assertFalse(YardFiring.paidStop(16, 16, -1, 16, 0, false));
        assertFalse(YardFiring.paidStop(16, 16, 12, 16, 0, false));
        assertFalse(YardFiring.paidStop(16, 16, 16, 12, 0, false));
        assertFalse(YardFiring.paidStop(16, 16, 16, 16, 1, false));
        assertFalse(YardFiring.paidStop(16, 16, 16, 16, 0, true));
        assertFalse(YardFiring.paidStop(32, 32, 32, 32, 0, false));
    }

    @Test void aSinglePaneBatchCanBeFundedBySandButExistingGlassAndOtherCargoStayOut() {
        var panes = Map.of("glass_pane", 4);
        assertTrue(YardFiring.closesBatch("sand", 6, panes, Map.of("sand", 6)));
        assertFalse(YardFiring.closesBatch("sand", 6, panes, Map.of("glass", 6, "sand", 6)));
        assertFalse(YardFiring.closesBatch("sand", 6, panes, Map.of("red_sand", 6, "sand", 6)));
        assertFalse(YardFiring.closesBatch("sand", 6, panes, Map.of("glass_pane", 4, "sand", 6)));
        assertFalse(YardFiring.closesBatch("moss_block", 6, panes, Map.of("moss_block", 6)));
    }

    @Test void onlyTheSuccessfulMinedAndCollectedStopCanTriggerRecall() {
        var clay = MaterialTrip.Cargo.CLAY;
        var empty = MaterialTrip.Receipt.EMPTY;
        var paid = empty.settle(clay, 16, Skill.Outcome.SUCCESS, 16, 4, 16);
        assertTrue(YardFiring.paidStop(16, 16, paid.units(), 16, 0, false));
        for (var failed : java.util.List.of(empty.settle(clay, 16, Skill.Outcome.FAILED, 16, 4, 16),
                empty.settle(clay, 16, Skill.Outcome.SUCCESS, 16, 3, 16),
                empty.settle(clay, 16, Skill.Outcome.SUCCESS, 16, 4, 12),
                empty.settle(clay, 16, Skill.Outcome.SUCCESS, 12, 3, 12)))
            assertFalse(YardFiring.paidStop(16, 16, failed.units(), 16, 0, false));
    }
}
