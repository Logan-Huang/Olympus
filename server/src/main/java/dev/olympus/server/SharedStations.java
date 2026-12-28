package dev.olympus.server;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Furnaces and crafting tables the crews set up or finished themselves. A worker in need of one walks over instead of
 * building another. A station somebody merely saw is never listed, so nobody walks into a player's house for one.
 * Session memory without any block reads: whoever arrives looks, and a station that is gone is forgotten.
 */
final class SharedStations {
    /** Stations and refusals remembered, and how far a worker walks for one. */
    static final int LIMIT = 64, RANGE = 24, HEIGHT = 4;
    /** Blocks of way for each block of height beyond the first. */
    private static final int CLIMB = 6;
    /** Ticks for the walk to one of them. A table costs one log, and twice the longest way straight there is enough. */
    static final int PATIENCE = 200;

    record Station(String dimension, boolean furnace, int x, int y, int z) {}
    /** Nobody walks to a station again this long after somebody failed to get there, and twice as long after each further one. */
    static final int FIRST = 1200, LONGEST = 19_200;
    private record Miss(int since, int pause) {}

    private final LinkedHashSet<Station> known = new LinkedHashSet<>();
    /** Those that belong to the drawing of a house. Its walls and its missing doorsteps stand between them and a walker. */
    private final HashSet<Station> indoor = new HashSet<>();
    private final LinkedHashMap<Station, Miss> unreached = new LinkedHashMap<>();

    void learn(Station station) {
        known.addLast(station);
        if (known.size() > LIMIT) indoor.remove(known.removeFirst());
    }

    void learnIndoor(Station station) {
        indoor.add(station);
        learn(station);
    }

    void forget(Station station) {
        known.remove(station);
        indoor.remove(station);
        unreached.remove(station);
    }

    /**
     * Somebody did not get there. A table in a house without a way in is out of reach for the whole crew, so this counts
     * for everybody. Returns the pause.
     */
    int missed(Station station, int now) {
        var last = unreached.get(station);
        int pause = last == null ? FIRST : Math.min(LONGEST, 2 * last.pause);
        unreached.putLast(station, new Miss(now, pause));
        if (unreached.size() > LIMIT) unreached.pollFirstEntry();
        return pause;
    }

    void reached(Station station) { unreached.remove(station); }

    /** The clock of a new server starts from zero again. */
    private boolean resting(Station station, int now) {
        var miss = unreached.get(station);
        return miss != null && now >= miss.since && now - miss.since < miss.pause;
    }

    /**
     * What a worker could walk to from here, the nearest first. One on top of a bank is further than it looks: at a lodge of the 25th somebody with
     * forty-two stones walked 890 ticks to a table ten blocks away, and another one stood on the level twelve blocks away. The ones in houses are only for somebody who looks for a
     * way in before going. At most {@link #LIMIT} comparisons.
     */
    List<Station> near(String dimension, boolean furnace, boolean houses, int x, int y, int z, int now) {
        Map<Station, Integer> distance = new HashMap<>();
        for (var s : known) {
            int dx = s.x - x, dz = s.z - z;
            if (s.furnace != furnace || !houses && indoor.contains(s) || !s.dimension.equals(dimension) || Math.abs(s.y - y) > HEIGHT
                    || dx * dx + dz * dz > RANGE * RANGE || resting(s, now)) continue;
            distance.put(s, (int) (10 * Math.sqrt(dx * dx + dz * dz)) + 10 * CLIMB * Math.max(0, Math.abs(s.y - y) - 1));
        }
        return distance.keySet().stream().sorted(Comparator.<Station>comparingInt(distance::get)
                .thenComparingInt(Station::x).thenComparingInt(Station::z).thenComparingInt(Station::y)).toList();
    }
}
