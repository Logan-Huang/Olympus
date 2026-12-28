package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Two or three of the crew walk round a house that partly stands and once through its rooms, before anybody makes or fetches a block for
 * it. Until then nobody knows what is missing. A crew went for wood and sandstone for a house that stood to the last block. What nobody has
 * seen after a minute counts as missing. Pure, unit tested.
 */
final class HouseSurvey {
    static final int TICKS = 600;
    /** Two who look at places this close together see the same. */
    static final int APART = 5;
    private static final int EVERY = 20;

    private int from = -1, due;
    private boolean over;
    private List<Cell> dark = List.of();
    private final Set<Cell> vain = new HashSet<>();

    /** Somebody sees a block of the house that nobody of the crew has laid and that no receipt names. True the first time. */
    boolean found(int now) {
        if (from >= 0) return false;
        from = due = now;
        return true;
    }

    boolean begun() { return from >= 0; }

    /** What nobody has seen is on no bill as long as this goes on. */
    boolean running(int now) { return from >= 0 && !over && now - from < TICKS; }

    /**
     * Ends it when there is nothing left to look at, or after a minute. True once, when it ends.
     * @param unseen cells that nobody has seen beside a block that stood here before. Asked for once a second
     */
    boolean ends(int now, Supplier<List<Cell>> unseen) {
        if (from < 0 || over || now < due && running(now)) return false;
        due = now + EVERY;
        dark = unseen.get();
        over = !running(now) || vain.containsAll(dark);
        return over;
    }

    /** The cells that were still dark at the last count. */
    List<Cell> dark() { return dark; }

    int ticks(int now) { return now - from; }

    /** How many go to look. The others go on with what somebody has seen. */
    static int eyes(int crew) { return Math.clamp((crew + 1) / 2, 1, 3); }

    /** No place that one can walk to shows this one. */
    void vain(Cell cell) { vain.add(cell); }
    boolean isVain(Cell cell) { return vain.contains(cell); }

    /**
     * The nearest dark cell that nobody has tried, if there is one away from what the others look at. Null when nothing is left.
     * @param seen somebody has seen it since the last count
     */
    Cell next(Cell here, Collection<Cell> others, Predicate<Cell> seen) {
        Cell best = null, near = null;
        for (var cell : dark) {
            if (vain.contains(cell) || others.contains(cell) || seen.test(cell)) continue;
            if (near == null || far(cell, here) < far(near, here)) near = cell;
            if (others.stream().allMatch(at -> far(at, cell) >= APART) && (best == null || far(cell, here) < far(best, here))) best = cell;
        }
        return best != null ? best : near;
    }

    /** A step up or down is as long as three on the level: stairs, or the other side of a wall. */
    private static int far(Cell a, Cell b) { return Math.abs(a.x() - b.x()) + 3 * Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z()); }
}
