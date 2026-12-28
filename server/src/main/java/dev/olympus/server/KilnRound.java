package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.HashSet;
import java.util.Set;

/**
 * The furnaces that a builder has been to since they came for a brick or a pane of their own. The others beside the first one are emptied on the same way,
 * each of them once.
 */
final class KilnRound {
    /** No round has more furnaces than one errand has steps, and few when others wait for the block that they came for. */
    static final int MOST = 16, SHORT = 4;

    private final Set<Cell> seen = new HashSet<>();
    private Cell first;
    private int visits;

    /** Back from a furnace. @param own it is the one that they came for, so a new round starts there */
    void been(Cell kiln, boolean own) {
        if (own || first == null) {
            seen.clear();
            first = kiln;
            visits = 0;
        }
        seen.add(kiln);
        visits++;
    }

    /** The furnace that they came for. The round stays close to it. */
    Cell first() { return first; }

    /** Those that they have been to, and those that they left alone on the way. */
    Set<Cell> seen() { return seen; }

    /** @param awaited others wait for the block that they came for */
    boolean full(boolean awaited) { return visits >= (awaited ? SHORT : MOST); }
}
