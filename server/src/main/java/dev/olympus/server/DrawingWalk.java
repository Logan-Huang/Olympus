package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import dev.olympus.server.DrawingStates.Needs;
import dev.olympus.server.DrawingStrokes.Box;

import static dev.olympus.server.DrawingStates.*;

/**
 * Where people can stand in a drawing, how they get in and up, which rooms stay shut and which stay dark.
 * Follows {@code walk} in controller/src/drawing-check.ts.
 */
final class DrawingWalk {
    private static final int MAX_DARK = 4;
    /** A dark place and the cell for a torch. */
    private record Place(int size, boolean room, int first, int torch) {}

    private final DrawingReview r;
    private final char[] cells;
    private final int w, d, h, plane, total;
    private final int[] kinds;
    /** 0 cannot stand, 1 on a floor, 2 half a block up, 3 on a ladder. */
    private final byte[] feet;
    /** The highest block of each column that can be a roof. A tree is none. */
    private final int[] roof;
    /** Cells to light, by the light that reaches them. */
    private final int[][] rings = new int[16][16];
    private final int[] sizes = new int[16];
    private byte[] glow;

    DrawingWalk(DrawingReview review) {
        r = review;
        cells = review.cells;
        w = review.w;
        d = review.d;
        h = review.h;
        plane = review.plane;
        total = cells.length;
        kinds = new int[total];
        feet = new byte[total];
        roof = new int[plane];
        Arrays.fill(roof, -1);
        for (int i = 0; i < total; i++) kinds[i] = i < plane && cells[i] == 0 ? TOP | OPAQUE : r.traits(i);
        for (int i = 0; i < total; i++) {
            feet[i] = (byte) stands(i);
            if (cells[i] > 1 && (kinds[i] & (TOP | HALF)) != 0 && (kinds[i] & LEAFY) == 0) roof[i % plane] = i / plane;
        }
    }

    void run() {
        int[] labels = new int[total], queue = new int[total];
        int tail = 0;
        for (int i = 0; i < Math.min(total, 3 * plane); i++) if (feet[i] != 0 && edge(i)) { labels[i] = 1; queue[tail++] = i; }
        var passages = new ArrayList<List<Integer>>();
        for (var box : r.options.doorways()) {
            var found = doorway(box);
            passages.add(found);
            for (int i : found) if (labels[i] == 0) { labels[i] = 1; queue[tail++] = i; }
        }
        tail = roam(queue, 0, tail, 1, labels);

        int[] floors = new int[h], reached = new int[h];
        int inside = 0, all = 0, shut = -1;
        for (int i = 0; i < total; i++) {
            if (!covered(i)) continue;
            floors[i / plane]++;
            all++;
            if (labels[i] == 1) { reached[i / plane]++; inside++; } else if (shut < 0) shut = i;
        }
        for (int y = 0; y < h; y++) if (floors[y] > 0) r.storeys.add(new DrawingReview.Storey(y, floors[y], reached[y]));

        doors();
        boolean open = r.options.open();
        if (!open && inside < 4) {
            if (all - inside >= 4) r.issue("entrance", "no way in from outside to the floor at " + r.place(shut)
                    + DrawingReview.more(all - inside, "covered floor cell"), shut);
            else r.issue("interior", "only " + inside + " covered floor cells within reach, at least 4 needed", -1);
        }
        for (int n = 0; n < passages.size(); n++) joined(r.options.doorways().get(n), passages.get(n), open);
        shut(labels, queue, tail, inside);
        dark(labels);
    }

    private boolean edge(int i) {
        int x = i % w, z = i / w % d;
        return x == 0 || z == 0 || x == w - 1 || z == d - 1;
    }
    /** Floor under a roof, away from the edge of the plot. The crown of a tree is no floor. */
    private boolean covered(int i) {
        return (feet[i] == 2 ? cells[i] > 1 : feet[i] == 1 && i >= plane && cells[i - plane] > 1 && (kinds[i - plane] & LEAFY) == 0)
                && !edge(i) && roof[i % plane] > i / plane + 1;
    }
    /** Room for half a body. */
    private boolean fits(int i) {
        if (i >= total) return true;
        return (kinds[i] & PASS) != 0 || (kinds[i] & HATCH) != 0 && i >= plane && (kinds[i - plane] & CLIMB) != 0;
    }
    private int stands(int i) {
        int up = i + plane;
        if (fits(i)) {
            if (!fits(up)) return 0;
            int below = i < plane ? TOP : kinds[i - plane];
            return (below & TOP) != 0 ? 1 : ((kinds[i] | below) & CLIMB) != 0 ? 3 : 0;
        }
        if ((kinds[i] & HALF) == 0 || !fits(up)) return 0;
        return fits(up + plane) || (kinds[up + plane] & LOW) != 0 ? 2 : 0;
    }

    /** Visit every place a player can walk to from the queue and back. Returns the end of the queue. */
    private int roam(int[] queue, int head, int tail, int label, int[] labels) {
        while (head < tail) {
            int i = queue[head++], x = i % w, z = i / w % d, over = i + plane, below = i - plane;
            if ((kinds[i] & CLIMB) != 0 && over < total && feet[over] != 0 && labels[over] == 0) {
                labels[over] = label;
                queue[tail++] = over;
            }
            if (below >= 0 && (kinds[below] & CLIMB) != 0 && feet[below] != 0 && labels[below] == 0) {
                labels[below] = label;
                queue[tail++] = below;
            }
            for (int f = 0; f < 4; f++) {
                int u = x + STEP_X[f], t = z + STEP_Z[f];
                if (u < 0 || t < 0 || u >= w || t >= d) continue;
                int side = i + STEP_X[f] + STEP_Z[f] * w;
                for (int step = -1; step <= 1; step++) {
                    int n = side + step * plane;
                    if (n < 0 || n >= total || feet[n] == 0 || labels[n] != 0) continue;
                    // Half steps between the two standing heights. A full block up needs room for the jump.
                    int rise = 2 * step + (feet[n] == 2 ? 1 : 0) - (feet[i] == 2 ? 1 : 0);
                    if (rise > 2 || rise < -2 || rise == 2 && !fits(i + 2 * plane) || rise == -2 && !fits(n + 2 * plane)) continue;
                    labels[n] = label;
                    queue[tail++] = n;
                }
            }
        }
        return tail;
    }

    /**
     * Rooms nobody can reach. Roofs under a higher eave, beams and ledges are no rooms: most of the place is
     * covered, it fills half of its outline, somewhere the floor is three by three and its middle has a ceiling
     * within eight blocks, unlike the ledge in a dome.
     */
    private void shut(int[] labels, int[] queue, int tail, int inside) {
        int label = 1;
        for (int i = 0; i < total; i++) {
            if (labels[i] != 0 || !covered(i)) continue;
            int from = tail, count = 0, west = w, east = 0, north = d, south = 0;
            boolean room = false;
            labels[i] = ++label;
            queue[tail++] = i;
            tail = roam(queue, from, tail, label, labels);
            for (int n = from; n < tail; n++) {
                int c = queue[n], x = c % w, z = c / w % d;
                if (!covered(c)) continue;
                count++;
                room = room || wide(c, label, labels);
                west = Math.min(west, x);
                east = Math.max(east, x);
                north = Math.min(north, z);
                south = Math.max(south, z);
            }
            int middle = (i / plane * d + (north + south) / 2) * w + (west + east) / 2;
            if (room && inside >= 4 && count >= 12 && ceiling(middle) && count * 4L >= (tail - from) * 3L
                    && count * 2 >= (east - west + 1) * (south - north + 1))
                r.advise("storey", count + " covered floor cells nobody can reach, first at " + r.place(i), i);
        }
    }
    private boolean ceiling(int i) {
        for (int up = i + 2 * plane, n = 0; n < 7 && up < total; n++, up += plane)
            if (cells[up] > 1 && (kinds[up] & (TOP | HALF)) != 0 && (kinds[up] & LEAFY) == 0) return true;
        return false;
    }
    private boolean wide(int i, int label, int[] labels) {
        if (i % w + 2 >= w || i / w % d + 2 >= d) return false;
        for (int k = 0; k < 3; k++) for (int n = 0; n < 3; n++)
            if (labels[i + k * w + n] != label || !covered(i + k * w + n)) return false;
        return true;
    }

    // ---- Passages and doors ----

    private List<Integer> doorway(Box b) {
        var found = new ArrayList<Integer>();
        for (int k = Math.max(0, b.z()); k <= Math.min(d - 1, b.Z()); k++) for (int i = Math.max(0, b.x()); i <= Math.min(w - 1, b.X()); i++)
            for (int j = Math.max(0, b.y()); j <= Math.min(h - 1, b.Y()); j++) {
                int cell = j * plane + k * w + i;
                if (feet[cell] != 0) found.add(cell);
            }
        return found;
    }
    /** A passage is free, and leads further than itself. */
    private void joined(Box b, List<Integer> found, boolean open) {
        var name = b.x() + " " + b.y() + " " + b.z();
        boolean blocked = found.isEmpty();
        for (int j = Math.max(0, b.y()); j <= Math.min(h - 1, b.Y()); j++) for (int k = Math.max(0, b.z()); k <= Math.min(d - 1, b.Z()); k++)
            for (int i = Math.max(0, b.x()); i <= Math.min(w - 1, b.X()); i++) if (!fits(j * plane + k * w + i)) blocked = true;
        if (blocked) { r.issue("doorway", "the passage at " + name + " is not free", -1); return; }
        int[] labels = new int[total], queue = new int[total];
        int tail = 0, rooms = 0;
        for (int i : found) { labels[i] = 1; queue[tail++] = i; }
        tail = roam(queue, 0, tail, 1, labels);
        for (int n = 0; n < tail; n++) if (covered(queue[n])) rooms++;
        if (tail == found.size() || !open && rooms < 4) r.issue("doorway", "the passage at " + name + " leads nowhere", -1);
    }

    /** A door needs a place to stand before and behind it. */
    private void doors() {
        for (int i = 0; i < total; i++) {
            if (cells[i] < 2 || r.at(i).needs() != Needs.DOOR || !"lower".equals(r.at(i).props().get("half")) || r.flagged.contains(i)) continue;
            int heading = r.states.heading(cells[i]);
            if (free(i, heading)) heading = heading + 2 & 3;
            if (!free(i, heading)) r.issue("door", "the door at " + r.place(i) + " is blocked to the " + FACINGS.get(heading), i);
        }
    }
    private boolean free(int i, int heading) {
        int n = r.beside(i, heading);
        if (n < 0) return i / plane <= 2;
        for (int step = -1; step <= 1; step++) {
            int to = n + step * plane;
            if (to >= 0 && to < total && feet[to] != 0) return true;
        }
        return false;
    }

    // ---- Light ----

    /**
     * Monsters appear without block light on any sturdy top with two free cells above it, in a room as well as
     * on a flat roof. The largest dark places come first, each with a cell where a torch can stand. Rooms are
     * advice for the design. Open places are listed apart, since the crew can light them when it is done.
     */
    private void dark(int[] labels) {
        glow = new byte[total];
        for (int i = 0; i < total; i++) if (r.at(i).light() > 0) shine(i, r.at(i).light());
        // Brightest first, so every cell is lit once and for good.
        for (int level = 15; level > 1; level--) for (int n = 0; n < sizes[level]; n++) {
            int i = rings[level][n], x = i % w, z = i / w % d;
            if (glow[i] != level) continue;
            if (x > 0) reach(i - 1, level - 1);
            if (x < w - 1) reach(i + 1, level - 1);
            if (z > 0) reach(i - w, level - 1);
            if (z < d - 1) reach(i + w, level - 1);
            reach(i - plane, level - 1);
            reach(i + plane, level - 1);
        }
        var places = new ArrayList<Place>();
        int[] queue = new int[plane];
        for (int i = plane; i < total; i++) {
            if (!risky(i)) continue;
            int tail = 0, inside = 0, sx = 0, sz = 0;
            glow[i] = 1;
            queue[tail++] = i;
            for (int head = 0; head < tail; head++) {
                int c = queue[head], x = c % w, z = c / w % d;
                sx += x;
                sz += z;
                if (labels[c] == 1 && covered(c)) inside++;
                if (x > 0) tail = take(queue, tail, c - 1);
                if (x < w - 1) tail = take(queue, tail, c + 1);
                if (z > 0) tail = take(queue, tail, c - w);
                if (z < d - 1) tail = take(queue, tail, c + w);
            }
            if (tail < 4) continue;
            // The cell nearest to the middle of the place.
            int torch = i, best = Integer.MAX_VALUE;
            for (int n = 0; n < tail; n++) {
                int c = queue[n], far = Math.abs(c % w * tail - sx) + Math.abs(c / w % d * tail - sz);
                if (cells[c] < 2 && (far < best || far == best && c < torch)) { best = far; torch = c; }
            }
            places.add(new Place(tail, inside * 2 >= tail, i, torch));
        }
        places.sort(Comparator.comparingInt(Place::size).reversed().thenComparingInt(Place::first));
        for (boolean room : new boolean[] {true, false}) places.stream().filter(p -> p.room == room).limit(MAX_DARK).forEach(p -> {
            var text = "no light " + (room ? "in the room" : "on the open floor") + " at " + r.place(p.first)
                    + DrawingReview.more(p.size, "dark cell") + ", a torch can stand at " + r.place(p.torch);
            if (room) r.advise("dark", text, p.first);
            else r.night.add(new DrawingStrokes.Remark("dark", text, 0, r.cell(p.torch)));
        });
    }
    /** Glass has a sturdy top too, but nothing appears on it. */
    private boolean risky(int i) {
        int below = kinds[i - plane];
        return glow[i] == 0 && cells[i - plane] > 1 && (below & UP) != 0 && ((below & OPAQUE) != 0 || (below & SIDE) == 0)
                && (cells[i] < 2 || r.at(i).row().shape().equals("plant")) && fits(i + plane);
    }
    private int take(int[] queue, int tail, int i) {
        if (!risky(i)) return tail;
        glow[i] = 1;
        queue[tail] = i;
        return tail + 1;
    }
    private void reach(int i, int level) {
        if (i >= 0 && i < total && (kinds[i] & OPAQUE) == 0 && glow[i] < level) shine(i, level);
    }
    private void shine(int i, int level) {
        glow[i] = (byte) level;
        if (sizes[level] == rings[level].length) rings[level] = Arrays.copyOf(rings[level], 2 * sizes[level]);
        rings[level][sizes[level]++] = i;
    }
}
