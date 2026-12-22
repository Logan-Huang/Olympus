package dev.olympus.server;

import java.util.ArrayDeque;
import dev.olympus.server.NavigationRoute.Cell;

/** Remember a short daylight outing after visiting a meeting place where nobody had food. */
final class ForageCircuit {
    private final ArrayDeque<Cell> searched = new ArrayDeque<>();
    private int until;
    private Cell origin;

    boolean exploring(Cell here, int now, boolean nearHome) {
        // Before the first house is finished there is no door to start a
        // circuit from. Expire the searched bearings on the same schedule
        // so an exhausted hillside never rules out all nearby paths forever.
        if (now >= until) {
            origin = null;
            searched.clear();
            until = now + 1200;
        }
        if (origin == null && nearHome) {
            origin = here;
            until = now + 1200;
            remember(here);
        }
        return origin != null && origin.distance(here.x() + 0.5, here.z() + 0.5) <= 40;
    }

    void remember(Cell goal) {
        if (searched.size() >= 8) searched.removeFirst();
        searched.addLast(goal);
    }

    boolean fresh(int x, int z) {
        if (origin != null && origin.distance(x + 0.5, z + 0.5) > 48) return false;
        for (var point : searched) {
            int dx = x - point.x(), dz = z - point.z();
            if (dx * dx + dz * dz < 25) return false;
        }
        return true;
    }
}
