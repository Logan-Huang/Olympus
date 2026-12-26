package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class EmptyCrownTest {
    private static final String LOG = "spruce_log";
    private static final ForageMap.Patch REPORT = new ForageMap.Patch("spruce_leaves", 246, -48, 372, 39);

    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static OutcropSight.Find seen(int x, int z, BlockState state) {
        var pos = new BlockPos(x, -48, z);
        return new OutcropSight.Find(pos, state, Vec3.atCenterOf(pos));
    }

    private static ForageMap.Patch offer(ForageMap map, int tick) {
        return map.lead(LOG, 244, 212, 244, 212, 4096, tick);
    }

    @Test void closeHandoffMustMatchTheNamedNaturalCrownAndSquare() {
        var leaf = Blocks.SPRUCE_LEAVES.defaultBlockState();
        assertTrue(MaterialTrip.sameCrown(LOG, REPORT, seen(246, 370, leaf)));
        assertFalse(MaterialTrip.sameCrown(LOG, REPORT, seen(248, 370, leaf)));
        assertFalse(MaterialTrip.sameCrown(LOG, REPORT, seen(246, 376, leaf)));
        assertFalse(MaterialTrip.sameCrown(LOG, REPORT, seen(246, 370, leaf.setValue(BlockStateProperties.PERSISTENT, true))));
        assertFalse(MaterialTrip.sameCrown(LOG, REPORT, seen(246, 370, Blocks.SPRUCE_LOG.defaultBlockState())));
        assertFalse(MaterialTrip.sameCrown(LOG, REPORT, seen(246, 370, Blocks.OAK_LEAVES.defaultBlockState())));
        assertFalse(MaterialTrip.sameCrown("timber", REPORT, seen(246, 370, leaf)));
    }

    @Test void newLeafRaysAndCrewReportsDoNotReopenAnExhaustedSurvey() {
        var map = new ForageMap();
        var leaf = Blocks.SPRUCE_LEAVES.defaultBlockState();
        map.remember(REPORT.item(), 244, -48, 370, 712);
        assertNotNull(offer(map, 2192));
        map.checked(LOG, REPORT, 2193, true);
        assertNull(offer(map, 2193));
        map.remember(REPORT.item(), 242, -48, 372, 3447);
        assertTrue(MaterialTrip.bareLeaf(map, LOG, seen(246, 373, leaf), 2200));
        assertTrue(MaterialTrip.bareLeaf(map, LOG, seen(242, 374, leaf), 4592));
        assertNull(offer(map, 4592));
        assertFalse(MaterialTrip.bareLeaf(map, LOG, seen(242, 374, leaf), 4593));
        assertEquals(242, offer(map, 4593).x());
    }

    @Test void directStemDuringOrAfterSurveyWinsEvenAtTheSamePosition() {
        for (int seenAt : new int[]{2192, 2194}) {
            var map = new ForageMap();
            map.remember(REPORT.item(), 246, -48, 372, 39);
            if (seenAt < 2193) map.remember(LOG, 246, -48, 372, seenAt);
            map.checked(LOG, REPORT, 2193, true);
            if (seenAt > 2193) map.remember(LOG, 246, -48, 372, seenAt);
            assertEquals(LOG, offer(map, 2194).item());
            assertFalse(MaterialTrip.bareLeaf(map, LOG, seen(246, 372, Blocks.SPRUCE_LOG.defaultBlockState()), 2194));
        }
    }

    @Test void routeMissIsNotExhaustionAndNeighborsRemainAvailable() {
        var map = new ForageMap();
        map.checked(LOG, REPORT, 600);
        assertFalse(MaterialTrip.bareLeaf(map, LOG, seen(246, 370, Blocks.SPRUCE_LEAVES.defaultBlockState()), 726));
        map.checked(LOG, REPORT, 2193, true);
        map.remember(REPORT.item(), 248, -48, 370, 2200);
        assertEquals(248, offer(map, 2200).x());
        assertFalse(map.bareCanopy("oak_log", 246, 370, 2200));
        assertFalse(map.bareCanopy(LOG, 248, 370, 2200));
    }
}
