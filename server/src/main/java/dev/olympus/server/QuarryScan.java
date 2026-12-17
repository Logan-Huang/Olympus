package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Bounded, nearest-first candidate rays in a horizontal disk. No terrain data is retained. */
final class QuarryScan {
    static final int RADIUS = 12;
    static final int PER_TICK = 20;
    record Offset(int x, int z) {
        int distanceSquared() { return x * x + z * z; }
    }

    private static final List<Offset> ORDER = order();
    private int index;

    private static List<Offset> order() {
        var offsets = new ArrayList<Offset>();
        for (int x = -RADIUS; x <= RADIUS; x++) {
            for (int z = -RADIUS; z <= RADIUS; z++) {
                Offset offset = new Offset(x, z);
                int d = offset.distanceSquared();
                if (d > 0 && d <= RADIUS * RADIUS) offsets.add(offset);
            }
        }
        offsets.sort(Comparator.comparingInt(Offset::distanceSquared));
        return List.copyOf(offsets);
    }

    boolean exhausted() { return index == ORDER.size(); }
    Offset next() { return ORDER.get(index++); }
}
