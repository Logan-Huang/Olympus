package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * What earlier trips into the Nether taught the crew: where faces were seen and left standing, and which material nobody has
 * found lately. A find is only a place to walk to and look again. Times are the world's own clock, so a pause survives a restart.
 */
final class NetherNotes {
    /** A place where somebody saw a material and left it. */
    record Find(String item, Point at) {
        Find { if (!HaulPlan.known(item) || at == null) throw new IllegalArgumentException("Bad find"); }
    }

    /** Trips in a row that came home without this material, and until when nobody goes for it again. */
    record Miss(String item, int times, long until) {
        Miss { if (!HaulPlan.known(item) || times < 1 || until < 0) throw new IllegalArgumentException("Bad miss"); }
    }

    static final int FINDS = 128, PER_ITEM = 12, APART = 10;
    /** Five minutes after the first empty trip, then ten, and never more than forty. */
    static final long PAUSE = 6000;
    private static final int DOUBLED = 3;

    private final List<Find> finds = new ArrayList<>();
    private final List<Miss> misses = new ArrayList<>();

    NetherNotes() {}

    /** From an archive. Older ones know nothing about trips. */
    NetherNotes(List<Find> finds, List<Miss> misses) {
        if (finds != null) {
            if (finds.size() > FINDS || finds.contains(null)) throw new IllegalArgumentException("Too many finds");
            this.finds.addAll(finds);
        }
        if (misses != null) {
            if (misses.size() > 64 || misses.contains(null)) throw new IllegalArgumentException("Too many misses");
            this.misses.addAll(misses);
        }
    }

    List<Find> finds() { return List.copyOf(finds); }
    List<Miss> misses() { return List.copyOf(misses); }

    /** Nobody should set out for this material now. */
    boolean resting(String item, long now) {
        // A clock that was set back must not lock a material away for good.
        return misses.stream().anyMatch(m -> m.item().equals(item) && now < m.until() && m.until() - now <= PAUSE << DOUBLED);
    }

    /** Ticks until somebody may look again, or 0. */
    long pause(String item, long now) {
        return resting(item, now) ? misses.stream().filter(m -> m.item().equals(item)).mapToLong(m -> m.until() - now).max().orElse(0) : 0;
    }

    /** @param brought what the traveller was sent for, with how much of it came home. Zero is an empty trip for that one. */
    void returned(Map<String, Integer> brought, long now) {
        for (var e : brought.entrySet()) {
            if (!HaulPlan.known(e.getKey())) continue;
            int times = misses.stream().filter(m -> m.item().equals(e.getKey())).mapToInt(Miss::times).findFirst().orElse(0);
            misses.removeIf(m -> m.item().equals(e.getKey()));
            if (e.getValue() <= 0) misses.add(new Miss(e.getKey(), Math.min(99, times + 1), now + (PAUSE << Math.min(DOUBLED, times))));
        }
    }

    void left(String item, Point at) {
        if (!HaulPlan.known(item) || finds.stream().anyMatch(f -> f.item().equals(item) && far(f.at(), at) < APART)) return;
        var same = finds.stream().filter(f -> f.item().equals(item)).toList();
        if (same.size() >= PER_ITEM) finds.remove(same.getFirst());
        if (finds.size() >= FINDS) finds.removeFirst();
        finds.add(new Find(item, at));
    }

    /** Been there. Whatever still stands is reported again. */
    void visited(Point at) { finds.removeIf(f -> far(f.at(), at) < APART); }

    /** Places worth walking to for any of these materials, nearest first. */
    List<Point> near(Point here, double range, Predicate<String> wanted) {
        return finds.stream().filter(f -> wanted.test(f.item()) && far(f.at(), here) <= range).map(Find::at)
                .sorted(Comparator.comparingDouble(at -> far(at, here))).toList();
    }

    private static double far(Point a, Point b) {
        return Math.sqrt(Math.pow(a.x() - b.x(), 2) + Math.pow(a.y() - b.y(), 2) + Math.pow(a.z() - b.z(), 2));
    }
}
