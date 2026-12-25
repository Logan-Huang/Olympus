package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Since when a crew looks for a material without a single piece of it. After {@link Heads#DRY} ticks one of them goes on looking and
 * all others bring something else. At the lodge of the 25th eighteen went for sand and seven of them came home with none.
 * Pure, unit tested.
 */
final class Sought {
    private final Map<String, Integer> since = new HashMap<>();

    /** Somebody is out for it. @param found with some of it in the pack, or on the way to a place that somebody has seen */
    void out(String item, boolean found, int now) {
        if (found) since.put(item, now);
        else since.putIfAbsent(item, now);
    }

    /** One head for what nobody finds. The time runs only while somebody looks, and what was not found stays so until somebody has some. */
    Map<String, Integer> most(Set<String> out, int now) {
        since.entrySet().removeIf(e -> !out.contains(e.getKey()) && now - e.getValue() < Heads.DRY);
        var most = new HashMap<String, Integer>();
        since.forEach((item, from) -> { if (now - from >= Heads.DRY) most.put(item, 1); });
        return most;
    }
}
