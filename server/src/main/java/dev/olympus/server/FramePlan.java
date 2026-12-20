package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure planning for an End portal ring that the worker has seen: twelve frames around a 3x3 opening at one
 * height. Chooses as few stances as possible from seen standing cells so that every empty frame is in
 * reach. Never plans a stance over the opening, where vanilla keeps a lava pool.
 */
final class FramePlan {
    /** Interaction reach the planner allows from the eyes, under vanilla's 4.5. */
    static final double REACH = 4.2;
    static final double EYE = 1.62;
    /** Frames are 13/16 tall. */
    static final double TOP = 0.8125;

    record Frame(int x, int y, int z, boolean eye) {}
    record Cell(int x, int y, int z) {}
    record Stance(Cell feet, List<Frame> frames) {}

    /** A complete ring: its opening's center and the frames in it. */
    record Ring(int cx, int y, int cz, List<Frame> frames) {
        int filled() { return (int) frames.stream().filter(Frame::eye).count(); }
        List<Frame> empty() { return frames.stream().filter(f -> !f.eye()).toList(); }
        boolean inside(int x, int z) { return Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1; }
    }

    private FramePlan() {}

    /** The twelve frame cells around an opening centered at (cx, cz). */
    /**
     * Ring centers consistent with every seen frame: each frame fills one of the twelve slots around its center.
     * A center is dropped when any of its slots was seen open, since a frame block would have stopped the ray.
     */
    static java.util.Set<Cell> centers(java.util.Collection<Cell> frames, java.util.Set<Cell> clear) {
        java.util.Set<Cell> out = null;
        var offsets = slots(0, 0, 0);
        for (var frame : frames) {
            var mine = new java.util.HashSet<Cell>();
            for (var slot : offsets) mine.add(new Cell(frame.x() - slot.x(), frame.y(), frame.z() - slot.z()));
            if (out == null) out = mine;
            else out.retainAll(mine);
        }
        if (out == null) return java.util.Set.of();
        out.removeIf(center -> {
            for (var slot : offsets) if (clear.contains(new Cell(center.x() + slot.x(), center.y(), center.z() + slot.z()))) return true;
            return false;
        });
        return out;
    }

    static List<Cell> slots(int cx, int y, int cz) {
        var cells = new ArrayList<Cell>(12);
        for (int i = -1; i <= 1; i++) {
            cells.add(new Cell(cx + i, y, cz - 2));
            cells.add(new Cell(cx + i, y, cz + 2));
            cells.add(new Cell(cx - 2, y, cz + i));
            cells.add(new Cell(cx + 2, y, cz + i));
        }
        return cells;
    }

    /** The ring the seen frames form, or null until all twelve are seen at one height. */
    static Ring ring(Collection<Frame> seen) {
        if (seen.size() < 12) return null;
        for (var frame : seen) {
            // Each frame is the middle or a corner-adjacent piece of one side; try the centers it implies.
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) != 2 && Math.abs(dz) != 2 || Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                int cx = frame.x() - dx, cz = frame.z() - dz;
                var found = new ArrayList<Frame>(12);
                for (var slot : slots(cx, frame.y(), cz)) {
                    for (var other : seen)
                        if (other.x() == slot.x() && other.y() == slot.y() && other.z() == slot.z()) {
                            found.add(other);
                            break;
                        }
                }
                if (found.size() == 12) return new Ring(cx, frame.y(), cz, List.copyOf(found));
            }
        }
        return null;
    }

    /** Squared distance from a stance's eyes to the nearest point of a frame. */
    static double reach(Cell feet, Frame frame) {
        double ex = feet.x() + 0.5, ey = feet.y() + EYE, ez = feet.z() + 0.5;
        double nx = clamp(ex, frame.x(), frame.x() + 1);
        double ny = clamp(ey, frame.y(), frame.y() + TOP);
        double nz = clamp(ez, frame.z(), frame.z() + 1);
        return (ex - nx) * (ex - nx) + (ey - ny) * (ey - ny) + (ez - nz) * (ez - nz);
    }

    /**
     * Greedy cover of the empty frames from seen standing cells (feet cells), never over the opening. A frame
     * top is a valid floor. Returns null if some empty frame has no stance in reach.
     */
    static List<Stance> stances(Ring ring, Collection<Cell> standable, Cell from) {
        var remaining = new ArrayList<>(ring.empty());
        var choices = new ArrayList<Cell>();
        for (var cell : standable) {
            // Above the opening is the lit portal or, before lighting, a drop into lava.
            if (ring.inside(cell.x(), cell.z()) || cell.y() < ring.y() - 3 || cell.y() > ring.y() + 3) continue;
            choices.add(cell);
        }
        var plan = new ArrayList<Stance>();
        Set<Cell> used = new HashSet<>();
        Cell at = from;
        while (!remaining.isEmpty()) {
            Stance best = null;
            double bestCost = Double.MAX_VALUE;
            for (var cell : choices) {
                if (used.contains(cell)) continue;
                var covers = remaining.stream().filter(f -> reach(cell, f) <= REACH * REACH).toList();
                if (covers.isEmpty()) continue;
                double travel = at == null ? 0 : Math.abs(cell.x() - at.x()) + Math.abs(cell.y() - at.y()) + Math.abs(cell.z() - at.z());
                double cost = -covers.size() * 100 + travel;
                if (best == null || cost < bestCost) {
                    best = new Stance(cell, covers);
                    bestCost = cost;
                }
            }
            if (best == null) return null;
            plan.add(best);
            used.add(best.feet());
            remaining.removeAll(best.frames());
            at = best.feet();
        }
        return List.copyOf(plan);
    }

    private static double clamp(double value, double min, double max) { return Math.max(min, Math.min(max, value)); }
}
