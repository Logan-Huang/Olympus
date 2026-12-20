package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.function.Function;

/** Local alternatives when a wall, cliff or staircase blocks the direct line away from a threat. */
final class RetreatPlan {
    private record Visit(Cell cell, int until) {}
    private final ArrayDeque<Visit> recent = new ArrayDeque<>();
    private int identity;
    private int seenAt;
    private int quietFrom;
    private int failures;
    private double x;
    private double y;
    private double z;
    private boolean watching;

    boolean watching() { return watching; }

    /** Only a lone, distant, motionless melee foe may be watched while other work resumes.
     * Require repeated blocked escape attempts. Movement, a new arrival, injury or lost sight
     * must restart the assessment. Never infer anything about a mob's path or AI target. */
    boolean observe(int tick, int id, double sx, double sy, double sz, double distanceSquared, boolean eligible) {
        if (identity != id || tick - seenAt > 5 || !eligible || distanceSquared < 3.5 * 3.5
                || Math.abs(sx - x) + Math.abs(sy - y) + Math.abs(sz - z) > 0.25) {
            quietFrom = tick;
            failures = 0;
            x = sx;
            y = sy;
            z = sz;
        }
        identity = id;
        seenAt = tick;
        return watching = failures >= 3 && tick - quietFrom >= 120;
    }

    void blocked() { failures++; }

    void resetPath() { recent.clear(); }

    /** Check four cardinal landings. Never step closer to the attacker or use a long drop. */
    Step detour(int tick, Cell here, double playerX, double playerZ, double sourceX, double sourceZ,
                Function<Cell, Surface> terrain) {
        var standing = terrain.apply(here);
        if (!standing.usable()) return null;
        while (!recent.isEmpty() && recent.getFirst().until() <= tick) recent.removeFirst();
        double distance = Math.hypot(playerX - sourceX, playerZ - sourceZ);
        double best = Double.NEGATIVE_INFINITY;
        Step next = null;
        for (var cell : new Cell[]{new Cell(here.x() + 1, here.z()), new Cell(here.x() - 1, here.z()),
                new Cell(here.x(), here.z() + 1), new Cell(here.x(), here.z() - 1)}) {
            double gain = cell.distance(sourceX, sourceZ) - distance;
            if (gain < 0 || recent.stream().anyMatch(v -> v.cell().equals(cell))) continue;
            var surface = terrain.apply(cell);
            if (!surface.reachableFrom(standing, surface.y()) || surface.y() < standing.y() - 1) continue;
            double score = gain + (surface.y() - standing.y()) * 0.25;
            if (score > best) {
                best = score;
                next = new Step(cell, surface.y());
            }
        }
        if (next != null) {
            recent.addLast(new Visit(here, tick + 60));
            recent.addLast(new Visit(next.cell(), tick + 60));
            while (recent.size() > 12) recent.removeFirst();
        }
        return next;
    }
}
