package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FieldKitFurnaceTest {
    private static final class Mark implements StorageMark {
        boolean present = true;
        long revision = 1, load;
        @Override public long olympus$placement() { return Long.MIN_VALUE; }
        @Override public long olympus$revision() { return revision; }
        @Override public boolean olympus$present() { return present; }
        @Override public void olympus$placed(long id) { fail(); }
        @Override public void olympus$revise() { revision++; }
        @Override public long olympus$load() { return load; }
    }

    @Test void anIdenticalReplacementCannotInheritTheFirstSmelt() {
        var oven = new Mark();
        var receipt = new FieldKit.NewFurnace(oven, oven.olympus$revision());
        assertTrue(receipt.unchanged(oven));
        assertFalse(receipt.unchanged(null));
        assertFalse(receipt.unchanged(new Mark()));
        oven.present = false;
        assertFalse(receipt.unchanged(oven));
    }

    @Test void aCrewLoadOrAClearedInterveningUseStopsTheFirstSmelt() {
        var oven = new Mark();
        var receipt = new FieldKit.NewFurnace(oven, oven.olympus$revision());
        oven.load = oven.revision + 1;
        assertFalse(receipt.unchanged(oven));
        oven.load = 0;
        oven.olympus$revise();
        assertFalse(receipt.unchanged(oven));
    }
}
