package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SiteApproachRetreatTest {
    private static final BlockPos FLOOR = new BlockPos(-47, 108, 12);
    private static final BlockPos RIM = new BlockPos(-31, 100, 185);

    @BeforeAll static void registry() { ClickBench.start(); }

    @Test void fourInterruptionsKeepTheSameApproachPastTheThreeAttemptLimit() {
        var walk = new Walk(FLOOR, 4).timberReturn(RIM, null);
        var haul = new LoadedReturn(null, FLOOR);
        haul.approach(RIM, false, true, false, null);
        for (Skill approach : new Skill[]{walk, haul}) {
            Skill active = approach;
            for (int interruption = 0; interruption < 4; interruption++) {
                active = Walk.resumedApproach(active, approach);
                assertSame(approach, active);
            }
        }
    }

    @Test void aReplacementWalkOrAnEndedApproachCannotBeRevived() {
        var original = new Walk(FLOOR, 4);
        assertNull(Walk.resumedApproach(new Walk(FLOOR, 4), original));
        assertNull(Walk.resumedApproach(original, null));
        assertNull(Walk.resumedApproach(null, original));
    }

    @Test void aMineCheckpointAndAnInterruptedPillarMustBeReassessed() {
        var mine = new LoadedReturn(null, FLOOR);
        mine.approach(RIM.below(48), true, true, true, null);
        assertNull(Walk.resumedApproach(mine, mine));
        var pillar = SchematicBuild.SchematicPillar.down(null, Set.of(), RIM, cell -> false, null);
        assertNull(Walk.resumedApproach(pillar, pillar));
    }
}
