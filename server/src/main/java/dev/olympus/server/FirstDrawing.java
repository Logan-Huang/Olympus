package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import dev.olympus.server.DrawingStrokes.Cell;
import dev.olympus.server.DrawingStrokes.Remark;

/**
 * Version 1 of the drawing language to the letter, so old drawings keep their meaning: cuboids of plain blocks,
 * everything solid, a way in at y=1 and four covered cells. Follows {@code first} in controller/src/house-drawing.ts.
 */
final class FirstDrawing {
    private final int w, d, plane, total, height, budget, writes;
    private final Set<String> allowed;
    private final DrawingStates states = new DrawingStates();
    private final char[] cells;
    private final List<Remark> issues = new ArrayList<>();
    private boolean[] seen;
    private int[] queue;
    private int tail;

    FirstDrawing(int width, int depth, boolean house, Set<String> allowed) {
        w = width;
        d = depth;
        plane = w * d;
        height = house ? 9 : 32;
        budget = house ? 384 : 32_768;
        writes = house ? 6000 : 262_144;
        total = plane * height;
        this.allowed = allowed;
        cells = new char[total];
    }

    /** Every stroke has the form of version 1 already. */
    AstraDrawing.Reviewed review(List<String> strokes) {
        int work = 0;
        for (int n = 1; n <= strokes.size(); n++) {
            var parts = strokes.get(n - 1).split(" ");
            var item = parts[0];
            int[] at = new int[6];
            for (int i = 0; i < 6; i++) at[i] = Integer.parseInt(parts[i + 1]);
            int x = at[0], y = at[1], z = at[2], u = at[3], v = at[4], t = at[5];
            if (!item.equals("air") && allowed != null && !allowed.contains(item)) refuse("material", "stroke " + n + ": " + item + " is not offered", n);
            else if (x > u || y > v || z > t || u >= w || t >= d || v >= height) refuse("outside", "stroke " + n + " leaves the plot", n);
            else work += (u - x + 1) * (v - y + 1) * (t - z + 1);
            if (work > writes) refuse("work", "the drawing writes more than " + writes + " cells", n);
            if (!issues.isEmpty()) return AstraDrawing.refused(issues, List.of(), true);
            char state = (char) (item.equals("air") ? 1 : states.number(item, java.util.Map.of()));
            for (int j = y; j <= v; j++) for (int k = z; k <= t; k++) {
                int row = j * plane + k * w;
                Arrays.fill(cells, row + x, row + u + 1, state);
            }
        }
        int blocks = 0, top = -1;
        for (int i = 0; i < total; i++) if (cells[i] > 1) { blocks++; top = i; }
        int layers = top < 0 ? 0 : top / plane + 1, covered = 0;
        if (blocks == 0) refuse("empty", "the drawing holds no block", 0);
        else if (blocks > budget) refuse("budget", blocks + " blocks, at most " + budget, 0);
        else if (hangsTogether(blocks)) {
            covered = covered();
            if (covered < 4) refuse("interior", "only " + covered + " covered floor cells within reach, at least 4 needed", 0);
            // Version 1 never told untouched from cleared.
            for (int i = 0; i < total; i++) if (cells[i] == 0) cells[i] = 1;
        }
        var storeys = covered < 4 ? List.<DrawingReview.Storey>of() : List.of(new DrawingReview.Storey(1, covered, covered));
        return AstraDrawing.finish(w, d, layers, blocks, cells, states, storeys, issues, List.of(), List.of(), List.of(), true);
    }

    private void refuse(String code, String text, int stroke) { issues.add(new Remark(code, text, stroke, null)); }
    private boolean filled(int i) { return i < total && cells[i] > 1; }

    /** Every mass must have a chain of clickable neighbours to the ground. */
    private boolean hangsTogether(int blocks) {
        seen = new boolean[total];
        queue = new int[Math.max(blocks, plane)];
        tail = 0;
        for (int i = 0; i < plane; i++) visit(i);
        for (int head = 0; head < tail; head++) {
            int i = queue[head], x = i % w, z = i / w % d;
            if (x > 0) visit(i - 1);
            if (x < w - 1) visit(i + 1);
            if (z > 0) visit(i - w);
            if (z < d - 1) visit(i + w);
            visit(i - plane);
            visit(i + plane);
        }
        if (tail == blocks) return true;
        int i = 0;
        while (!filled(i) || seen[i]) i++;
        issues.add(new Remark("floating", "floating at " + i % w + " " + i / plane + " " + i / w % d, 0, new Cell(i % w, i / plane, i / w % d)));
        return false;
    }
    private void visit(int i) {
        if (i < 0 || i >= total || seen[i] || cells[i] < 2) return;
        seen[i] = true;
        queue[tail++] = i;
    }

    private int covered() {
        seen = new boolean[total];
        tail = 0;
        for (int i = 0; i < plane; i++) if (edge(i)) step(i);
        int covered = 0;
        for (int head = 0; head < tail; head++) {
            int i = queue[head], x = i % w, z = i / w;
            if (x > 0) step(i - 1);
            if (x < w - 1) step(i + 1);
            if (z > 0) step(i - w);
            if (z < d - 1) step(i + w);
            if (!filled(i) || edge(i)) continue;
            for (int y = 3; y < height; y++) if (filled(i + y * plane)) { covered++; break; }
        }
        return covered;
    }
    private void step(int i) {
        if (seen[i] || filled(i + plane) || filled(i + 2 * plane)) return;
        seen[i] = true;
        queue[tail++] = i;
    }
    private boolean edge(int i) { return i < w || i >= plane - w || i % w == 0 || i % w == w - 1; }
}
