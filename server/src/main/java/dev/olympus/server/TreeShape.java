package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides which logs a worker sees belong to the tree it is cutting. Trunks bend and fork at any
 * height, so ownership follows connected wood instead of one column. Wood that stands on its own
 * foot, is joined to carpentry or runs low and sideways without foliage is somebody else's.
 * Game types stay out of here so that the rules have plain unit tests.
 */
final class TreeShape {
    record Cell(int x, int y, int z) {
        Cell offset(int dx, int dy, int dz) { return new Cell(x + dx, y + dy, z + dz); }
        Cell below() { return offset(0, -1, 0); }
        Cell above() { return offset(0, 1, 0); }
    }

    /** What the worker makes of one cell from where it stands. Never a guess: an occluded cell is HIDDEN. */
    enum Look { HIDDEN, OPEN, LOG, BEAM, JOINED, SOLID }

    interface View {
        Look at(Cell cell);

        /** The cell itself is out of sight, but the ground beside it is in plain view at the same level. */
        boolean ground(Cell cell);

        /** How many of the nine cells on top of this log visibly hold a natural leaf. */
        int crowned(Cell cell);

        /** How many of the four cells level with this log and beside it visibly hold a natural leaf. */
        int wrapped(Cell cell);
    }

    /** The widest natural limbs end six blocks from their trunk. */
    static final int SPREAD = 7;
    static final int HEIGHT = 34;
    /** A giant trunk of four columns has about 130 logs. */
    static final int LIMIT = 160;
    private static final int LOW = 3;
    private static final int COLUMN = 12;

    private enum Hold { OURS, HANGING, STANDING, HIDDEN }

    private final Cell root;
    private final boolean thick;
    private final boolean limbs;
    private final Set<Cell> cut = new HashSet<>();
    private final Set<Cell> standing = new LinkedHashSet<>();
    private final LinkedHashSet<Cell> frontier = new LinkedHashSet<>();
    private final Set<Cell> doubt = new LinkedHashSet<>();
    private final Set<Cell> closed = new HashSet<>();
    private final Set<Cell> foreign = new HashSet<>();
    private final Set<Cell> feet = new HashSet<>();

    /**
     * @param thick the species also grows trunks of two by two columns
     * @param limbs the species also grows sideways logs. In any other a sideways log is somebody's beam
     */
    TreeShape(Cell root, boolean thick, boolean limbs) {
        this.root = root;
        this.thick = thick;
        this.limbs = limbs;
        feet.add(root.offset(0, -root.y, 0));
        beside(root);
    }

    Set<Cell> standing() { return standing; }

    /** Known from an earlier look or an earlier shift. */
    void recall(Collection<Cell> earlierCuts, Collection<Cell> earlierSightings) {
        for (var cell : earlierCuts) cut(cell);
        for (var cell : earlierSightings) if (!cut.contains(cell) && standing.add(cell)) beside(cell);
        // The columns of a giant trunk show at its foot. Two rounds, because the far corner needs one between.
        for (int round = 0; round < 2; round++) for (var known : List.of(cut, standing))
            for (var cell : known) if (cell.y <= root.y + 1) fourth(cell);
    }

    void cut(Cell cell) {
        standing.remove(cell);
        if (cut.add(cell)) beside(cell);
    }

    /** No longer there. Somebody else took it. */
    void gone(Cell cell) {
        standing.remove(cell);
        closed.add(cell);
    }

    /** The view has changed. Whatever was hidden deserves another look. */
    void lookAgain() {
        frontier.addAll(doubt);
        doubt.clear();
    }

    /** Something beside known wood, at or above the foot, was hidden at every look so far. */
    boolean unsettled() {
        return doubt.stream().anyMatch(cell -> cell.y >= root.y);
    }

    private boolean known(Cell cell) { return cut.contains(cell) || standing.contains(cell); }

    private void beside(Cell cell) {
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var next = cell.offset(dx, dy, dz);
            if (!known(next) && !closed.contains(next)) frontier.add(next);
        }
    }

    /** Study at most {@code budget} cells beside known wood. True once every cell in view is settled. */
    boolean look(View view, int budget) {
        while (budget-- > 0 && !frontier.isEmpty()) {
            var next = frontier.removeFirst();
            if (known(next) || closed.contains(next)) continue;
            if (cut.size() + standing.size() >= LIMIT) {
                frontier.clear();
                break;
            }
            switch (judge(next, view)) {
                case OURS -> {
                    standing.add(next);
                    doubt.remove(next);
                    beside(next);
                }
                case HIDDEN -> doubt.add(next);
                default -> closed.add(next);
            }
        }
        if (!frontier.isEmpty()) return false;
        if (!foreign.isEmpty()) disown();
        return true;
    }

    private Hold judge(Cell next, View view) {
        if (Math.abs(next.x - root.x) > SPREAD || Math.abs(next.z - root.z) > SPREAD
                || next.y > root.y + HEIGHT) return Hold.STANDING;
        boolean trunk = next.x == root.x && next.z == root.z;
        boolean foot = trunk || feet.contains(new Cell(next.x, 0, next.z));
        // A hillside or low canopy can hide the foot until an upper log comes down.
        // Follow only the newly exposed, connected column.
        boolean belowRoot = next.y < root.y;
        if (belowRoot && !foot) return Hold.STANDING;
        if (belowRoot && (trunk ? !cut.contains(next.above()) : !known(next.above()))) return Hold.HIDDEN;
        var look = view.at(next);
        if (look == Look.HIDDEN) return Hold.HIDDEN;
        if (look == Look.OPEN || look == Look.SOLID) return Hold.STANDING;
        if (belowRoot) return look == Look.LOG ? Hold.OURS : Hold.STANDING;
        if (look == Look.BEAM && !limbs) return Hold.STANDING;
        if (trunk) return Hold.OURS;
        if (look == Look.JOINED) return Hold.STANDING;
        var hold = foot ? Hold.OURS : hold(next, view);
        if (hold == Hold.HIDDEN) return Hold.HIDDEN;
        if (hold == Hold.STANDING) {
            if (look == Look.LOG && (fourth(next) || leans(next, view))) return Hold.OURS;
            // The far corner of a giant trunk. It counts once one of the columns between is ours.
            if (look == Look.LOG && corner(next)) return Hold.HIDDEN;
            if (look == Look.LOG) foreign.add(next);
            return Hold.STANDING;
        }
        // Upright wood on top of our own is ours at any height.
        if (hold == Hold.OURS && look == Look.LOG) return Hold.OURS;
        // Giant oaks also drop short columns from the crown beside their trunk. The end hangs free under our own wood.
        if (thick && hold == Hold.HANGING && look == Look.LOG && known(next.above())) return Hold.OURS;
        return next.y < root.y + LOW ? low(next, look, view) : Hold.OURS;
    }

    /**
     * An ornamental beam or bracket also hangs in the air beside a trunk, under the same leaves.
     * But a real low limb leads away from the trunk and climbs, or an upright fork ends in its own foliage.
     */
    private Hold low(Cell start, Look look, View view) {
        var open = new ArrayDeque<Cell>(List.of(start));
        var been = new HashSet<Cell>(open);
        boolean unseen = false;
        while (!open.isEmpty() && been.size() < 120) {
            var cell = open.removeFirst();
            // A stub that never climbs sits in the middle of its own leaves, not underneath them.
            if (view.crowned(cell) >= 5 && (look == Look.LOG || view.wrapped(cell) >= 2)) return Hold.OURS;
            // Whatever runs right underneath a sideways limb is not that limb, though they touch.
            int climb = view.at(cell.above()) == Look.BEAM ? 0 : 1;
            // An upright log only ever goes on upward. A sideways one may run level for a while.
            for (int dy = look == Look.LOG ? 1 : 0; dy <= climb; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var next = cell.offset(dx, dy, dz);
                boolean stacked = dx == 0 && dz == 0;
                // Wood already on record hangs on to the tree by itself. It does not need this log.
                if (known(next) || foreign.contains(next) || !stacked && besideTrunk(next) || Math.abs(next.x - root.x) > SPREAD
                        || Math.abs(next.z - root.z) > SPREAD || !been.add(next)) continue;
                var there = view.at(next);
                unseen |= there == Look.HIDDEN;
                // Limbs turn upright on their last sideways log. Two sideways logs on top of each other are a frame.
                if (there != Look.LOG && (there != Look.BEAM || stacked)) continue;
                if (next.y >= root.y + LOW) return Hold.OURS;
                open.addLast(next);
            }
        }
        return unseen ? Hold.HIDDEN : Hold.STANDING;
    }

    /** Wood this close belongs to the trunk or to another limb, so it says nothing about where this one leads. */
    private boolean besideTrunk(Cell cell) {
        for (var foot : feet) if (Math.abs(foot.x - cell.x) <= 1 && Math.abs(foot.z - cell.z) <= 1) return true;
        return false;
    }

    /** An adjacent standing tree may share leaves or even touch this one. Look down the
     * column for the gap under a real limb, never across a block that hides it. */
    private Hold hold(Cell next, View view) {
        for (int i = 1; i <= COLUMN; i++) {
            var cell = next.offset(0, -i, 0);
            if (foreign.contains(cell)) return Hold.STANDING;
            if (known(cell)) return Hold.OURS;
            switch (view.at(cell)) {
                case OPEN -> { return Hold.HANGING; }
                case HIDDEN -> { return view.ground(cell) ? Hold.STANDING : Hold.HIDDEN; }
                // It may turn out to be our own limb once its other end is settled.
                case BEAM -> { return Hold.HIDDEN; }
                case SOLID, JOINED -> { return Hold.STANDING; }
                case LOG -> { }
            }
        }
        return Hold.STANDING;
    }

    /** One of the four columns under a giant tree. */
    private boolean fourth(Cell next) {
        if (!thick) return false;
        boolean beside = false;
        int minX = next.x, maxX = next.x, minZ = next.z, maxZ = next.z;
        for (var foot : feet) {
            beside |= Math.abs(foot.x - next.x) + Math.abs(foot.z - next.z) == 1;
            minX = Math.min(minX, foot.x);
            maxX = Math.max(maxX, foot.x);
            minZ = Math.min(minZ, foot.z);
            maxZ = Math.max(maxZ, foot.z);
        }
        if (!beside || maxX - minX > 1 || maxZ - minZ > 1) return false;
        feet.add(new Cell(next.x, 0, next.z));
        return true;
    }

    private boolean corner(Cell next) {
        if (!thick || feet.size() != 1) return false;
        return Math.abs(root.x - next.x) == 1 && Math.abs(root.z - next.z) == 1;
    }

    /** On a slope the first bend of a trunk can rest on the bank beside its foot. */
    private boolean leans(Cell next, View view) {
        if (next.y > root.y + LOW) return false;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var under = next.offset(dx, -1, dz);
            if (under.x == root.x && under.z == root.z && known(under) && !known(under.above())
                    && view.at(under.above()) == Look.OPEN) return true;
        }
        return false;
    }

    /** Give wood back that is closer to another tree's trunk than to our own. */
    private void disown() {
        var owner = new HashMap<Cell, Boolean>();
        var queue = new ArrayDeque<Cell>();
        for (var cell : cut) if (owner.put(cell, true) == null) queue.add(cell);
        for (var cell : standing) if (feet.contains(new Cell(cell.x, 0, cell.z)) && owner.put(cell, true) == null) queue.add(cell);
        for (var cell : foreign) if (owner.putIfAbsent(cell, false) == null) queue.add(cell);
        while (!queue.isEmpty()) {
            var cell = queue.removeFirst();
            boolean ours = owner.get(cell);
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var next = cell.offset(dx, dy, dz);
                if (standing.contains(next) && owner.putIfAbsent(next, ours) == null) queue.add(next);
            }
        }
        standing.removeIf(cell -> {
            if (owner.getOrDefault(cell, true)) return false;
            closed.add(cell);
            return true;
        });
    }

    /** @param sure the wood under it is accounted for: it stands on something, or it really hangs in the air */
    record Foot(Cell cell, boolean sure) {}

    /**
     * From any log of a tree, find the one its trunk stands on: straight down first, then along
     * whatever wood leads lower. A hanging remnant has no foot, so its lowest log is returned.
     */
    static Foot foot(Cell start, boolean limbs, View view, int budget) {
        var open = new ArrayDeque<Cell>(List.of(start));
        var been = new HashSet<Cell>(open);
        Map<Cell, Look> looks = new HashMap<>();
        var lowest = start;
        boolean hidden = false;
        while (!open.isEmpty() && looks.size() < budget) {
            var cell = open.removeLast();
            var below = cell.below();
            var under = looks.computeIfAbsent(below, view::at);
            while (under == Look.LOG && looks.size() < budget) {
                been.add(below);
                cell = below;
                below = cell.below();
                under = looks.computeIfAbsent(below, view::at);
            }
            if (cell.y < lowest.y) lowest = cell;
            if (under == Look.SOLID || under == Look.HIDDEN && view.ground(below)) return new Foot(cell, true);
            // Lower neighbours go on top of the pile.
            for (int dy = 0; dy >= -1; dy--) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var next = cell.offset(dx, dy, dz);
                if (Math.abs(next.x - start.x) > SPREAD || Math.abs(next.z - start.z) > SPREAD || !been.add(next)) continue;
                var look = looks.computeIfAbsent(next, view::at);
                // Wood always hides what is level with it on the far side. A gap below shows it holds nothing up.
                hidden |= look == Look.HIDDEN && (dy < 0 || !gapUnder(next, view, looks));
                if (look == Look.LOG || limbs && look == Look.BEAM) open.addLast(next);
            }
        }
        return new Foot(lowest, !hidden && open.isEmpty());
    }

    private static boolean gapUnder(Cell cell, View view, Map<Cell, Look> looks) {
        for (int i = 1; i <= COLUMN; i++) {
            var look = looks.computeIfAbsent(cell.offset(0, -i, 0), view::at);
            if (look != Look.HIDDEN) return look == Look.OPEN;
        }
        return false;
    }
}
