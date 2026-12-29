package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FieldAisleTest {
    private static BlockHitResult outline(BlockGetter level, Vec3 eye, Vec3 aim) {
        return level.clip(new ClipContext(eye, aim, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, CollisionContext.empty()));
    }

    // The two aim heights used by Farm.cropAim, clipped against real vanilla wheat outlines.
    private static int ripe(BlockGetter level, RiversideGarden.Site field, Vec3 feet) {
        var eye = feet.add(0, 1.62, 0);
        int count = 0;
        for (var at : field.plots()) {
            for (double height : new double[]{.08, .8}) {
                var aim = Vec3.atBottomCenterOf(at).add(0, height, 0);
                var ray = outline(level, eye, aim);
                if (!Sight.hits(ray, at)) continue;
                if (((CropBlock) Blocks.WHEAT).isMaxAge(level.getBlockState(at))) count++;
                break;
            }
        }
        return count;
    }

    @Test void theFourthPickupCanHideTheMiddleButLeaveTheSamePathTileInSight() {
        var bench = new ClickBench();
        var center = new BlockPos(181, -51, 33);
        var field = new RiversideGarden.Site(center, Direction.EAST, true);
        for (int i = -1; i <= 1; i++)
            bench.set(center.east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : field.plots()) {
            bench.set(at.below(), Blocks.FARMLAND.defaultBlockState());
            boolean mature = at.equals(center.north()) || at.equals(center.north().east());
            bench.set(at, ((CropBlock) Blocks.WHEAT).getStateForAge(mature ? 7 : 0));
        }
        // Atlas after the fourth confirmed replant and pickup in the far-field kitchen scene.
        var pickup = new Vec3(179.83565053606338, -51, 31.382518121723415);
        var eye = pickup.add(0, 1.62, 0);
        var feet = Vec3.atBottomCenterOf(center);
        var middle = feet.add(0, -.08, 0);
        var edge = middle.add(-.375, 0, 0);
        int before = ripe(bench.level, field, pickup);
        assertEquals(1, before);
        assertFalse(FieldHelp.secondLoaf(4, before, 4));
        assertTrue(FieldHelp.lookAgain(4, 4, false, pickup.distanceToSqr(feet)));
        assertTrue(Sight.hits(outline(bench.level, eye, middle), center.north()));
        var hit = outline(bench.level, eye, edge);
        assertTrue(Sight.hits(hit, center.below()));
        assertEquals(Direction.UP, hit.getDirection());
        var aims = new ArrayList<Vec3>();
        assertTrue(FieldHelp.seesAisle(field, pickup, aim -> {
            aims.add(aim);
            return outline(bench.level, eye, aim);
        }));
        assertEquals(List.of(middle, edge), aims);
        var aisle = feet.add(0, -1.0 / 16, 0);
        int after = ripe(bench.level, field, aisle);
        assertEquals(2, after);
        assertTrue(FieldHelp.secondLoaf(4, after, 4));
        aims.clear();
        assertTrue(FieldHelp.seesAisle(field, aisle, aim -> {
            aims.add(aim);
            return outline(bench.level, aisle.add(0, 1.62, 0), aim);
        }));
        assertEquals(List.of(middle), aims);
        bench.set(center.north().west(), Blocks.STONE.defaultBlockState());
        assertTrue(Sight.hits(outline(bench.level, eye, edge), center.north().west()));
        assertFalse(FieldHelp.seesAisle(field, pickup, aim -> outline(bench.level, eye, aim)));
    }

    @Test void aFifthPickupCanPutTheLastRipeCropInFrontOfTheNearEdge() {
        var bench = new ClickBench();
        var center = new BlockPos(181, -51, 33);
        var field = new RiversideGarden.Site(center, Direction.EAST, true);
        var last = center.north().east();
        for (int i = -1; i <= 1; i++)
            bench.set(center.east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : field.plots()) {
            bench.set(at.below(), Blocks.FARMLAND.defaultBlockState());
            bench.set(at, ((CropBlock) Blocks.WHEAT).getStateForAge(at.equals(last) ? 7 : 0));
        }
        var pickup = new Vec3(182.34813368863456, -51, 31.45813484581088);
        var eye = pickup.add(0, 1.62, 0);
        var feet = Vec3.atBottomCenterOf(center);
        var middle = feet.add(0, -.08, 0);
        var west = middle.add(-.375, 0, 0);
        assertEquals(1, ripe(bench.level, field, pickup));
        assertTrue(FieldHelp.lookAgain(5, 5, false, pickup.distanceToSqr(feet)));
        assertTrue(Sight.hits(outline(bench.level, eye, middle), last));
        assertTrue(Sight.hits(outline(bench.level, eye, middle.add(.375, 0, 0)), last));
        var hit = outline(bench.level, eye, west);
        assertTrue(Sight.hits(hit, center.below()));
        assertEquals(Direction.UP, hit.getDirection());
        var aims = new ArrayList<Vec3>();
        assertTrue(FieldHelp.seesAisle(field, pickup, aim -> {
            aims.add(aim);
            return outline(bench.level, eye, aim);
        }));
        assertEquals(List.of(middle, west), aims);
        var aisle = feet.add(0, -1.0 / 16, 0);
        for (int i = -1; i <= 1; i++) {
            var path = center.east(i).below();
            var aim = Vec3.atBottomCenterOf(path).add(0, .92, 0);
            assertTrue(Sight.hits(outline(bench.level, aisle.add(0, 1.62, 0), aim), path));
        }
        assertTrue(FieldHelp.secondLoaf(5, ripe(bench.level, field, aisle), 5));
        assertFalse(FieldHelp.lookAgain(5, 5, true, pickup.distanceToSqr(feet)));
        assertFalse(FieldHelp.seesAisle(field, pickup, aim -> null));
        bench.set(center.north(), Blocks.STONE.defaultBlockState());
        assertFalse(FieldHelp.seesAisle(field, pickup, aim -> outline(bench.level, eye, aim)));
    }

    @Test void theThirdPickupCanHideOneOfThreeMatureStalksAcrossThePath() {
        var bench = new ClickBench();
        var field = new RiversideGarden.Site(ClickBench.CELL, Direction.EAST, true);
        for (int i = -1; i <= 1; i++)
            bench.set(field.center().east(i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : field.plots()) {
            bench.set(at.below(), Blocks.FARMLAND.defaultBlockState());
            bench.set(at, ((CropBlock) Blocks.WHEAT).getStateForAge(at.getZ() < field.center().getZ() ? 7 : 0));
        }
        var center = Vec3.atBottomCenterOf(field.center()).add(0, -1.0 / 16, 0);
        var pickup = center.add(1, 0, .18);
        int before = ripe(bench.level, field, pickup);
        assertEquals(2, before);
        assertFalse(FieldHelp.secondLoaf(3, before, 3));
        assertTrue(FieldHelp.lookAgain(3, 3, false, pickup.distanceToSqr(center)));
        int after = ripe(bench.level, field, center);
        assertEquals(3, after);
        assertTrue(FieldHelp.secondLoaf(3, after, 3));
        bench.set(field.center().north(), Blocks.WHEAT.defaultBlockState());
        assertFalse(FieldHelp.secondLoaf(3, ripe(bench.level, field, center), 3));
    }

    @Test void aLocalLookRequiresAPickupAndCannotRepeatWithoutAnotherCut() {
        assertFalse(FieldHelp.lookAgain(3, 0, false, 1));
        assertFalse(FieldHelp.lookAgain(2, 2, false, 1));
        assertFalse(FieldHelp.lookAgain(3, 3, true, 1));
        assertFalse(FieldHelp.lookAgain(3, 3, false, .25 * .25));
        assertFalse(FieldHelp.lookAgain(3, 3, false, 10));
        assertTrue(FieldHelp.lookAgain(4, 4, false, 1));
        assertTrue(FieldHelp.lookAgain(5, 5, false, 1));
        assertFalse(FieldHelp.lookAgain(6, 5, false, 1));
        assertFalse(FieldHelp.lookAgain(5, 6, false, 1));
    }
}
