package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SeedCustodyTest {
    private static final Map<String, Integer> PACK = Map.of("spruce_sapling", 1, "glass", 4, "cobbled_deepslate_stairs", 19);
    private static final Map<String, Integer> BILL = Map.of("spruce_log", 117, "glass_pane", 4);
    private static final SeedCustody.Others READY = new SeedCustody.Others(0, 0, 0, true);
    private final SeedCustody worker = new SeedCustody();

    @Test void onlyARealJobTakesTheTurnAndAllHooksShareOneDeadline() {
        assertFalse(worker.tryLocal(1, true, BILL, PACK, () -> READY, () -> false));
        assertFalse(worker.tryLocal(1, true, BILL, PACK, () -> fail("second scan"), () -> fail("second job")));
        int first = 400;
        assertTrue(worker.tryLocal(first, true, BILL, PACK, () -> READY, () -> true));
        assertFalse(worker.tryLocal(first + 1, true, BILL, PACK,
                () -> new SeedCustody.Others(0, 0, 0, false), () -> fail("substitute left")));
        assertTrue(worker.tryLocal(first + 240, true, BILL, PACK, () -> READY, () -> true));
        int end = first + SeedCustody.WINDOW;
        assertTrue(worker.tryLocal(end - 1, true, BILL, PACK, () -> READY, () -> true));
        assertFalse(worker.tryLocal(end, true, BILL, PACK, () -> fail("expired"), () -> fail("extended")));
        assertFalse(worker.tryLocal(end + 1200, true, BILL, PACK, () -> READY, () -> true));
    }

    @Test void soloBusyOrNoAlternativeAlwaysLeavesNormalDispatchAvailable() {
        assertFalse(worker.tryLocal(1, false, BILL, PACK, () -> fail("active work"), () -> fail("preempted")));
        assertFalse(worker.tryLocal(2, true, BILL, PACK,
                () -> new SeedCustody.Others(0, 0, 0, false), () -> fail("no scout")));
        assertFalse(worker.tryLocal(3, true, BILL, PACK,
                () -> new SeedCustody.Others(1, 0, 0, true), () -> fail("second carrier")));
        assertFalse(worker.tryLocal(4, true, BILL, Map.of("spruce_sapling", 2), () -> READY, () -> true));
        assertFalse(worker.tryLocal(5, true, BILL, Map.of("glass", 4), () -> READY, () -> true));
    }

    @Test void reserveDirectSeedsAndCountOnlyUnpaidSpruce() {
        var direct = Map.of("spruce_log", 4, "spruce_sapling", 1);
        assertFalse(worker.tryLocal(1, true, direct, PACK, () -> READY, () -> true));
        assertTrue(worker.tryLocal(2, true, direct, Map.of("spruce_sapling", 2), () -> READY, () -> true));
        assertFalse(worker.tryLocal(3, true, BILL, PACK, () -> new SeedCustody.Others(0, 114, 0, true), () -> true));
        assertTrue(worker.tryLocal(4, true, BILL, PACK, () -> new SeedCustody.Others(0, 113, 64, true), () -> true));
        var boards = Map.of("spruce_planks", 16);
        assertTrue(worker.tryLocal(5, true, boards, PACK, () -> READY, () -> true));
        assertFalse(worker.tryLocal(6, true, boards, PACK, () -> new SeedCustody.Others(0, 1, 0, true), () -> true));
        assertFalse(worker.tryLocal(7, true, boards, PACK, () -> new SeedCustody.Others(0, 0, 1, true), () -> true));
        assertFalse(worker.tryLocal(8, true, boards, Map.of("spruce_log", 4, "spruce_sapling", 1), () -> READY, () -> true));
    }
}
