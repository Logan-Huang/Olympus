package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HighSpruceApproachTest {
    private static final BlockPos ROOT = new BlockPos(0, 10, 13);

    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static OutcropSight.Find find(BlockPos pos, BlockState state) {
        return new OutcropSight.Find(pos, state, Vec3.atCenterOf(pos));
    }

    @Test void aSteadyStepIntoRangeCanReleaseTheWalkImmediately() {
        var check = new MaterialTrip.StemCheck();
        var stem = find(ROOT, Blocks.SPRUCE_LOG.defaultBlockState());
        assertFalse(check.confirmed(32, BlockPos.ZERO, 1.62, stem, pos -> fail("still outside")));
        assertTrue(check.confirmed(33, BlockPos.ZERO.south(), 1.62, stem, pos -> {
            assertEquals(ROOT, pos);
            return find(pos, Blocks.SPRUCE_LOG.defaultBlockState());
        }));
    }

    @Test void noReleaseForOcclusionRefusalReplacementOrAnotherTree() {
        var check = new MaterialTrip.StemCheck();
        var stem = find(ROOT, Blocks.SPRUCE_LOG.defaultBlockState());
        var feet = BlockPos.ZERO.south();
        assertFalse(check.confirmed(33, feet, 1.62, stem, pos -> null));
        for (int tick = 34; tick < 38; tick++)
            assertFalse(check.confirmed(tick, feet, 1.62, stem, pos -> fail("extra look")));
        assertFalse(check.confirmed(38, feet, 1.62, stem, pos -> find(pos.east(), stem.state())));
        assertFalse(check.confirmed(43, feet, 1.62, stem, pos -> find(pos, Blocks.BIRCH_LOG.defaultBlockState())));
        assertFalse(check.confirmed(48, feet, 1.62, stem, pos -> find(pos, Blocks.SPRUCE_LEAVES.defaultBlockState())));
        assertFalse(check.confirmed(53, feet, 1.62, stem, pos -> find(pos,
                stem.state().setValue(BlockStateProperties.AXIS, Direction.Axis.X))));
        // The failed approach was still just outside ten blocks, with a screened trunk.
        assertFalse(check.confirmed(58, ROOT.below(10).east(2), 1.62, stem, pos -> null));
        assertTrue(check.confirmed(63, feet, 1.62, stem, pos -> stem));
    }

    @Test void ordinaryDetoursSnowCrownsAndOutOfBoundsRisesNeedNoExtraRay() {
        var log = Blocks.SPRUCE_LOG.defaultBlockState();
        var check = new MaterialTrip.StemCheck();
        for (var seen : java.util.List.of(
                find(ROOT.below(8), log), find(ROOT.below(5), log), find(ROOT.below(4), log),
                find(ROOT.below(7), Blocks.SPRUCE_LEAVES.defaultBlockState()),
                find(ROOT, Blocks.SPRUCE_LEAVES.defaultBlockState()),
                find(ROOT, log.setValue(BlockStateProperties.AXIS, Direction.Axis.Z)),
                find(ROOT, Blocks.BIRCH_LOG.defaultBlockState()),
                find(new BlockPos(0, 11, 10), log), find(new BlockPos(0, -10, 10), log),
                find(new BlockPos(0, 8, 6), log))) {
            assertFalse(check.confirmed(1, BlockPos.ZERO, 1.62, seen, pos -> fail("unexpected look " + seen)));
        }
        var high = find(ROOT.below(3), log);
        assertTrue(check.confirmed(1, BlockPos.ZERO, 1.62, high, pos -> high));
    }
}
