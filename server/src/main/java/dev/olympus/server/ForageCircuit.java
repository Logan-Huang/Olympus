package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.function.IntSupplier;

/** Remember a short daylight outing after visiting a meeting place where nobody had food. */
final class ForageCircuit {
    private final ArrayDeque<Cell> searched = new ArrayDeque<>();
    private record Miss(int until, int exits) {}
    private final LinkedHashMap<Cell, Miss> blocked = new LinkedHashMap<>();
    private BlockPos landing;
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

    /** A walk refused on its first or second tick from the same landing can outlast the ordinary circuit. */
    void obstructed(BlockPos from, Cell goal, BlockPos here, int started, int now, IntSupplier exits) {
        if (now < started || now - started > 1 || !here.equals(from)) return;
        if (blocked.size() >= 16) blocked.pollFirstEntry();
        landing = here;
        blocked.put(goal, new Miss(now + 3600, exits.getAsInt()));
    }

    /** Reopen the failed bearing early if the worker moved or a new step is visible. */
    void reconsider(BlockPos here, int now, IntSupplier exits) {
        if (blocked.isEmpty()) return;
        boolean moved = !here.equals(landing);
        int available = moved ? 0 : exits.getAsInt();
        blocked.entrySet().removeIf(entry -> {
            var miss = entry.getValue();
            if (!moved && (available & ~miss.exits()) == 0) return now >= miss.until();
            searched.remove(entry.getKey());
            return true;
        });
    }

    boolean fresh(int x, int z) {
        if (origin != null && origin.distance(x + 0.5, z + 0.5) > 48) return false;
        if (!blocked.isEmpty() && blocked.containsKey(new Cell(x, z))) return false;
        for (var point : searched) {
            int dx = x - point.x(), dz = z - point.z();
            if (dx * dx + dz * dz < 25) return false;
        }
        return true;
    }
}
