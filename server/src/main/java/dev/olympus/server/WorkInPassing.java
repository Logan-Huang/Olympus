package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Step;

import java.util.List;

/**
 * What a builder may lay while the feet are on the way somewhere: anything in reach that does not stand in that way itself.
 * Pure.
 */
final class WorkInPassing {
    /** Rays a tick for a click on the way, and ticks before a cell that gave none is looked at again from farther on. */
    static final int RAYS = 48, AGAIN = 4;
    private static final int SOON = 5;
    /** From the feet to the top of the head. */
    private static final double BODY = 1.8;

    private WorkInPassing() {}

    /**
     * Whether a piece stays in the pack for the cell at the end of the way. At r6-n57b one walked 61 blocks to a log with four others behind it, laid its only one
     * beside the way and arrived with none, and at r7-n57a three boards went like that. In ten lodges of the 26th 38 such cells waited 280 ticks longer.
     * @param held pieces in the pack, @param needs cells for them at the end of the way
     * @param goal cells of the wall that wait for the one there, @param here those that wait for the one beside the way
     */
    static boolean keeps(int held, int needs, int goal, int here) { return held <= needs && goal > here; }

    /** Whether the body still has to go through this cell. Reads each step once.
     * @param next the step it is on now. The one before may still hold a heel. */
    static boolean crosses(List<Step> steps, int next, Cell cell) {
        for (int i = Math.max(0, next - 1); i < steps.size(); i++) {
            var step = steps.get(i);
            var shaft = step.ladder();
            if (shaft != null && shaft.foot().x() == cell.x() && shaft.foot().z() == cell.z()) return true;
            if (step.feet().x() != cell.x() || step.feet().z() != cell.z()) continue;
            // A step up needs room over the lower place, a step down over the lower one as well.
            double high = step.y();
            if (i > 0) high = Math.max(high, steps.get(i - 1).y());
            if (i + 1 < steps.size()) high = Math.max(high, steps.get(i + 1).y());
            if (cell.y() >= step.feet().y() && cell.y() < high + BODY) return true;
        }
        return false;
    }

    /** Whether one of the next steps comes down on this block. Breaking it takes about as long as so many steps. */
    static boolean treads(List<Step> steps, int next, Cell block) {
        for (int i = next; i < Math.min(next + SOON, steps.size()); i++) if (steps.get(i).feet().equals(block.offset(0, 1, 0))) return true;
        return false;
    }

    /** The same as for {@code crosses}, for a straight line on one level. */
    static boolean crosses(double x, double y, double z, double toX, double toY, double toZ, Cell cell) {
        if (cell.y() + 1 <= Math.min(y, toY) || cell.y() >= Math.max(y, toY) + BODY) return false;
        for (var at : Sweep.cells(x, z, toX - x, toZ - z, 0.36)) if (at.x() == cell.x() && at.z() == cell.z()) return true;
        return false;
    }
}
