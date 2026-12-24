package dev.olympus.server;

import dev.olympus.server.CraterPlan.Area;
import dev.olympus.server.CraterPlan.Cell;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Tells a hole beside a building from the lie of the land, by the tops of columns somebody has seen. Pure and bounded, so
 * that it can run away from the server thread. A hole is ground that would hold water: a slope never does. Of those only
 * what an explosion or a digger leaves counts:
 * <ol>
 * <li>one or two columns, at most three deep: somebody took earth;</li>
 * <li>a hollow whose floor shows bare earth, stone or ore where the ground around has grown over;</li>
 * <li>a hollow under snow with sheer walls of two and more.</li>
 * </ol>
 * It stays when there is water in it, when something a player set stands in it or at its rim, when it is a rectangle with an
 * even floor two or more deep, when a human dug there, and when it is larger or deeper than a blast.
 */
final class GroundHoles {
    /** Columns and depth of the largest crater, blocks from the wall, and how many holes one look may name. */
    static final int COLUMNS = 80, DEPTH = 6, BESIDE = 10, MOST = 16;
    private static final int NARROW = 2, SHAFT = 3;

    /** The top block of one column. When not {@code sure}, somebody only saw that it is open above {@code y}. */
    record Column(int x, int z, int y, String block, boolean sure) {}
    /** Cells to fill, from the bottom up, and what the ground beside it shows. */
    record Hole(List<Cell> cells, int rim, String top) {}

    private static final Set<String> GROWN = Set.of("grass_block", "podzol", "mycelium", "moss_block", "pale_moss_block",
            "coarse_dirt", "rooted_dirt", "snow", "snow_block", "farmland", "dirt_path");
    /** What a player puts at a shaft, a mine or a cellar that is meant to stay. */
    private static final List<String> SIGNS = List.of("torch", "ladder", "rail", "sign", "lantern", "door", "fence", "chest", "barrel",
            "stairs", "slab", "scaffolding", "campfire", "planks", "candle", "banner", "bars", "chain", "carpet", "hopper", "bed", "wall", "bricks");

    private GroundHoles() {}

    static boolean sign(String block) {
        if (block == null || CraterMaterials.natural(block) || block.equals("bedrock")) return false;
        for (var word : SIGNS) if (block.contains(word)) return true;
        return false;
    }

    static boolean wet(String block) {
        return block.equals("water") || block.equals("lava") || block.contains("kelp") || block.contains("seagrass") || block.equals("ice")
                || block.equals("frosted_ice") || block.equals("packed_ice") || block.equals("bubble_column") || block.equals("lily_pad");
    }

    private static long key(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** @param seen at most a few thousand columns round the buildings
     *  @param kept cells that have to stay open */
    static List<Hole> find(Collection<Column> seen, List<Area> buildings, Predicate<Cell> kept) {
        var ground = new HashMap<Long, Column>();
        for (var column : seen) if (!within(column.x(), column.z(), buildings)) ground.put(key(column.x(), column.z()), column);
        var level = flood(ground, buildings);
        var holes = new ArrayList<Hole>();
        var done = new HashSet<Long>();
        for (var start : ground.values().stream().sorted(Comparator.comparingInt(Column::x).thenComparingInt(Column::z)).toList()) {
            if (holes.size() >= MOST) break;
            var water = level.get(key(start.x(), start.z()));
            if (water == null || water <= start.y() || !done.add(key(start.x(), start.z()))) continue;
            var hollow = new ArrayList<Column>();
            var open = new ArrayDeque<>(List.of(start));
            while (!open.isEmpty()) {
                var at = open.poll();
                hollow.add(at);
                for (var side : SIDES) {
                    var next = ground.get(key(at.x() + side[0], at.z() + side[1]));
                    if (next != null && level.getOrDefault(key(next.x(), next.z()), Integer.MIN_VALUE) > next.y()
                            && done.add(key(next.x(), next.z()))) open.add(next);
                }
            }
            var hole = judge(hollow, water, ground, buildings, kept);
            if (hole != null) holes.add(hole);
        }
        return List.copyOf(holes);
    }

    /** How high water would stand over each column. It runs off where the seen ground ends. A building holds it like a bank. */
    private static Map<Long, Integer> flood(Map<Long, Column> ground, List<Area> buildings) {
        record Level(Column column, int y) {}
        var level = new HashMap<Long, Integer>();
        var next = new PriorityQueue<>(Comparator.comparingInt(Level::y));
        for (var column : ground.values()) for (var side : SIDES) {
            int x = column.x() + side[0], z = column.z() + side[1];
            if (ground.containsKey(key(x, z)) || within(x, z, buildings)) continue;
            if (level.putIfAbsent(key(column.x(), column.z()), column.y()) == null) next.add(new Level(column, column.y()));
        }
        while (!next.isEmpty()) {
            var at = next.poll();
            for (var side : SIDES) {
                var beside = ground.get(key(at.column().x() + side[0], at.column().z() + side[1]));
                if (beside == null || level.containsKey(key(beside.x(), beside.z()))) continue;
                int y = Math.max(beside.y(), at.y());
                level.put(key(beside.x(), beside.z()), y);
                next.add(new Level(beside, y));
            }
        }
        return level;
    }

    private static Hole judge(List<Column> hollow, int rim, Map<Long, Column> ground, List<Area> buildings, Predicate<Cell> kept) {
        if (hollow.size() > COLUMNS) return null;
        var inside = new HashSet<Long>();
        for (var c : hollow) inside.add(key(c.x(), c.z()));
        var tops = new TreeMap<String, Integer>();
        int deepest = 0, walls = 0, sheer = 0, bare = 0, loose = 0;
        boolean near = false;
        for (var c : hollow) {
            if (wet(c.block()) || c.sure() && !CraterMaterials.natural(c.block()) && !c.block().equals("snow") && !cover(c.block())) return null;
            deepest = Math.max(deepest, rim - c.y());
            near |= buildings.stream().anyMatch(a -> CraterPlan.near(c.x(), rim, c.z(), a, BESIDE, DEPTH));
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var beside = ground.get(key(c.x() + dx, c.z() + dz));
                if (beside == null || inside.contains(key(beside.x(), beside.z()))) continue;
                if (sign(beside.block()) || wet(beside.block())) return null;
                if (dx != 0 && dz != 0) continue;
                walls++;
                if (beside.y() - c.y() >= 2) sheer++;
                if (beside.sure() && CraterMaterials.natural(beside.block()) || beside.block().equals("snow")) tops.merge(beside.block(), 1, Integer::sum);
            }
        }
        if (!near || deepest > DEPTH) return null;
        String top = tops.entrySet().stream().filter(e -> !e.getKey().equals("snow")).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("grass_block");
        for (var c : hollow) {
            if (!c.sure()) loose++;
            else if (CraterMaterials.natural(c.block()) && !GROWN.contains(c.block()) && !c.block().equals(top)) bare++;
        }
        boolean cut = hollow.size() <= NARROW && deepest <= SHAFT
                || bare * 4 >= hollow.size() && (deepest >= 2 || bare * 2 >= hollow.size())
                || deepest >= 2 && sheer * 3 >= walls && hollow.size() > NARROW && loose < hollow.size();
        if (!cut || pit(hollow, rim)) return null;
        var cells = new ArrayList<Cell>();
        for (var c : hollow) for (int y = c.y() + 1; y <= rim; y++) {
            var cell = new Cell(c.x(), y, c.z());
            if (kept.test(cell)) return null;
            cells.add(cell);
        }
        cells.sort(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z));
        return new Hole(List.copyOf(cells), rim, top);
    }

    /** Three columns and more in a rectangle, an even floor at least two down: no explosion and no earth digger leaves that. */
    static boolean pit(List<Column> hollow, int rim) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (var c : hollow) {
            if (c.y() != hollow.getFirst().y() || !c.sure()) return false;
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
        }
        return hollow.size() > NARROW && rim - hollow.getFirst().y() >= 2 && hollow.size() == (maxX - minX + 1) * (maxZ - minZ + 1);
    }

    /** Low growth hides the block it stands on. */
    static boolean cover(String block) {
        return block.endsWith("_grass") || block.endsWith("fern") || block.endsWith("leaf_litter") || block.endsWith("_bush") || block.equals("bush");
    }

    private static boolean within(int x, int z, List<Area> buildings) {
        for (var a : buildings) if (x >= a.x() && x < a.x() + a.width() && z >= a.z() && z < a.z() + a.depth()) return true;
        return false;
    }
}
