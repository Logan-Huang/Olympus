package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Pure geometry for a remembered blast crater. Coordinates only, never a source of terrain data. */
final class CraterPlan {
    /** Horizontal margin around a home footprint, and the elevation band, that counts as where the crew lives. */
    static final int RADIUS = 32;
    static final int RISE = 16;
    /** Farthest a cell may be from its center. One blast reaches far less, several in one another count as one crater. */
    static final int SPREAD = 24;
    /** So close to a building a hole is an eyesore. It is never forgotten, and holes the crew dug itself are put back. */
    static final int YARD = 16;
    /** Ground that belongs to the building itself. A ravine or a cave mouth may begin right behind it. */
    static final int FRONT = 8;

    /** How the ground got lost: a witnessed explosion, a resident who took loose earth, or a hole found beside a building. */
    enum Kind {
        BLAST, DUG, FOUND;

        /** Saves from before there were kinds hold explosions only. */
        static Kind of(String saved) {
            for (var kind : values()) if (kind.name().equals(saved)) return kind;
            return BLAST;
        }
    }

    private CraterPlan() {}

    record Cell(int x, int y, int z) {
        Cell below() { return new Cell(x, y - 1, z); }
        Cell above() { return new Cell(x, y + 1, z); }
        boolean column(Cell other) { return x == other.x && z == other.z; }
    }

    record Area(int x, int y, int z, int width, int depth) {}

    /** A footprint plus a margin, within a band of elevation around its floor. */
    static boolean near(int x, int y, int z, Area home, int margin, int rise) {
        return x >= home.x() - margin && x < home.x() + home.width() + margin
                && z >= home.z() - margin && z < home.z() + home.depth() + margin
                && Math.abs(y - home.y()) <= rise;
    }

    /** Ground nobody mines: beside and under a building, and an open crater with two blocks round it. A tunnel deep below a
     * house does it no harm. Whoever stands in a crater sees rock and ore, but it is a wound to close and no way down. */
    static boolean homeGround(Cell at, Iterable<Area> buildings, Predicate<Cell> crater) {
        for (var home : buildings) if (near(at.x(), at.y(), at.z(), home, FRONT, RISE)) return true;
        for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++)
            if (crater.test(new Cell(at.x() + dx, at.y() + dy, at.z() + dz))) return true;
        return false;
    }

    static boolean within(int x, int y, int z, int px, int py, int pz, int margin, int rise) {
        return Math.abs(x - px) <= margin && Math.abs(z - pz) <= margin && Math.abs(y - py) <= rise;
    }

    /** No recorded loss directly above: this cell becomes the visible ground. */
    static boolean top(Cell cell, Set<Cell> recorded) { return !recorded.contains(cell.above()); }

    /** The surface a fully restored crater returns to: one above its highest recorded loss. */
    static int surface(Collection<Cell> recorded) {
        int top = Integer.MIN_VALUE;
        for (var cell : recorded) top = Math.max(top, cell.y());
        return top == Integer.MIN_VALUE ? 0 : top + 1;
    }

    record Layer(List<Cell> ready, List<Cell> overOpening) {}

    /** Bottom-up order. A cell is ready once nothing below it is still waiting and its footing is solid.
     * A pocket is a lower crater cell nobody could reach, so ordinary fill may bridge it.
     * Anything else below, such as a shaft, cave or flowing water nobody recorded, is an opening.
     * Never close an opening that the explosion did not create. */
    static Layer classify(Collection<Cell> pending, Set<Cell> pockets, Predicate<Cell> solidBelow) {
        var waiting = Set.copyOf(pending);
        var ready = new ArrayList<Cell>();
        var open = new ArrayList<Cell>();
        for (var cell : pending) {
            var below = cell.below();
            if (waiting.contains(below)) continue;
            if (pockets.contains(below) || solidBelow.test(cell)) ready.add(cell);
            else open.add(cell);
        }
        return new Layer(List.copyOf(ready), List.copyOf(open));
    }

    /** Lowest layer first, then the nearest to the worker's eyes. */
    static Comparator<Cell> order(double x, double y, double z) {
        return order(x, y, z, c -> false);
    }

    /** Within a layer, a cell under a wall, floor or overhang goes first. It can only be seen
     * sideways through its open neighbours, which filling them would close. */
    static Comparator<Cell> order(double x, double y, double z, Predicate<Cell> covered) {
        return Comparator.comparingInt(Cell::y).thenComparing(c -> !covered.test(c))
                .thenComparingDouble(c -> distanceSquared(c, x, y, z));
    }

    static double distanceSquared(Cell c, double x, double y, double z) {
        double dx = c.x() + .5 - x, dy = c.y() + .5 - y, dz = c.z() + .5 - z;
        return dx * dx + dy * dy + dz * dz;
    }

    /** Distance from an eye to the nearest point of a block, as vanilla reach measures it. */
    static double reach(double ex, double ey, double ez, Cell c) {
        double dx = Math.max(Math.max(c.x() - ex, 0), ex - (c.x() + 1));
        double dy = Math.max(Math.max(c.y() - ey, 0), ey - (c.y() + 1));
        double dz = Math.max(Math.max(c.z() - ez, 0), ez - (c.z() + 1));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Where a worker may stand to fill a target. Inside the bowl only on an open loss at or
     * above the target's layer. Elsewhere only on ground at about the original surface, so a
     * deliberate shaft or a lower bank never becomes a work stance that the filling could seal. */
    static boolean stance(Cell feet, Cell target, Set<Cell> pending, int surface) {
        if (feet.equals(target) || feet.above().equals(target) || feet.below().equals(target)) return false;
        if (pending.contains(feet)) return feet.y() >= target.y();
        return feet.y() >= surface - 1;
    }

    /** Stand right beside the column where possible: a deep, narrow cell is only seen from close by.
     * Then the shorter walk, with a mild preference for the rim. */
    static double cost(Cell feet, double x, double z, boolean inside, Cell target) {
        double walk = Math.hypot(feet.x() + .5 - x, feet.z() + .5 - z);
        double beside = Math.hypot(feet.x() - target.x(), feet.z() - target.z());
        return 3 * beside + .25 * walk + (inside ? .5 : 0) + .3 * Math.abs(feet.y() - target.y() - 1);
    }

    // A bounded, versioned save. Unknown fields and blocks are discarded rather than trusted.
    record SavedCell(int dx, int dy, int dz, String block) {}
    record SavedCrater(int x, int y, int z, long time, List<SavedCell> cells, String kind) {
        SavedCrater(int x, int y, int z, long time, List<SavedCell> cells) { this(x, y, z, time, cells, null); }
    }
    /** A cell that stays as it is: dug by a human for good, or given up for a while. */
    record SavedMark(int x, int y, int z, long time, boolean human) {}
    record Saved(int version, List<SavedCrater> craters, List<SavedMark> marks) {
        Saved(int version, List<SavedCrater> craters) { this(version, craters, List.of()); }
    }

    /** The newest marks, oldest first. A save from before there were any has none. */
    static List<SavedMark> marks(Saved saved, long now, int most) {
        if (saved == null || saved.marks() == null) return List.of();
        var good = saved.marks().stream().filter(m -> m != null && m.time() <= now && Math.abs((long) m.x()) <= 30_000_000
                && Math.abs((long) m.z()) <= 30_000_000 && Math.abs((long) m.y()) <= 2048).toList();
        return good.subList(Math.max(0, good.size() - most), good.size());
    }

    static List<SavedCrater> accept(Saved saved, long now, long lifetime, int craters, int cells) {
        if (saved == null || saved.version() != 1 || saved.craters() == null)
            throw new IllegalArgumentException("Unsupported crater memory");
        var kept = new ArrayList<SavedCrater>();
        for (var crater : saved.craters()) {
            if (kept.size() >= craters) break;
            if (crater == null || crater.cells() == null || crater.time() > now || now - crater.time() >= lifetime
                    || Math.abs((long) crater.x()) > 30_000_000 || Math.abs((long) crater.z()) > 30_000_000
                    || Math.abs((long) crater.y()) > 2048) continue;
            var good = new ArrayList<SavedCell>();
            for (var cell : crater.cells()) {
                if (good.size() >= cells) break;
                if (cell == null || Math.abs(cell.dx()) > SPREAD || Math.abs(cell.dy()) > SPREAD
                        || Math.abs(cell.dz()) > SPREAD || !CraterMaterials.natural(cell.block())
                        || good.stream().anyMatch(o -> o.dx() == cell.dx() && o.dy() == cell.dy() && o.dz() == cell.dz()))
                    continue;
                good.add(cell);
            }
            if (!good.isEmpty())
                kept.add(new SavedCrater(crater.x(), crater.y(), crater.z(), crater.time(), List.copyOf(good), crater.kind()));
        }
        return List.copyOf(kept);
    }
}
