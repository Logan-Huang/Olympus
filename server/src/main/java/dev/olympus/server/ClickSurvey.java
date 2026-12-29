package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Where a builder goes to look when it knows no place to click a block from. After a restart, and later behind the house,
 * the crew has seen neither the ground nor the air it would need, and what nobody has seen is no footing. Without a look
 * the same search from the same spot fails for good. One for each site. Views are offsets from the corner of the plan.
 */
final class ClickSurvey {
    /** A click reaches four blocks. Farther inside the plan no footing out here serves the cell. */
    private static final int REACH = 4;
    // On a path or tilled soil the worker's feet are inside the grade cell.
    private static final int[] INSET_HEIGHTS = {1, 2, 3, 0};
    /** Ticks before anybody goes round to the same place again. */
    static final int AGAIN = 600;

    private final int width, length;
    private final Map<Cell, Integer> visited = new HashMap<>();

    ClickSurvey(int width, int length) {
        this.width = width;
        this.length = length;
    }

    /**
     * The nearest place outside the walls that shows a side of this cell, or null if there is none or somebody looked from
     * all of them lately. Places are four blocks apart, so a site has no more of them than a quarter of the way round it.
     */
    Cell view(Cell cell, Cell here, int now) {
        var sides = new ArrayList<Cell>();
        int x = coarse(cell.x(), width), z = coarse(cell.z(), length);
        if (cell.z() < REACH) sides.add(new Cell(x, 0, -3));
        if (cell.z() >= length - REACH) sides.add(new Cell(x, 0, length + 2));
        if (cell.x() < REACH) sides.add(new Cell(-3, 0, z));
        if (cell.x() >= width - REACH) sides.add(new Cell(width + 2, 0, z));
        var best = sides.stream().filter(at -> visited.getOrDefault(at, now) <= now)
                .min(Comparator.comparingDouble((Cell at) -> Math.hypot(at.x() - cell.x(), at.z() - cell.z())
                        + 0.25 * Math.hypot(at.x() - here.x(), at.z() - here.z()))).orElse(null);
        if (best != null) visited.put(best, now + AGAIN);
        return best;
    }

    /** Nobody went there after all. */
    void free(Cell view) { visited.remove(view); }

    /** On a graded site the edge of the house can be well inside the earthworks. Look back
     * toward a directional block from observed ground on its placement side. At most 36 probes. */
    Cell inset(Cell cell, Direction look, int grade, int now, Predicate<Cell> footing) {
        int dx = look.getStepX(), dz = look.getStepZ();
        for (int back = 2; back <= REACH; back++) for (int side = -1; side <= 1; side++) {
            for (int rise : INSET_HEIGHTS) {
                var at = new Cell(cell.x() - back * dx + side * dz, grade + rise, cell.z() - back * dz - side * dx);
                if (visited.getOrDefault(at, now) > now || !footing.test(at)) continue;
                visited.put(at, now + AGAIN);
                return at;
            }
        }
        return null;
    }

    private static int coarse(int at, int size) { return Math.min(size - 1, (at + 2) / 4 * 4); }

    record Turn(List<SchematicRoute.Step> walk, List<Cell> columns) {}

    /** A hoe has no facing. Use an observed neighboring row to pick the side of
     * the porch to survey. The worker may be one step short of the first row. */
    record BedEdge(Direction look, int lead) {}

    static BedEdge bedEdge(Cell here, Cell bed, Predicate<Cell> planted) {
        int dx = bed.x() - here.x(), dz = bed.z() - here.z();
        if (here.y() - bed.y() != 2) return null;
        for (var side : Direction.Plane.HORIZONTAL) {
            int sx = side.getStepX(), sz = side.getStepZ();
            int lead = dx * sx + dz * sz, across = Math.abs(dx * sz - dz * sx);
            if (lead >= 0 && lead <= 1 && across >= 2 && across <= 2 * REACH && planted.test(bed.offset(sx, 0, sz)))
                return new BedEdge(side.getOpposite(), lead);
        }
        return null;
    }

    /** A post can hide the lower path to an otherwise visible stance. Walk up to two observed
     * steps out from the wall and look sideways, without stepping into the unseen column. */
    static Turn turn(Cell here, double standing, Cell stance, Direction look, SchematicRoute.Ground ground) {
        return turn(here, standing, stance, look, ground, 0);
    }

    static Turn turn(Cell here, double standing, Cell stance, Direction look, SchematicRoute.Ground ground, int lead) {
        if (lead < 0 || lead > 1) return null;
        int dx = -look.getStepX(), dz = -look.getStepZ();
        int across = dz != 0 ? stance.x() - here.x() : stance.z() - here.z();
        if (Math.abs(across) < 2 || Math.abs(across) > 2 * REACH || here.y() - stance.y() != 2) return null;
        int sx = dz != 0 ? Integer.signum(across) : 0, sz = dx != 0 ? Integer.signum(across) : 0;
        var walk = new ArrayList<SchematicRoute.Step>();
        var columns = new ArrayList<Cell>();
        walk.add(new SchematicRoute.Step(here, standing, null));
        for (int step = 1; step <= lead + 2; step++) {
            var from = walk.getLast();
            for (int rise = 0; rise <= 2; rise++) {
                var feet = here.offset(dx * step, rise - 2, dz * step);
                double y = ground.stand(feet);
                if (y > from.y() || !SchematicRoute.canStep(ground, from.feet(), from.y(), feet, y)) continue;
                walk.add(new SchematicRoute.Step(feet, y, null));
                break;
            }
            if (walk.getLast() == from) break;
            if (step <= lead) continue;
            var beside = here.offset(dx * step + sx, -2, dz * step + sz);
            if (!ground.known(beside) || !ground.known(beside.offset(0, -1, 0)))
                columns.add(beside.offset(0, 1, 0));
        }
        if (columns.isEmpty() || !SchematicRoute.safeDescent(walk)) return null;
        // Seeing the soil and the crop from the drawing leaves the air over it unknown.
        // Look along the turn as well, at most eight columns. ClickLook handles two per tick.
        for (int i = 1; i <= Math.abs(across); i++) {
            var head = here.offset(dx * (1 + lead) + i * sx, 0, dz * (1 + lead) + i * sz);
            if (!ground.known(head)) columns.add(head);
        }
        return new Turn(walk, columns);
    }

    /**
     * The columns within reach of a cell of which nobody knows whether one can stand or pillar up there. Each is followed
     * down from the head of a builder beside the cell to its footing, twelve cells at most, in no more than 60 columns.
     *
     * @param open whether a known cell leaves room for a body
     * @return the highest unseen cell of each such column
     */
    static List<Cell> dark(Cell cell, int low, Predicate<Cell> known, Predicate<Cell> open) {
        var dark = new ArrayList<Cell>();
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) {
            if (dx == 0 && dz == 0 || dx * dx + dz * dz > 18) continue;
            for (int y = cell.y() + 1; y >= Math.max(low, cell.y() - 11); y--) {
                var at = new Cell(cell.x() + dx, y, cell.z() + dz);
                if (!known.test(at)) {
                    dark.add(at);
                    break;
                }
                if (y <= cell.y() && !open.test(at)) break;
            }
        }
        return dark;
    }
}
