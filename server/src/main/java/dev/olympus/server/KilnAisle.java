package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Whether the furnaces of a crew leave room for whoever works at them. The first line stands along the yard, with the path round the house in front. Behind it two
 * cells stay free, and a second line goes opposite, so that everybody between the two gets out at either end. In a world with ten minutes of life 25 furnaces
 * stood in three rows round one corner of the yard, partly on top of each other. Somebody with the last panes of the house in the pack worked between them, and the way out took 500 ticks.
 * In ten orders 218 moves from one furnace to the next within eight blocks took more than 80 ticks. Pure: the world is read through {@link Ground}, which knows what the crew has seen.
 */
final class KilnAisle {
    /** Cells that stay free behind the first line. */
    static final int FREE = 2;
    /** So many stand wherever there is room at all. A house on an island waits for no better place. */
    static final int FEW = 4;
    /** Blocks to the side from a furnace of the site to the next one. The line opposite is that far. */
    static final int NEXT = 4;
    /** Blocks round a new furnace whose furnaces are asked after, and round it whose ground is looked at, to the sides and up and down. */
    static final int NEAR = 5, REACH = 8, RISE = 4;
    /** Blocks that the way to a furnace may grow by. */
    private static final int DETOUR = 8;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private KilnAisle() {}

    private static int over(int least, int most, int at) { return Math.max(0, Math.max(least - at, at - most)); }

    /**
     * This cell stays free: behind the first line, or at the corner where two of them would meet.
     * @param yard the outermost columns of the path round the house: least x and z, greatest x and z
     */
    static boolean kept(int[] yard, int x, int z) {
        int dx = over(yard[0], yard[2], x), dz = over(yard[1], yard[3], z), out = Math.max(dx, dz);
        return out >= 1 && out <= 1 + FREE && dx + dz != 1;
    }

    /**
     * Whether one more furnace or table here takes the way out from somebody: from whoever sets it down, or from a place beside a furnace that stands already, where
     * somebody may work. Out is the path round the house, and the ground {@link #REACH} blocks from here. A furnace or a table is a wall, also a single one, and so is
     * ground that nobody has seen: at a lodge of the 26th the furnaces stood where the crew had not looked yet, and somebody shut themselves in between four of them.
     * Each of the 2,601 cells round here is looked up once at most, and the places among them are gone over four times.
     * @param furnaces those of the crew round here, @param others tables and chests round here, @param feet where the one stands who sets it down
     * @param sure for a furnace: it stays, so somebody has to know a way out afterwards. A table soon goes back into the pack, and only takes no known way away
     */
    static boolean closes(Ground ground, int[] yard, Collection<Cell> furnaces, Collection<Cell> others, Cell at, Cell feet, boolean sure) {
        var field = new Field(ground, at);
        for (var one : furnaces) field.wall(one);
        for (var one : others) field.wall(one);
        // On top of another one it takes nothing from anybody.
        if (field.walls[field.column(at)]) return false;
        List<Integer> path = new ArrayList<>(), out = new ArrayList<>();
        for (int i = 0; i < Field.CELLS; i++) {
            int x = field.x(i), z = field.z(i);
            boolean lane = x >= yard[0] && x <= yard[2] && z >= yard[1] && z <= yard[3] && (x == yard[0] || x == yard[2] || z == yard[1] || z == yard[3]);
            if (!lane && Math.max(Math.abs(x - at.x()), Math.abs(z - at.z())) < REACH || Double.isNaN(field.stand(i))) continue;
            out.add(i);
            if (lane) path.add(i);
        }
        int[] outBefore = field.steps(out), pathBefore = path.isEmpty() ? null : field.steps(path);
        field.wall(at);
        var left = field.steps(out);
        // The first few go wherever there is room, or a house on an island gets none.
        if (sure && furnaces.size() >= FEW && cost(field, left, feet) == NO) return true;
        return takes(field, outBefore, left, furnaces, at, feet) || pathBefore != null && takes(field, pathBefore, field.steps(path), furnaces, at, feet);
    }

    /** Somebody loses the way there, or a furnace the last place to work at it. */
    private static boolean takes(Field field, int[] before, int[] after, Collection<Cell> furnaces, Cell at, Cell feet) {
        if (longer(cost(field, before, feet), cost(field, after, feet))) return true;
        for (var one : furnaces) if (Math.max(Math.abs(one.x() - at.x()), Math.abs(one.z() - at.z())) <= NEAR) {
            boolean had = false, has = false;
            for (var side : SIDES) for (int dy = -1; dy <= 1; dy++) {
                var stance = one.offset(side[0], dy, side[1]);
                int was = cost(field, before, stance), is = cost(field, after, stance);
                had |= was != NO;
                has |= is != NO;
                if ((stance.x() != at.x() || stance.z() != at.z()) && longer(was, is)) return true;
            }
            if (had && !has) return true;
        }
        return false;
    }

    private static final int NO = -1;

    private static boolean longer(int before, int after) { return before != NO && (after == NO || after > before + DETOUR); }

    private static int cost(Field field, int[] steps, Cell feet) { return field.has(feet) ? steps[field.index(feet)] : NO; }

    /** The ground round a place, each cell of it looked up once. Nobody climbs over a furnace or a table: there will be one more on top. */
    private static final class Field {
        private static final int WIDE = 2 * REACH + 1, HIGH = 2 * RISE + 1, CELLS = WIDE * WIDE * HIGH;
        private final Ground ground;
        private final Cell min;
        private final double[] stands = new double[CELLS];
        private final boolean[] known = new boolean[CELLS];
        private final boolean[] walls = new boolean[WIDE * WIDE];

        Field(Ground ground, Cell middle) {
            this.ground = ground;
            min = middle.offset(-REACH, -RISE, -REACH);
        }

        boolean has(Cell c) { return inside(c.x() - min.x(), c.y() - min.y(), c.z() - min.z()); }
        private static boolean inside(int x, int y, int z) { return x >= 0 && x < WIDE && z >= 0 && z < WIDE && y >= 0 && y < HIGH; }
        int column(Cell c) { return (c.x() - min.x()) * WIDE + c.z() - min.z(); }
        int index(Cell c) { return column(c) * HIGH + c.y() - min.y(); }
        int x(int i) { return min.x() + i / HIGH / WIDE; }
        int z(int i) { return min.z() + i / HIGH % WIDE; }
        Cell cell(int i) { return new Cell(x(i), min.y() + i % HIGH, z(i)); }
        void wall(Cell at) { if (inside(at.x() - min.x(), 0, at.z() - min.z())) walls[column(at)] = true; }

        double stand(int i) {
            if (walls[i / HIGH]) return Double.NaN;
            if (!known[i]) {
                known[i] = true;
                stands[i] = ground.stand(cell(i));
            }
            return stands[i];
        }

        /** Steps from the nearest of these places to each of the others, by ways that one can walk both ways, or {@link #NO}. */
        int[] steps(List<Integer> from) {
            var steps = new int[CELLS];
            Arrays.fill(steps, NO);
            var queue = new int[CELLS];
            int end = 0;
            for (int i : from) if (!Double.isNaN(stand(i))) {
                steps[i] = 0;
                queue[end++] = i;
            }
            for (int next = 0; next < end; next++) {
                int i = queue[next], x = i / HIGH / WIDE, z = i / HIGH % WIDE, y = i % HIGH;
                double here = stand(i);
                for (var side : SIDES) for (int dy = 1; dy >= -1; dy--) {
                    if (!inside(x + side[0], y + dy, z + side[1])) continue;
                    int to = ((x + side[0]) * WIDE + z + side[1]) * HIGH + y + dy;
                    double there = stand(to);
                    if (Double.isNaN(there) || there - here < -1.01 || !SchematicRoute.canStep(ground, cell(i), here, cell(to), there)) continue;
                    if (steps[to] == NO) {
                        steps[to] = steps[i] + 1;
                        queue[end++] = to;
                    }
                    break;
                }
            }
            return steps;
        }
    }
}
