package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The closed grammar of a drawing, see docs/ASTRA_DRAWING.md. Text in, bounded operations out. Nothing is
 * drawn here. Follows controller/src/drawing-strokes.ts, both run the same golden vectors.
 */
final class DrawingStrokes {
    /** What one kind of drawing may use. writes and placed are counted before any cell is touched. */
    record Limits(int min, int max, int height, int blocks, int minStrokes, int strokes, int writes, int placed) {}
    record Cell(int x, int y, int z) {}
    /** One line of a review. stroke counts from 1 and is 0 when there is none, at may be null. */
    record Remark(String code, String text, int stroke, Cell at) {}

    /** Weighted picks of state numbers. One pick is a plain block. */
    record Paint(int[] picks, boolean checker) {}
    /** Two inclusive corners. */
    record Box(int x, int y, int z, int X, int Y, int Z) {}
    /** Copies of a row, each moved on by the same step. */
    record Row(int more, int dx, int dy, int dz) {}
    /** dir is a heading 0..3, or 0 for x and 1 for z. code holds quarter turns, plus 4 for a mirrored copy. */
    record Op(int stroke, String word, int dir, int over, Box box, Paint paint, Paint ridge, Paint wall, Part part, int code,
              List<Row> rows, long work, long placed) {}
    static final class Part {
        final String name;
        final List<Op> ops = new ArrayList<>();
        int width, depth, level = 1;
        long work, placed;
        Part(String name) { this.name = name; }
    }

    /** The characters of a stroke. The grammar below decides what they mean. */
    static final Pattern STROKE = Pattern.compile("[a-z][a-z0-9_=,*\\[\\] -]{0,159}");
    static final int MAX_PARTS = 32, MAX_LEVEL = 4, MAX_ROWS = 3, MAX_ISSUES = 8;
    private static final Pattern INTEGER = Pattern.compile("0|-?[1-9][0-9]{0,2}");
    private static final Pattern BLOCK = Pattern.compile(
            "([a-z][a-z0-9_]{0,47})(?:\\[([a-z0-9_]+=[a-z0-9_]+(?:,[a-z0-9_]+=[a-z0-9_]+)*)])?");
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,15}");
    private static final Set<String> BOXES = Set.of("walls", "hollow", "frame", "floor", "ceiling", "crenels", "line", "cylinder",
            "tube", "cone", "dome", "sphere", "ball", "arch", "vault", "stairs_up", "spiral");
    private static final Set<String> ROOFS = Set.of("gable", "gambrel", "shed", "hip", "pyramid");

    private static final class Refused extends Exception {
        final String code;
        Refused(String code, String text) { super(text, null, false, false); this.code = code; }
    }

    final List<Op> ops = new ArrayList<>();
    final List<Remark> issues = new ArrayList<>();
    final List<Integer> sorted = new ArrayList<>();
    private final int width, depth;
    private final Limits limits;
    private final DrawingStates states;
    private final Set<String> allowed;
    private final Map<String, Part> parts = new HashMap<>();
    private Part open;
    private int opened;
    private Op last;
    /** The stroke before was refused, so its repeats have no fault of their own. */
    private boolean lost;
    private long work, placed;

    /** Read all strokes. Stops at eight issues, or as soon as the work would pass its limit. */
    DrawingStrokes(List<String> strokes, int width, int depth, Limits limits, DrawingStates states, Set<String> allowed) {
        this.width = width;
        this.depth = depth;
        this.limits = limits;
        this.states = states;
        this.allowed = allowed;
        // Unknown names in one drawing are reported once.
        var told = new HashSet<String>();
        boolean stopped = false;
        for (int i = 0; i < strokes.size() && issues.size() < MAX_ISSUES && !stopped; i++) {
            try {
                stroke(strokes.get(i), i + 1);
            } catch (Refused refused) {
                stopped = refused.code.equals("work");
                if (stopped || refused.code.equals("syntax") || !told.contains(refused.getMessage()))
                    issues.add(new Remark(refused.code, "stroke " + (i + 1) + ": " + refused.getMessage(), i + 1, null));
                told.add(refused.getMessage());
                if (strokes.get(i) == null || !strokes.get(i).startsWith("repeat ")) {
                    last = null;
                    lost = true;
                }
            }
        }
        if (open != null && issues.size() < MAX_ISSUES && !stopped)
            issues.add(new Remark("part", "part " + open.name + " has no end", opened, null));
    }

    private void stroke(String text, int stroke) throws Refused {
        if (text == null || !STROKE.matcher(text).matches()) throw new Refused("syntax", "not a stroke of the drawing language");
        var words = new ArrayList<>(List.of(text.split(" ", -1)));
        if (!words.getFirst().equals("repeat")) lost = false;
        switch (words.getFirst()) {
            case "part" -> {
                var name = words.size() > 1 ? words.get(1) : "";
                var before = open;
                // A refused part is opened all the same, so its own strokes and its end are not reported again.
                open = new Part(name);
                opened = stroke;
                last = null;
                if (before != null) parts.put(before.name, before);
                if (words.size() != 2 || !NAME.matcher(name).matches()) throw new Refused("syntax", "one part name expected");
                if (before != null) throw new Refused("part", "part " + before.name + " has no end");
                if (parts.containsKey(name)) throw new Refused("part", "there are two parts " + name);
                if (parts.size() >= MAX_PARTS) throw new Refused("part", "more than " + MAX_PARTS + " parts");
            }
            case "end" -> {
                if (words.size() != 1) throw new Refused("syntax", "not a stroke of the drawing language");
                if (open == null) throw new Refused("part", "end without a part");
                var part = open;
                open = null;
                last = null;
                // A part with a faulty stroke is known all the same, so its uses are not reported again.
                parts.put(part.name, part);
                if (part.ops.isEmpty() && issues.isEmpty()) throw new Refused("part", "part " + part.name + " is empty");
            }
            case "repeat" -> {
                int[] n = numbers(words.subList(1, words.size()), 4, -127, 127);
                if (n[0] < 1) throw new Refused("syntax", "at least one copy expected");
                if (lost) return;
                if (last == null) throw new Refused("part", "nothing to repeat");
                if (last.rows.size() >= MAX_ROWS) throw new Refused("part", "more than three repeats in a row");
                var before = last;
                var rows = new ArrayList<>(before.rows);
                rows.add(new Row(n[0], n[1], n[2], n[3]));
                last = new Op(before.stroke, before.word, before.dir, before.over, before.box, before.paint, before.ridge, before.wall,
                        before.part, before.code, List.copyOf(rows), before.work, before.placed);
                var target = open == null ? ops : open.ops;
                target.set(target.size() - 1, last);
                add(before, n[0]);
            }
            case "mirror" -> {
                if (open != null) throw new Refused("part", "mirror cannot stand in a part");
                int dir = axis(words.size() > 1 ? words.get(1) : ""), size = dir == 1 ? depth : width;
                int[] span = words.size() == 2 ? new int[] {0, size - 1} : numbers(words.subList(2, words.size()), 2, 0, size - 1);
                long cells = ((long) width * depth * limits.height + 1) / 2;
                ops.add(new Op(stroke, "mirror", dir, 0, new Box(span[0], 0, 0, span[1], 0, 0), null, null, null, null, 0, List.of(), cells, 0));
                last = null;
                count(cells, 0);
            }
            default -> {
                var op = read(words, stroke);
                if (op.part != null && op.part.level >= MAX_LEVEL && open != null)
                    throw new Refused("part", "parts nested more than " + MAX_LEVEL + " deep");
                (open == null ? ops : open.ops).add(op);
                last = op;
                add(op, 1);
            }
        }
    }

    private Op read(List<String> words, int stroke) throws Refused {
        var word = words.getFirst();
        if (ROOFS.contains(word)) {
            words.removeFirst();
            int dir = word.equals("gable") || word.equals("gambrel") ? axis(next(words)) : word.equals("shed") ? heading(next(words)) : 0;
            int over = !words.isEmpty() && words.getFirst().matches("o[1-3]") ? words.removeFirst().charAt(1) - '0' : 0;
            var stairs = paint(words);
            var ridge = paint(words);
            var wall = words.size() > 6 ? paint(words) : null;
            boolean hip = word.equals("hip") || word.equals("pyramid");
            if (wall != null && hip) throw new Refused("syntax", word + " takes two blocks");
            var b = box(words, word, stroke);
            if (word.equals("gambrel") && !slabs(ridge)) throw new Refused("syntax", "gambrel needs a slab as its second block");
            long w = b.X - b.x + 1 + 2L * over, d = b.Z - b.z + 1 + 2L * over, h = b.Y - b.y + 1 + over;
            return new Op(stroke, hip ? "hip" : word, dir, over, b, stairs, ridge, wall, null, 0, List.of(), 3 * w * d + 2 * (w + d) * h, 1);
        }
        if (word.equals("put")) {
            if (words.size() < 2 || !NAME.matcher(words.get(1)).matches()) throw new Refused("syntax", "part name expected");
            var part = parts.get(words.get(1));
            if (part == null) throw new Refused("part", "there is no part " + words.get(1));
            boolean mz = drop(words, "mz"), mx = drop(words, "mx");
            int turn = 0;
            for (int i = 0; i < 4; i++) if (drop(words, "r" + 90 * i)) { turn = i; break; }
            int[] at = numbers(words.subList(Math.min(2, words.size()), words.size()), 3, -128, 255);
            // Swapping north and south is half a turn and a swap of east and west. Both swaps are half a turn.
            int code = (mz ? turn + 2 & 3 : turn) + (mx != mz ? 4 : 0);
            int w = code % 2 == 1 ? part.depth : part.width, d = code % 2 == 1 ? part.width : part.depth;
            return new Op(stroke, "put", 0, 0, new Box(at[0], at[1], at[2], at[0] + w - 1, at[1], at[2] + d - 1), null, null, null, part, code,
                    List.of(), part.work, part.placed);
        }
        int dir = 0;
        String shape = "";
        if (BOXES.contains(word)) {
            shape = words.removeFirst();
            if (word.equals("arch") || word.equals("vault")) dir = axis(next(words));
            else if (word.equals("stairs_up")) dir = heading(next(words));
        }
        var main = paint(words);
        var post = shape.equals("spiral") ? paint(words) : null;
        var b = box(words, shape, stroke);
        long w = Math.abs(b.X - b.x) + 1, h = Math.abs(b.Y - b.y) + 1, d = Math.abs(b.Z - b.z) + 1;
        if (shape.equals("spiral") && (w != 3 || d != 3)) throw new Refused("syntax", "spiral needs a box of 3 by 3");
        if (shape.equals("spiral") && !slabs(main)) throw new Refused("syntax", "spiral needs a slab as its first block");
        return new Op(stroke, shape, dir, 0, b, main, post, null, null, 0, List.of(), workOf(shape, w, h, d), 1);
    }

    /** An upper bound for the cells one stroke touches. Every painter loop stays inside it. */
    private static long workOf(String shape, long w, long h, long d) {
        return switch (shape) {
            case "walls", "crenels" -> 2 * (w + d) * h;
            case "hollow" -> 2 * (w * d + (w + d) * h);
            case "frame" -> 4 * (w + h + d);
            case "floor", "ceiling" -> w * d;
            case "line" -> w + h + d;
            case "stairs_up" -> 5 * w * d;
            default -> w * h * d;
        };
    }

    /** Count an operation, or {@code copies} more rows of one already counted. */
    private void add(Op op, int copies) throws Refused {
        long times = copies;
        for (var row : op.rows) times *= row.more + 1;
        if (open == null) { count(op.work * times, op.placed * times); return; }
        open.work += op.work * times;
        open.placed += op.placed * times;
        check(open.work, open.placed);
        if (op.part != null) open.level = Math.max(open.level, op.part.level + 1);
        // The box of a part runs from 0 0 0 to its largest coordinates, copies included.
        var grown = open.ops.getLast();
        int x = Math.max(grown.box.x, grown.box.X) + grown.over, z = Math.max(grown.box.z, grown.box.Z) + grown.over;
        for (var row : grown.rows) { x += Math.max(0, row.more * row.dx); z += Math.max(0, row.more * row.dz); }
        open.width = Math.max(open.width, Math.max(x + 1, 1));
        open.depth = Math.max(open.depth, Math.max(z + 1, 1));
    }
    private void count(long cells, long copies) throws Refused {
        work += cells;
        placed += copies;
        check(work, placed);
    }
    private void check(long cells, long copies) throws Refused {
        if (cells > limits.writes) throw new Refused("work", "the drawing writes " + cells + " cells, at most " + limits.writes);
        if (copies > limits.placed) throw new Refused("work", "the drawing places " + copies + " strokes, at most " + limits.placed);
    }

    // ---- Words ----

    private static String next(List<String> words) { return words.isEmpty() ? "" : words.removeFirst(); }
    private static boolean drop(List<String> words, String word) {
        if (words.isEmpty() || !words.getLast().equals(word)) return false;
        words.removeLast();
        return true;
    }
    private boolean slabs(Paint paint) {
        for (int pick : paint.picks) if (!states.at(pick).row().shape().equals("slab")) return false;
        return true;
    }
    private static int axis(String word) throws Refused {
        if (word.equals("x")) return 0;
        if (word.equals("z")) return 1;
        throw new Refused("syntax", "x or z expected");
    }
    private static int heading(String word) throws Refused {
        int at = DrawingStates.FACINGS.indexOf(word);
        if (at < 0) throw new Refused("syntax", "north, east, south or west expected");
        return at;
    }
    private static int[] numbers(List<String> words, int count, int low, int high) throws Refused {
        if (words.size() != count) throw new Refused("syntax", count + " numbers expected at the end");
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            int n = INTEGER.matcher(words.get(i)).matches() ? Integer.parseInt(words.get(i)) : Integer.MAX_VALUE;
            if (n < low || n > high) throw new Refused("syntax", "whole numbers from " + low + " to " + high + " expected");
            result[i] = n;
        }
        return result;
    }
    /** Lower corner first. A line keeps its direction. */
    private Box box(List<String> words, String word, int stroke) throws Refused {
        int[] n = numbers(words, 6, -128, 255);
        if (word.equals("line")) return new Box(n[0], n[1], n[2], n[3], n[4], n[5]);
        if (n[0] > n[3] || n[1] > n[4] || n[2] > n[5]) sorted.add(stroke);
        return new Box(Math.min(n[0], n[3]), Math.min(n[1], n[4]), Math.min(n[2], n[5]),
                Math.max(n[0], n[3]), Math.max(n[1], n[4]), Math.max(n[2], n[5]));
    }

    private Paint paint(List<String> words) throws Refused {
        var first = words.isEmpty() ? "" : words.getFirst();
        boolean mode = first.equals("mix") || first.equals("checker");
        if (mode) words.removeFirst();
        if (words.isEmpty()) throw new Refused("syntax", "no block named");
        var entries = list(words.removeFirst());
        if (entries.size() == 1 && !mode) return new Paint(new int[] {block(entries.getFirst())}, false);
        if (entries.size() < 2 || entries.size() > 6) throw new Refused("syntax", "a mix needs two to six blocks");
        var picks = new ArrayList<Integer>();
        for (var entry : entries) {
            int n = entry.length(), weight = 1;
            if (n > 1 && entry.charAt(n - 2) == '*' && entry.charAt(n - 1) >= '1' && entry.charAt(n - 1) <= '9') {
                weight = entry.charAt(n - 1) - '0';
                entry = entry.substring(0, n - 2);
            }
            int number = block(entry);
            for (int i = 0; i < weight; i++) picks.add(number);
        }
        return new Paint(picks.stream().mapToInt(Integer::intValue).toArray(), first.equals("checker"));
    }

    /** Commas between brackets belong to the properties. */
    private static List<String> list(String text) {
        var result = new ArrayList<String>();
        int from = 0;
        boolean inside = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '[') inside = true;
            else if (c == ']') inside = false;
            else if (c == ',' && !inside) { result.add(text.substring(from, i)); from = i + 1; }
        }
        result.add(text.substring(from));
        return result;
    }

    private int block(String text) throws Refused {
        var form = BLOCK.matcher(text);
        if (!form.matches()) throw new Refused("syntax", "cannot read the block");
        String id = form.group(1), pairs = form.group(2);
        if (id.equals("air") || id.equals("clear")) {
            if (pairs != null) throw new Refused("property", id + " has no properties");
            return 1;
        }
        var row = BlockFamilies.row(id);
        if (row == null) throw new Refused("block", "unknown block " + id);
        if (allowed != null && !allowed.contains(id) && !allowed.contains(row.item())) throw new Refused("material", id + " is not offered");
        var props = new HashMap<String, String>();
        if (pairs != null) for (var pair : pairs.split(",")) {
            int equal = pair.indexOf('=');
            String key = pair.substring(0, equal), value = pair.substring(equal + 1);
            if (key.length() > 24 || value.length() > 16) throw new Refused("syntax", "cannot read the block");
            var values = row.props().get(key);
            if (values == null) throw new Refused("property", id + " has no " + key);
            if (!values.contains(value)) throw new Refused("property", id + " has no " + key + "=" + value);
            if (props.put(key, value) != null) throw new Refused("property", id + " names " + key + " twice");
        }
        return states.number(id, props);
    }
}
