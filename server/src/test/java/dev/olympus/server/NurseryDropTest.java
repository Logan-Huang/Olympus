package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class NurseryDropTest {
    @Test void aNurseryGetsMoreThanOneChanceBeforeTheLookoutTimesOut() {
        // Both the one- and four-stance rings consume every tick when the drop stays hidden.
        int looks = 0;
        for (int age = 41; age <= 175; age++) {
            if (TimberSweep.lookBeforeRing(false, true, age, 175)) {
                assertTrue(age > 65 && age <= 143);
                looks++;
            }
        }
        assertTrue(looks > 1, "no chance to reveal a hidden drop if one tick is missed");
    }

    @Test void ordinaryCutsAndCrewSupplyKeepTheirOwnRules() {
        for (int age = 41; age <= 175; age++) {
            assertFalse(TimberSweep.lookBeforeRing(false, false, age, 175));
            assertEquals(age == 143, TimberSweep.lookBeforeRing(true, false, age, 175));
        }
    }

    @Test void theHighCutChecksOnlyItsOwnCrownWithBoundedRayTargets() {
        var root = new BlockPos(120, -51, 38);
        var cut = root.above(5);
        var probes = new HashSet<BlockPos>();
        for (int n = 0; n < 32; n++) {
            var ray = TimberSweep.nurseryRay(root, cut, n);
            assertNotNull(ray);
            assertEquals(1, ray.atY(root.getY()).distChessboard(root));
            assertTrue(ray.getY() > root.getY() && ray.getY() < cut.getY());
            assertTrue(probes.add(ray));
        }
        assertTrue(probes.contains(new BlockPos(120, -47, 37)));
        assertNull(TimberSweep.nurseryRay(root, cut, 32));
        assertNull(TimberSweep.nurseryRay(root, cut.above(8), 32));
        assertNull(TimberSweep.nurseryRay(root, cut.east(), 0));
        assertNull(TimberSweep.nurseryRay(root, root.above(), 0));
        assertNull(TimberSweep.nurseryRay(root, root.above(2), 8));
    }

    @Test void onlyARealFirstHitInsideTheFelledCrownCanOpen() {
        var root = new BlockPos(120, -51, 38);
        var cut = root.above(5);
        var leaf = cut.below(2).north();
        var point = Vec3.atBottomCenterOf(leaf);
        assertEquals(leaf, TimberSweep.nurseryObstacle(root, cut, new BlockHitResult(point, Direction.DOWN, leaf, false)));
        assertNull(TimberSweep.nurseryObstacle(root, cut, null));
        assertNull(TimberSweep.nurseryObstacle(root, cut, BlockHitResult.miss(point, Direction.DOWN, leaf)));
        assertNull(TimberSweep.nurseryObstacle(root, cut, new BlockHitResult(point, Direction.DOWN, leaf, true)));
        for (var outside : new BlockPos[]{leaf.north(), leaf.west(2), root, cut, cut.above()})
            assertNull(TimberSweep.nurseryObstacle(root, cut,
                    new BlockHitResult(Vec3.atBottomCenterOf(outside), Direction.DOWN, outside, false)));
    }
}
