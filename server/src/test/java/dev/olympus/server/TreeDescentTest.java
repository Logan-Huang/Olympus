package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TreeDescentTest {
    private final ClickBench bench = new ClickBench();
    private final BlockGetter world = bench.level;
    private final BlockPos gap = ClickBench.CELL.east();
    private final Vec3 eye = Vec3.atBottomCenterOf(ClickBench.CELL).add(0, 1.62, 0);

    TreeDescentTest() {
        bench.set(ClickBench.CELL.below(), ClickBench.state("oak_leaves"));
        bench.set(gap.north(), ClickBench.state("oak_log"));
        bench.set(gap, ClickBench.state("vine[north=true]"));
        bench.set(gap.below(2), ClickBench.state("oak_log"));
    }

    private BlockHitResult ray(Vec3 to) {
        return world.clip(new ClipContext(eye, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY,
                CollisionContext.empty()));
    }

    @Test void seesThinSideVineAndTheSeparateLowerTread() {
        assertFalse(Sight.hits(ray(Vec3.atCenterOf(gap)), gap));
        assertTrue(TreeDescent.vineTread(world, gap, pos -> true, this::ray));
        assertFalse(TreeDescent.vineTread(world, gap, pos -> true, point ->
                BlockPos.containing(point).equals(gap) ? null : ray(point)));
        bench.set(gap, ClickBench.state("cave_vines"));
        assertFalse(TreeDescent.vineTread(world, gap, pos -> true, this::ray));
    }

    @Test void rejectsReservedOrUnobservedCellsAnywhereInTheStep() {
        for (int y = -2; y <= 1; y++) {
            var unavailable = gap.above(y);
            assertFalse(TreeDescent.vineTread(world, gap, pos -> !pos.equals(unavailable), this::ray));
            assertFalse(TreeDescent.vineTread(world, gap, pos -> true, point ->
                    BlockPos.containing(point).equals(unavailable) ? null : ray(point)));
        }
    }

    @Test void rejectsDropsHazardsAndOccupiedHeadOrFootSpace() {
        for (String floor : new String[]{"air", "water", "magma_block", "oak_leaves", "oak_slab"}) {
            bench.set(gap.below(2), ClickBench.state(floor));
            assertFalse(TreeDescent.vineTread(world, gap, pos -> true, this::ray), floor);
        }
        bench.set(gap.below(2), ClickBench.state("grass_block"));
        assertTrue(TreeDescent.vineTread(world, gap, pos -> true, this::ray));
        for (var at : new BlockPos[]{gap.above(), gap.below()}) {
            for (String hazard : new String[]{"stone", "water", "vine[north=true]"}) {
                bench.set(at, ClickBench.state(hazard));
                assertFalse(TreeDescent.vineTread(world, gap, pos -> true, this::ray), hazard);
            }
            bench.set(at, ClickBench.state("air"));
        }
    }
}
