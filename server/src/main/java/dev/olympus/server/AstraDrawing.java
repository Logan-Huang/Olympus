package dev.olympus.server;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import dev.olympus.server.DrawingStrokes.Limits;
import dev.olympus.server.DrawingStrokes.Remark;

/**
 * Astra's drawings on the server: the one entry for a drawing that came in as data. The language is described in
 * docs/ASTRA_DRAWING.md, controller/src/house-drawing.ts follows the same rules and both run the same golden
 * vectors. A large drawing takes a good part of a second, so this never runs on the server thread.
 */
final class AstraDrawing {
    /** What a stroke may look like on the wire. */
    static final Pattern STROKE = DrawingStrokes.STROKE;
    /** The blocks of version 1. */
    private static final Pattern MATERIAL = Pattern.compile("sandstone|red_sandstone|cobblestone|cobbled_deepslate|stone|"
            + "stone_bricks|glass|glass_pane|bricks|dirt|crafting_table|bookshelf|chest|furnace|obsidian|enchanting_table|"
            + "(?:oak|birch|spruce|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar)_(?:log|planks|slab|fence)");
    private static final Pattern FIRST = Pattern.compile("([a-z][a-z_]{0,31})(?: (?:0|[1-9][0-9]?)){6}");
    private static final int FIRST_STROKES = 96, MAX_DOORWAYS = 16;

    /** A house the crew builds by itself. */
    static final Limits HOUSE = new Limits(5, 15, 14, 1024, 4, 128, 65_536, 4096);
    /** A design from the Studio. */
    static final Limits STUDIO = new Limits(7, 128, 96, 262_144, 4, 512, 8_388_608, 65_536);
    /** One part of a megabase. */
    static final Limits SECTION = new Limits(3, 128, 96, 262_144, 1, 512, 8_388_608, 65_536);

    /**
     * @param allowed item or block ids that may be used, null for everything in the table
     * @param open no rooms expected: a wall, road, bridge or garden
     * @param doorways boxes that must stay free and join the inside
     * @param forgive loose pieces up to this many blocks are taken out instead of refused
     */
    record Options(Limits limits, Set<String> allowed, boolean open, List<DrawingStrokes.Box> doorways, int forgive) {
        Options {
            allowed = allowed == null ? null : Set.copyOf(allowed);
            doorways = List.copyOf(doorways.subList(0, Math.min(doorways.size(), MAX_DOORWAYS)));
        }
        Options(Limits limits, Collection<String> allowed) { this(limits, allowed == null ? null : Set.copyOf(allowed), false, List.of(), 0); }
    }

    /**
     * @param cells palette numbers, x fastest, then z, then y. 0 is an untouched cell, 1 a cleared one
     * @param palette states without namespace
     * @param bill items the crew pays
     * @param issues reasons to refuse the drawing, none when it is fine
     * @param notes what was put right without asking
     * @param advice worth a repair, no reason to refuse
     * @param night open places where monsters appear at night, with a cell for a torch
     * @param legacy every stroke is version 1, so the version 1 rules applied
     */
    record Reviewed(int width, int depth, int height, int blocks, List<String> palette, char[] cells, Map<String, Integer> bill,
                    List<DrawingReview.Storey> storeys, List<Remark> issues, List<Remark> notes, List<Remark> advice, List<Remark> night,
                    boolean legacy) {}

    private AstraDrawing() {}

    static Reviewed review(Protocol.Drawing drawing, Options options) {
        var limits = options.limits;
        int w = drawing.width(), d = drawing.depth();
        var strokes = drawing.strokes();
        if (Math.min(w, d) < limits.min() || Math.max(w, d) > limits.max())
            return refused(new Remark("size", "width and depth must be whole numbers from " + limits.min() + " to " + limits.max(), 0, null));
        if (strokes.size() < limits.minStrokes() || strokes.size() > limits.strokes())
            return refused(new Remark("strokes", "a drawing has " + limits.minStrokes() + " to " + limits.strokes() + " strokes", 0, null));
        if (limits != SECTION && Math.max(w, d) <= (limits == HOUSE ? 11 : 64) && strokes.size() <= FIRST_STROKES
                && strokes.stream().allMatch(AstraDrawing::first)) return new FirstDrawing(w, d, limits == HOUSE, options.allowed).review(strokes);

        var states = new DrawingStates();
        var program = new DrawingStrokes(strokes, w, d, limits, states, options.allowed);
        if (!program.issues.isEmpty()) return refused(program.issues, List.of(), false);
        var painter = new DrawingPaint(w, d, limits.height(), states, strokes.size());
        painter.run(program.ops);
        var issues = new ArrayList<Remark>();
        var notes = new ArrayList<Remark>();
        for (int stroke : program.sorted.subList(0, Math.min(8, program.sorted.size())))
            notes.add(new Remark("sorted", "stroke " + stroke + " had its corners swapped", stroke, null));
        for (int stroke = 1; stroke <= strokes.size(); stroke++) {
            long lost = painter.lost[stroke], asked = painter.asked[stroke];
            if (lost == 0) continue;
            if (lost * 2 <= asked) {
                if (notes.size() < 24) notes.add(new Remark("clipped", "stroke " + stroke + " cut off at the plot edge"
                        + DrawingReview.more(lost, "cell"), stroke, null));
            } else if (issues.size() < DrawingStrokes.MAX_ISSUES)
                issues.add(new Remark("outside", "stroke " + stroke + " leaves the plot with " + lost + " of " + asked + " cells", stroke, null));
        }
        if (!issues.isEmpty()) return refused(issues, notes, false);
        // Layers above the highest block hold nothing to review.
        int top = painter.cells.length - 1;
        while (top > 0 && painter.cells[top] < 2) top--;
        var review = new DrawingReview(Arrays.copyOf(painter.cells, (top / (w * d) + 1) * w * d), w, d, states, options);
        review.run();
        notes.addAll(review.notes);
        return finish(w, d, review.height, review.blocks, review.cells, states, review.storeys, review.issues, notes, review.advice, review.night, false);
    }

    private static boolean first(String stroke) {
        var form = FIRST.matcher(stroke);
        return form.matches() && (form.group(1).equals("air") || MATERIAL.matcher(form.group(1)).matches());
    }
    private static Reviewed refused(Remark issue) { return refused(List.of(issue), List.of(), false); }
    static Reviewed refused(List<Remark> issues, List<Remark> notes, boolean legacy) {
        return new Reviewed(0, 0, 0, 0, List.of(), new char[0], Map.of(), List.of(), issues, notes, List.of(), List.of(), legacy);
    }

    /** Only the states that are left get a number, in the order in which they were first named. */
    static Reviewed finish(int w, int d, int height, int blocks, char[] all, DrawingStates states, List<DrawingReview.Storey> storeys,
                           List<Remark> issues, List<Remark> notes, List<Remark> advice, List<Remark> night, boolean legacy) {
        char[] cells = Arrays.copyOf(all, w * d * height), renumber = new char[states.size()];
        int[] counts = new int[states.size()];
        for (char v : cells) counts[v]++;
        var palette = new ArrayList<>(List.of("structure_void", "air"));
        var bill = new TreeMap<String, Integer>();
        renumber[1] = 1;
        for (int i = 2; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            var s = states.at(i);
            int units = counts[i] * states.units(i);
            if (units > 0) bill.merge(s.row().item(), units, Integer::sum);
            if (s.id().startsWith("potted_")) bill.merge("flower_pot", counts[i], Integer::sum);
            renumber[i] = (char) palette.size();
            palette.add(s.text());
        }
        for (int i = 0; i < cells.length; i++) cells[i] = renumber[cells[i]];
        return new Reviewed(w, d, height, blocks, palette, cells, bill, storeys, issues, notes, advice, night, legacy);
    }

    /** The drawing as a schematic. Untouched ground stays as it is, every other free cell is planned air. */
    static byte[] encode(Reviewed drawing, String title) throws IOException {
        if (!drawing.issues.isEmpty()) throw new IOException(drawing.issues.getFirst().text());
        int plane = drawing.width * drawing.depth;
        var palette = new LinkedHashMap<String, Integer>();
        for (var state : drawing.palette) palette.put("minecraft:" + state, palette.size());
        int[] cells = new int[drawing.cells.length];
        for (int i = 0; i < cells.length; i++) cells[i] = i >= plane && drawing.cells[i] == 0 ? 1 : drawing.cells[i];
        return TechSchematic.encode(drawing.width, drawing.height, drawing.depth, title, "astra", palette, cells);
    }
    private static byte[] checkedFile(Protocol.Drawing drawing, Collection<String> available) throws IOException {
        int w = drawing.width(), l = drawing.depth();
        if (w < 5 || w > 11 || l < 5 || l > 11 || drawing.file().length() > 30000 || !drawing.strokes().isEmpty())
            throw new IOException("Outside the surveyed envelope");
        byte[] bytes;
        try { bytes = java.util.Base64.getDecoder().decode(drawing.file()); }
        catch (IllegalArgumentException bad) { throw new IOException("Invalid schematic data"); }
        var model = SchematicFile.read(new ByteArrayInputStream(bytes), "schem");
        if (model.width() != w || model.length() != l || model.height() > 9
                || model.dataVersion() != TechSchematic.DATA_VERSION || model.entities() != 0 || model.blockEntities() != 0)
            throw new IOException("Invalid house schematic");
        var solid = new BitSet();
        for (int i = 0; i < model.cells().length; i++) {
            int index = model.cells()[i];
            if (index < 0) throw new IOException("Missing cell");
            String state = model.palette().get(index);
            if (state.equals("minecraft:air") || state.equals("minecraft:structure_void")) continue;
            if (!state.startsWith("minecraft:") || !MATERIAL.matcher(state.substring(10)).matches()
                    || !available.contains(state.substring(10))) throw new IOException("Unavailable material");
            solid.set(i);
        }
        validate(w, w*l, solid);
        return bytes;
    }

    private static void validate(int w, int plane, BitSet solid) throws IOException {
        if (solid.cardinality() > 384 || solid.isEmpty()) throw new IOException("Outside the construction budget");
        if (!reachable(w, plane, solid, false).equals(solid)) throw new IOException("Floating blocks");
        var access = reachable(w, plane, solid, true);
        int covered = 0;
        for (int i = 0; i < plane; i++) {
            if (!access.get(i) || !solid.get(i) || edge(i, w, plane)) continue;
            for (int above = i + 3 * plane; above < solid.length(); above += plane)
                if (solid.get(above)) { covered++; break; }
        }
        if (covered < 4) throw new IOException("No accessible covered interior");
    }

    private static boolean edge(int i, int w, int plane) {
        return i < w || i >= plane - w || i % w == 0 || i % w == w - 1;
    }

    private static BitSet reachable(int w, int plane, BitSet solid, boolean walk) {
        var visited = new BitSet();
        var queue = new ArrayDeque<Integer>();
        for (int i = 0; i < plane; i++) if (!walk || edge(i, w, plane)) queue.add(i);
        while (!queue.isEmpty()) {
            int i = queue.removeFirst();
            if (visited.get(i) || (walk ? solid.get(i + plane) || solid.get(i + 2 * plane) : !solid.get(i))) continue;
            visited.set(i);
            if (i % w > 0) queue.add(i - 1);
            if (i % w < w - 1) queue.add(i + 1);
            if (i % plane >= w) queue.add(i - w);
            if (i % plane < plane - w) queue.add(i + w);
            if (!walk) {
                if (i >= plane) queue.add(i - plane);
                queue.add(i + plane);
            }
        }
        return visited;
    }

    static byte[] encode(Protocol.Drawing drawing, Collection<String> available) throws IOException {
        if (drawing.file() != null) return checkedFile(drawing, available);
        return encode(review(drawing, new Options(HOUSE, available)), drawing.title() == null ? "Astra house" : drawing.title());
    }

    /**
     * Off-thread. Only a fully sourceable survival schematic gets a server-generated resume file. The message of a
     * refusal is one plain sentence of at most 200 characters, since the owner and the next request read it.
     */
    static SchematicPlan prepare(Path config, Protocol.Drawing drawing, AstraHouse.Survey survey,
                                 List<SchematicMaterials.Recipe> recipes) throws IOException {
        var bytes = encode(drawing, survey.materials());
        String name = "Astra-" + UUID.randomUUID() + ".schem";
        var model = SchematicFile.read(new ByteArrayInputStream(bytes), "schem");
        var plan = SchematicPlan.analyze(name, model, recipes, Map.of());
        var r = plan.report;
        // The survey knows what this crew can make, the report only what can be placed at all.
        for (var issue : r.skipped()) if (issue.tier().equals("impossible") || issue.tier().equals("unsupported")) {
            var why = "the crew cannot place " + issue.count() + " " + issue.block().replace("minecraft:", "") + ": " + issue.reason();
            throw new IOException(why.substring(0, Math.min(200, why.length())));
        }
        for (var need : new TreeMap<>(plan.bill).entrySet()) if (!survey.covers(Map.of(need.getKey(), need.getValue())))
            throw new IOException("the crew cannot supply " + need.getValue() + " " + need.getKey());
        if (!survey.covers(plan.bill)) throw new IOException("the crew cannot supply all these materials together");
        try {
            Path folder = config.resolve("olympus-blueprints");
            Files.createDirectories(folder);
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a folder");
            Files.write(folder.resolve(name), bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
        } catch (IOException unsaved) {
            // The original message may hold a path of this computer. The cause keeps it for the log.
            throw new IOException("the blueprint could not be saved", unsaved);
        }
        return plan;
    }
}
