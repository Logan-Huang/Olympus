package dev.olympus.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * The master plan of a large base: one drawing, cut into named sections that crews build next to each other.
 * Everything here is pure and runs off the server thread. The sections come from an untrusted file, so each one
 * is checked against a closed list of fields, kinds and bounds.
 */
final class MegabasePlan {
    static final int MAX_SECTIONS = 64;
    /** With the pieces between the sections, see {@link #grounds}. */
    static final int MAX_PARTS = 128;
    /** Side of one piece of ground between the sections. */
    static final int TILE = 32;
    static final Set<String> KINDS = Set.of("keep", "hall", "tower", "wall", "gate", "house", "road", "bridge", "garden",
            "farm", "storage", "workshop", "plaza", "nether_hub", "light", "grounds");
    private static final Set<String> FLAT = Set.of("road", "bridge", "garden", "farm", "plaza", "light", "grounds");
    /** A finished floor on level ground is worth a visit of its own. A small section is built in one go. */
    private static final int STAGED = 160;

    /** What is done in which order over the whole base. A section names the one in which it opens. */
    enum Phase {
        SITE, FOUNDATIONS, SHELLS, ROOFS, INTERIORS, LIGHT, GROUNDS;
        int number() { return ordinal() + 1; }
        String text() { return name().toLowerCase(java.util.Locale.ROOT); }
        static Phase of(int number) { return values()[number - 1]; }
    }

    /** A box of the drawing in its own coordinates. */
    record Section(String name, String kind, Phase phase, int x, int y, int z, int width, int height, int depth,
                   List<String> after) {
        Section { after = List.copyOf(after); }
        boolean holds(int cx, int cy, int cz) {
            return cx >= x && cx < x + width && cy >= y && cy < y + height && cz >= z && cz < z + depth;
        }
        /** The boxes overlap once this one has grown by the margin on every side. */
        boolean meets(Section o, int margin) {
            return x < o.x + o.width + margin && o.x < x + width + margin && z < o.z + o.depth + margin
                    && o.z < z + depth + margin && y < o.y + o.height + margin && o.y < y + height + margin;
        }
    }

    /**
     * One job for one crew. The first lays the bottom layer of a section and clears the air above it, the second builds
     * everything, the floor included, so that damage to it is repaired as well.
     */
    record Step(int section, boolean ground, Phase phase) {}

    /** The reason is one of the sentences in this class and never text from the file. */
    static final class Refused extends IllegalArgumentException {
        Refused(String reason) { super(reason); }
    }

    final SchematicFile.Model model;
    /** The named sections in the order of the file, then the pieces of ground between them. */
    final List<Section> sections;
    /** How many of them have a name of their own. */
    final int named;
    /** Every job of the base in the order in which they should open. */
    final List<Step> steps;
    private final int[] bottom;
    private final int[] blocks;
    private final boolean[][] footprints;
    private final short air;

    private MegabasePlan(SchematicFile.Model model, List<Section> named) {
        this.model = model;
        this.named = named.size();
        int empty = model.palette().indexOf("minecraft:air");
        air = (short) (empty < 0 ? -2 : empty);
        var all = new ArrayList<>(named);
        all.addAll(grounds(named));
        require(all.size() <= MAX_PARTS, "Too many pieces between the sections");
        sections = List.copyOf(all);
        bottom = new int[sections.size()];
        blocks = new int[sections.size()];
        for (int i = 0; i < sections.size(); i++) measure(i);
        footprints = new boolean[sections.size()][];
        for (int i = 0; i < footprints.length; i++) footprints[i] = columns(i);
        steps = plan();
    }

    private MegabasePlan(MegabasePlan whole) {
        var m = whole.model;
        model = new SchematicFile.Model(m.format(), m.width(), m.height(), m.length(), List.of(), new short[0], m.specified(), 0, 0,
                m.dataVersion(), 1, m.sections(), m.ground());
        sections = whole.sections;
        named = whole.named;
        steps = whole.steps;
        bottom = whole.bottom;
        blocks = whole.blocks;
        footprints = whole.footprints;
        air = whole.air;
    }

    /** The same plan without its cells, to keep for as long as the base is under construction. */
    MegabasePlan outline() { return new MegabasePlan(this); }

    /** The master plan inside a drawing, or null for an ordinary one. */
    static MegabasePlan of(SchematicFile.Model model) {
        if (model.sections() == null) return null;
        return new MegabasePlan(model, parse(model.sections(), model.width(), model.height(), model.length()));
    }

    static List<Section> parse(String text, int width, int height, int length) {
        JsonArray rows;
        try {
            rows = JsonParser.parseString(text).getAsJsonArray();
        } catch (JsonParseException | IllegalStateException malformed) {
            throw new Refused("Unreadable section plan");
        }
        require(!rows.isEmpty() && rows.size() <= MAX_SECTIONS, "A base has 1 to 64 sections");
        var out = new ArrayList<Section>();
        var names = new HashSet<String>();
        for (var row : rows) {
            require(row.isJsonObject(), "Unreadable section");
            var o = row.getAsJsonObject();
            require(Set.of("name", "kind", "phase", "x", "y", "z", "width", "height", "depth", "after")
                    .containsAll(o.keySet()), "Unknown field in a section");
            String name = text(o.get("name")), kind = text(o.get("kind"));
            require(name.matches("[A-Za-z0-9][A-Za-z0-9 '-]{0,39}") && names.add(name), "Each section needs its own plain name");
            require(KINDS.contains(kind), "Unknown kind of section");
            int phase = o.has("phase") ? number(o, "phase", 1, Phase.values().length) : usual(kind).number();
            int x = number(o, "x", 0, width - 1), y = number(o, "y", 0, height - 1), z = number(o, "z", 0, length - 1);
            var after = new ArrayList<String>();
            if (o.has("after")) {
                require(o.get("after").isJsonArray() && o.getAsJsonArray("after").size() <= 8, "At most 8 sections come first");
                for (var e : o.getAsJsonArray("after")) after.add(text(e));
            }
            out.add(new Section(name, kind, Phase.of(phase), x, y, z, number(o, "width", 1, width - x),
                    number(o, "height", 1, height - y), number(o, "depth", 1, length - z), after));
        }
        for (var s : out) require(names.containsAll(s.after()), "A section waits for an unknown one");
        require(orderly(out), "Sections wait for each other in a circle");
        return List.copyOf(out);
    }

    /** Roads and stores early, because everybody uses them. Gardens last, because everybody walks over them. */
    static Phase usual(String kind) {
        return switch (kind) {
            case "road", "storage", "workshop" -> Phase.FOUNDATIONS;
            case "bridge" -> Phase.ROOFS;
            case "light" -> Phase.LIGHT;
            case "garden", "farm", "grounds" -> Phase.GROUNDS;
            default -> Phase.SHELLS;
        };
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new Refused(reason);
    }

    private static String text(JsonElement e) {
        require(e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString(), "Unreadable section");
        return e.getAsString();
    }

    private static int number(JsonObject o, String key, int min, int max) {
        var e = o.get(key);
        require(e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(), "A section needs whole numbers");
        double value = e.getAsDouble();
        require(value == Math.rint(value) && value >= min && value <= max, "A section lies outside the drawing");
        return (int) value;
    }

    /** At most 64 rounds over at most 64 sections. */
    private static boolean orderly(List<Section> sections) {
        var settled = new HashSet<String>();
        for (boolean more = true; more; ) {
            more = false;
            for (var s : sections) if (!settled.contains(s.name()) && settled.containsAll(s.after())) more |= settled.add(s.name());
        }
        return settled.size() == sections.size();
    }

    /** Blocks outside every box, in pieces a crew can oversee. Air out there is ground nobody has to touch. */
    private List<Section> grounds(List<Section> named) {
        int w = model.width(), h = model.height(), l = model.length();
        var tiles = new TreeMap<Integer, int[]>();
        var cells = model.cells();
        for (int z = 0; z < l; z++) for (int x = 0; x < w; x++) {
            int column = x, row = z;
            var here = named.stream().filter(s -> s.holds(column, s.y(), row)).toList();
            for (int y = 0; y < h; y++) {
                short c = cells[(y * l + z) * w + x];
                if (c < 0 || c == air) continue;
                boolean inside = false;
                for (var s : here) if (y >= s.y() && y < s.y() + s.height()) { inside = true; break; }
                if (inside) continue;
                var box = tiles.computeIfAbsent((z / TILE) * 1024 + x / TILE, k -> new int[]{w, h, l, -1, -1, -1});
                box[0] = Math.min(box[0], x); box[1] = Math.min(box[1], y); box[2] = Math.min(box[2], z);
                box[3] = Math.max(box[3], x); box[4] = Math.max(box[4], y); box[5] = Math.max(box[5], z);
            }
        }
        var out = new ArrayList<Section>();
        for (var b : tiles.values()) out.add(new Section("Grounds " + (out.size() + 1), "grounds", Phase.GROUNDS,
                b[0], b[1], b[2], b[3] - b[0] + 1, b[4] - b[1] + 1, b[5] - b[2] + 1, List.of()));
        return out;
    }

    /** Where boxes overlap the later one has the cell. A piece of ground has only what no box holds. */
    boolean owns(int index, int x, int y, int z) {
        for (int i = index < named ? index + 1 : 0; i < named; i++) if (sections.get(i).holds(x, y, z)) return false;
        return true;
    }

    private void measure(int index) {
        var s = sections.get(index);
        bottom[index] = -1;
        for (int y = 0; y < s.height(); y++) for (int z = 0; z < s.depth(); z++) for (int x = 0; x < s.width(); x++) {
            short c = model.cells()[model.index(s.x() + x, s.y() + y, s.z() + z)];
            if (c < 0 || c == air || !owns(index, s.x() + x, s.y() + y, s.z() + z)) continue;
            if (bottom[index] < 0) bottom[index] = y;
            blocks[index]++;
        }
    }

    int blocks(int section) { return blocks[section]; }
    /** The bottom layer of a section, counted from its box. */
    int bottom(int section) { return bottom[section]; }

    /**
     * The store first, whatever its phase says: everybody else's material belongs under its roof. Then the furnaces, and
     * then the lamps, so that the other sections can go on at night.
     */
    private int rank(int section) {
        return switch (sections.get(section).kind()) { case "storage" -> 0; case "workshop" -> 1; case "light" -> 2; default -> 3; };
    }

    private List<Step> plan() {
        var out = new ArrayList<Step>();
        for (int i = 0; i < sections.size(); i++) {
            var s = sections.get(i);
            if (blocks[i] == 0) continue;
            if (staged(i)) out.add(new Step(i, true, s.phase().compareTo(Phase.FOUNDATIONS) < 0 ? s.phase() : Phase.FOUNDATIONS));
            out.add(new Step(i, false, s.phase()));
        }
        require(!out.isEmpty(), "The drawing has no blocks");
        out.sort(Comparator.comparingInt((Step step) -> rank(step.section()))
                .thenComparing(Step::phase).thenComparing(step -> !step.ground()).thenComparingInt(Step::section));
        return List.copyOf(out);
    }

    boolean staged(int section) {
        var s = sections.get(section);
        return !FLAT.contains(s.kind()) && blocks[section] >= STAGED && s.height() - bottom[section] > 2;
    }

    /** A bridge above the lowest layer of its surroundings has no ground to stand on. Everything else has. */
    boolean hangs(int section) { return sections.get(section).kind().equals("bridge") && sections.get(section).y() + bottom[section] > model.ground(); }

    /** Sections that must be finished first: the named ones, and for a bridge whatever it leans on. */
    Set<Integer> before(int section) {
        var s = sections.get(section);
        var out = new HashSet<Integer>();
        for (int i = 0; i < named; i++) {
            if (i == section || blocks[i] == 0) continue;
            var o = sections.get(i);
            if (s.after().contains(o.name()) || s.kind().equals("bridge") && !o.kind().equals("bridge")
                    && o.phase().compareTo(Phase.LIGHT) < 0 && o.meets(s, 1) && !o.after().contains(s.name())) out.add(i);
        }
        return out;
    }

    /** The columns of a section with a block on the ground, X fastest. None for one that starts higher up in its box. */
    boolean[] footprint(int section) { return footprints[section]; }

    private boolean[] columns(int section) {
        var s = sections.get(section);
        var out = new boolean[s.width() * s.depth()];
        for (int z = 0; z < s.depth(); z++) for (int x = 0; x < s.width(); x++) {
            int bx = s.x() + x, bz = s.z() + z;
            short c = model.cells()[model.index(bx, s.y(), bz)];
            out[z * s.width() + x] = c >= 0 && c != air && !hangs(section) && owns(section, bx, s.y(), bz);
        }
        return out;
    }

    /**
     * The same job on a terrace: a retaining wall of cobblestone around earth, under every column whose ground is missing.
     * The drawing grows downward by the deepest of them.
     * @param drop missing blocks below the lowest layer for each column
     */
    static SchematicFile.Model onTerrace(SchematicFile.Model job, int[] drop) {
        int deep = 0;
        for (int d : drop) deep = Math.max(deep, d);
        require(deep > 0 && deep <= SiteGrade.DEEPEST && drop.length == job.width() * job.length(), "No terrace fits here");
        var palette = new ArrayList<>(job.palette());
        for (var block : List.of("minecraft:cobblestone", "minecraft:dirt")) if (!palette.contains(block)) palette.add(block);
        short wall = (short) palette.indexOf("minecraft:cobblestone"), earth = (short) palette.indexOf("minecraft:dirt");
        int w = job.width(), l = job.length(), plane = w * l, count = job.specified();
        var cells = new short[job.cells().length + deep * plane];
        Arrays.fill(cells, 0, deep * plane, (short) -1);
        System.arraycopy(job.cells(), 0, cells, deep * plane, job.cells().length);
        for (int z = 0; z < l; z++) for (int x = 0; x < w; x++) for (int d = 1; d <= drop[z * w + x]; d++) {
            // Whatever can be seen from outside is stone.
            boolean face = x == 0 || z == 0 || x == w - 1 || z == l - 1 || drop[z * w + x - 1] < d || drop[z * w + x + 1] < d
                    || drop[(z - 1) * w + x] < d || drop[(z + 1) * w + x] < d;
            cells[(deep - d) * plane + z * w + x] = face ? wall : earth;
            count++;
        }
        return new SchematicFile.Model(job.format(), w, job.height() + deep, l, List.copyOf(palette), cells, count, 0, 0, job.dataVersion(), 1);
    }

    /** How often each entry of the palette occurs in the cells of this section, or in those of its floor. */
    void count(int index, boolean floor, short[] cells, int[] counts) {
        var s = sections.get(index);
        for (int y = s.y(); y < s.y() + (floor ? bottom[index] + 1 : s.height()); y++) for (int z = s.z(); z < s.z() + s.depth(); z++) for (int x = s.x(); x < s.x() + s.width(); x++) {
            short c = cells[model.index(x, y, z)];
            if (c >= 0 && owns(index, x, y, z)) counts[c]++;
        }
    }

    /** The drawing of one job. Cells that belong to somebody else are left out, so nobody clears or fills them. */
    SchematicFile.Model cut(Step step) {
        int index = step.section();
        var s = sections.get(index);
        var cells = new short[s.width() * s.height() * s.depth()];
        Arrays.fill(cells, (short) -1);
        int count = 0, i = 0;
        for (int y = 0; y < s.height(); y++) for (int z = 0; z < s.depth(); z++) for (int x = 0; x < s.width(); x++, i++) {
            short c = model.cells()[model.index(s.x() + x, s.y() + y, s.z() + z)];
            if (c < 0 || !owns(index, s.x() + x, s.y() + y, s.z() + z)) continue;
            // The air between the sections is nobody's business.
            if (index >= named && c == air) continue;
            if (step.ground() && y > bottom[index]) c = air;
            // A drawing without any air has no number for it. Then nothing is cleared.
            if (c < 0) continue;
            cells[i] = c;
            count++;
        }
        return new SchematicFile.Model(model.format(), s.width(), s.height(), s.depth(), model.palette(), cells, count,
                0, 0, model.dataVersion(), 1);
    }
}
