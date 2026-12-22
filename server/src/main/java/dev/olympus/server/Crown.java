package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Function;

/**
 * Tells a crown whose trunk was cut away from a tree that still stands and from something a player built. It knows only
 * what the observer's eyes report. Where a view is blocked in a place that matters, the answer is UNSURE and nobody acts.
 */
final class Crown {
    enum Sighting { LOG, LEAF, OPEN, GROUND, MADE, HIDDEN }
    /** DOUBTFUL hangs in the air as far as the eye can tell, but the ground below is out of sight. */
    enum Verdict { HANGING, DOUBTFUL, STANDING, MADE, UNSURE }

    /** The lowest sorts first. */
    record Cell(int x, int y, int z) implements Comparable<Cell> {
        Cell offset(int dx, int dy, int dz) { return new Cell(x + dx, y + dy, z + dz); }
        Cell below() { return offset(0, -1, 0); }
        @Override public int compareTo(Cell other) {
            return y != other.y ? Integer.compare(y, other.y) : x != other.x ? Integer.compare(x, other.x) : Integer.compare(z, other.z);
        }
    }

    /** {@code foot} is the free cell on the ground below the lowest log, {@code gap} the missing trunk above it. */
    record Finding(Verdict verdict, Cell foot, List<Cell> logs, List<Cell> gap) {
        private static Finding of(Verdict verdict) { return new Finding(verdict, null, List.of(), List.of()); }
    }

    private static final int LOGS = 48, REACH = 4, DROP = 20, AIR = 3;

    private Crown() {}

    static Finding study(Cell start, int looks, Function<Cell, Sighting> eyes) {
        var known = new HashMap<Cell, Sighting>();
        Function<Cell, Sighting> look = pos -> {
            var seen = known.get(pos);
            if (seen != null) return seen;
            if (known.size() >= looks) return Sighting.HIDDEN;
            seen = eyes.apply(pos);
            known.put(pos, seen);
            return seen;
        };
        if (look.apply(start) != Sighting.LOG) return Finding.of(Verdict.UNSURE);
        // Straight down first. Most crowns have their trunk right there.
        var under = start.below();
        while (look.apply(under) == Sighting.LOG) under = under.below();
        if (look.apply(under) == Sighting.GROUND) return Finding.of(Verdict.STANDING);
        var logs = new ArrayList<Cell>();
        var next = new PriorityQueue<Cell>();
        var queued = new HashSet<Cell>();
        next.add(start);
        queued.add(start);
        while (!next.isEmpty()) {
            var log = next.remove();
            logs.add(log);
            if (logs.size() > LOGS) return Finding.of(Verdict.UNSURE);
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var beside = log.offset(dx, dy, dz);
                var seen = look.apply(beside);
                // One log can hide another behind it. The trunk of a standing tree would still show further down.
                for (int down = 0; seen == Sighting.HIDDEN && dy <= 0; down++) {
                    if (down == DROP / 2) return Finding.of(Verdict.UNSURE);
                    beside = beside.below();
                    seen = look.apply(beside);
                }
                if (seen == Sighting.MADE) return Finding.of(Verdict.MADE);
                if (seen == Sighting.GROUND && dy == -1 && dx == 0 && dz == 0) return Finding.of(Verdict.STANDING);
                if (seen == Sighting.LOG && queued.add(beside)) next.add(beside);
            }
        }
        if (known.values().stream().filter(seen -> seen == Sighting.LEAF).count() < 3) return Finding.of(Verdict.UNSURE);
        // Any of the lowest logs may have had the trunk under it. Take the first one with a clear way down.
        Finding doubt = Finding.of(Verdict.UNSURE);
        int bottom = logs.stream().mapToInt(Cell::y).min().orElseThrow();
        for (var log : logs) {
            if (log.y() != bottom) continue;
            var gap = new ArrayList<Cell>();
            var cell = log.below();
            for (; log.y() - cell.y() <= DROP; cell = cell.below()) {
                var seen = look.apply(cell);
                if (seen != Sighting.OPEN && seen != Sighting.LEAF) break;
                gap.add(cell);
            }
            if (gap.size() >= AIR && look.apply(cell) == Sighting.HIDDEN)
                doubt = new Finding(Verdict.DOUBTFUL, gap.getLast(), List.of(log), List.copyOf(gap));
            if (gap.isEmpty() || look.apply(cell) != Sighting.GROUND) continue;
            var foot = gap.getLast();
            var near = logs.stream().filter(pos -> Math.abs(pos.x() - foot.x()) <= REACH
                    && Math.abs(pos.z() - foot.z()) <= REACH).toList();
            return new Finding(Verdict.HANGING, foot, near, List.copyOf(gap));
        }
        return doubt;
    }
}
