package dev.olympus.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Who asks {@link KilnAisle} in this tick. One question looks up to 2,601 cells, and whoever wants to set a furnace down may have to ask for twenty places. So it is one
 * a tick for each of them and {@link #CREW} for the crew, and the others ask in the next tick. Pure, unit tested.
 */
final class AisleTurns {
    /** Questions of the whole crew in one tick. */
    static final int CREW = 2;
    /** Ticks for which somebody who stays where they are remembers which places were refused. */
    private static final int KEPT = 40;

    private static final class Asker {
        private final Set<Long> refused = new HashSet<>();
        private long feet;
        private boolean furnace;
        private int since, last = -1;
    }

    private final Map<UUID, Asker> askers = new HashMap<>();
    private int tick = -1, asked;

    /** What the look says, or null when it is not this one's turn. */
    Boolean ask(UUID who, long feet, long place, boolean furnace, int now, BooleanSupplier look) {
        var mine = askers.computeIfAbsent(who, any -> new Asker());
        if (mine.feet != feet || mine.furnace != furnace || now - mine.since > KEPT) {
            mine.refused.clear();
            mine.feet = feet;
            mine.furnace = furnace;
            mine.since = now;
        }
        if (mine.refused.contains(place)) return true;
        if (tick != now) asked = 0;
        tick = now;
        if (asked >= CREW || mine.last == now) return null;
        asked++;
        mine.last = now;
        boolean refused = look.getAsBoolean();
        if (refused) mine.refused.add(place);
        return refused;
    }
}
