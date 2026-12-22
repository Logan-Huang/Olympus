package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Where crew members last saw wild food animals. A sighting is a place to look again,
 * never a target: the hunter still needs a fresh view of an eligible adult on arrival.
 * Server-thread only and bounded. Overworld coordinates, game time.
 */
final class HerdMemory {
    record Sighting(String species, int x, int y, int z, int count, long seen) {
        double distance(int px, int pz) { return Math.hypot(x - px, z - pz); }
    }

    static final int CAPACITY = 32;
    /** A herd wanders. After a game day the report says little about where it is now. */
    static final long FRESH = 24000;
    static final int MERGE = 16;
    private final List<Sighting> sightings = new ArrayList<>();
    private final List<long[]> checked = new ArrayList<>();

    /** Merge with an earlier report of the same species nearby. Keep the newest count. */
    void remember(String species, int x, int y, int z, int count, long now) {
        if (species == null || species.isBlank() || count < 1) return;
        sightings.removeIf(s -> s.species().equals(species) && s.distance(x, z) < MERGE);
        sightings.add(new Sighting(species, x, y, z, count, now));
        while (sightings.size() > CAPACITY) sightings.removeFirst();
        // A fresh sighting overrides an earlier empty look at the same spot.
        checked.removeIf(c -> Math.hypot(c[0] - x, c[1] - z) < MERGE);
    }

    /** The hunter looked here and found nothing it may take. Skip the area for a while. */
    void checked(int x, int z, long now) {
        checked.removeIf(c -> Math.hypot(c[0] - x, c[1] - z) < MERGE);
        checked.add(new long[]{x, z, now});
        while (checked.size() > CAPACITY) checked.removeFirst();
        sightings.removeIf(s -> s.distance(x, z) < MERGE && s.seen() <= now);
    }

    /** A species wiped out at a spot should not draw the next hunter back. */
    void depleted(String species, int x, int z) {
        sightings.removeIf(s -> s.species().equals(species) && s.distance(x, z) < MERGE);
    }

    private boolean recentlyChecked(Sighting s, long now) {
        for (var c : checked)
            if (now - c[2] < FRESH / 2 && Math.hypot(c[0] - s.x(), c[1] - s.z()) < MERGE) return true;
        return false;
    }

    /**
     * The closest fresh report within {@code limit} of home, skipping species the hunter can't use
     * and spots already visited on this trip. Larger herds are preferred: they can spare an animal.
     */
    Sighting lead(int fromX, int fromZ, int homeX, int homeZ, int limit, long now, Set<String> wanted,
                  List<int[]> visited, boolean needMeal) {
        Sighting best = null;
        double score = Double.POSITIVE_INFINITY;
        for (var s : sightings) {
            long age = now - s.seen();
            // Do not send a hunter across the valley for a reported breeding
            // pair, or a lone animal they wouldn't take. Require a fresh look
            // on arrival even when the report did show a surplus.
            if (HuntEthics.spare(s.count()) && !(needMeal && s.count() == 1)) continue;
            if (age < 0 || age > FRESH || !wanted.contains(s.species()) || s.distance(homeX, homeZ) > limit
                    || s.distance(fromX, fromZ) > limit
                    || recentlyChecked(s, now)) continue;
            boolean seen = false;
            for (var v : visited) if (Math.hypot(v[0] - s.x(), v[1] - s.z()) < MERGE) seen = true;
            if (seen) continue;
            double value = s.distance(fromX, fromZ) + age / 200.0 - Math.min(s.count(), 6) * 6;
            if (value < score) {
                score = value;
                best = s;
            }
        }
        return best;
    }

    int size() { return sightings.size(); }
}
