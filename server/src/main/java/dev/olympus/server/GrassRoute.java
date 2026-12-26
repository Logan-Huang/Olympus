package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.function.Function;

/** Search backwards from a lawn, through real soil before spending dirt on a temporary link. */
final class GrassRoute {
    enum Cell { GRASS, SOIL, GAP, BLOCKED, UNKNOWN }
    enum Status { SPREADING, BRIDGE, SURVEY, ISOLATED }
    record Result(Status status, BlockPos next) {}
    private record Step(BlockPos pos, BlockPos first, int cost) {}
    private GrassRoute() {}

    // Keep temporary work inside the crew's observed yard. A source can be one higher
    // horizontal step away, up to three above the destination or one below it.
    static final int RADIUS = 6;
    static Result find(BlockPos lawn, Function<BlockPos,Cell> read) {
        var queue = new ArrayDeque<Step>();
        var visited = new HashSet<BlockPos>();
        var cells = new HashMap<BlockPos,Cell>();
        queue.add(new Step(lawn, null, 0));
        cells.put(lawn, Cell.SOIL);
        boolean unknown = false;
        while (!queue.isEmpty() && visited.size() < 192) {
            var step = queue.removeFirst();
            var pos = step.pos();
            if (!visited.add(pos)) continue;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                // Java grass ticks pick a destination one up through three down, including diagonals.
                for (int dy = -1; dy <= 3; dy++) {
                    var near = pos.offset(dx,dy,dz);
                    if (visited.contains(near)) continue;
                    var cell = cells.computeIfAbsent(near, read);
                    if (cell == Cell.GRASS) return new Result(step.first() == null ? Status.SPREADING : Status.BRIDGE, step.first());
                    if (cell == Cell.UNKNOWN && dy == 0) unknown = true;
                    if (Math.abs(near.getX() - lawn.getX()) > RADIUS || Math.abs(near.getZ() - lawn.getZ()) > RADIUS
                            || Math.abs(near.getY() - lawn.getY()) > RADIUS) continue;
                    if (cell == Cell.SOIL) queue.addFirst(new Step(near, step.first(), step.cost()));
                    // Each added block needs a real side to click. No diagonal floating supports.
                    if (cell == Cell.GAP && dy == 0 && (dx == 0 || dz == 0) && step.cost() < RADIUS)
                        queue.addLast(new Step(near, step.first() == null ? near : step.first(), step.cost()+1));
                }
            }
        }
        return new Result(unknown || !queue.isEmpty() ? Status.SURVEY : Status.ISOLATED, null);
    }
}
