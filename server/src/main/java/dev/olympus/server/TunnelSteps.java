package dev.olympus.server;

import java.util.List;

/** The steps from a mine entrance down to where its miner died, in the order they were walked. */
record TunnelSteps(List<FieldNotes.Point> steps) {
    TunnelSteps { steps = List.copyOf(steps); }

    /** Worth following when it leads down to the place, not when the miner died next to the entrance. */
    boolean leads(FieldNotes.Point site) {
        return steps.size() >= 8 && far(steps.getLast(), site) <= 12 * 12 && far(steps.getFirst(), site) > 12 * 12;
    }

    /** The deepest known step within reach, or -1 for somebody who has to start at the entrance. */
    int resume(FieldNotes.Point here) {
        for (int i = steps.size() - 1; i >= 0; i--) if (far(steps.get(i), here) <= 2) return i;
        return -1;
    }

    private static long far(FieldNotes.Point a, FieldNotes.Point b) {
        long x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }
}
