package dev.olympus.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Since when a crew looks for a material without a single piece of it. After {@link Heads#DRY} ticks one of them goes on looking and
 * all others bring something else. At the lodge of the 25th eighteen went for sand and seven of them came home with none.
 * Sand, clay and gravel lie in few beds, mostly beside water, so from the start no more than {@link #SCOUTS} look for them. Four lodges had
 * seven to twelve out for sand at the busiest time, for 22,000 to 51,000 ticks of work, and not one piece came home. Pure, unit tested.
 */
final class Sought {
    /** Out at once for a bed that nobody has dug from, and builders for each of them once they have looked for a while. */
    static final int SCOUTS = 2, SHARE = 8;
    private final Map<String, Integer> since = new HashMap<>();
    /** Beds of these have given something. More hands bring more from there. */
    private final Set<String> dug = new HashSet<>();

    /** What is in the packs of the crew. */
    void has(Set<String> items) {
        for (String item : FieldMaterials.BANK) if (items.contains(item)) dug.add(item);
    }

    /** Somebody is out for it. @param found with some of it in the pack, or on the way to a place that somebody has seen */
    void out(String item, boolean found, int now) {
        if (found) since.put(item, now);
        else since.putIfAbsent(item, now);
    }

    /** One head for what nobody finds, and the scouts. The time runs only while somebody looks, and what was not found stays so until
     * somebody has some. */
    Map<String, Integer> most(Set<String> out, int crew, int now) {
        since.entrySet().removeIf(e -> !out.contains(e.getKey()) && now - e.getValue() < Heads.DRY);
        var most = new HashMap<String, Integer>();
        since.forEach((item, from) -> { if (now - from >= Heads.DRY) most.put(item, 1); });
        for (String item : FieldMaterials.BANK) {
            if (most.containsKey(item)) most.put(item, Math.clamp(crew / SHARE, 1, SCOUTS));
            else if (!dug.contains(item)) most.put(item, SCOUTS);
        }
        return most;
    }
}
