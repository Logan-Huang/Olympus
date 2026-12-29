package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ArcherDetourTest {
    private static final Vec3 HOME = new Vec3(216.5, -51, 180.5);
    private static final Vec3 BOW = new Vec3(228.50005281978457, -51, 194.38481800586857);
    private static final UUID ID = UUID.randomUUID();
    private static final Vec3 FEET = new Vec3(210.85, -51, 197.52);
    private final Walk owner = new Walk(BlockPos.containing(HOME), 2.5);
    private final Walk resumed = new Walk(BlockPos.containing(HOME), 2.5);

    private ArcherDetour released() {
        var note = new ArcherDetour(owner, ID, BOW, 45);
        assertTrue(note.release(HOME, 45));
        return note;
    }

    @Test void twoRecordedRestartLinesCanClearTheOriginalBowWithOneShortBend() {
        // Interpolate a sighting after clearing the wall on both recorded restart-to-goal lines.
        // Only geometry is tested here. Navigator still has to accept each actual step.
        for (var start : new Vec3[]{new Vec3(203.27539, -51, 219.79289), new Vec3(203.69459, -51, 219.56762)}) {
            var note = released();
            assertTrue(note.observe(120, null, 0, null, null, false));
            var feet = start.lerp(HOME, (start.z - 200) / (start.z - HOME.z));
            assertTrue(ArcherDetour.clearance(feet, HOME, BOW) < 16);
            var leg = start.x < 203.5 ? resumed : owner;
            int bends = 0;
            for (int elapsed = 0; elapsed < 100 && feet.distanceTo(HOME) > 2.5; elapsed++) {
                int now = 220 + elapsed;
                if (elapsed % 4 == 0) note.observe(now, owner, 1, ID, BOW, true);
                var straight = HOME.subtract(feet);
                var choice = note.steer(leg, now, feet, HOME, straight);
                if (choice != straight) {
                    bends++;
                    assertTrue(choice.dot(straight) > 0);
                    assertTrue(ArcherDetour.clearance(feet, feet.add(choice), BOW) >= 17);
                    assertTrue(ArcherDetour.clearance(feet.add(choice), HOME, BOW) >= 17);
                }
                feet = feet.add(choice.normalize().scale(.216));
                assertTrue(feet.distanceTo(BOW) > 16);
            }
            assertTrue(bends > 0 && bends <= 28);
            assertTrue(feet.distanceTo(HOME) <= 2.5);
        }
    }

    @Test void aBowSeenFromTheAirCountsWhenTheWalkEndsOnLanding() {
        var note = new ArcherDetour(owner, ID, BOW, 45);
        assertTrue(note.release(HOME, 45 + ArcherDetour.STRIDE));
        assertTrue(note.observe(120, null, 0, null, null, false));
        assertFalse(new ArcherDetour(owner, ID, BOW, 45).release(HOME, 44));
    }

    @Test void aRunHomeGoesRoundTheBowAndThenStraight() {
        // Recorded on December 28: 35 blocks off after the first retreat, and the straight line clipped the range by half a hand.
        var note = released();
        var feet = new Vec3(203.6996, -51, 219.2997);
        assertSame(HOME, note.past(119, feet, HOME), "nobody has seen it again yet");
        assertTrue(note.observe(120, owner, 1, ID, BOW, true));
        double nearest = Double.MAX_VALUE;
        boolean bent = false;
        for (int tick = 120; tick < 280 && feet.distanceTo(HOME) > 2.5; tick++) {
            var to = note.past(tick, feet, HOME);
            bent |= to != HOME;
            feet = feet.add(to.subtract(feet).normalize().scale(.28));
            nearest = Math.min(nearest, feet.distanceTo(BOW));
            note.observe(tick + 1, owner, 0, null, null, false);
        }
        assertTrue(bent);
        assertTrue(nearest > 16.5, "came within " + nearest);
        assertTrue(feet.distanceTo(HOME) <= 2.5);
    }

    @Test void noCornerWhereTheLineIsClearOrTheGoalLiesInRange() {
        assertNull(ArcherDetour.corner(new Vec3(200, -51, 219), new Vec3(200, -51, 180), BOW));
        assertNull(ArcherDetour.corner(FEET.add(-10, 0, 20), BOW.add(5, 0, 0), BOW));
        assertNotNull(ArcherDetour.corner(BOW.add(-30, 0, 0), BOW.add(30, 0, 0), BOW), "straight through the archer");
    }

    @Test void requiresSimultaneousYieldAndFreshQuietSightBySameJob() {
        var late = new ArcherDetour(owner, ID, BOW, 45);
        assertFalse(late.release(HOME, 46 + ArcherDetour.STRIDE), "later than the end of a leap");
        assertFalse(late.observe(220, owner, 1, ID, BOW, true));
        assertFalse(released().observe(220, resumed, 1, ID, BOW, true));
        assertFalse(released().observe(220, owner, 2, ID, BOW, true));
        assertFalse(released().observe(220, owner, 1, UUID.randomUUID(), BOW, true));
        assertFalse(released().observe(220, owner, 1, ID, BOW.add(.1, 0, 0), true));
        assertFalse(released().observe(220, owner, 1, null, null, true));
        assertFalse(released().observe(286, owner, 1, ID, BOW, true));
        Vec3 direct = HOME.subtract(FEET);
        var note = released();
        note.observe(220, null, 1, ID, BOW, true);
        assertSame(direct, note.steer(resumed, 220, FEET, HOME, direct));
        note.observe(224, owner, 1, ID, BOW, false);
        assertSame(direct, note.steer(resumed, 224, FEET, HOME, direct));
        note.observe(228, owner, 1, ID, BOW, true);
        assertSame(direct, note.steer(resumed, 229, FEET, HOME, direct));
    }

    @Test void doesNotTransferBetweenLegsOrRunOnStaleSight() {
        var note = released();
        assertTrue(note.observe(220, owner, 1, ID, BOW, true));
        var direct = HOME.subtract(FEET);
        assertSame(direct, note.steer(resumed, 220, FEET, HOME.add(1, 0, 0), direct));
        assertNotSame(direct, note.steer(resumed, 220, FEET, HOME, direct));
        assertSame(direct, note.steer(owner, 221, FEET, HOME, direct));
        assertNotSame(direct, note.steer(resumed, 223, FEET, HOME, direct));
        assertSame(direct, note.steer(resumed, 224, FEET, HOME, direct));
        assertTrue(note.observe(248, owner, 1, ID, BOW, true));
        assertSame(direct, note.steer(resumed, 248, FEET, HOME, direct));
        assertFalse(note.observe(252, owner, 0, null, null, false));
    }

    @Test void refusesContestedDestinationAlreadySafeRouteAndUnsafeShortcuts() {
        var note = new ArcherDetour(owner, ID, BOW, 45);
        assertFalse(note.release(BOW.add(18, 0, 0), 45));
        note = released();
        assertTrue(note.observe(220, owner, 1, ID, BOW, true));
        for (var from : new Vec3[]{FEET.add(-5, 0, 0), FEET.add(0, 1, 0),
                BOW.add(-15, 0, 0), BOW.add(-2, 0, 18)}) {
            var straight = HOME.subtract(from);
            assertSame(straight, note.steer(resumed, 220, from, HOME, straight));
        }
    }
}
