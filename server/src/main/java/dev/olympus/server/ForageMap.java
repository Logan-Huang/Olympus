package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** A shared notebook of visible Overworld sources. Reports are walking directions, never permission to harvest. */
final class ForageMap {
    /** @param columns of its eight by eight in which somebody has seen some, a bit for each */
    record Patch(String item, int x, int y, int z, int seen, long columns) {
        double distance(int fromX, int fromZ) { return Math.hypot(x - fromX, z - fromZ); }
    }
    private static final List<String> MOSS = List.of("moss_block", "moss_carpet", "azalea", "flowering_azalea",
            "azalea_leaves", "flowering_azalea_leaves");
    private static final List<String> TULIPS = List.of("red_tulip", "pink_tulip", "white_tulip", "orange_tulip");
    private static final List<String> TIMBER = CraftPlan.woods().stream()
            .filter(wood -> StudioTimber.log(wood).endsWith("_log"))
            .flatMap(wood -> java.util.stream.Stream.of(wood + "_log", wood + "_leaves")).toList();
    private static final List<String> BADLANDS = List.of("terracotta", "orange_terracotta", "yellow_terracotta",
            "red_terracotta", "white_terracotta", "light_gray_terracotta", "brown_terracotta", "red_sand");
    static final int FIRST_ROUND = 256;
    /** How long a report is good for. */
    private static final int KEPT = 36_000;
    /** A place that has nothing more is left alone for as long as anybody remembers it, with all that lies so many blocks around it when that was next to
     * nothing: sand, clay and rock do not grow back. After 12,000 ticks somebody walked for 2,100 to a beach that had been dug out. As many notes as reports. */
    static final int SPENT = KEPT, AROUND = 24;
    private static final int NOTES = 24;
    /** How much wood of each kind stands around a place. */
    final KnownWoods woods = new KnownWoods();
    private final Map<String, LinkedHashMap<Long, Patch>> seen = new HashMap<>();
    private final Map<String, LinkedHashMap<Long, Integer>> missed = new HashMap<>();
    private final Map<String, LinkedHashMap<BlockPos, Integer>> spent = new HashMap<>();
    /** Squares without any more, for as long. What lies beside them may have some. */
    private final Map<String, LinkedHashMap<Long, Integer>> bare = new HashMap<>();
    /** Who is on the way to a place or digs there, for how many pieces. Good for {@link #ONWAY} ticks after it was said for the last time. */
    private record Going(int x, int z, int pieces, int until) {}
    private static final int ONWAY = 600;
    private final Map<String, Map<UUID, Going>> going = new HashMap<>();
    private final Map<String, Integer> bearings = new HashMap<>();
    /** Scouts that have set out for an item since somebody last came back with it. */
    private final Map<String, Integer> departures = new HashMap<>();

    private static long region(int x, int z) {
        return (long) (x >> 3) << 32 | Integer.toUnsignedLong(z >> 3);
    }

    /** One place for everything that is seen in the same square, or the next leaf of the crown would open again what was given up. */
    static BlockPos square(int x, int z) { return new BlockPos((x >> 3 << 3) + 4, 0, (z >> 3 << 3) + 4); }

    void remember(String item, int x, int y, int z, int tick) {
        woods.seen(item, x, z);
        var patches = seen.computeIfAbsent(item, key -> new LinkedHashMap<>());
        long key = region(x, z);
        var last = patches.get(key);
        long columns = 1L << ((x & 7) << 3 | z & 7) | (last == null ? 0 : last.columns());
        if (last != null && tick - last.seen() < 100) {
            if (columns != last.columns()) patches.put(key, new Patch(item, last.x(), last.y(), last.z(), last.seen(), columns));
            return;
        }
        patches.putLast(key, new Patch(item, x, y, z, tick, columns));
        if (patches.size() > 24) patches.pollFirstEntry();
    }

    private static List<String> area(String item) {
        if (item.equals("timber")) return TIMBER;
        if (MOSS.contains(item)) return MOSS;
        if (TULIPS.contains(item)) return TULIPS;
        if (BADLANDS.contains(item)) return BADLANDS;
        if (item.endsWith("_leaves") && !item.endsWith("_poplar_leaves")) return List.of(item, item.replace("_leaves", "_log"));
        if (item.endsWith("_log")) return List.of(item, item.replace("_log", "_leaves"));
        if (item.equals("clay_ball")) return List.of(item, "sand");
        var source = WildSource.of(item);
        // Four sand are a sandstone, and most of it lies under some.
        return source != null && !source.blocks().isEmpty() ? source.blocks() : FieldMaterials.substitute(item).isEmpty() ? List.of(item) : List.of(item, FieldMaterials.substitute(item));
    }

    /** Blocks round the middle of a crown on the grove chart within which its leaves were seen. */
    private static final int CROWN = 24;

    /** Whether trees there may be of this wood: somebody has seen some of it there, or no other wood. Two dozen reports for each name at the most. */
    boolean stands(String log, int x, int z, int tick) {
        return sighted(log, x, z, CROWN, tick) || TIMBER.stream().filter(name -> name.endsWith("_log") && !name.equals(log)).noneMatch(other -> sighted(other, x, z, CROWN, tick));
    }

    /** Has anybody of the crew seen some of this not too far from here? */
    boolean sighted(String item, int x, int z, int limit, int tick) { return lead(item, x, z, x, z, limit, tick) != null; }

    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick) {
        return lead(item, x, z, homeX, homeZ, limit, tick, p -> false);
    }

    /** @param closed places to leave alone, asked for each of at most 24 reports of every name in the area */
    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick, Predicate<Patch> closed) {
        var checked = missed.get(item);
        int keep = item.endsWith("_wool") || item.equals("leather") || item.equals("ink_sac") ? 3600 : KEPT;
        Patch best = null;
        double lowest = Double.POSITIVE_INFINITY;
        for (var name : area(item)) {
            var reports = seen.get(name);
            if (reports == null) continue;
            for (var entry : reports.entrySet()) {
                if (checked != null && checked.getOrDefault(entry.getKey(), 0) > tick) continue;
                var p = entry.getValue();
                int age = tick - p.seen();
                if (age < 0 || age > keep || p.distance(homeX, homeZ) > limit || spent(item, p.x(), p.z(), tick) || closed.test(p)) continue;
                double score = p.distance(x, z) + age / 200.0 + (name.equals(item) ? 0 : 640);
                if (score < lowest) { best = p; lowest = score; }
            }
        }
        // Send one general scout per witnessed patch. Exact-species requests have independent leads.
        if (best != null && item.equals("timber")) checked(item, best, tick);
        return best;
    }

    /** What lies in beds and is dug. Of these the notes say how much somebody has seen. */
    private static boolean bed(String item) { return FieldMaterials.source(item); }

    /** The known places of it that are not empty. At most 24 reports. */
    private List<Patch> open(String item, int homeX, int homeZ, int limit, int tick, Predicate<Patch> closed) {
        var reports = seen.get(item);
        if (reports == null) return List.of();
        var checked = missed.getOrDefault(item, new LinkedHashMap<>());
        return reports.entrySet().stream().filter(e -> checked.getOrDefault(e.getKey(), 0) <= tick).map(Map.Entry::getValue)
                .filter(p -> tick >= p.seen() && tick - p.seen() <= KEPT && p.distance(homeX, homeZ) <= limit && !spent(item, p.x(), p.z(), tick) && !closed.test(p)).toList();
    }

    /** Pieces in a bed as deep as one block, or the logs of the trunks that somebody has seen. */
    private static int pieces(Patch p) { return Long.bitCount(p.columns()) * (p.item().equals("clay_ball") ? 4 : bed(p.item()) ? 1 : SupplyPlan.TREE); }

    /** The same without what others are on the way to. Two passes of 24 at the most for each of those. */
    private List<RawPlaces.Place> free(String item, List<Patch> open, UUID who, int tick) {
        int[] left = open.stream().mapToInt(ForageMap::pieces).toArray();
        for (var other : going.getOrDefault(item, Map.of()).entrySet()) {
            var to = other.getValue();
            if (other.getKey().equals(who) || to.until() <= tick) continue;
            int due = to.pieces();
            for (boolean same : new boolean[]{true, false}) for (int i = 0; i < left.length && due > 0; i++) {
                var p = open.get(i);
                if (same ? region(p.x(), p.z()) != region(to.x(), to.z()) : !bed(item) || Math.abs(p.x() - to.x()) > AROUND || Math.abs(p.z() - to.z()) > AROUND) continue;
                int takes = Math.min(left[i], due);
                left[i] -= takes;
                due -= takes;
            }
        }
        var free = new ArrayList<RawPlaces.Place>();
        for (int i = 0; i < left.length; i++) free.add(new RawPlaces.Place(open.get(i).x(), open.get(i).z(), left[i]));
        return free;
    }

    /**
     * Where somebody goes for so many: the shortest way there and home for each piece that lies there and that nobody else is on the way to. A large bed is
     * larger than what somebody has seen of it, so a share of that is the least it holds. For what does not lie in beds the nearest report as before, but
     * one where nobody else is when there is such a place.
     * @param water blocks that the way there and home is longer for the water in it, asked once for each of at most 24 reports
     */
    Patch next(String item, UUID who, int due, int x, int z, int homeX, int homeZ, int limit, int tick, Predicate<Patch> closed, ToDoubleFunction<Patch> water) {
        var open = open(item, homeX, homeZ, limit, tick, closed);
        var free = free(item, open, who, tick);
        if (!bed(item)) {
            var taken = new HashSet<Long>();
            for (var place : free) if (place.pieces() <= 0) taken.add(region(place.x(), place.z()));
            var alone = taken.isEmpty() ? null : lead(item, x, z, homeX, homeZ, limit, tick, p -> closed.test(p) || p.item().equals(item) && taken.contains(region(p.x(), p.z())));
            return alone != null ? alone : lead(item, x, z, homeX, homeZ, limit, tick, closed);
        }
        Patch best = null;
        double least = Double.POSITIVE_INFINITY;
        for (int i = 0; i < open.size(); i++) {
            var p = open.get(i);
            int near = free.stream().filter(place -> place.near(p.x(), p.z())).mapToInt(RawPlaces.Place::pieces).sum();
            int whole = open.stream().filter(other -> Math.abs(other.x() - p.x()) <= AROUND && Math.abs(other.z() - p.z()) <= AROUND).mapToInt(ForageMap::pieces).sum();
            int others = (int) going.getOrDefault(item, Map.of()).entrySet().stream().filter(e -> !e.getKey().equals(who) && e.getValue().until() > tick
                    && Math.abs(e.getValue().x() - p.x()) <= AROUND && Math.abs(e.getValue().z() - p.z()) <= AROUND).count();
            if (whole >= RawPlaces.TAKES) near = Math.max(near, whole / (1 + others));
            double cost = RawPlaces.cost(p.distance(x, z) + p.distance(homeX, homeZ) + water.applyAsDouble(p) + (tick - p.seen()) / 200.0, near, due);
            if (cost < least) { best = p; least = cost; }
        }
        // Somebody else is at all of them, or only what it is made from has been seen.
        return best != null ? best : open.isEmpty() ? lead(item, x, z, homeX, homeZ, limit, tick, closed) : null;
    }

    /** On the way to a place, or at it, for so many. Said again at every leg. */
    void goes(String item, UUID who, Patch to, int pieces, int tick) {
        going.computeIfAbsent(item, key -> new HashMap<>()).put(who, new Going(to.x(), to.z(), Math.max(1, pieces), tick + ONWAY));
    }

    /** On the way home, or to another place. */
    void leaves(String item, UUID who) { if (going.get(item) instanceof Map<UUID, Going> all) all.remove(who); }

    /** For how many more there is a place that somebody has seen. */
    int seats(String item, int homeX, int homeZ, int limit, int tick, Predicate<Patch> closed) {
        return RawPlaces.seats(free(item, open(item, homeX, homeZ, limit, tick, closed), null, tick));
    }

    /** Blocks to the last place that it takes for so many, or -1 when nobody has seen as much. */
    double fills(String item, int due, int homeX, int homeZ, int limit, int tick, Predicate<Patch> closed) {
        return RawPlaces.fills(free(item, open(item, homeX, homeZ, limit, tick, closed), null, tick), homeX, homeZ, due);
    }

    void checked(String item, Patch patch, int tick) {
        var areas = missed.computeIfAbsent(item, key -> new LinkedHashMap<>());
        areas.putLast(region(patch.x(), patch.z()), tick + 2400);
        if (areas.size() > 24) areas.pollFirstEntry();
    }

    /** Somebody went there for a whole load of it and came away with next to nothing. The next one looks elsewhere. */
    void spend(String item, BlockPos at, int tick) {
        var places = spent.computeIfAbsent(item, key -> new LinkedHashMap<>());
        places.putLast(square(at.getX(), at.getZ()), tick + SPENT);
        if (places.size() > NOTES) places.pollFirstEntry();
    }

    /** Nothing more in sight in the squares where somebody has dug. */
    void bare(String item, BlockPos at, int tick) {
        var squares = bare.computeIfAbsent(item, key -> new LinkedHashMap<>());
        squares.putLast(region(at.getX(), at.getZ()), tick + SPENT);
        if (squares.size() > 2 * NOTES) squares.pollFirstEntry();
    }

    boolean spent(String item, int x, int z, int tick) {
        if (bare.containsKey(item) && bare.get(item).getOrDefault(region(x, z), 0) > tick) return true;
        var places = spent.get(item);
        if (places == null) return false;
        for (var place : places.entrySet()) if (place.getValue() > tick && Math.abs(place.getKey().getX() - x) <= AROUND && Math.abs(place.getKey().getZ() - z) <= AROUND) return true;
        return false;
    }

    int heading(String item, int initial) { return bearings.getOrDefault(item, Math.floorMod(initial, 4)); }

    /** Reserve the next direction only once the scout really departs. Cancelled plans spend no bearings. */
    void departed(String item, int heading) {
        bearings.put(item, Math.floorMod(heading + 1, 4));
        departures.merge(item, 1, Integer::sum);
    }

    /** How far a crew's scout walks into country without a report: once in all four directions before anybody goes twice as far. */
    int reach(String item) { return FIRST_ROUND << Math.min(4, departures.getOrDefault(item, 0) / 4); }

    void found(String item) { departures.remove(item); }
}
