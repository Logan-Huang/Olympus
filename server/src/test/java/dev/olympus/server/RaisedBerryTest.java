package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RaisedBerryTest {
    private static final BlockPos FEET = new BlockPos(40, 67, 8);
    private static final AABB BODY = new AABB(40.2, 67, 8.2, 40.8, 68.8, 8.8);

    @Test void raisedProbeCanReachFromOriginalFootingOnEachCardinalSide() {
        assertTrue(Provisions.raisedContact(FEET, BODY, new BlockPos(41, 68, 8)));
        for (var side : Direction.Plane.HORIZONTAL)
            assertTrue(Provisions.raisedContact(FEET, BODY, FEET.relative(side).above()));
    }

    @Test void noSightingLevelBushOrDifferentBankCannotTriggerTheExtraUse() {
        assertFalse(Provisions.raisedContact(FEET, BODY, null));
        for (var pos : new BlockPos[]{ FEET.above(), FEET.east(), FEET.east().below(), FEET.east().above(2),
                FEET.east(2).above(), FEET.east().north().above() })
            assertFalse(Provisions.raisedContact(FEET, BODY, pos), pos.toShortString());
    }

    @Test void rejectAnOutOfContactCenterOrFeetAlreadyBrushingThorns() {
        var bush = FEET.east().above();
        assertFalse(Provisions.raisedContact(FEET, BODY.move(-.4, 0, 0), bush));
        assertFalse(Provisions.raisedContact(FEET, BODY.move(.3, 0, 0), bush));
    }
}
