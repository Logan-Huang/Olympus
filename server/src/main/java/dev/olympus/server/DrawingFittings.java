package dev.olympus.server;

import java.util.List;
import java.util.Map;

import dev.olympus.server.DrawingStates.Needs;

import static dev.olympus.server.DrawingStates.*;

/**
 * Turns doors, torches, beds, lanterns and the like to what holds them and takes out what nothing holds. Every
 * change is a note of the review, a door, bed or ladder that cannot stay is a reason to refuse. Follows
 * {@code settle} in controller/src/drawing-check.ts.
 */
final class DrawingFittings {
    private final DrawingReview r;
    private final DrawingStates states;
    private final char[] cells;
    private final int plane;

    DrawingFittings(DrawingReview review) {
        r = review;
        states = review.states;
        cells = review.cells;
        plane = review.plane;
    }

    void settle() {
        for (int i = 0; i < cells.length; i++) {
            int v = cells[i];
            if (v < 2) continue;
            var s = states.at(v);
            switch (s.needs()) {
                case DOOR -> door(i, v);
                case TALL -> tall(i, v);
                case BED -> bed(i, v);
                case TORCH -> torch(i, s.id());
                case LADDER, WALL -> mounted(i, v);
                case BRACKET -> bracket(i, v);
                case LANTERN -> lantern(i, v);
                case CARPET -> { if ((r.under(i) & HOLD) == 0) drop(i, s.id()); }
                case FLOOR -> { if ((r.under(i) & (UP | (s.row().shape().equals("other") ? POST : 0))) == 0) drop(i, s.id()); }
                case PLANT -> plant(i, s.id());
                case CEILING -> { if (!r.has(i + plane, UNDER)) drop(i, s.id()); }
                case FACE -> face(i, v);
                case FRONT -> front(i, v);
                case GATE -> gate(i, v);
                case HINGED -> hinged(i, v);
                case FREE -> { }
            }
        }
    }

    private void drop(int i, String id) { cells[i] = 1; r.note("dropped", id, i); }
    private void put(int i, int state) { cells[i] = (char) state; }
    private int facing(int state, int heading) { return states.with(state, "facing", FACINGS.get(heading)); }
    private boolean sturdy(int i, int heading) {
        int n = r.beside(i, heading);
        return n >= 0 && r.has(n, SIDE);
    }
    /** The heading of the first sturdy side, or -1. */
    private int side(int i, int first) {
        if (first >= 0 && sturdy(i, first)) return first;
        for (int f = 0; f < 4; f++) if (sturdy(i, f)) return f;
        return -1;
    }
    /** Whether a cell holds one half of the same block. */
    private boolean half(int i, String id, String half) {
        return r.filled(i) && r.at(i).id().equals(id) && half.equals(states.value(cells[i], "half"));
    }
    private int wall(int i, int heading) {
        int n = r.beside(i, heading);
        return n >= 0 && r.solid(n) ? 1 : 0;
    }

    private void door(int i, int v) {
        var id = states.at(v).id();
        int above = i + plane;
        if (!"lower".equals(states.value(v, "half"))) {
            if (!half(i - plane, id, "lower")) drop(i, id);
            return;
        }
        if (!half(above, id, "upper")) { r.broken("half", id, "without its upper half", i); return; }
        if ((r.under(i) & UP) == 0) r.broken("support", id, "without a floor", i);
        int heading = states.heading(v), next = v;
        if (heading < 0) {
            // A door closes the gap between the two walls beside it and opens inwards from the nearer edge.
            heading = frame(i, 1) + frame(i, 3) >= frame(i, 0) + frame(i, 2)
                    ? 2 * (i / r.w % r.d) < r.d - 1 ? 2 : 0 : 2 * (i % r.w) < r.w - 1 ? 1 : 3;
            next = facing(next, heading);
        }
        if (states.value(v, "hinge") == null) {
            // Two doors side by side open away from each other.
            boolean left = twin(i, heading + 3 & 3, id), right = twin(i, heading + 1 & 3, id);
            if (left != right) next = states.with(next, "hinge", left ? "right" : "left");
        }
        if (next != v) { put(i, next); put(above, states.with(next, "half", "upper")); }
    }
    private int frame(int i, int heading) {
        int n = r.beside(i, heading);
        return n >= 0 && (r.solid(n) || r.at(n).needs() == Needs.DOOR) ? 1 : 0;
    }
    private boolean twin(int i, int heading, String id) {
        int n = r.beside(i, heading);
        return n >= 0 && r.at(n).id().equals(id);
    }

    private void tall(int i, int v) {
        var id = states.at(v).id();
        if (!"lower".equals(states.value(v, "half"))) {
            if (!half(i - plane, id, "lower")) drop(i, id);
        } else if (!half(i + plane, id, "upper")) drop(i, id);
        else plant(i, id);
    }

    private void plant(int i, String id) {
        if (i < plane) return;
        int below = i - plane;
        if (r.ground(below)) {
            var soil = soilFor(id);
            var known = r.options.allowed();
            if (known != null && !known.contains(soil) && !known.contains(BlockFamilies.row(soil).item())) { drop(i, id); return; }
            put(below, states.number(soil, Map.of()));
            r.note("soil", soil, below);
            return;
        }
        if (!r.filled(below) || !grows(id, r.at(below).id(), r.has(below, UP))) drop(i, id);
    }

    private void bed(int i, int v) {
        var id = states.at(v).id();
        int heading = states.heading(v);
        if (!"foot".equals(states.value(v, "part"))) {
            int foot = heading < 0 ? -1 : r.beside(i, heading + 2 & 3);
            if (!bedPart(foot, id, "foot", heading)) drop(i, id);
            return;
        }
        if (heading < 0) {
            // Room for the head, best with a wall behind it.
            int best = 0;
            for (int f = 0; f < 4; f++) {
                int head = r.beside(i, f);
                if (head < 0 || r.filled(head) || r.ground(head)) continue;
                int worth = 1 + wall(head, f);
                if (worth > best) { best = worth; heading = f; }
            }
            if (heading >= 0) {
                put(i, facing(v, heading));
                put(r.beside(i, heading), states.with(cells[i], "part", "head"));
                return;
            }
        }
        if (!bedPart(heading < 0 ? -1 : r.beside(i, heading), id, "head", heading)) r.broken("half", id, "without room for its head", i);
    }
    private boolean bedPart(int i, String id, String part, int heading) {
        return i >= 0 && r.at(i).id().equals(id) && part.equals(states.value(cells[i], "part")) && states.heading(cells[i]) == heading;
    }

    private void torch(int i, String id) {
        if ((r.under(i) & POST) != 0) return;
        var wall = id.substring(0, id.length() - "torch".length()) + "wall_torch";
        int side = side(i, -1);
        if (side < 0 || BlockFamilies.row(wall) == null) { drop(i, id); return; }
        put(i, states.number(wall, Map.of("facing", FACINGS.get(side + 2 & 3))));
        r.note("mounted", id, i);
    }

    /** Ladders, wall torches, wall signs and banners lean on the block behind them. */
    private void mounted(int i, int v) {
        var s = states.at(v);
        int given = states.heading(v), below = i - plane, lead = -1;
        boolean ladder = s.needs() == Needs.LADDER;
        // An open ladder keeps to the wall of the piece below it.
        if (given >= 0) lead = given + 2 & 3;
        else if (ladder && r.filled(below) && r.at(below).id().equals(s.id())) lead = states.heading(cells[below]) + 2 & 3;
        int side = side(i, lead);
        if (side < 0) {
            if (ladder) r.broken("support", s.id(), "without a wall", i);
            else if (s.row().shape().equals("torch") && (r.under(i) & POST) != 0) {
                put(i, states.number(s.id().replace("wall_torch", "torch"), Map.of()));
                r.note("turned", s.id(), i);
            } else drop(i, s.id());
            return;
        }
        if (given == (side + 2 & 3)) return;
        put(i, facing(v, side + 2 & 3));
        if (given >= 0) r.note("turned", s.id(), i);
    }

    /** A wall hanging sign is held at its left or right end. */
    private void bracket(int i, int v) {
        int given = states.heading(v);
        if (given >= 0 && held(i, given)) return;
        int f = held(i, 0) ? 0 : held(i, 1) ? 1 : -1;
        var id = states.at(v).id();
        if (f < 0) { drop(i, id); return; }
        put(i, facing(v, f));
        if (given >= 0) r.note("turned", id, i);
    }
    private boolean held(int i, int heading) { return sturdy(i, heading + 1 & 3) || sturdy(i, heading + 3 & 3); }

    private void lantern(int i, int v) {
        var given = states.value(v, "hanging");
        boolean hanging = "true".equals(given), above = r.has(i + plane, UNDER), below = (r.under(i) & POST) != 0;
        if (hanging ? above : below) return;
        var id = states.at(v).id();
        if (!(hanging ? below : above)) { drop(i, id); return; }
        put(i, states.with(v, "hanging", hanging ? "false" : "true"));
        if (given != null) r.note("hung", id, i);
    }

    private void face(int i, int v) {
        var id = states.at(v).id();
        var given = states.value(v, "face");
        int heading = states.heading(v), side = side(i, heading < 0 ? -1 : heading + 2 & 3);
        boolean floor = (r.under(i) & UP) != 0, ceiling = r.has(i + plane, UNDER) && r.has(i + plane, SIDE);
        var order = "floor".equals(given) ? List.of("floor", "wall", "ceiling")
                : "ceiling".equals(given) ? List.of("ceiling", "wall", "floor") : List.of("wall", "floor", "ceiling");
        for (var face : order) {
            boolean fits = switch (face) { case "floor" -> floor; case "ceiling" -> ceiling; default -> side >= 0; };
            if (!fits) continue;
            int next = states.with(v, "face", face);
            put(i, face.equals("wall") ? facing(next, side + 2 & 3) : next);
            if (given != null && !given.equals(face)) r.note("turned", id, i);
            return;
        }
        drop(i, id);
    }

    /** Chests and furnaces look into the room, with a wall behind them where there is one. */
    private void front(int i, int v) {
        if (states.value(v, "facing") != null) return;
        int best = 0, heading = -1;
        for (int f : new int[] {2, 3, 0, 1}) {
            int n = r.beside(i, f);
            if (n < 0 || r.solid(n) || r.ground(n)) continue;
            int worth = 1 + wall(i, f + 2 & 3);
            if (worth > best) { best = worth; heading = f; }
        }
        if (heading >= 0) put(i, facing(v, heading));
    }

    private void gate(int i, int v) {
        if (states.heading(v) < 0) put(i, facing(v, wall(i, 0) + wall(i, 2) > wall(i, 1) + wall(i, 3) ? 1 : 2));
    }

    private void hinged(int i, int v) {
        if (states.heading(v) >= 0) return;
        for (int f = 0; f < 4; f++) {
            int n = r.beside(i, f);
            if (n < 0 || !r.has(n, SIDE | TOP | HALF)) continue;
            put(i, facing(v, f + 2 & 3));
            return;
        }
    }
}
