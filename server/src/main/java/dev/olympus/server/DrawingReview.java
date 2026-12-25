package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import dev.olympus.server.DrawingStates.Needs;
import dev.olympus.server.DrawingStrokes.Cell;
import dev.olympus.server.DrawingStrokes.Remark;

import static dev.olympus.server.DrawingStates.*;

/**
 * The painted cells of a drawing and what is said about them: size, falling and floating blocks. {@link
 * DrawingFittings} puts orientation and holders right first, {@link DrawingWalk} looks for ways in after it.
 * Follows controller/src/drawing-check.ts. Every pass visits each cell a fixed number of times.
 */
final class DrawingReview {
    private static final int MAX_NOTES = 24, MAX_ADVICE = 8;
    private static final Map<String, String> NOTES = Map.of("turned", "turned to its holder", "hung", "hung or set down where it is held",
            "mounted", "moved to the wall", "dropped", "taken out, nothing holds it", "soil", "laid under a plant",
            "buried", "turned to bare ground, a block lies on it");
    private static final Pattern SPREADING = Pattern.compile("grass_block|mycelium|(?:crimson|warped)_nylium");

    /** Covered floor of one height and how much of it can be reached. */
    record Storey(int y, int floor, int reached) {}
    private record Kind(String code, String name) {}
    private static final class Tally { String text; int count = 1, at; }

    final List<Remark> issues = new ArrayList<>(), notes = new ArrayList<>(), advice = new ArrayList<>();
    /** Flat roofs and terraces where monsters appear, each with a cell for a torch. */
    final List<Remark> night = new ArrayList<>();
    final List<Storey> storeys = new ArrayList<>();
    final char[] cells;
    final int w, d, h, plane;
    final DrawingStates states;
    final AstraDrawing.Options options;
    int blocks, height;
    /** Cells with a door, bed or ladder that is refused already. */
    final Set<Integer> flagged = new HashSet<>();
    private final Map<Kind, Tally> faults = new LinkedHashMap<>(), tallies = new LinkedHashMap<>();

    DrawingReview(char[] cells, int width, int depth, DrawingStates states, AstraDrawing.Options options) {
        this.cells = cells;
        w = width;
        d = depth;
        plane = width * depth;
        h = cells.length / plane;
        this.states = states;
        this.options = options;
    }

    void run() {
        new DrawingFittings(this).settle();
        buried();
        for (var fault : faults.entrySet()) {
            var f = fault.getValue();
            issue(fault.getKey().code, f.text + (f.count > 1 ? " (" + f.count + " in all)" : ""), f.at);
        }
        count();
        if (blocks == 0) { issue("empty", "the drawing holds no block", -1); return; }
        if (blocks > options.limits().blocks()) { issue("budget", blocks + " blocks, at most " + options.limits().blocks(), -1); return; }
        gravity();
        floating();
        count();
        new DrawingWalk(this).run();
        for (int i = 0; i < cells.length; i++) {
            var id = at(i).id();
            if ((id.equals("chest") || id.endsWith("_chest")) && has(i + plane, OPAQUE))
                advise("chest", "the lid of the chest at " + place(i) + " cannot open", i);
        }
        for (var entry : tallies.entrySet()) {
            if (notes.size() >= MAX_NOTES) break;
            var t = entry.getValue();
            var kind = entry.getKey();
            notes.add(new Remark(kind.code, kind.name + " at " + place(t.at) + " " + NOTES.get(kind.code)
                    + (t.count > 1 ? " (" + t.count + " in all)" : ""), 0, cell(t.at)));
        }
    }

    // ---- What is said ----

    static String more(long count, String what) { return " (" + count + " " + what + (count == 1 ? ")" : "s)"); }
    Cell cell(int i) { return new Cell(i % w, i / plane, i / w % d); }
    String place(int i) { return i % w + " " + i / plane + " " + i / w % d; }
    void issue(String code, String text, int at) {
        if (issues.size() < DrawingStrokes.MAX_ISSUES) issues.add(new Remark(code, text, 0, at < 0 ? null : cell(at)));
    }
    void advise(String code, String text, int at) {
        if (advice.size() < MAX_ADVICE) advice.add(new Remark(code, text, 0, cell(at)));
    }
    void note(String code, String id, int at) { tally(tallies, new Kind(code, id), "", at); }
    /** A door, bed or ladder that cannot stay where it was drawn. One reason for each kind and block. */
    void broken(String code, String id, String what, int at) {
        flagged.add(at);
        tally(faults, new Kind(code, id), id + " " + what + " at " + place(at), at);
    }
    private static void tally(Map<Kind, Tally> all, Kind kind, String text, int at) {
        var known = all.get(kind);
        if (known != null) { known.count++; return; }
        var first = new Tally();
        first.text = text;
        first.at = at;
        all.put(kind, first);
    }

    // ---- Cells ----

    State at(int i) { return states.at(cells[i]); }
    /** The neighbour in a heading, or -1 beyond the plot. */
    int beside(int i, int heading) {
        int x = i % w + STEP_X[heading], z = i / w % d + STEP_Z[heading];
        return x < 0 || z < 0 || x >= w || z >= d ? -1 : i + STEP_X[heading] + STEP_Z[heading] * w;
    }
    int traits(int i) { return i < 0 || i >= cells.length ? PASS : at(i).traits(); }
    boolean has(int i, int trait) { return (traits(i) & trait) != 0; }
    /** Untouched cells of layer 0 are the ground of the site. So is everything below. */
    boolean ground(int i) { return i < 0 || i < plane && cells[i] == 0; }
    /** What stands below: the traits of a block, or a sturdy floor for the ground. */
    int under(int i) { return ground(i - plane) ? TOP | HOLD | UP | POST : traits(i - plane); }
    boolean filled(int i) { return i >= 0 && i < cells.length && cells[i] > 1; }
    boolean solid(int i) { return filled(i) && !has(i, PASS); }

    // ---- Structure ----

    /** Paths, fields and grass do not last below a block. They become what the game would make of them. */
    private void buried() {
        var known = options.allowed();
        for (int i = 0; i + plane < cells.length; i++) {
            if (cells[i] < 2 || cells[i + plane] < 2) continue;
            var id = at(i).id();
            boolean path = id.equals("dirt_path") || id.equals("farmland");
            if (path ? has(i + plane, PASS) : !SPREADING.matcher(id).matches() || !has(i + plane, UNDER) || !has(i + plane, OPAQUE | HALF)) continue;
            var bare = id.endsWith("_nylium") ? "netherrack" : "dirt";
            if (!path && known != null && !known.contains(bare)) continue;
            cells[i] = (char) states.number(bare, Map.of());
            note("buried", id, i);
        }
    }

    private void count() {
        int top = -1;
        blocks = 0;
        for (int i = 0; i < cells.length; i++) if (cells[i] > 1) { blocks++; top = i; }
        height = top < 0 ? 0 : top / plane + 1;
    }

    private void gravity() {
        int first = -1, count = 0;
        for (int i = plane; i < cells.length; i++) {
            if (!has(i, FALL) || ground(i - plane) || filled(i - plane) && !at(i - plane).row().shape().equals("plant")) continue;
            if (first < 0) first = i;
            count++;
        }
        if (count > 0) issue("gravity", at(first).id() + " falls at " + place(first) + more(count, "block"), first);
    }

    private int[] queue;
    private int tail;
    private BitSet seen;

    /** Everything must hang together with the ground through blocks that hold others. */
    private void floating() {
        queue = new int[blocks];
        seen = new BitSet(cells.length);
        tail = 0;
        int head = 0;
        for (int i = 0; i < plane; i++) {
            visit(i);
            if (cells[i] == 0) visit(i + plane);
        }
        while (head < tail) spread(queue[head++], false);
        for (int i = 0; tail < blocks && i < cells.length; i++) {
            if (cells[i] < 2 || seen.get(i)) continue;
            int from = tail;
            visit(i);
            while (head < tail) spread(queue[head++], true);
            int[] loose = Arrays.copyOfRange(queue, from, tail);
            if (loose.length <= options.forgive()) {
                note("dropped", at(i).id(), i);
                for (int n : loose) cells[n] = 1;
            } else if (Arrays.stream(loose).noneMatch(flagged::contains))
                issue("floating", "floating at " + place(i) + more(loose.length, "block"), i);
        }
        queue = null;
        seen = null;
    }
    private void visit(int i) {
        if (i < 0 || i >= cells.length || cells[i] < 2 || seen.get(i)) return;
        seen.set(i);
        queue[tail++] = i;
    }
    private void spread(int i, boolean all) {
        var s = at(i);
        if (!all && !s.has(HOLD)) {
            // The other half of a door, bed or flower stands with the first one.
            if (s.needs() == Needs.DOOR || s.needs() == Needs.TALL) visit(i + ("lower".equals(s.props().get("half")) ? plane : -plane));
            else if (s.needs() == Needs.BED && states.heading(cells[i]) >= 0)
                visit(beside(i, states.heading(cells[i]) + ("foot".equals(s.props().get("part")) ? 0 : 2) & 3));
            return;
        }
        int x = i % w, z = i / w % d;
        if (x > 0) visit(i - 1);
        if (x < w - 1) visit(i + 1);
        if (z > 0) visit(i - w);
        if (z < d - 1) visit(i + w);
        visit(i - plane);
        visit(i + plane);
    }
}
