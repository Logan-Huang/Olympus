package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A way over the building site with the feet of {@link Course}: at a run round its corners, over its steps and off its edges.
 * It reads no other footing than the planner of the way did. Pure: the world is read through {@link SchematicRoute.Ground}.
 */
final class YardCourse {
    /** So far down the planner of a way looks for a landing. */
    private static final int DEEP = 4;

    /** What the reckoning may be wrong by. */
    private static final double SLACK = 0.02;

    private final List<SchematicRoute.Step> steps;
    private final int end;
    private final Course course = new Course(new ArrayDeque<>(), true);
    /** The footing looked at in this tick. */
    private final Map<Cell, Surface> seen = new HashMap<>();
    private int index;

    /** So far off the middle of the last cell the walk may end, see {@link YardStride#rests}. Zero when it ends in the middle. */
    private final double near;

    YardCourse(List<SchematicRoute.Step> steps, int index) { this(steps, index, 0); }

    /** From this step on, up to the end of the way or the next ladder. */
    YardCourse(List<SchematicRoute.Step> steps, int index, double near) {
        this.near = near;
        this.steps = steps;
        this.index = index;
        int to = index;
        while (to < steps.size() && steps.get(to).ladder() == null) course.add(step(steps.get(to++)));
        end = to;
    }

    private static NavigationRoute.Step step(SchematicRoute.Step step) {
        return new NavigationRoute.Step(new Cell(step.feet().x(), step.feet().z()), step.y());
    }

    /** The step the feet are after. It never goes back. */
    int index() { return index; }
    /** The first step that is not walked: a ladder, or none any more. */
    int end() { return end; }

    /** @return null when the way cannot be walked like this from here */
    Course.Order tick(Course.Body b, SchematicRoute.Ground yard, boolean run) {
        if (index >= end) return null;
        if (!b.ground()) return course.air(b);
        seen.clear();
        java.util.function.Function<Cell, Surface> view = cell -> seen.computeIfAbsent(cell, c -> surface(yard, c, b.y()));
        Course.Order order;
        var last = steps.get(end - 1);
        double dx = last.feet().x() + 0.5 - b.x(), dz = last.feet().z() + 0.5 - b.z();
        if (course.isEmpty()) {
            // Pushed off the last cell. The way there is planned again.
            if (Math.abs(last.y() - b.y()) > 0.1 || Math.hypot(dx, dz) > 0.6) return null;
            order = Course.level(b, view, dx, last.y() - b.y(), dz, true, run, Double.POSITIVE_INFINITY);
        } else order = course.follow(b, view, run, true);
        index = Math.clamp(end - course.size(), index, end - 1);
        if (order != null && index == end - 1 && !order.jump() && near > 0 && Math.abs(last.y() - b.y()) <= 0.1) {
            if (YardStride.rests(dx, dz, b.vx(), b.vz(), near)) return new Course.Order(Gait.Push.NONE, false, false, dx, 0, dz, order.clear());
            var through = through(b, view, dx, dz, run);
            if (through != null) return new Course.Order(through, run, false, dx, 0, dz, order.clear());
        }
        if (order != null && index == end - 1 && Math.abs(last.y() - b.y()) <= 0.1 && Gait.near(dx, dz, b.vx(), b.vz()))
            return new Course.Order(Gait.Push.NONE, false, false, dx, 0, dz, order.clear());
        return order;
    }

    /**
     * Nobody brakes for the last cell who comes to rest on it anyway: with the keys down for one more tick, and none after it, the
     * body slides to a place no farther off the middle than the walk may end. Null when it has to brake now.
     */
    private Gait.Push through(Course.Body b, java.util.function.Function<Cell, Surface> view, double dx, double dz, boolean run) {
        double gap = Math.hypot(dx, dz);
        if (gap < 1e-6) return null;
        var push = new Gait.Push(dx / gap, dz / gap);
        double accel = run && b.sprinting() ? Gait.RUN : Gait.WALK, slide = 1 / (1 - Stride.GROUND_KEEP);
        return stays(dx, (b.vx() + push.x() * accel) * slide) && stays(dz, (b.vz() + push.z() * accel) * slide) && Course.rests(b, view, push, run) ? push : null;
    }

    /** Along one axis: not too far beyond the middle, and not away from it. */
    private boolean stays(double gap, double way) {
        double beyond = gap >= 0 ? way - gap : gap - way;
        return beyond <= near - SLACK && (beyond >= -Math.abs(gap) || Math.abs(gap - way) <= near - SLACK);
    }

    /**
     * What a body finds in this column that stands or jumps at this height: a step up, level ground or where it would come down.
     * At most six cells deep.
     */
    static Surface surface(SchematicRoute.Ground yard, Cell cell, double y) {
        int feet = (int) Math.floor(y + 1.0 / 16);
        for (int at = feet + 1; at >= feet - DEEP; at--) {
            var place = new SchematicRoute.Cell(cell.x(), at, cell.z());
            double stand = yard.stand(place);
            if (!Double.isNaN(stand)) return new Surface(stand, yard.clear(place.offset(0, 2, 0)) && (stand - at <= 0.01 || yard.clear(place.offset(0, 3, 0))), true, yard.panel(place));
            // Neither footing nor air: a wall, a hazard or something nobody has seen.
            if (!yard.clear(place)) return Surface.UNKNOWN;
        }
        return Surface.UNKNOWN;
    }
}
