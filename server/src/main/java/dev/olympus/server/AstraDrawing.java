package dev.olympus.server;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Decode only the requested local cells. Validation never adds a floor, wall, roof or substitute. */
final class AstraDrawing {
    static final Pattern STROKE = Pattern.compile("[a-z][a-z_]{0,31}(?: (?:0|[1-9][0-9]?)){6}");
    static final Pattern MATERIAL = Pattern.compile("sandstone|red_sandstone|cobblestone|cobbled_deepslate|stone|"
            + "stone_bricks|glass|glass_pane|bricks|dirt|crafting_table|bookshelf|chest|furnace|obsidian|enchanting_table|"
            + "(?:oak|birch|spruce|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar)_(?:log|planks|slab|fence)");
    private static final int HEIGHT = 9;

    static byte[] encode(Protocol.Drawing drawing, List<String> available) throws IOException {
        if (drawing.file() != null) return checkedFile(drawing, available);
        int w = drawing.width(), l = drawing.depth();
        if (w < 5 || w > 11 || l < 5 || l > 11 || drawing.strokes().size() < 4 || drawing.strokes().size() > 96)
            throw new IOException("Outside the surveyed envelope");
        int plane = w * l, work = 0;
        int[] cells = new int[plane * HEIGHT];
        var palette = new LinkedHashMap<String, Integer>();
        palette.put("minecraft:air", 0);
        for (var stroke : drawing.strokes()) {
            if (!STROKE.matcher(stroke).matches()) throw new IOException("Invalid drawing");
            var parts = stroke.split(" ");
            var block = parts[0];
            if (!block.equals("air") && (!MATERIAL.matcher(block).matches() || !available.contains(block)))
                throw new IOException("Unavailable material");
            int x = Integer.parseInt(parts[1]), y = Integer.parseInt(parts[2]), z = Integer.parseInt(parts[3]);
            int u = Integer.parseInt(parts[4]), v = Integer.parseInt(parts[5]), t = Integer.parseInt(parts[6]);
            work += (u - x + 1) * (v - y + 1) * (t - z + 1);
            if (x > u || y > v || z > t || u >= w || v >= HEIGHT || t >= l || work > 6000)
                throw new IOException("Outside the surveyed envelope");
            int index = palette.computeIfAbsent("minecraft:" + block, ignored -> palette.size());
            for (int j = y; j <= v; j++) for (int k = z; k <= t; k++) for (int i = x; i <= u; i++)
                cells[j * plane + k * w + i] = index;
        }
        var solid = new BitSet();
        for (int i = 0; i < cells.length; i++) if (cells[i] != 0) solid.set(i);
        validate(w, plane, solid);
        int height = (solid.length() + plane - 1) / plane;
        return TechSchematic.encode(w, height, l, "Astra house", "astra", palette,
                java.util.Arrays.copyOf(cells, height * plane));
    }

    // Automatic orders have a smaller survey and tighter survival budget
    // than Studio exports. Never decompress a design on the server thread.
    private static byte[] checkedFile(Protocol.Drawing drawing, List<String> available) throws IOException {
        int w = drawing.width(), l = drawing.depth();
        if (w < 5 || w > 11 || l < 5 || l > 11 || drawing.file().length() > 30000 || !drawing.strokes().isEmpty())
            throw new IOException("Outside the surveyed envelope");
        byte[] bytes;
        try { bytes = java.util.Base64.getDecoder().decode(drawing.file()); }
        catch (IllegalArgumentException bad) { throw new IOException("Invalid schematic data"); }
        var model = SchematicFile.read(new ByteArrayInputStream(bytes), "schem");
        if (model.width() != w || model.length() != l || model.height() > HEIGHT
                || model.dataVersion() != TechSchematic.DATA_VERSION || model.entities() != 0 || model.blockEntities() != 0)
            throw new IOException("Invalid house schematic");
        var solid = new BitSet();
        for (int i = 0; i < model.cells().length; i++) {
            int index = model.cells()[i];
            if (index < 0) throw new IOException("Missing cell");
            String state = model.palette().get(index);
            if (state.equals("minecraft:air")) continue;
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

    /** Off-thread. Only a fully sourceable survival schematic gets a server-generated resume file. */
    static SchematicPlan prepare(Path config, Protocol.Drawing drawing, AstraHouse.Survey survey,
                                 List<SchematicMaterials.Recipe> recipes) throws IOException {
        var bytes = encode(drawing, survey.materials());
        String name = "Astra-" + UUID.randomUUID() + ".schem";
        var model = SchematicFile.read(new ByteArrayInputStream(bytes), "schem");
        var plan = SchematicPlan.analyze(name, model, recipes, Map.of());
        var r = plan.report;
        if (r.supplied() != 0 || r.unsupported() != 0 || r.impossible() != 0 || r.buildable() != r.blocks()
                || !survey.covers(plan.bill))
            throw new IOException("Crew cannot source or place every block");
        Path folder = config.resolve("olympus-blueprints");
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid blueprint folder");
        Files.write(folder.resolve(name), bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
        return plan;
    }
}
