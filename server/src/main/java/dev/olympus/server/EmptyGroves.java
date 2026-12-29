package dev.olympus.server;

import java.util.HashSet;
import java.util.Set;

/** Generic canopy bearings only, for one empty named expedition. */
final class EmptyGroves {
    private final Set<GroveChart.Crown> empty = new HashSet<>();
    private final Set<GroveChart.Crown> close = new HashSet<>();
    private boolean disabled;

    // A stopped Gather never contributes its unfinished survey to the next one.
    void begin() { close.clear(); }

    void surveyed(GroveChart.Crown mark, int x, int z) {
        if (disabled || mark == null || mark.logs() != 0 || close.size() >= 3) return;
        int dx = x - mark.x(), dz = z - mark.z();
        // Same horizontal footprint as GroveChart.searched, from actual feet.
        if (dx * dx + dz * dz <= 11 * 11) close.add(mark);
    }

    // A real cut (even a lost drop) or wood received en route ends empty-only filtering.
    void disable() { disabled = true; }

    void finish(boolean bare) {
        // Three chart choices per Scout and sixteen failed handoffs per trip.
        if (bare && !disabled) {
            for (var mark : close) if (empty.size() < 48) empty.add(mark);
        }
        close.clear();
    }

    boolean allows(GroveChart.Crown mark) {
        return disabled || !empty.contains(mark);
    }
}
