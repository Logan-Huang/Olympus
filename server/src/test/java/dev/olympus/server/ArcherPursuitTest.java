package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ArcherPursuitTest {
    private static final Vec3 WEST = new Vec3(-6, 0, 0);
    private final Combat.BarePursuit duel = Combat.BarePursuit.begin(true, "hostile", false);

    @Test void onlyAnAutomaticFightWhileWorkingCanSpendAnArmedHit() {
        assertNull(Combat.BarePursuit.begin(false, "hostile", false));
        assertNull(Combat.BarePursuit.begin(true, "hostile", true));
        for (var reason : new String[]{"hunt", "defend", "retaliate"})
            assertNull(Combat.BarePursuit.begin(true, reason, false));
        assertFalse(duel.sidestep(1, Vec3.ZERO, WEST, 7, -.07));
        assertFalse(duel.sidestep(2, WEST, WEST, 6, -.07));
    }

    @Test void aShortFollowThroughTurnsAcrossTheLineOfARetreatingBow() {
        duel.armedHit = true;
        // Use the observed pace and final gap to model a straight approach on level ground.
        for (int i = 0; i < 8; i++) {
            var feet = new Vec3(-.27848 * i, 0, 0);
            double gap = 5.5048 + (7 - i) * (.27848 - .07004);
            assertEquals(i >= 4, duel.sidestep(1328 + i, feet, WEST, gap, -.07004));
        }
        assertFalse(duel.sidestep(1336, new Vec3(-2, 0, 0), WEST, 5.3, .1));
        assertFalse(duel.sidestep(1337, new Vec3(-2.1, 0, 0), WEST, 5, -.1));
        assertFalse(duel.sidestep(1338, new Vec3(-2.2, 0, 0), WEST, 2.7, -.1));
    }

    @Test void crossingTheShotOrResumingWorkDoesNotCountAsForwardPursuit() {
        duel.armedHit = true;
        assertFalse(duel.sidestep(10, Vec3.ZERO, WEST, 6, -.1));
        assertFalse(duel.sidestep(11, new Vec3(0, 0, 2), WEST, 6, -.1));
        assertFalse(duel.sidestep(12, new Vec3(-1, 0, 2), WEST, 6, 0));
        assertFalse(duel.sidestep(14, new Vec3(-4, 0, 2), WEST, 6, -.1));
        assertFalse(duel.sidestep(15, new Vec3(-4.5, 0, 2), WEST, 6, -.1));
        assertTrue(duel.sidestep(16, new Vec3(-5, 0, 2), WEST, 6, -.1));
        assertFalse(duel.sidestep(17, new Vec3(-5, 0, 2), WEST, 4, -.1));
        assertFalse(duel.sidestep(18, new Vec3(-5, 0, 2), WEST, 6, -.1));
    }
}
