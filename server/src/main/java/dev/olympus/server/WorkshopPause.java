package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Where no furnace or table may stand, the same worker asks again later and later instead of every tick. Two entries
 * for each worker. The first station that finds a place starts everything afresh. Pure.
 */
final class WorkshopPause {
    /** Ticks after the first refusal, doubled with each further one, and walks to other ground before one counts. */
    static final int FIRST = 200, LONGEST = 3200, TRIPS = 3;

    record Key(UUID worker, boolean furnace) {}
    /** A refusal counts for the ground this close to it. Elsewhere the worker looks again. */
    static final int AROUND = 4;
    /** Whoever has gone this far since looks at new ground, and the pause is over. */
    static final int AWAY = 16;
    private static final class Entry { int asked, trips, refusals, since, until, x, z; }
    private final Map<Key, Entry> entries = new HashMap<>();

    boolean waiting(Key key, int now) {
        var e = entries.get(key);
        // The tick count of a new server starts again from zero.
        return e != null && now >= e.since && now < e.until;
    }

    /** The last refusal was right here. */
    boolean here(Key key, int x, int z) {
        var e = entries.get(key);
        return e != null && Math.max(Math.abs(e.x - x), Math.abs(e.z - z)) <= AROUND;
    }

    /** The worker stands here now. A refusal at a bench in the woods says nothing about the ground at the house. */
    void at(Key key, int x, int z) {
        var e = entries.get(key);
        if (e != null && e.refusals > 0 && Math.max(Math.abs(e.x - x), Math.abs(e.z - z)) >= AWAY) entries.remove(key);
    }

    /** Counts a refusal that costs nothing yet. True from the second one on, until a station finds its place. */
    boolean again(Key key) { return entries.computeIfAbsent(key, k -> new Entry()).asked++ > 0; }

    /** Whether to walk to other ground now. The caller counts a refusal after {@link #TRIPS} of them without a station. */
    boolean travel(Key key, int now) {
        if (waiting(key, now)) return false;
        var e = entries.computeIfAbsent(key, k -> new Entry());
        if (e.trips >= TRIPS) return false;
        e.trips++;
        return true;
    }

    /** @return the ticks until the next try */
    int refused(Key key, int now, int x, int z) {
        var e = entries.computeIfAbsent(key, k -> new Entry());
        int pause = Math.min(LONGEST, FIRST << Math.min(e.refusals++, 4));
        e.trips = 0;
        e.x = x;
        e.z = z;
        e.since = now;
        e.until = now + pause;
        return pause;
    }

    void cleared(Key key) { entries.remove(key); }

    /** Ticks for which nobody looks along the yard again who has just found no place there. */
    static final int BARE = 600;
    private final Map<UUID, Integer> bare = new HashMap<>();

    void bare(UUID worker, int now) { bare.put(worker, now); }

    boolean rimless(UUID worker, int now) {
        var since = bare.get(worker);
        return since != null && now >= since && now - since < BARE;
    }

    /** Ticks for which a bench is as good as none for somebody who has not got to it. */
    static final int BEYOND = 600;
    private record Missed(int x, int y, int z, int since) {}
    /** The last one for each worker. */
    private final Map<UUID, Missed> missed = new HashMap<>();

    /** In sight and out of reach, behind a wall that stands since or across the water. */
    void missed(UUID worker, int x, int y, int z, int now) { missed.put(worker, new Missed(x, y, z, now)); }

    boolean beyond(UUID worker, int x, int y, int z, int now) {
        var m = missed.get(worker);
        return m != null && m.x == x && m.y == y && m.z == z && now >= m.since && now - m.since < BEYOND;
    }
}
