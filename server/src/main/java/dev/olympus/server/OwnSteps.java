package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/** Every cell somebody stood on since the start, with the loops cut out: a way back that is known to hold. */
final class OwnSteps<T> {
    private static final int MOST = 4096;
    private final List<T> cells = new ArrayList<>();

    void mark(T cell) {
        if (!cells.isEmpty() && cells.getLast().equals(cell)) return;
        int before = cells.lastIndexOf(cell);
        if (before >= 0) cells.subList(before + 1, cells.size()).clear();
        else if (cells.size() < MOST) cells.add(cell);
    }

    /** From here to the start. */
    List<T> back() { return cells.reversed(); }

    int size() { return cells.size(); }
}
