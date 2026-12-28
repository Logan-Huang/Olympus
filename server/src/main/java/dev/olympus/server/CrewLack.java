package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Which blocks the whole crew has been without. A pane that still has to be molten is never tried, so it never counts as
 * missed, and a wall that waits for it waits as long as the furnace takes. Remembers one line for each kind of block.
 */
final class CrewLack {
    /** Ticks without the block before the wall goes on above it, and ticks before the packs are looked at again. */
    static final int AFTER = 200, AGAIN = 40;

    /** Since when nobody has had it, -1 while somebody has, and when somebody last asked. */
    private record Lack(int since, int seen) {}
    private final Map<String, Lack> lacks = new HashMap<>();

    /** @param held whether somebody near the site has the block or can craft it there; asked every two seconds at most */
    boolean without(String item, int now, BooleanSupplier held) {
        var before = lacks.get(item);
        if (before == null || now - before.seen >= AGAIN) {
            // Not asked about for ten seconds: it may have come and gone.
            boolean same = before != null && before.since >= 0 && now - before.seen <= AFTER;
            before = new Lack(held.getAsBoolean() ? -1 : same ? before.since : now, now);
            lacks.put(item, before);
        }
        return before.since >= 0 && now - before.since >= AFTER;
    }

    /**
     * Whether a wall goes on above an open cell.
     *
     * @param strict a door, a liquid or a foundation that nobody gets at from the yard, which come before what stands on them
     * @param closed the cell would keep no side to click through, so that the block could never be laid later
     */
    static boolean passes(boolean without, boolean strict, boolean closed) { return without && !strict && !closed; }

    /** Cells of the yard that are more than a ditch along one side of a house. Misses after which nobody gets at a cell that the wall has passed, and ticks
     * until the block over it may come out once more. */
    static final int YARD = 96, MISSES = 3, REOPEN = 1_200;

    /** Whether the wall over a passed cell of the lowest course opens again. @param until when it did so last, it stays open until then */
    static boolean reopens(int misses, int until, int now) { return misses >= MISSES && now >= until; }
}
