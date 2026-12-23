package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;

import java.util.LinkedHashMap;
import java.util.function.Predicate;

/** Short-lived, shared visual clues. Only a close sighting can establish actual loot. */
final class SupplyHints {
    enum Cue { FRAME, NETHERRACK, BELL }
    record Site(Point at, boolean village) {}

    private final LinkedHashMap<Point, Integer> frames = new LinkedHashMap<>(), patches = new LinkedHashMap<>();
    private final LinkedHashMap<Site, Integer> seen = new LinkedHashMap<>(), searched = new LinkedHashMap<>();

    private static <T> void remember(LinkedHashMap<T, Integer> map, T key, int tick) {
        map.putLast(key, tick);
        if (map.size() > 32) map.pollFirstEntry();
    }

    private static long distance(Point a, Point b) {
        long x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }

    void report(Cue clue, Point at, int now) {
        if (clue == Cue.BELL) {
            remember(seen, new Site(at, true), now);
            return;
        }
        // An obsidian frame alone may be a working portal. Require nearby exposed Nether terrain.
        boolean frame = clue == Cue.FRAME;
        remember(frame ? frames : patches, at, now);
        for (var other : (frame ? patches : frames).entrySet()) {
            if (now - other.getValue() > 600 || distance(at, other.getKey()) > 12 * 12) continue;
            remember(seen, new Site(frame ? other.getKey() : at, false), now);
            return;
        }
    }

    Site nearest(Point from, int now, int radius, Predicate<Point> allowed) {
        long best = (long) radius * radius + 1;
        Site choice = null;
        for (var e : seen.entrySet()) {
            var site = e.getKey();
            long d = distance(site.at(), from);
            if (now - e.getValue() > 1200 || d >= best || site.village() && d < 8 * 8
                    || covered(site, now) || !allowed.test(site.at())) continue;
            best = d;
            choice = site;
        }
        return choice;
    }

    private boolean covered(Site site, int now) {
        for (var e : searched.entrySet())
            if (now < e.getValue() && site.village() == e.getKey().village()
                    && distance(site.at(), e.getKey().at()) <= 24 * 24) return true;
        return false;
    }

    void sent(Site site, int now) { remember(searched, site, now + 1800); }
    void finished(Site site, int now, boolean supplied) {
        remember(searched, site, now + (supplied ? 12000 : 1200));
    }
}
