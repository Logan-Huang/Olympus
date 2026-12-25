package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The ground before the doorways of a house that stands in a slope. A bank there shuts the house, for its owner and for the
 * crew that has just closed the walls from inside. Straight out of each doorway goes a stair, one block up for each block
 * outwards and open to the sky, until the ground is in reach of a step. Knows cells by their place from the corner of the
 * plan. Pure: the drawing and the ground come through {@link Drawing} and {@link View}.
 */
final class DoorSteps {
    /** Blocks outwards, and blocks a bank may stand over the floor. */
    static final int FAR = 5;
    /** Blocks between the walls beside a doorway, levels a front door lies on, and exits that are looked at. */
    private static final int WIDE = 3, LEVELS = 3, MOST = 32;

    /** What the finished house has in a cell. */
    interface Drawing {
        int width();
        int length();
        /** A block nobody walks through. Doors and gates are none. */
        boolean block(int x, int y, int z);
        /** A cell that the crew empties with the plot. */
        boolean air(int x, int y, int z);
        /** Whether something is drawn anywhere over this cell. */
        boolean covered(int x, int y, int z);
    }

    enum Is { OPEN, EARTH, UNSEEN, SHUT }

    /** The ground as the crew knows it. */
    interface View {
        Is at(Cell cell);
        /** Water or lava that somebody has seen. */
        boolean wet(Cell cell);
        /** Why nobody digs in this cell. */
        String why(Cell cell);
    }

    /** The first column outside, the way out, the feet of whoever comes, and whether there is room to jump from there. */
    record Exit(int x, int z, int dx, int dz, int feet, boolean jump) {}

    /**
     * @param cells   what has to go, the highest first. Those below the first are often still out of sight.
     * @param way     the cells that stay free, or none where there is nothing to dig
     * @param refused why this doorway gets no steps, or null
     * @param unseen  somebody has to see the ground first
     */
    record Stair(List<Cell> cells, Set<Cell> way, String refused, boolean unseen) {
        private static Stair refused(String why) { return new Stair(List.of(), Set.of(), why, false); }
    }

    private DoorSteps() {}

    /** Whether this column lies in the way out of one of these doorways, three wide, up to where a crew looks for earth. Nobody digs a pit there. */
    static boolean lane(List<Exit> exits, int x, int z) {
        for (var exit : exits) {
            int dx = x - exit.x(), dz = z - exit.z(), ahead = dx * exit.dx() + dz * exit.dz(), aside = dx * exit.dz() - dz * exit.dx();
            if (ahead >= 0 && ahead <= EarthLoad.FARTHEST && Math.abs(aside) <= 1) return true;
        }
        return false;
    }

    /** The drawing of a plan, for its lower levels and what lies over them. */
    static Drawing of(SchematicPlan plan) {
        int w = plan.width(), l = plan.length(), layer = w * l;
        var blocks = new java.util.BitSet();
        int[] top = new int[layer];
        java.util.Arrays.fill(top, -1);
        for (var t : plan.targets) {
            top[t.z() * w + t.x()] = Math.max(top[t.z() * w + t.x()], t.y());
            var state = plan.state(t);
            if (t.y() <= LEVELS + 3 && !(state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock)
                    && !(state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock)
                    && !state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).isEmpty())
                blocks.set((t.y() * l + t.z()) * w + t.x());
        }
        return new Drawing() {
            @Override public int width() { return w; }
            @Override public int length() { return l; }
            @Override public boolean block(int x, int y, int z) { return y >= 0 && y < plan.height() && blocks.get((y * l + z) * w + x); }
            @Override public boolean air(int x, int y, int z) {
                if (y < 0 || y >= plan.height()) return false;
                short e = plan.model.cells()[(y * l + z) * w + x];
                return e >= 0 && plan.entries[e].mode() == SchematicPlan.Mode.AIR;
            }
            @Override public boolean covered(int x, int y, int z) { return top[z * w + x] > y; }
        };
    }

    /** Where one leaves the house on its lower levels. Goes over the drawing once: six looks at each cell of three layers. */
    static List<Exit> exits(Drawing house) {
        var found = new LinkedHashMap<List<Integer>, Exit>();
        for (int y = 1; y <= LEVELS; y++) for (int z = 0; z < house.length(); z++) for (int x = 0; x < house.width(); x++) {
            if (!stands(house, x, y, z)) continue;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int inX = x - d[0], inZ = z - d[1];
                if (!inside(house, inX, inZ) || !stands(house, inX, y, inZ) || !house.covered(inX, y + 1, inZ) || !narrow(house, x, y, z, d[1], d[0])) continue;
                var exit = leave(house, x, y, z, d[0], d[1]);
                if (exit != null && found.size() < MOST) found.putIfAbsent(List.of(exit.x, exit.z, exit.dx, exit.dz), exit);
            }
        }
        return List.copyOf(found.values());
    }

    private static boolean inside(Drawing house, int x, int z) { return x >= 0 && z >= 0 && x < house.width() && z < house.length(); }

    private static boolean stands(Drawing house, int x, int y, int z) {
        return !house.block(x, y, z) && !house.block(x, y + 1, z) && house.block(x, y - 1, z);
    }

    /** Walls on both sides, at most three blocks apart. */
    private static boolean narrow(Drawing house, int x, int y, int z, int sx, int sz) {
        int wide = 1;
        for (int sign = -1; sign <= 1; sign += 2) for (int k = 1; ; k++) {
            int ax = x + sign * k * sx, az = z + sign * k * sz;
            if (!inside(house, ax, az)) return false;
            if (house.block(ax, y, az) && house.block(ax, y + 1, az)) break;
            if (++wide > WIDE) return false;
        }
        return true;
    }

    /** Straight on over what else is drawn there, a porch or a garden, to the first column of bare ground. */
    private static Exit leave(Drawing house, int x, int y, int z, int dx, int dz) {
        int feet = y;
        boolean jump = !house.block(x, y + 2, z);
        while (true) {
            x += dx;
            z += dz;
            if (!inside(house, x, z)) return new Exit(x, z, dx, dz, feet, jump);
            if (house.block(x, feet + 1, z)) return null;
            if (house.block(x, feet, z)) {
                if (!jump || house.block(x, feet + 2, z)) return null;
                feet++;
            } else {
                while (feet > 0 && !house.block(x, feet - 1, z) && house.air(x, feet - 1, z)) feet--;
                boolean floor = feet == 0 || house.block(x, feet - 1, z);
                if (!floor || !house.air(x, feet, z) && feet == 0) return new Exit(x, z, dx, dz, feet, jump);
            }
            jump = !house.block(x, feet + 2, z);
        }
    }

    /**
     * What has to go before one exit. At most eleven columns with eight cells each, and seven looks for water at each cell
     * to dig.
     *
     * @param dug the way from an earlier look, some of it dug by now
     */
    static Stair stair(Exit exit, View ground, Set<Cell> dug) {
        var cells = new ArrayList<Cell>();
        var way = new LinkedHashSet<Cell>();
        int feet = exit.feet, roof = exit.feet + FAR;
        boolean jump = exit.jump;
        for (int out = 0; ; out++) {
            int x = exit.x + out * exit.dx, z = exit.z + out * exit.dz, low = jump ? feet + 1 : feet, top = low - 1;
            boolean unseen = false, ours = dug.contains(new Cell(x, low, z));
            for (int y = low; y <= roof + 1; y++) {
                var is = ground.at(new Cell(x, y, z));
                // What has just come to light under a block that is gone still stands there until somebody has looked.
                if (is == Is.EARTH || ours && is == Is.UNSEEN && y <= low + 2) top = y;
                unseen |= is == Is.UNSEEN && y <= low + 1;
            }
            // What nobody digs is in the way only where a body goes or jumps, and under what has to come down.
            for (int y = low; y <= Math.max(top, top < low ? low + 1 : low + 2); y++) {
                var cell = new Cell(x, y, z);
                if (ground.at(cell) == Is.SHUT) return Stair.refused(ground.why(cell));
            }
            if (top < low && !ours) {
                feet = low;
                while (feet > low - 3 && ground.at(new Cell(x, feet - 1, z)) == Is.OPEN) feet--;
                if (unseen || leads(exit, ground, x, feet, z)) return new Stair(sorted(cells), way, null, unseen);
            } else feet = low;
            if (top >= roof) return Stair.refused("the bank is more than " + FAR + " blocks high");
            if (out >= FAR) return Stair.refused("the bank goes on for more than " + FAR + " blocks");
            for (int y = top; y >= low; y--) {
                var cell = new Cell(x, y, z);
                if (ground.at(cell) == Is.OPEN) continue;
                for (int[] n : new int[][]{{0, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}})
                    if (ground.wet(cell.offset(n[0], n[1], n[2]))) return Stair.refused("water or lava beside it");
                cells.add(cell);
            }
            if (top >= low || ours) for (int y = low; y <= low + 2; y++) way.add(new Cell(x, y, z));
            jump = true;
        }
    }

    /** Whether one gets on from here, outwards or to a side, with one step up at most. What nobody has seen counts as open. */
    private static boolean leads(Exit exit, View ground, int x, int feet, int z) {
        for (int[] d : new int[][]{{exit.dx, exit.dz}, {exit.dz, exit.dx}, {-exit.dz, -exit.dx}}) {
            boolean free = true;
            for (int y = feet + 1; y <= feet + 2 && free; y++) {
                var is = ground.at(new Cell(x + d[0], y, z + d[1]));
                free = is == Is.OPEN || is == Is.UNSEEN;
            }
            if (free) return true;
        }
        return false;
    }

    /** A doorway that stays behind its bank, and why. */
    record Shut(Exit exit, String why) {}

    /**
     * Which exits would get no steps on ground of these heights, for a house that is not begun yet. With as many of them as
     * there are exits nobody would get in. Two columns to a side at most and eleven outwards for each exit.
     *
     * @param feet where one stands in a column as the map has it, or one of its marks for water and for ground nobody knows
     * @param y    height of the lowest layer of the house on that map
     */
    static List<Shut> shut(List<Exit> exits, DistrictLayout.Chart feet, int x, int y, int z) {
        var ground = new View() {
            private int height(Cell cell) { return feet.feet(x + cell.x(), z + cell.z()); }
            @Override public Is at(Cell cell) {
                int high = height(cell);
                return high == DistrictLayout.UNKNOWN || high == DistrictLayout.HAZARD ? Is.UNSEEN : high != DistrictLayout.WATER && y + cell.y() < high ? Is.EARTH : Is.OPEN;
            }
            @Override public boolean wet(Cell cell) { return height(cell) == DistrictLayout.WATER; }
            @Override public String why(Cell cell) { return ""; }
        };
        var found = new ArrayList<Shut>();
        for (var exit : exits) {
            var stair = stair(exit, ground, Set.of());
            if (stair.refused() != null) found.add(new Shut(exit, stair.refused()));
        }
        return found;
    }

    /** What to say about them, side by side, or an empty text. */
    static String told(List<Shut> shut) {
        var sides = new java.util.TreeMap<String, String>();
        for (var door : shut) sides.putIfAbsent(door.exit.dx > 0 ? "east" : door.exit.dx < 0 ? "west" : door.exit.dz > 0 ? "south" : "north", door.why);
        var text = new StringBuilder();
        sides.forEach((side, why) -> text.append(text.isEmpty() ? "" : " ").append("The door on the ").append(side)
                .append(" side lies behind earth, and the crew digs no steps there: ").append(why).append("."));
        return text.toString();
    }

    private static List<Cell> sorted(List<Cell> found) {
        found.sort(java.util.Comparator.comparingInt(Cell::y).reversed());
        return found;
    }
}
