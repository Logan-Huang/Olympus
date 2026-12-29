package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The ground a body on a building site can walk to from where it stands, by steps of one block up and harmless falls.
 * A few places with a known wall on every side are a pocket: a hole, a trench, or a room somebody is about to close.
 * A place whose surroundings nobody has seen counts as open, so nothing is concluded from hidden terrain.
 * Pure: the world is read through {@link Ground}.
 */
final class SitePocket {
    /** Places that make up open ground. */
    static final int ROOM = 48;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * The places found, nearest first, and whether they lead out. Where that is only because nobody has seen the ground
     * beyond, {@code edge} is the last place on this side and {@code beyond} the column to look into. Of several it is the
     * highest, and the nearest of those. Otherwise both are null.
     */
    record Room(Set<Cell> cells, boolean open, Cell edge, Cell beyond) {
        Room(Set<Cell> cells, boolean open) { this(cells, open, null, null); }

        /** Whether a block in this cell touches the room: in it, over it or beside it, up to the rim of its walls. */
        boolean touches(Cell cell) {
            for (var at : cells) if (Math.abs(at.x() - cell.x()) + Math.abs(at.z() - cell.z()) <= 1
                    && cell.y() >= at.y() - 1 && cell.y() <= at.y() + 3) return true;
            return false;
        }

        /** Whether this cell lies over the room, as a floor over a hole. */
        boolean under(Cell cell) {
            for (var at : cells) if (at.x() == cell.x() && at.z() == cell.z() && cell.y() > at.y() + 1 && cell.y() <= at.y() + 8) return true;
            return false;
        }

        /** Whether the only way that may lead on starts at the bottom of a hole. A walk finds no way there by itself. */
        boolean sunken(int y) { return edge != null && edge.y() <= y - 2; }
    }

    private SitePocket() {}

    static Room room(Ground ground, Cell feet, double standing) { return room(ground, feet, standing, ROOM); }

    /** The same with another measure for open ground, for a whole house with one way out. */
    static Room room(Ground ground, Cell feet, double standing, int most) { return flood(ground, feet, standing, most, true); }

    /** A few places with deep falls or walls on every side, a porch roof for example, or nothing where there are more. */
    static Set<Cell> ledge(Ground ground, Cell feet, double standing, int most) {
        var room = flood(ground, feet, standing, most + 1, false);
        return room.open() ? Set.of() : room.cells();
    }

    private static Room flood(Ground ground, Cell feet, double standing, int most, boolean falls) {
        var found = new LinkedHashSet<Cell>();
        var queue = new ArrayDeque<Cell>();
        double start = ground.stand(feet);
        if (Double.isNaN(start)) start = standing;
        // No footing the rules understand, such as the edge of a stair. Nothing can be said about it.
        if (Double.isNaN(start)) return new Room(found, true);
        found.add(feet);
        queue.add(feet);
        boolean first = true;
        Cell edge = null, beyond = null;
        while (!queue.isEmpty()) {
            var at = queue.poll();
            double here = first ? start : ground.stand(at);
            first = false;
            for (var side : SIDES) {
                var column = at.offset(side[0], 0, side[1]);
                if (ground.rung(column) != null || ground.rung(at.offset(0, 1, 0)) != null) return new Room(found, true);
                Cell next = null;
                for (int dy = 1; dy >= -3 && next == null; dy--) {
                    var cell = column.offset(0, dy, 0);
                    double y = ground.stand(cell);
                    if (y - here >= -SchematicRoute.MAX_DROP && SchematicRoute.canStep(ground, at, here, cell, y)) next = cell;
                }
                if (next == null) {
                    if (!falls || !leads(ground, at, column)) continue;
                    if (!unseen(ground, column)) return new Room(found, true);
                    if (edge == null || at.y() > edge.y()) {
                        edge = at;
                        beyond = column;
                    }
                } else if (found.add(next)) {
                    if (found.size() >= most) return new Room(found, true);
                    queue.add(next);
                }
            }
        }
        return new Room(found, edge != null, edge, beyond);
    }

    /** No footing next door, but no wall either: a deeper fall, or cells nobody has seen. */
    private static boolean leads(Ground ground, Cell at, Cell column) {
        var low = column;
        var head = column.offset(0, 1, 0);
        var over = column.offset(0, 2, 0);
        boolean level = !wall(ground, low) && !wall(ground, head);
        boolean up = !wall(ground, head) && !wall(ground, over) && !wall(ground, at.offset(0, 2, 0));
        // A low wall that nobody can stand on, a fence for example, is still a wall.
        return level || up && !ground.known(head) || up && !ground.known(over);
    }

    /** Whether part of a column down to a hard fall has not been looked at yet. */
    private static boolean unseen(Ground ground, Cell column) {
        for (int dy = 1; dy >= -5; dy--) {
            var cell = column.offset(0, dy, 0);
            if (!ground.known(cell)) return true;
            if (dy < 1 && wall(ground, cell)) return false;
        }
        return false;
    }

    private static boolean wall(Ground ground, Cell cell) { return ground.known(cell) && !ground.clear(cell); }

    /** The same ground with one more full block in it. */
    static Ground with(Ground ground, Cell block) {
        return new Ground() {
            @Override public boolean known(Cell cell) { return cell.equals(block) || ground.known(cell); }
            @Override public boolean clear(Cell cell) { return !cell.equals(block) && ground.clear(cell); }
            @Override public SchematicRoute.Facing rung(Cell cell) { return cell.equals(block) ? null : ground.rung(cell); }
            @Override public boolean floor(Cell feet) { return feet.offset(0, -1, 0).equals(block) || ground.floor(feet); }
            @Override public boolean planted(Cell soil) { return !soil.equals(block) && !soil.offset(0, 1, 0).equals(block) && ground.planted(soil); }
            @Override public double stand(Cell feet) {
                if (feet.equals(block) || feet.offset(0, 1, 0).equals(block)) return Double.NaN;
                if (!feet.offset(0, -1, 0).equals(block)) {
                    double y = ground.stand(feet);
                    return y - feet.y() > 0.2 && feet.offset(0, 2, 0).equals(block) ? Double.NaN : y;
                }
                return ground.clear(feet) && ground.clear(feet.offset(0, 1, 0)) ? feet.y() : Double.NaN;
            }
        };
    }

    /**
     * Whether a full block in this cell takes the last way out from a body, or puts the lid on the hole it is already in.
     * Anything else beside somebody in a hole makes the hole smaller, and the climb no harder.
     */
    static boolean closes(Ground ground, Room before, Cell feet, double standing, Cell block) {
        if (!before.touches(block) && !before.under(block)) return false;
        var after = room(with(ground, block), feet, standing);
        if (after.open()) return false;
        return before.open() || block.x() == feet.x() && block.z() == feet.z() && block.y() > feet.y() + 1
                || lid(ground, before, block);
    }

    /**
     * Whether a full block in this cell takes the last way on foot from a body up on a house, and leaves a ledge of a few places with
     * walls and deep falls round it. Nothing shuts it in, but it stays up there and in the way.
     */
    static boolean perches(Ground ground, Cell feet, double standing, Cell block, int most) {
        if (Math.abs(block.x() - feet.x()) + Math.abs(block.z() - feet.z()) > most || block.y() < feet.y() - 3 || block.y() > feet.y() + 3) return false;
        return ledge(ground, feet, standing, most).isEmpty() && !ledge(with(ground, block), feet, standing, most).isEmpty();
    }

    /** The nearest place with more room than such a ledge once this block is in, or null. Of the first few that the block leaves out of reach. */
    static Cell off(Ground ground, Cell feet, double standing, Cell block, int most) {
        var later = with(ground, block);
        var left = ledge(later, feet, standing, most);
        int looks = 0;
        for (var at : flood(ground, feet, standing, ROOM, false).cells()) {
            if (left.contains(at) || Double.isNaN(later.stand(at))) continue;
            if (++looks > 6) return null;
            if (ledge(later, at, at.y(), most).isEmpty()) return at;
        }
        return null;
    }

    /** The last opening over a hole. While another one is left, the floor over the rest of it may go on. */
    private static boolean lid(Ground ground, Room hole, Cell block) {
        boolean over = false;
        for (var at : hole.cells()) {
            if (at.x() == block.x() && at.z() == block.z()) over |= block.y() > at.y() + 1;
            else {
                boolean clear = true;
                for (int y = at.y() + 1; y <= block.y() && clear; y++) clear = !wall(ground, new Cell(at.x(), y, at.z()));
                if (clear) return false;
            }
        }
        return over;
    }

    /** The same ground with this block taken away. */
    static Ground without(Ground ground, Cell block) {
        return new Ground() {
            @Override public boolean known(Cell cell) { return cell.equals(block) || ground.known(cell); }
            @Override public boolean clear(Cell cell) { return cell.equals(block) || ground.clear(cell); }
            @Override public SchematicRoute.Facing rung(Cell cell) { return cell.equals(block) ? null : ground.rung(cell); }
            @Override public boolean floor(Cell feet) { return !feet.offset(0, -1, 0).equals(block) && ground.floor(feet); }
            @Override public boolean planted(Cell soil) { return !soil.equals(block) && !soil.offset(0, 1, 0).equals(block) && ground.planted(soil); }
            @Override public double stand(Cell feet) {
                if (feet.offset(0, -1, 0).equals(block)) return Double.NaN;
                if (!feet.equals(block) && !feet.offset(0, 1, 0).equals(block)) return ground.stand(feet);
                return clear(feet) && clear(feet.offset(0, 1, 0)) && wall(ground, feet.offset(0, -1, 0)) ? feet.y() : Double.NaN;
            }
        };
    }

    /** Whether taking this block away takes the last way out from a body: it was the step up to the door. */
    static boolean strands(Ground ground, Room before, Cell feet, double standing, Cell block) {
        return before.open() && !room(without(ground, block), feet, standing).open();
    }

    /** Places in the widest hole. More of them are a hollow, where a crew comes and goes over its own columns. */
    static final int HOLE = 12;

    /** Whether a body that takes away the block under its own feet lands in a hole without a way out. */
    static boolean sinks(Ground ground, Room before, Cell under) {
        if (!before.open()) return false;
        var later = without(ground, under);
        var foot = under;
        while (Double.isNaN(later.stand(foot))) {
            // Further down nobody lands on purpose, and what is there has not been seen.
            if (under.y() - foot.y() >= 4) return false;
            foot = foot.offset(0, -1, 0);
        }
        var room = room(later, foot, later.stand(foot));
        return !room.open() && room.cells().size() <= HOLE;
    }

    /** The nearest place that stays open once this block is in, or null. For a body that has to step out first. */
    static Cell out(Ground ground, Room before, Cell feet, double standing, Cell block) {
        var later = with(ground, block);
        var shut = room(later, feet, standing);
        int looks = 0;
        for (var at : before.cells()) {
            if (shut.cells().contains(at) || at.equals(block) || at.offset(0, 1, 0).equals(block)) continue;
            if (Double.isNaN(later.stand(at)) || ++looks > 6) continue;
            if (room(later, at, at.y()).open()) return at;
        }
        return null;
    }
}
