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
    /** From the feet to the top of the head. */
    private static final double BODY = 1.8;

    private WorkInPassing() {}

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

    /** The same for a straight line on one level. */
    static boolean crosses(double x, double y, double z, double toX, double toY, double toZ, Cell cell) {
        if (cell.y() + 1 <= Math.min(y, toY) || cell.y() >= Math.max(y, toY) + BODY) return false;
        for (var at : Sweep.cells(x, z, toX - x, toZ - z, 0.36)) if (at.x() == cell.x() && at.z() == cell.z()) return true;
        return false;
    }
}
