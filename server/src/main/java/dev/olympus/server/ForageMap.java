package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A shared notebook of visible Overworld sources. Reports are walking directions, never permission to harvest. */
final class ForageMap {
    record Patch(String item, int x, int y, int z, int seen) {
        double distance(int fromX, int fromZ) { return Math.hypot(x - fromX, z - fromZ); }
        boolean rootHint(String wanted) { return wanted.equals("mangrove_log") && item.endsWith("mangrove_roots"); }
        boolean byRoots(String wanted, int fromX, int fromZ) {
            return rootHint(wanted) && distance(fromX, fromZ) <= 10;
        }
    }
    private static final String SHRUB = "flowering_azalea";
    private static final int RETRY = 2400;
    private record Miss(int tick, boolean rootsOnly, boolean hint, int directUntil, boolean bare) {
        boolean blocks(String item, Patch patch, int now) {
            if (now >= tick + RETRY) return false;
            // An empty leaf survey says nothing about a stem witnessed even during that survey.
            if (bare) return patch.item().endsWith("_leaves");
            if (rootsOnly) return patch.rootHint(item);
            // Checking a habitat hint cannot rule out the requested block seen later.
            return !hint || !patch.item().equals(item) || patch.seen() <= tick || now < directUntil;
        }
    }
    private static final List<String> MANGROVE = List.of("mangrove_log", "mangrove_leaves",
            "mangrove_roots", "muddy_mangrove_roots");
    private static final List<String> MOSS = List.of("moss_block", "moss_carpet", "azalea", SHRUB,
            "azalea_leaves", "flowering_azalea_leaves");
    private static final List<String> TULIPS = List.of("red_tulip", "pink_tulip", "white_tulip", "orange_tulip");
    private static final List<String> TIMBER = CraftPlan.woods().stream()
            .filter(wood -> StudioTimber.log(wood).endsWith("_log"))
            .flatMap(wood -> java.util.stream.Stream.of(wood + "_log", wood + "_leaves")).toList();
    private static final List<String> BADLANDS = List.of("terracotta", "orange_terracotta", "yellow_terracotta",
            "red_terracotta", "white_terracotta", "light_gray_terracotta", "brown_terracotta", "red_sand");
    static final int FIRST_ROUND = 256;
    private final Map<String, LinkedHashMap<Long, Patch>> seen = new HashMap<>();
    private final Map<String, LinkedHashMap<Long, Miss>> missed = new HashMap<>();
    // A minute's stagger between site departures plus one 400-tick report retry.
    private static final int CANOPY_TICKS = 1600;
    private record Canopy(String leaves, long region) {}
    private final LinkedHashMap<Canopy, Dispatch> scouting = new LinkedHashMap<>();

    private static final int CARPET_TICKS = 1600;
    private final LinkedHashMap<Long, Dispatch> carpets = new LinkedHashMap<>();

    /** A search token holds no player, trip or world. */
    static final class Dispatch {
        private Canopy canopy;
        private boolean withinView;
        private LinkedHashMap<Canopy, Integer> deferred;
        private Long carpet;
        private double closest;
        private int until;

        // A detour can take us out of range again after a close approach.
        void passing(Patch report, int x, int z) {
            if (canopy == null || withinView) return;
            long dx = report.x() - x, dz = report.z() - z;
            withinView = dx * dx + dz * dz <= Sight.VIEW * Sight.VIEW;
        }

        private void defer(int tick) {
            if (deferred == null) deferred = new LinkedHashMap<>();
            deferred.putLast(canopy, tick + RETRY);
            if (deferred.size() > 4) deferred.pollFirstEntry(); // four reports per outbound search
        }
    }

    void release(Dispatch trip) {
        if (trip == null) return;
        if (trip.carpet != null) {
            carpets.remove(trip.carpet, trip);
            trip.carpet = null;
        }
        if (trip.canopy == null) return;
        scouting.remove(trip.canopy, trip);
        trip.canopy = null;
        trip.withinView = false;
    }

    private final Map<String, Integer> bearings = new HashMap<>();
    /** Scouts that have set out for an item since somebody last came back with it. */
    private final Map<String, Integer> departures = new HashMap<>();
    /** Full-range attempts per quadrant. A short local errand has not searched that sector. */
    private final Map<String, int[]> sweeps = new HashMap<>();
    private SearchBook book;

    /** An attempt spends an angle, never certifies a region empty. Reports and misses use session ticks. */
    static final class SearchBook extends SavedData {
        private record Row(String log, int next, List<Integer> attempts) {}
        private static final Codec<Row> ROW = RecordCodecBuilder.create(i -> i.group(
                Codec.string(1, 64).validate(s -> s.endsWith("_log") && TIMBER.contains(s)
                        ? DataResult.success(s) : DataResult.error(() -> "Unknown timber")).fieldOf("log").forGetter(Row::log),
                Codec.intRange(0, 3).fieldOf("next").forGetter(Row::next),
                Codec.intRange(0, Integer.MAX_VALUE / 4).listOf(4, 4).fieldOf("attempts").forGetter(Row::attempts)
        ).apply(i, Row::new));
        static final Codec<SearchBook> CODEC = ROW.listOf(0, TIMBER.size() / 2).fieldOf("searches")
                .xmap(SearchBook::new, saved -> List.copyOf(saved.rows.values())).codec();
        private static final SavedDataType<SearchBook> TYPE = new SavedDataType<>(
                Identifier.fromNamespaceAndPath("olympus", "timber_searches"), SearchBook::new,
                CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
        private final Map<String, Row> rows = new LinkedHashMap<>();

        SearchBook() {}
        private SearchBook(List<Row> saved) { for (var row : saved) rows.put(row.log(), row); }

        void record(String log, int next, int[] counts) {
            if (!log.endsWith("_log") || !TIMBER.contains(log)) return;
            rows.put(log, new Row(log, next, List.of(counts[0], counts[1], counts[2], counts[3])));
            setDirty();
        }
    }

    /** Bind once at world startup, before any expeditions. No terrain or player state is read. */
    void open(ServerLevel level) { open(level.getServer().overworld().getDataStorage().computeIfAbsent(SearchBook.TYPE)); }

    void open(SearchBook saved) {
        book = saved;
        for (var row : saved.rows.values()) {
            bearings.put(row.log(), row.next());
            sweeps.put(row.log(), row.attempts().stream().mapToInt(Integer::intValue).toArray());
            departures.put(row.log(), row.attempts().stream().mapToInt(Integer::intValue).sum());
        }
    }

    private static long region(int x, int z) {
        return (long) (x >> 3) << 32 | Integer.toUnsignedLong(z >> 3);
    }

    private static boolean usesMossHints(String item) {
        return item.equals(SHRUB) || item.equals("moss_block");
    }

    void remember(String item, int x, int y, int z, int tick) {
        var patches = seen.computeIfAbsent(item, key -> new LinkedHashMap<>());
        long key = region(x, z);
        var last = patches.get(key);
        if (last != null && tick - last.seen() < 100) {
            // Keep the first direct sighting after a hint check even on consecutive ticks.
            var checked = usesMossHints(item) ? missed.get(item) : null;
            var miss = checked == null ? null : checked.get(key);
            if (miss == null || !miss.hint() || last.seen() > miss.tick() || tick <= miss.tick()) return;
        }
        var patch = new Patch(item, x, y, z, tick);
        if (retired(patch)) return;
        patches.putLast(key, patch);
        if (patches.size() > 24) patches.pollFirstEntry();
    }

    // A walker can still hold the previous report after another tree replaces it in this square.
    private record Stem(String log, int x, int y, int z) {}
    private final LinkedHashMap<Stem, Integer> cuts = new LinkedHashMap<>();

    /** Called only after a confirmed Overworld tree break. No miss or lease on the surrounding square. */
    void retireLog(String log, int x, int y, int z, int tick) {
        var patches = seen.get(log);
        if (patches == null || !log.endsWith("_log") || !HouseEnvelope.log(log)) return;
        var stem = new Stem(log, x, y, z);
        var previous = cuts.get(stem);
        if (previous != null && previous >= tick) return;
        cuts.putLast(stem, tick);
        if (cuts.size() > 128) cuts.pollFirstEntry();
        long key = region(x, z);
        var patch = patches.get(key);
        if (patch != null && patch.x() == x && patch.y() == y && patch.z() == z && patch.seen() <= tick)
            patches.remove(key);
    }

    boolean retired(Patch patch) {
        if (patch == null || cuts.isEmpty() || !patch.item().endsWith("_log")) return false;
        var cut = cuts.get(new Stem(patch.item(), patch.x(), patch.y(), patch.z()));
        return cut != null && patch.seen() <= cut;
    }

    private static List<String> area(String item) {
        if (item.equals("timber")) return TIMBER;
        if (item.equals("mangrove_log")) return MANGROVE;
        if (MOSS.contains(item)) return MOSS;
        if (TULIPS.contains(item)) return TULIPS;
        if (BADLANDS.contains(item)) return BADLANDS;
        if (item.endsWith("_leaves") && !item.endsWith("_poplar_leaves")) return List.of(item, item.replace("_leaves", "_log"));
        if (item.endsWith("_log")) return List.of(item, item.replace("_log", "_leaves"));
        if (item.equals("clay_ball")) return List.of(item, "sand");
        var source = WildSource.of(item);
        return source == null || source.blocks().isEmpty() ? List.of(item) : source.blocks();
    }

    /** A blocked approach says nothing about the carpet. Only progress toward it extends the assignment. */
    boolean approachCarpet(Dispatch trip, double distance, int tick, boolean blocked) {
        if (trip == null || trip.carpet == null) return true;
        if (blocked || carpets.get(trip.carpet) != trip || tick >= trip.until) {
            release(trip);
            return false;
        }
        if (distance <= trip.closest - 3) {
            trip.closest = distance;
            trip.until = tick + CARPET_TICKS;
        }
        return true;
    }

    boolean abandonReport(Dispatch trip, String item, Patch patch, int tick, int stalls, boolean forbidden) {
        if (!forbidden && stalls < 3) return false;
        // A stalled walk to unvisited foliage rules out only this scout's approach.
        if (!forbidden && trip != null && trip.canopy != null && !trip.withinView
                && trip.canopy.equals(new Canopy(patch.item(), region(patch.x(), patch.z()))))
            trip.defer(tick);
        else checked(item, patch, tick);
        release(trip);
        return true;
    }

    /** Has anybody of the crew seen some of this not too far from here? */
    boolean sighted(String item, int x, int z, int limit, int tick) { return lead(item, x, z, x, z, limit, tick) != null; }

    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick) {
        return lead(item, x, z, homeX, homeZ, limit, tick, null);
    }

    /** A dispatched search can defer to another scout on distant foliage or a moss carpet.
     * A null result lets the caller search its own bearing and check again later. */
    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick, Dispatch trip) {
        boolean moss = trip != null && item.equals("moss_block");
        var checked = missed.get(item);
        int keep = item.endsWith("_wool") || item.equals("leather") || item.equals("ink_sac") ? 3600 : 36000;
        Patch best = null;
        Canopy canopy = null;
        double lowest = Double.POSITIVE_INFINITY;
        for (var name : area(item)) {
            var reports = seen.get(name);
            if (reports == null) continue;
            int penalty = name.equals(item) ? 0 : name.endsWith("mangrove_roots") ? 1280 : 640;
            for (var entry : reports.entrySet()) {
                var p = entry.getValue();
                var miss = checked == null ? null : checked.get(entry.getKey());
                if (miss != null && miss.blocks(item, p, tick)) continue;
                int age = tick - p.seen();
                if (age < 0 || age > keep || p.distance(homeX, homeZ) > limit) continue;
                if (moss && name.equals("moss_carpet")) {
                    var other = carpets.get(entry.getKey());
                    if (other != null && other != trip && tick < other.until) continue;
                }
                double distance = p.distance(x, z);
                double score = distance + age / 200.0 + penalty;
                if (score >= lowest) continue;
                Canopy candidate = null;
                if (trip != null && item.endsWith("_log") && name.endsWith("_leaves")) {
                    var key = new Canopy(name, entry.getKey());
                    if (trip.deferred != null && tick < trip.deferred.getOrDefault(key, 0)) continue;
                    if (distance > Sight.VIEW) {
                        candidate = key;
                        var other = scouting.get(candidate);
                        if (other != null && other != trip && tick < other.until) continue;
                    }
                }
                best = p;
                lowest = score;
                canopy = candidate;
            }
        }
        if (trip != null && !java.util.Objects.equals(trip.canopy, canopy)) {
            release(trip);
            if (canopy != null) {
                trip.canopy = canopy;
                trip.until = tick + CANOPY_TICKS;
                scouting.putLast(canopy, trip);
                if (scouting.size() > 24) scouting.pollFirstEntry();
            }
        }
        if (moss) {
            Long carpet = best != null && best.item().equals("moss_carpet") ? region(best.x(), best.z()) : null;
            if (carpet == null) release(trip);
            else if (carpets.get(carpet) != trip || tick >= trip.until) {
                release(trip);
                trip.carpet = carpet;
                trip.closest = best.distance(x, z);
                trip.until = tick + CARPET_TICKS;
                carpets.putLast(carpet, trip);
                if (carpets.size() > 24) carpets.pollFirstEntry();
            }
        }
        // Send one general scout per witnessed patch. Exact-species requests have independent leads.
        if (best != null && item.equals("timber")) checked(item, best, tick);
        return best;
    }

    void checked(String item, Patch patch, int tick) {
        checked(item, patch, tick, false);
    }

    // A blocked route can defer a report but must never hide an actual visible crown.
    boolean bareCanopy(String log, int x, int z, int tick) {
        var areas = missed.get(log);
        var miss = areas == null ? null : areas.get(region(x, z));
        return miss != null && miss.bare() && tick < miss.tick() + RETRY;
    }

    void checked(String item, Patch patch, int tick, boolean bare) {
        var areas = missed.computeIfAbsent(item, key -> new LinkedHashMap<>());
        long key = region(patch.x(), patch.z());
        boolean hint = item.endsWith("_log") && patch.item().endsWith("_leaves");
        int directUntil = 0;
        if (usesMossHints(item)) {
            // A second scout checking a hint must preserve a direct miss's full cooldown.
            hint = !item.equals(patch.item()) && MOSS.contains(patch.item());
            var previous = areas.get(key);
            if (!hint) directUntil = tick + RETRY;
            else if (previous != null) directUntil = previous.directUntil();
        }
        areas.putLast(key, new Miss(tick, patch.rootHint(item), hint, directUntil, bare && hint && item.endsWith("_log")));
        if (areas.size() > 24) areas.pollFirstEntry();
    }

    int heading(String item, int initial) { return bearings.getOrDefault(item, Math.floorMod(initial, 4)); }

    /** Rotate among the least searched free directions. One early return can
     * leave the same direction vacant for several assignments in a row. */
    int freeHeading(String item, int initial, int occupied) {
        int next = heading(item, initial);
        int[] attempts = sweeps.get(item);
        int best = next, fewest = Integer.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            int candidate = (next + i) % 4;
            if ((occupied & (1 << candidate)) != 0) continue;
            if (attempts == null || attempts[candidate] == 0) return candidate;
            if (attempts[candidate] < fewest) {
                best = candidate;
                fewest = attempts[candidate];
            }
        }
        return best;
    }

    float expeditionOffset(String item) {
        return expeditionOffset(item, freeHeading(item, 0, 0));
    }

    float expeditionOffset(String item, int heading) {
        int[] attempts = sweeps.get(item);
        int round = attempts == null ? 0 : attempts[heading];
        // Alternate to the left and right of the cardinal axis.
        if (round == 0) return 0;
        return 90 * (float)(Integer.toUnsignedLong(Integer.reverse(round + 1)) / 4294967296.0 - .5);
    }

    /** Reserve the next direction only once the scout really departs. Cancelled plans spend no bearings. */
    void departed(String item, int heading) {
        localDeparture(item, heading);
        int[] counts = sweeps.computeIfAbsent(item, key -> new int[4]);
        counts[Math.floorMod(heading, 4)]++;
        if (book != null) book.record(item, bearings.get(item), counts);
    }

    void localDeparture(String item, int heading) {
        bearings.put(item, Math.floorMod(heading + 1, 4));
        departures.merge(item, 1, Integer::sum);
    }

    /** How far a crew's scout walks into country without a report: once in all four directions before anybody goes twice as far. */
    int reach(String item) { return FIRST_ROUND << Math.min(4, departures.getOrDefault(item, 0) / 4); }

    /** Give small details a single local search before using the full supply search. */
    boolean localFirst(String item) { return !departures.containsKey(item); }

    /** After all four cardinal sweeps, fill in different bearings instead of walking the same paths forever. */
    float offset(String item) {
        int rounds = departures.getOrDefault(item, 0) / 4;
        if (rounds < 4) return 0;
        // Interleave half, quarter, eighth ... turns within each quadrant.
        return (float) (90.0 * Integer.toUnsignedLong(Integer.reverse(rounds - 3)) / 4294967296.0);
    }

    void found(String item) {
        departures.remove(item);
        sweeps.remove(item);
        if (book != null && book.rows.remove(item) != null) book.setDirty();
    }
}
