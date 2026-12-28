package dev.olympus.server;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Collectors;

/** Why the cells beside a worker take no furnace or crafting table. One count per refused cell. */
final class StationRefusal {
    enum Cause {
        YARD("in a work yard"), BUILDING("in a building"), PROTECTED("protected"), RETURN("on the way back"),
        BODY("under the worker"), EAVE("under an eave"), OCCUPIED("occupied"), FOOTING("without dry footing"),
        ROW("behind or in front of a furnace"), WAY("in the only way out from the furnaces"),
        APART("away from the other furnaces");
        private final String text;
        Cause(String text) { this.text = text; }
    }

    private final Map<Cause, Integer> cells = new EnumMap<>(Cause.class);

    void count(Cause cause) { cells.merge(cause, 1, Integer::sum); }

    int of(Cause cause) { return cells.getOrDefault(cause, 0); }

    /** Somebody's claim to the ground refused a cell. A few steps away the same worker may be welcome. */
    boolean reserved() { return of(Cause.YARD) + of(Cause.BUILDING) + of(Cause.PROTECTED) > 0; }

    /** The commonest causes first, in the words of the log. */
    String text() {
        return cells.entrySet().stream()
                .sorted(Map.Entry.<Cause, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .map(e -> e.getValue() + " " + e.getKey().text).collect(Collectors.joining(", "));
    }
}
