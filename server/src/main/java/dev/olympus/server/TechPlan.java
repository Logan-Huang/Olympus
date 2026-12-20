package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The exact block plan for a {@link TechBuild}, in plan-local coordinates from (0, 0, 0). Every
 * state is a vanilla {@code minecraft:} block state string. {@code minecraft:air} means the cell
 * must be empty. Cells the plan does not list are left as they are, and become
 * {@code minecraft:structure_void} in a Sponge export.
 *
 * <p>Pure data. No Minecraft classes, so plans can be unit tested and generated off the server thread.
 */
record TechPlan(TechBuild build, int width, int height, int depth, List<Cell> cells,
                Map<String, Integer> materials, List<Mark> marks, List<String> notes) {
    static final int MAX_SIDE = 64;
    static final int MAX_HEIGHT = 64;

    /** One planned block. Role is a short label for previews and receipts only. */
    record Cell(int x, int y, int z, String state, String role) {}

    /** A point of use: where to stand, collect, the existing spawner and similar. */
    record Mark(String kind, int x, int y, int z) {}

    TechPlan {
        cells = List.copyOf(cells);
        materials = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(materials));
        marks = List.copyOf(marks);
        notes = List.copyOf(notes);
        if (width < 1 || depth < 1 || height < 1 || width > MAX_SIDE || depth > MAX_SIDE || height > MAX_HEIGHT)
            throw new IllegalArgumentException("Plan too large");
    }

    String code() { return build.code(); }
    String title() { return build.title(); }

    Mark mark(String kind) {
        for (var mark : marks) if (mark.kind().equals(kind)) return mark;
        return null;
    }

    Cell at(int x, int y, int z) {
        for (var cell : cells) if (cell.x() == x && cell.y() == y && cell.z() == z) return cell;
        return null;
    }

    private static final Pattern STATE = Pattern.compile(
            "minecraft:[a-z0-9_]{1,64}(\\[[a-z0-9_]{1,32}=[a-z0-9_]{1,32}(,[a-z0-9_]{1,32}=[a-z0-9_]{1,32}){0,7}])?");

    static String block(String state) {
        int open = state.indexOf('[');
        return (open < 0 ? state : state.substring(0, open)).substring("minecraft:".length());
    }

    static String property(String state, String key) {
        int open = state.indexOf('[');
        if (open < 0) return null;
        for (var pair : state.substring(open + 1, state.length() - 1).split(",")) {
            int eq = pair.indexOf('=');
            if (pair.substring(0, eq).equals(key)) return pair.substring(eq + 1);
        }
        return null;
    }

    /** True for a water or lava source the builder must pour from a bucket. */
    static boolean source(String state) {
        var block = block(state);
        return (block.equals("water") || block.equals("lava")) && "0".equals(property(state, "level"));
    }

    /** Fluid that forms from a source. A builder never places it. */
    static boolean flowing(String state) {
        var block = block(state);
        return (block.equals("water") || block.equals("lava")) && !"0".equals(property(state, "level"));
    }

    /** The survival item for one placed state, or null when nothing is placed. */
    static String item(String state) {
        var block = block(state);
        if (block.equals("air") || flowing(state)) return null;
        if (block.equals("water")) return "water_bucket";
        if (block.equals("lava")) return "lava_bucket";
        if (block.equals("redstone_wire")) return "redstone";
        if (block.equals("wall_torch")) return "torch";
        if (block.endsWith("_wall_sign")) return block.replace("_wall_sign", "_sign");
        return block;
    }

    static int units(String state) {
        return "double".equals(property(state, "type")) && block(state).endsWith("_slab") ? 2 : 1;
    }

    /** Collects cells in any coordinates, then normalizes to the minimum corner. Later writes win. */
    static final class Builder {
        private final TechBuild build;
        private final Map<Long, Cell> cells = new LinkedHashMap<>();
        private final List<Mark> marks = new ArrayList<>();
        private final List<String> notes = new ArrayList<>();

        Builder(TechBuild build) { this.build = build; }

        private static long key(int x, int y, int z) {
            return ((long) (x + 512) << 22) | ((long) (y + 512) << 11) | (z + 512);
        }

        Builder set(int x, int y, int z, String state, String role) {
            if (Math.abs(x) > 256 || Math.abs(y) > 256 || Math.abs(z) > 256) throw new IllegalArgumentException("Cell outside plan");
            if (!STATE.matcher(state).matches()) throw new IllegalArgumentException("Invalid block state " + state);
            var k = key(x, y, z);
            cells.remove(k);
            cells.put(k, new Cell(x, y, z, state, role));
            return this;
        }

        /** Set only where nothing is planned yet. */
        Builder fill(int x, int y, int z, String state, String role) {
            if (!cells.containsKey(key(x, y, z))) set(x, y, z, state, role);
            return this;
        }

        boolean has(int x, int y, int z) { return cells.containsKey(key(x, y, z)); }

        String state(int x, int y, int z) {
            var cell = cells.get(key(x, y, z));
            return cell == null ? null : cell.state();
        }

        Builder clear(int x, int y, int z) {
            cells.remove(key(x, y, z));
            return this;
        }

        Builder mark(String kind, int x, int y, int z) {
            marks.add(new Mark(kind, x, y, z));
            return this;
        }

        Builder note(String text) {
            notes.add(text);
            return this;
        }

        /** Rotate every cell and mark clockwise about the origin, viewed from above. */
        Builder turn(int turns) {
            int t = Math.floorMod(turns, 4);
            if (t == 0) return this;
            var turned = new ArrayList<Cell>(cells.values());
            cells.clear();
            for (var c : turned) {
                int[] p = rotate(c.x(), c.z(), t);
                set(p[0], c.y(), p[1], rotateState(c.state(), t), c.role());
            }
            var placed = new ArrayList<>(marks);
            marks.clear();
            for (var m : placed) {
                int[] p = rotate(m.x(), m.z(), t);
                marks.add(new Mark(m.kind(), p[0], m.y(), p[1]));
            }
            return this;
        }

        TechPlan build() {
            if (cells.isEmpty()) throw new IllegalStateException("Empty plan");
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (var c : cells.values()) {
                minX = Math.min(minX, c.x()); minY = Math.min(minY, c.y()); minZ = Math.min(minZ, c.z());
                maxX = Math.max(maxX, c.x()); maxY = Math.max(maxY, c.y()); maxZ = Math.max(maxZ, c.z());
            }
            for (var m : marks) {
                minX = Math.min(minX, m.x()); minY = Math.min(minY, m.y()); minZ = Math.min(minZ, m.z());
                maxX = Math.max(maxX, m.x()); maxY = Math.max(maxY, m.y()); maxZ = Math.max(maxZ, m.z());
            }
            var list = new ArrayList<Cell>(cells.size());
            for (var c : cells.values()) list.add(new Cell(c.x() - minX, c.y() - minY, c.z() - minZ, c.state(), c.role()));
            // Bottom-up, then north to south, then west to east, matching Sponge order.
            list.sort(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::z).thenComparingInt(Cell::x));
            var placed = new ArrayList<Mark>();
            for (var m : marks) placed.add(new Mark(m.kind(), m.x() - minX, m.y() - minY, m.z() - minZ));
            var bill = new TreeMap<String, Integer>();
            for (var c : list) {
                var item = item(c.state());
                if (item != null) bill.merge(item, units(c.state()), Integer::sum);
            }
            return new TechPlan(build, maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1, list, bill, placed, notes);
        }
    }

    static int[] rotate(int x, int z, int turns) {
        int t = Math.floorMod(turns, 4);
        for (int i = 0; i < t; i++) {
            int nx = -z;
            z = x;
            x = nx;
        }
        return new int[]{x, z};
    }

    private static final List<String> COMPASS = List.of("north", "east", "south", "west");

    static String turn(String direction, int turns) {
        int i = COMPASS.indexOf(direction);
        return i < 0 ? direction : COMPASS.get(Math.floorMod(i + turns, 4));
    }

    /** Rotate horizontal facing and axis properties. Other properties are unchanged. */
    static String rotateState(String state, int turns) {
        int open = state.indexOf('[');
        if (open < 0 || Math.floorMod(turns, 4) == 0) return state;
        var out = new StringBuilder(state.substring(0, open + 1));
        var pairs = state.substring(open + 1, state.length() - 1).split(",");
        for (int i = 0; i < pairs.length; i++) {
            int eq = pairs[i].indexOf('=');
            var key = pairs[i].substring(0, eq);
            var value = pairs[i].substring(eq + 1);
            if (key.equals("facing")) value = turn(value, turns);
            else if (key.equals("axis") && turns % 2 != 0 && !value.equals("y")) value = value.equals("x") ? "z" : "x";
            if (i > 0) out.append(',');
            out.append(key).append('=').append(value);
        }
        return out.append(']').toString();
    }

    /** Planned states by local position, for tests and fixture placement. */
    Map<Long, String> grid() {
        var map = new HashMap<Long, String>();
        for (var c : cells) map.put(((long) c.y() * depth + c.z()) * width + c.x(), c.state());
        return map;
    }
}
