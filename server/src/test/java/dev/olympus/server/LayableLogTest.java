package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LayableLogTest {
    @Test void onlyFreeCellsThatThePacksOnTheSiteHaveABlockForFit() {
        var log = new LayableLog();
        for (int i = 0; i < 5; i++) log.cell("oak_planks", LayableLog.Cell.FREE, true);
        for (int i = 0; i < 30; i++) log.cell("oak_planks", LayableLog.Cell.UNDER, true);
        log.cell("stone_bricks", LayableLog.Cell.FREE, true);
        log.cell("oak_log", LayableLog.Cell.WAITS, false);
        log.pack(Map.of("oak_planks", 3, "oak_log", 9, "dirt", 12), true);
        log.pack(Map.of("oak_planks", 40, "stone_bricks", 8), false);
        // Three planks, and neither the bricks far away nor logs that have nothing to stand on.
        assertEquals(3, log.fits());
        assertEquals("fits=3 kinds=[oak_log:0/0/0/0/0/1=9+0,oak_planks:5/30/0/0/0/0=3+40,stone_bricks:1/0/0/0/0/0=0+8] low=[oak_planks:35,stone_bricks:1] earth=12:1/0/1", log.line());
    }

    @Test void aCarrierIsNamedWithTheNearestCellForItsBlocks() {
        var log = new LayableLog();
        log.free("oak_planks", new BlockPos(10, 64, 0));
        log.free("oak_planks", new BlockPos(3, 64, 4));
        log.free("glass", new BlockPos(1, 64, 0));
        log.carrier("Iris", Map.of("oak_planks", 12, "dirt", 40), new BlockPos(0, 64, 0), "clear: clearing");
        log.carrier("Ares", Map.of("dirt", 40), new BlockPos(0, 64, 0), "free: waiting");
        assertEquals("Iris oak_planks=12 far=5 clear: clearing", log.carriers());
    }
}
