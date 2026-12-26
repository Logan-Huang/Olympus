package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FarmSeedReturnTest {
    private static final Vec3 AISLE = new Vec3(166.5, -51.0625, 33.68);
    private static final Vec3 PICKUP = new Vec3(165.45385799691064, -51, 34.533814967994005);

    private static BlockHitResult pathRay(BlockGetter level, Vec3 feet, BlockPos path) {
        return level.clip(new ClipContext(feet.add(0, 1.62, 0), Vec3.atBottomCenterOf(path).add(0, .92, 0),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
    }

    @Test void ripeNeighborHidesTheFarPathFromTheSeedPickupButNotTheCut() {
        var bench = new ClickBench();
        var center = new BlockPos(167, -52, 33);
        var cut = center.west().south().above();
        for (int i = -1; i <= 1; i++) {
            var path = center.east(i);
            bench.set(path, ClickBench.state("dirt_path"));
            for (var soil : new BlockPos[]{path.north(), path.south()}) {
                bench.set(soil, ClickBench.state("farmland"));
                if (!soil.above().equals(cut)) bench.set(soil.above(), ClickBench.state("wheat[age=7]"));
            }
            assertTrue(Sight.hits(pathRay(bench.level, AISLE, path), path));
        }
        var far = center.east();
        assertTrue(Sight.hits(pathRay(bench.level, PICKUP, far), cut.east()));
        assertTrue(Farm.Stage.SEED.canReturn(AISLE, PICKUP));
        assertTrue(Sight.hits(pathRay(bench.level, AISLE, far), far));
    }

    @Test void onlyTheInitialSeedLegCanReturnEvenIfSightStillFails() {
        for (var stage : Farm.Stage.values())
            assertEquals(stage == Farm.Stage.SEED, stage.canReturn(AISLE, PICKUP), stage.name());
    }

    @Test void noReturnForDriftAtTheCutOrDisplacementOutsideTheCropEdges() {
        assertFalse(Farm.Stage.SEED.canReturn(AISLE, AISLE));
        assertFalse(Farm.Stage.SEED.canReturn(AISLE, AISLE.add(.2, .0625, 0)));
        assertFalse(Farm.Stage.SEED.canReturn(AISLE, AISLE.add(3.1, 0, 0)));
    }
}
