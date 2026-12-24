package dev.olympus.server;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

import dev.olympus.server.DrawingStrokes.Op;
import dev.olympus.server.DrawingStrokes.Paint;

/**
 * Turns the operations of a drawing into cells. {@link DrawingStrokes} counted all work before. Follows
 * controller/src/drawing-paint.ts: states are first named in the same order, so both give the same palette.
 */
final class DrawingPaint {
    /** Quarter turns and mirror of a copy as a whole-number matrix, plus its place in the plot. */
    private record Frame(int xx, int xz, int zx, int zz, int tx, int ty, int tz, int code) {
        static Frame of(int code, int tx, int ty, int tz) {
            int quarter = code & 3, flip = code > 3 ? -1 : 1;
            // One clockwise turn takes x z to -z x.
            int cos = QUARTER_X[quarter], sin = QUARTER_Z[quarter];
            return new Frame(flip * cos, flip * -sin, sin, cos, tx, ty, tz, code);
        }
        Frame moved(int x, int y, int z) {
            return new Frame(xx, xz, zx, zz, tx + xx * x + xz * z, ty + y, tz + zx * x + zz * z, code);
        }
    }
    @FunctionalInterface private interface Plan { int at(int i, int k); }

    private static final int[] QUARTER_X = {1, 0, -1, 0}, QUARTER_Z = {0, 1, 0, -1};
    private static final int[] RING_X = {0, 1, 2, 2, 2, 1, 0, 0}, RING_Z = {0, 0, 0, 1, 2, 2, 2, 1};
    private static final int[] STEP_X = DrawingStates.STEP_X, STEP_Z = DrawingStates.STEP_Z;
    private static final Paint CLEAR = new Paint(new int[] {1}, false);
    private static final Frame WHOLE = Frame.of(0, 0, 0, 0);

    final char[] cells;
    /** Cells asked for and cells beyond the plot, for each stroke from 1. */
    final long[] asked, lost;
    private final int width, depth, height, plane;
    private final DrawingStates states;
    private final Map<Paint, Integer> paints = new IdentityHashMap<>();
    private final Map<String, Paint> varied = new HashMap<>();
    private Frame f = WHOLE;
    private int stroke;

    DrawingPaint(int width, int depth, int height, DrawingStates states, int strokes) {
        this.width = width;
        this.depth = depth;
        this.height = height;
        this.states = states;
        plane = width * depth;
        cells = new char[plane * height];
        asked = new long[strokes + 1];
        lost = new long[strokes + 1];
    }

    void run(List<Op> ops) {
        for (var op : ops) {
            stroke = op.stroke();
            if (op.word().equals("mirror")) mirror(op);
            else copies(op, WHOLE, 0);
        }
    }

    /** The turn that does {@code inner} first and {@code outer} after it. */
    static int joined(int outer, int inner) {
        return ((inner > 3 ? -(outer & 3) : outer & 3) + (inner & 3) & 3) + ((outer ^ inner) & 4);
    }

    /** A fixed scatter over the plot, the same in every language with 32 bit whole numbers. */
    static int scatter(int x, int y, int z, int count) {
        int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
        h = (h ^ h >>> 13) * 1540483477;
        return Integer.remainderUnsigned(h ^ h >>> 15, count);
    }

    /** At most three rows deep, so the depth is bounded by the grammar. */
    private void copies(Op op, Frame at, int row) {
        if (row == op.rows().size()) { once(op, at); return; }
        var step = op.rows().get(row);
        for (int i = 0; i <= step.more(); i++) copies(op, at.moved(i * step.dx(), i * step.dy(), i * step.dz()), row + 1);
    }

    private void once(Op op, Frame at) {
        var part = op.part();
        if (part == null) { f = at; shape(op); return; }
        // Turn the box of the part, then move its low corner to the place named.
        var turn = Frame.of(op.code(), 0, 0, 0);
        int x = op.box().x() - Math.min(0, turn.xx * (part.width - 1)) - Math.min(0, turn.xz * (part.depth - 1));
        int z = op.box().z() - Math.min(0, turn.zx * (part.width - 1)) - Math.min(0, turn.zz * (part.depth - 1));
        var to = at.moved(x, op.box().y(), z);
        var inner = Frame.of(joined(at.code, op.code()), to.tx, to.ty, to.tz);
        // Parts only name earlier parts, at most four levels deep.
        for (var child : part.ops) copies(child, inner, 0);
    }

    private void set(int x, int y, int z, Paint paint) { set(x, y, z, paint, false, false); }

    /** Write one cell in the coordinates of the current copy, on request only where it is empty or uncounted. */
    private void set(int x, int y, int z, Paint paint, boolean empty, boolean free) {
        int u = f.xx * x + f.xz * z + f.tx, v = y + f.ty, t = f.zx * x + f.zz * z + f.tz;
        if (!free) asked[stroke]++;
        if (u < 0 || v < 0 || t < 0 || u >= width || t >= depth || v >= height) {
            if (!free) lost[stroke]++;
            return;
        }
        int cell = v * plane + t * width + u;
        if (empty && cells[cell] > 1) return;
        int[] picks = paint.picks();
        int pick = picks.length == 1 ? picks[0]
                : picks[paint.checker() ? (u + v + t) % picks.length : scatter(u, v, t, picks.length)];
        cells[cell] = (char) (pick < 2 ? pick : states.turned(pick, f.code));
    }

    // ---- Paints with the properties a shape gives them ----

    private Paint vary(Paint paint, String key, IntUnaryOperator change) {
        var id = paints.get(paint);
        if (id == null) paints.put(paint, id = paints.size());
        var name = id + key;
        var known = varied.get(name);
        if (known == null) {
            int[] picks = new int[paint.picks().length];
            for (int i = 0; i < picks.length; i++) picks[i] = change.applyAsInt(paint.picks()[i]);
            varied.put(name, known = new Paint(picks, paint.checker()));
        }
        return known;
    }
    /** Fill in a property the block has and the drawing left open. */
    private Paint given(Paint paint, String key, String value) {
        return vary(paint, "?" + key + "=" + value, s ->
                s > 1 && states.at(s).row().props().containsKey(key) && states.value(s, key) == null ? states.with(s, key, value) : s);
    }
    private Paint stairs(Paint paint, int heading, boolean top) {
        var facing = DrawingStates.FACINGS.get(heading);
        var half = top ? "top" : "bottom";
        return vary(paint, "!facing=" + facing + ",half=" + half, s -> s > 1 && states.at(s).row().shape().equals("stairs")
                ? states.with(states.with(s, "facing", facing), "half", half) : s);
    }
    private Paint slab(Paint paint, boolean top) {
        var type = top ? "top" : "bottom";
        return vary(paint, "!type=" + type, s -> s > 1 && states.at(s).row().shape().equals("slab") ? states.with(s, "type", type) : s);
    }
    private Paint all(Paint paint, String key, String value) {
        return vary(paint, "!" + key + "=" + value, s -> states.with(s, key, value));
    }
    private String kind(Paint paint) { return states.at(paint.picks()[0]).row().shape(); }

    // ---- Shapes ----

    private void shape(Op op) {
        var b = op.box();
        int x = b.x(), y = b.y(), z = b.z(), X = b.X(), Y = b.Y(), Z = b.Z(), w = X - x + 1, h = Y - y + 1, d = Z - z + 1;
        var paint = op.paint();
        switch (op.word()) {
            case "" -> solid(op, x, y, z, X, Y, Z);
            case "walls", "hollow", "crenels" -> {
                boolean hollow = op.word().equals("hollow"), crenels = op.word().equals("crenels");
                for (int j = y; j <= Y; j++) for (int k = z; k <= Z; k++) {
                    boolean lid = hollow && (j == y || j == Y), side = k == z || k == Z;
                    for (int i = x; i <= X; i += lid || side || i == X ? 1 : X - x) {
                        if (crenels && (Math.min(i - x, X - i) % 2 != 0 || Math.min(k - z, Z - k) % 2 != 0)) continue;
                        set(i, j, k, paint);
                    }
                }
            }
            case "floor", "ceiling" -> {
                int j = op.word().equals("floor") ? y : Y;
                for (int k = z; k <= Z; k++) for (int i = x; i <= X; i++) set(i, j, k, paint);
            }
            case "frame" -> frame(op, x, y, z, X, Y, Z);
            case "line" -> line(op, x, y, z, X, Y, Z);
            case "cylinder", "tube", "cone", "dome", "sphere", "ball" -> round(op, x, y, z, w, h, d);
            case "arch", "vault" -> arch(op, x, y, z, w, h, d);
            case "stairs_up" -> flight(op, x, y, z, X, Z, w, h, d);
            case "spiral" -> spiral(op, x, y, z, h);
            default -> roof(op);
        }
    }

    private void solid(Op op, int x, int y, int z, int X, int Y, int Z) {
        var paint = op.paint();
        int first = paint.picks()[0];
        var needs = paint.picks().length == 1 ? states.at(first).needs() : DrawingStates.Needs.FREE;
        if (needs == DrawingStates.Needs.DOOR || needs == DrawingStates.Needs.TALL) {
            Paint low = all(paint, "half", "lower"), high = all(paint, "half", "upper");
            for (int k = z; k <= Z; k++) for (int i = x; i <= X; i++) {
                set(i, y, k, low);
                set(i, y + 1, k, high, false, true);
            }
            return;
        }
        if (needs == DrawingStates.Needs.BED) { beds(paint, first, x, y, z, X, Y, Z); return; }
        for (int j = y; j <= Y; j++) for (int k = z; k <= Z; k++) for (int i = x; i <= X; i++) set(i, j, k, paint);
    }

    /** Beds lie in pairs along their heading. The foot is behind. */
    private void beds(Paint paint, int first, int x, int y, int z, int X, int Y, int Z) {
        int named = states.heading(first), heading = named >= 0 ? named : X - x == 1 && Z == z ? 1 : Z - z == 1 && X == x ? 2 : -1;
        if (heading >= 0) {
            var facing = DrawingStates.FACINGS.get(heading);
            paint = vary(paint, "!facing=" + facing, s -> states.with(s, "facing", facing));
        }
        Paint foot = all(paint, "part", "foot"), head = all(paint, "part", "head");
        int dx = heading < 0 ? 0 : STEP_X[heading], dz = heading < 0 ? 0 : STEP_Z[heading], w = X - x + 1, d = Z - z + 1;
        int length = dx != 0 ? w : dz != 0 ? d : 1;
        for (int j = y; j <= Y; j++) for (int k = 0; k < d; k++) for (int i = 0; i < w; i++) {
            int along = dx > 0 ? i : dx < 0 ? w - 1 - i : dz > 0 ? k : dz < 0 ? d - 1 - k : 0;
            if (along % 2 != 0 || along == length - 1 && length > 1) continue;
            set(x + i, j, z + k, foot);
            if (heading >= 0) set(x + i + dx, j, z + k + dz, head, false, length == 1);
        }
    }

    private static int[] ends(int low, int high) { return low == high ? new int[] {low} : new int[] {low, high}; }

    private void frame(Op op, int x, int y, int z, int X, int Y, int Z) {
        Paint along = given(op.paint(), "axis", "x"), across = given(op.paint(), "axis", "z"), up = given(op.paint(), "axis", "y");
        for (int j : ends(y, Y)) {
            for (int k : ends(z, Z)) for (int i = x; i <= X; i++) set(i, j, k, along);
            for (int i : ends(x, X)) for (int k = z; k <= Z; k++) set(i, j, k, across);
        }
        // Posts last, so the corners stand upright.
        for (int k : ends(z, Z)) for (int i : ends(x, X)) for (int j = y; j <= Y; j++) set(i, j, k, up);
    }

    /** Steps along one axis at a time, always the one that lags behind most. */
    private void line(Op op, int x, int y, int z, int X, int Y, int Z) {
        int w = Math.abs(X - x), h = Math.abs(Y - y), d = Math.abs(Z - z), i = 0, j = 0, k = 0;
        var paint = given(op.paint(), "axis", h >= w && h >= d ? "y" : w >= d ? "x" : "z");
        long wide = Math.max(w, 1), high = Math.max(h, 1), deep = Math.max(d, 1);
        set(x, y, z, paint);
        while (i < w || j < h || k < d) {
            // Compare (2i+1)/w, (2j+1)/h and (2k+1)/d without fractions. A finished axis never wins.
            long a = i < w ? (2 * i + 1) * high * deep : Long.MAX_VALUE;
            long b = j < h ? (2 * j + 1) * wide * deep : Long.MAX_VALUE;
            long c = k < d ? (2 * k + 1) * wide * high : Long.MAX_VALUE;
            if (a <= b && a <= c) i++; else if (c <= b) k++; else j++;
            set(x + (X < x ? -i : i), y + (Y < y ? -j : j), z + (Z < z ? -k : k), paint);
        }
    }

    /** A cell counted in half steps from the middle, so even and odd sizes are both symmetric. */
    private static boolean inside(String word, long a, long b, long t, long w, long h, long d) {
        if (t < 0 || t >= h) return false;
        long out = a * a * d * d + b * b * w * w, full = w * w * d * d;
        return switch (word) {
            case "cylinder", "tube" -> out <= full;
            case "cone" -> Math.abs(a) < 2 && Math.abs(b) < 2 || out * h * h <= full * (h - t) * (h - t);
            default -> {
                long tall = word.equals("dome") ? 2 * h - 1 : h, c = word.equals("dome") ? 2 * t : 2 * t - (h - 1);
                yield out * tall * tall + c * c * full <= full * tall * tall;
            }
        };
    }
    private static boolean covers(String word, int a, int b, int t, int w, int h, int d) {
        return inside(word, a, b, t, w, h, d) && inside(word, a - 2, b, t, w, h, d) && inside(word, a + 2, b, t, w, h, d)
                && inside(word, a, b - 2, t, w, h, d) && inside(word, a, b + 2, t, w, h, d);
    }

    private void round(Op op, int x, int y, int z, int w, int h, int d) {
        var word = op.word();
        for (int t = 0; t < h; t++) for (int k = 0; k < d; k++) for (int i = 0; i < w; i++) {
            int a = 2 * i - (w - 1), b = 2 * k - (d - 1);
            if (!inside(word, a, b, t, w, h, d)) continue;
            // A shell keeps the cells beside the next layer too, so its layers share faces.
            boolean hidden = switch (word) {
                case "tube" -> covers(word, a, b, t, w, h, d);
                case "cone", "dome" -> covers(word, a, b, t + 1, w, h, d);
                case "sphere" -> covers(word, a, b, t + 1, w, h, d) && covers(word, a, b, t - 1, w, h, d);
                default -> false;
            };
            if (!hidden) set(x + i, y + t, z + k, inward(op.paint(), a * d, b * w));
        }
    }
    /** Stairs without a heading rise towards the middle. */
    private Paint inward(Paint paint, int a, int b) {
        if (a == 0 && b == 0 || !kind(paint).equals("stairs")) return paint;
        return given(paint, "facing", DrawingStates.FACINGS.get(Math.abs(a) >= Math.abs(b) ? a < 0 ? 1 : 3 : b < 0 ? 2 : 0));
    }

    private static boolean under(long b, long t, long span, long h) {
        long tall = 2 * h - 1;
        return t < h && b * b * tall * tall + 4 * t * t * span * span <= span * span * tall * tall;
    }
    private void arch(Op op, int x, int y, int z, int w, int h, int d) {
        boolean alongZ = op.dir() == 1, vault = op.word().equals("vault");
        int span = alongZ ? w : d, length = alongZ ? d : w;
        for (int t = 0; t < h; t++) for (int k = 0; k < span; k++) {
            int b = 2 * k - (span - 1);
            if (!under(b, t, span, h)) continue;
            if (vault && under(b, t + 1, span, h) && under(b - 2, t + 1, span, h) && under(b + 2, t + 1, span, h)) continue;
            var paint = inward(op.paint(), alongZ ? b : 0, alongZ ? 0 : b);
            for (int i = 0; i < length; i++) set(alongZ ? x + k : x + i, y + t, alongZ ? z + i : z + k, paint);
        }
    }

    private void flight(Op op, int x, int y, int z, int X, int Z, int w, int h, int d) {
        int dx = STEP_X[op.dir()], dz = STEP_Z[op.dir()], steps = Math.min(h, dx != 0 ? w : d), across = dx != 0 ? d : w;
        Paint tread = stairs(op.paint(), op.dir(), false), below = stairs(op.paint(), op.dir() + 2 & 3, true);
        for (int s = 0; s < steps; s++) for (int a = 0; a < across; a++) {
            int i = dx > 0 ? x + s : dx < 0 ? X - s : x + a, k = dz > 0 ? z + s : dz < 0 ? Z - s : z + a;
            if (s > 0) set(i, y + s - 1, k, below, true, true);
            set(i, y + s, k, tread);
            for (int up = 1; up <= 3; up++) set(i, y + s + up, k, CLEAR, false, true);
        }
    }

    private void spiral(Op op, int x, int y, int z, int h) {
        Paint low = slab(op.paint(), false), high = slab(op.paint(), true);
        for (int t = 0; t < h; t++) {
            for (int s = 0; s < 8; s++) {
                int step = s - 2 * t & 7;
                set(x + RING_X[s], y + t, z + RING_Z[s], step == 0 ? low : step == 1 ? high : CLEAR);
            }
            set(x + 1, y + t, z + 1, op.ridge());
        }
    }

    // ---- Roofs ----

    /**
     * Every roof is a surface over its outline. {@code rise} tells how far a column lies from the eaves in
     * whole or half steps, {@code heading} which way it climbs. The rest is the same for all of them.
     */
    private void roof(Op op) {
        var b = op.box();
        int o = op.over(), x = b.x() - o, z = b.z() - o, y = b.y(), Y = b.Y();
        int w = b.X() - b.x() + 1 + 2 * o, d = b.Z() - b.z() + 1 + 2 * o;
        Paint stairs = op.paint(), ridge = op.ridge();
        boolean half = kind(stairs).equals("slab"), shed = op.word().equals("shed"), hip = op.word().equals("hip"), alongX = op.dir() == 0;
        int span = alongX ? d : w;
        // A gambrel is steep on the outer half of each side and flat above.
        int knee = op.word().equals("gambrel") ? Math.max(o + 1, ((span + 1) / 2 + 1) / 2) : Integer.MAX_VALUE;
        Plan inset = (i, k) -> shed ? switch (op.dir()) { case 1 -> i; case 3 -> w - 1 - i; case 2 -> k; default -> d - 1 - k; }
                : hip ? Math.min(Math.min(i, w - 1 - i), Math.min(k, d - 1 - k))
                : alongX ? Math.min(k, d - 1 - k) : Math.min(i, w - 1 - i);
        Plan heading = (i, k) -> {
            if (shed) return op.dir();
            int side = Math.min(k, d - 1 - k), end = Math.min(i, w - 1 - i);
            if (hip ? side <= end : alongX) return k <= d - 1 - k ? 2 : 0;
            return i <= w - 1 - i ? 1 : 3;
        };
        int across = hip ? Math.min(w, d) : span, middle = shed || across % 2 == 0 ? -1 : (across - 1) / 2;
        // Height in half blocks above y, even for a whole block or a lower slab.
        IntUnaryOperator rise = n -> half ? n - o : n < knee ? 2 * (n - o) : 2 * (knee - o) + n - knee;
        IntUnaryOperator level = n -> y + Math.floorDiv(rise.applyAsInt(n), 2);
        var flat = slab(ridge, false);
        for (int k = 0; k < d; k++) for (int i = 0; i < w; i++) {
            int n = inset.at(i, k), at = level.applyAsInt(n);
            boolean odd = (rise.applyAsInt(n) & 1) == 1;
            if (at > Y) set(x + i, Y, z + k, flat);
            else if (n == middle && !half && n < knee) set(x + i, at, z + k, given(flat, "axis", (hip ? w >= d : alongX) ? "x" : "z"));
            else if (half) set(x + i, at, z + k, slab(stairs, odd));
            else if (n >= knee) set(x + i, at, z + k, slab(ridge, odd));
            else set(x + i, at, z + k, stairs(stairs, heading.at(i, k), false));
        }
        if (op.wall() != null) gables(op, x, z, w, d, (i, k) -> Math.min(level.applyAsInt(inset.at(i, k)) - 1, Y));
        // Each course that lies higher than the one before rests on a turned piece beside that one.
        for (int k = 0; k < d; k++) for (int i = 0; i < w; i++) {
            int n = inset.at(i, k), at = level.applyAsInt(n);
            if (n == 0 || at > Y || level.applyAsInt(n - 1) == at) continue;
            var under = half ? slab(stairs, true) : n >= knee ? slab(ridge, true) : stairs(stairs, heading.at(i, k) + 2 & 3, true);
            set(x + i, at - 1, z + k, under, true, true);
        }
    }

    private void gables(Op op, int x, int z, int w, int d, Plan below) {
        int o = op.over();
        boolean shed = op.word().equals("shed"), endsX = shed ? op.dir() % 2 == 0 : op.dir() == 0;
        // The two planes across the ridge, for a shed also the high side.
        if (endsX) for (int k = o; k < d - o; k++) {
            column(op, x, z, o, k, below);
            if (w - 1 - o > o) column(op, x, z, w - 1 - o, k, below);
        } else for (int i = o; i < w - o; i++) {
            column(op, x, z, i, o, below);
            if (d - 1 - o > o) column(op, x, z, i, d - 1 - o, below);
        }
        if (!shed) return;
        if (endsX) for (int i = o; i < w - o; i++) column(op, x, z, i, op.dir() == 0 ? o : d - 1 - o, below);
        else for (int k = o; k < d - o; k++) column(op, x, z, op.dir() == 3 ? o : w - 1 - o, k, below);
    }
    private void column(Op op, int x, int z, int i, int k, Plan below) {
        int top = below.at(i, k);
        for (int j = op.box().y(); j <= top; j++) set(x + i, j, z + k, op.wall(), true, false);
    }

    private void mirror(Op op) {
        int from = Math.min(op.box().x(), op.box().X()), to = Math.max(op.box().x(), op.box().X());
        boolean deep = op.dir() == 1;
        int code = deep ? 6 : 4, across = deep ? width : depth;
        for (int v = 0; v < height; v++) for (int a = from, b = to; a < b; a++, b--) for (int c = 0; c < across; c++) {
            int source = v * plane + (deep ? a * width + c : c * width + a), target = v * plane + (deep ? b * width + c : c * width + b);
            cells[target] = (char) states.turned(cells[source], code);
        }
    }
}
