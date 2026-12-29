package dev.olympus.server;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Send scouts for the whole order, even when the first unfunded cell is trim.
 * Deduct each finished part before rounding up the batches still to craft. */
final class TimberSearch {
    private static final int PACK = 48, SCOUTS = 4;
    record Load(String item, int count) {}

    static Load next(Map<String,Integer> remaining, ToIntFunction<String> held, List<String> out, int crew) {
        return next(remaining, held, out, crew, out.size(), log -> true);
    }

    /** All trips count against the crew limit. Only wide timber expeditions
     * cover a species, and this worker must be able to take the chosen log. */
    static Load next(Map<String,Integer> remaining, ToIntFunction<String> held, List<String> expeditions,
                     int crew, int totalAway, Predicate<String> eligible) {
        if (crew < 3 || totalAway >= crew / 2) return null;
        Load best = null;
        int priority = 0;
        boolean unstaffed = false;
        ToIntFunction<String> missing = name -> Math.max(0, remaining.getOrDefault(name, 0) - held.applyAsInt(name));
        for (String wood : CraftPlan.woods()) {
            String log = StudioTimber.log(wood);
            if (!log.endsWith("_log") || !HouseEnvelope.log(log)) continue;
            String prefix = wood + "_";
            int posts = remaining.getOrDefault(log, 0) + missing.applyAsInt("stripped_" + log);
            int boards = remaining.getOrDefault(prefix + "planks", 0)
                    + 6 * Math.ceilDiv(missing.applyAsInt(prefix + "stairs"), 4)
                    + 3 * Math.ceilDiv(missing.applyAsInt(prefix + "slab"), 6)
                    + 4 * Math.ceilDiv(missing.applyAsInt(prefix + "fence"), 3)
                    + 6 * Math.ceilDiv(missing.applyAsInt(prefix + "trapdoor"), 2)
                    + 6 * Math.ceilDiv(missing.applyAsInt(prefix + "door"), 3);
            if (posts + boards == 0) continue;
            int shortfall = posts + Math.ceilDiv(Math.max(0, boards - held.applyAsInt(prefix + "planks")), 4)
                    - held.applyAsInt(log);
            int scouts = java.util.Collections.frequency(expeditions, log);
            int loads = Math.min(SCOUTS, Math.ceilDiv(shortfall, PACK));
            if (scouts >= loads || !eligible.test(log)) continue;
            // The crew reports names, not promises of full packs. Share a wave
            // evenly so its last worker does not walk the whole route for a tail.
            int wave = Math.min(shortfall, PACK * SCOUTS);
            int share = wave / loads, extra = wave % loads;
            int need = shortfall - scouts * share - Math.min(scouts, extra);
            // Give an unstaffed species its first scout before duplicating another.
            boolean first = scouts == 0;
            if (first && !unstaffed || first == unstaffed && need > priority) {
                best = new Load(log, share + (scouts < extra ? 1 : 0));
                unstaffed = first;
                priority = need;
            }
        }
        return best;
    }
}
