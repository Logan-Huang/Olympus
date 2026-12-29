package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class BankSidesTest {
    @Test void aTrunkOnABankCountsOnceMoreFromAnotherSide() {
        var banks = new BankSides();
        var trunk = new BlockPos(200, -49, 288);
        assertFalse(banks.same(trunk, new BlockPos(200, -51, 282)));
        assertTrue(banks.first(trunk, new BlockPos(200, -51, 282)));
        assertTrue(banks.same(trunk, new BlockPos(202, -51, 281)));
        // The log above is the same trunk.
        assertTrue(banks.same(trunk.above(), new BlockPos(200, -51, 282)));
        assertFalse(banks.same(trunk, new BlockPos(206, -50, 282)));
        assertFalse(banks.first(trunk.above(), new BlockPos(206, -50, 282)));
        assertFalse(banks.same(trunk.east(), new BlockPos(200, -51, 282)));
    }
}
