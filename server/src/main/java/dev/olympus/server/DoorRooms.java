package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The rooms of a finished drawing and the doors between them. A walk opens no door, so whoever has work behind a shut one
 * asks here which door to open first. Every door counts as a wall between its two sides, and the yard is one big room.
 * Goes over the cells of the rooms once, when it is made. Pure: the drawing is read through {@link Ground}.
 */
final class DoorRooms {
    /** The foot of a door and the direction one walks through it. */
    record Door(Cell foot, int dx, int dz) {}

    /** Through this door, from the one cell beside it to the other. */
    record Way(Cell door, Cell from, Cell to) {}

    static final int YARD = 0;
    /** Cells one look goes over at most. What is larger counts as the yard, and no door is opened for it. */
    private static final int NOWHERE = -1, CELLS = 8192, HIGH = 12;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** One side of a door: the cell one stands in there and its room. */
    private record Side(Cell feet, int room) {}

    private record Link(Cell foot, Side behind, Side ahead) {}

    private final Ground drawing;
    private final Predicate<Cell> within;
    private final List<Set<Cell>> rooms = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private int left = CELLS;

    /** @param within the cells of the drawing. Whoever steps out of them is in the yard */
    DoorRooms(Ground drawing, List<Door> doors, Predicate<Cell> within) {
        this.drawing = drawing;
        this.within = within;
        rooms.add(Set.of());
        for (var door : doors) links.add(new Link(door.foot(), side(door.foot().offset(-door.dx(), 0, -door.dz())),
                side(door.foot().offset(door.dx(), 0, door.dz()))));
    }

    /** Whether somebody who stands here is in the way of those who go through a door: in the opening, right before it, or one cell further. */
    boolean doorstep(Cell feet) {
        for (var link : links) if (feet.equals(link.foot)) return true;
        for (var link : links) for (var side : new Side[]{link.behind, link.ahead}) {
            int dx = side.feet.x() - link.foot.x(), dz = side.feet.z() - link.foot.z();
            for (int far = 0; far <= 1; far++) if (feet.x() == side.feet.x() + far * dx && feet.z() == side.feet.z() + far * dz
                    && Math.abs(feet.y() - side.feet.y()) <= 1) return true;
        }
        return false;
    }

    /** The room beside a door, a new one if need be. One step up to the door is usual. */
    private Side side(Cell beside) {
        if (!within.test(beside)) return new Side(beside, YARD);
        // On a carpet or a slab the drawing has the footing one higher, and one still stands in this cell.
        for (int dy : new int[]{0, 1, -1}) {
            var start = beside.offset(0, dy, 0);
            if (Double.isNaN(drawing.stand(start))) continue;
            var feet = dy < 0 ? start : beside;
            int known = at(start);
            if (known != NOWHERE) return new Side(feet, known);
            var cells = new HashSet<Cell>();
            if (flood(start, cells)) return new Side(feet, YARD);
            rooms.add(cells);
            return new Side(feet, rooms.size() - 1);
        }
        return new Side(beside, NOWHERE);
    }

    /** Fills the cells one can walk to and back from, or says that they lead out into the yard. */
    private boolean flood(Cell start, Set<Cell> cells) {
        var queue = new ArrayDeque<Cell>();
        cells.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            if (left-- <= 0) return true;
            var at = queue.poll();
            double y = drawing.stand(at);
            for (var side : SIDES) {
                if (!within.test(at.offset(side[0], 0, side[1]))) return true;
                for (int dy = 1; dy >= -1; dy--) {
                    var next = at.offset(side[0], dy, side[1]);
                    double to = drawing.stand(next);
                    if (Double.isNaN(to) || !SchematicRoute.canStep(drawing, at, y, next, to) || !SchematicRoute.canStep(drawing, next, to, at, y)) continue;
                    if (cells.add(next)) queue.add(next);
                    break;
                }
            }
        }
        return false;
    }

    /** The room with this footing. On a carpet or a slab the drawing has it one higher. */
    private int at(Cell feet) {
        for (int up = 0; up <= 1; up++) for (int room = 1; room < rooms.size(); room++)
            if (rooms.get(room).contains(feet.offset(0, up, 0))) return room;
        return NOWHERE;
    }

    /** Where somebody stands: in a room, in the yard, or in neither, on the roof for example. */
    private int standing(Cell feet) {
        // In the frame of a shut door the leaf is behind one, and one steps out only to the side that the door faces.
        for (var link : links) if (feet.equals(link.foot)) return link.ahead.room;
        if (!within.test(feet)) return YARD;
        int room = at(feet);
        // Under a porch one is still inside the drawing. From up on the house no walk leads down.
        if (room != NOWHERE || links.stream().noneMatch(l -> feet.y() <= l.foot.y())) return room;
        left = CELLS;
        return !Double.isNaN(drawing.stand(feet)) && flood(feet, new HashSet<>()) ? YARD : NOWHERE;
    }

    /** Where something hangs or lies: over the first footing below it, as long as the drawing has only air there. */
    private int holding(Cell cell) {
        if (!within.test(cell)) return YARD;
        for (int down = 0; down <= HIGH && drawing.clear(cell.offset(0, -down, 0)); down++) {
            int room = at(cell.offset(0, -down, 0));
            if (room != NOWHERE) return room;
        }
        return NOWHERE;
    }

    /**
     * The first shut door on the way to the work, or null where no door helps: it is in the same room, an open door leads
     * there already, or the drawing has no way at all. A look at each door for each room, no search over the ground.
     *
     * @param feet  where the builder stands. @param work the cell of the work, or null for out into the yard
     * @param open  doors one can walk through as they are. @param stuck doors that did not open a moment ago
     */
    Way toward(Cell feet, Cell work, Predicate<Cell> open, Predicate<Cell> stuck) {
        int start = standing(feet), goal = work == null ? YARD : holding(work);
        if (start == NOWHERE || goal == NOWHERE || start == goal) return null;
        // Of two doors to the same room the one on the way there.
        var near = new ArrayList<>(links);
        near.sort(Comparator.comparingInt(l -> apart(l.foot, feet) + (work == null ? 0 : apart(l.foot, work))));
        var first = new HashMap<Integer, Way>();
        var queue = new ArrayDeque<Integer>();
        first.put(start, null);
        queue.add(start);
        // By way of open doors first. What one reaches like that needs no hand.
        for (boolean shut : new boolean[]{false, true}) {
            if (shut) queue.addAll(first.keySet());
            while (!queue.isEmpty()) {
                int room = queue.poll();
                for (var link : near) {
                    var foot = link.foot;
                    if (link.behind.room != room && link.ahead.room != room || !shut && !open.test(foot) || stuck.test(foot)) continue;
                    var from = link.behind.room == room ? link.behind : link.ahead;
                    var to = from == link.behind ? link.ahead : link.behind;
                    int next = to.room;
                    if (next == NOWHERE || first.containsKey(next)) continue;
                    var way = first.get(room);
                    if (way == null && !open.test(foot)) way = new Way(foot, from.feet, to.feet);
                    first.put(next, way);
                    if (next == goal) return way;
                    queue.add(next);
                }
            }
        }
        return null;
    }

    private final Map<Cell, Boolean> open = new HashMap<>();

    /**
     * Whether something that stands or hangs here is out in the open, although it is within the drawing: from the first footing below it one walks into the yard and through
     * no door. At a lodge of the 26th the pillars under the eaves counted as things in the house, and all three doors waited for them. Worked out once for each cell.
     */
    boolean outdoors(Cell cell) {
        return open.computeIfAbsent(cell, from -> {
            if (!within.test(from)) return true;
            for (int down = 0; down <= HIGH && drawing.clear(from.offset(0, -down, 0)); down++) {
                var floor = from.offset(0, -down, 0);
                if (at(floor) != NOWHERE) return false;
                if (Double.isNaN(drawing.stand(floor))) continue;
                left = CELLS;
                return flood(floor, new HashSet<>()) && left > 0;
            }
            return false;
        });
    }

    /** Whether these doors lead from here into the yard, also for somebody on a pillar: from the first floor below. */
    boolean leadsOut(Cell from) {
        for (int down = 0; down <= HIGH && drawing.clear(from.offset(0, -down, 0)); down++) {
            var floor = from.offset(0, -down, 0);
            if (at(floor) != NOWHERE) return toward(floor, null, door -> false, door -> false) != null;
        }
        return false;
    }

    /** Open doors without those that somebody is walking through. Such a door falls shut again right after that. */
    static Predicate<Cell> lasting(Predicate<Cell> open, Set<Cell> passing) { return door -> open.test(door) && !passing.contains(door); }

    private static int apart(Cell a, Cell b) { return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z()); }
}
