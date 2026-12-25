package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * How long the shortest way over a course is for somebody who knows the whole map. A yardstick for the bench only: it reads
 * blocks nobody has seen, so nothing of it may ever reach a resident.
 */
final class CourseLength {
    private static final int MARGIN = 20;

    private record Stand(BlockPos feet, double cost, Stand from) {}

    private CourseLength() {}

    /** @return blocks over the ground to within {@code radius} of the goal, NaN when no way leads there */
    static double shortest(ServerLevel level, BlockPos start, BlockPos goal, double radius) {
        var open = new PriorityQueue<Stand>(Comparator.comparingDouble(Stand::cost));
        Map<BlockPos, Double> best = new HashMap<>();
        Map<BlockPos, Boolean> known = new HashMap<>();
        open.add(new Stand(start, 0, null));
        best.put(start, 0.0);
        while (!open.isEmpty()) {
            var at = open.remove();
            if (at.cost > best.get(at.feet)) continue;
            if (at.feet.equals(goal)) return Math.max(0, pulled(level, at, known) - radius);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                var side = at.feet.offset(dx, 0, dz);
                if (side.getX() < Math.min(start.getX(), goal.getX()) - MARGIN || side.getX() > Math.max(start.getX(), goal.getX()) + MARGIN
                        || side.getZ() < Math.min(start.getZ(), goal.getZ()) - MARGIN || side.getZ() > Math.max(start.getZ(), goal.getZ()) + MARGIN) continue;
                boolean diagonal = dx != 0 && dz != 0;
                for (int dy = 1; dy >= -3; dy--) {
                    var to = side.above(dy);
                    if (!stands(level, to, known)) continue;
                    if (diagonal && (dy != 0 || !stands(level, at.feet.offset(dx, 0, 0), known) || !stands(level, at.feet.offset(0, 0, dz), known))) continue;
                    if (dy > 0 && !open(level, at.feet.above(2))) continue;
                    boolean shaft = true;
                    for (int y = dy + 2; y <= 1; y++) shaft &= open(level, side.above(y));
                    if (!shaft) continue;
                    double cost = at.cost + (diagonal ? Math.sqrt(2) : 1);
                    if (cost >= best.getOrDefault(to, Double.POSITIVE_INFINITY)) continue;
                    best.put(to, cost);
                    open.add(new Stand(to, cost, at));
                }
            }
        }
        return Double.NaN;
    }

    /** The cells of the way at any angle instead of in eighths of a turn. */
    private static double pulled(ServerLevel level, Stand end, Map<BlockPos, Boolean> known) {
        List<BlockPos> way = new ArrayList<>();
        for (var at = end; at != null; at = at.from) way.addFirst(at.feet);
        double length = 0;
        for (int i = 0; i < way.size() - 1; ) {
            int next = i + 1;
            for (int j = way.size() - 1; j > next; j--) if (straight(level, way.get(i), way.get(j), known)) { next = j; break; }
            length += Math.hypot(way.get(next).getX() - way.get(i).getX(), way.get(next).getZ() - way.get(i).getZ());
            i = next;
        }
        return length;
    }

    private static boolean straight(ServerLevel level, BlockPos from, BlockPos to, Map<BlockPos, Boolean> known) {
        if (from.getY() != to.getY()) return false;
        for (Cell cell : Sweep.cells(from.getX() + 0.5, from.getZ() + 0.5, to.getX() - from.getX(), to.getZ() - from.getZ(), 0.3))
            if (!stands(level, new BlockPos(cell.x(), from.getY(), cell.z()), known)) return false;
        return true;
    }

    private static boolean stands(ServerLevel level, BlockPos feet, Map<BlockPos, Boolean> known) {
        return known.computeIfAbsent(feet, at -> {
            BlockState floor = level.getBlockState(at.below());
            return !floor.getCollisionShape(level, at.below()).isEmpty() && floor.getCollisionShape(level, at.below()).max(net.minecraft.core.Direction.Axis.Y) <= 1
                    && !floor.is(Blocks.MAGMA_BLOCK) && !floor.is(Blocks.FARMLAND) && !floor.is(Blocks.CACTUS)
                    && !floor.is(Blocks.HONEY_BLOCK) && !floor.is(Blocks.CAMPFIRE)
                    && !floor.getFluidState().isSource() && open(level, at) && open(level, at.above());
        });
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (state.is(net.minecraft.tags.BlockTags.WOODEN_DOORS) && state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) return true;
        // Feet go through a drift without a jump.
        if (state.is(Blocks.SNOW)) return state.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS) <= 5;
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty() && !state.is(Blocks.SWEET_BERRY_BUSH)
                && !state.is(Blocks.POWDER_SNOW) && !state.is(Blocks.COBWEB);
    }
}
