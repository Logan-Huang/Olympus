package dev.olympus.server;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UTFDataFormatException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/**
 * Streaming decoder for any Sponge v1–v3 schematic, vanilla structure template or Litematica file.
 * Runs off the server thread with no game access. Entities, block entity data, ticks and biomes are
 * counted and discarded without being retained. Every length is checked against a fixed budget first.
 */
final class SchematicFile {
    static final int MAX_FILE = 8 * 1024 * 1024;
    static final int MAX_NBT = 48 * 1024 * 1024;
    static final int MAX_SIDE = 512;
    static final int MAX_HEIGHT = 384;
    static final int MAX_VOLUME = 1 << 23;
    static final int MAX_BLOCKS = 1 << 19;
    static final int MAX_PALETTE = 16_384;
    private static final int MAX_TAGS = 6_000_000;
    private static final int MAX_DEPTH = 32;
    /** Discarded wherever they appear. Their content is never interpreted. */
    private static final Set<String> SKIPPED = Set.of("Entities", "entities", "BlockEntities", "TileEntities",
            "PendingBlockTicks", "PendingFluidTicks", "Biomes", "nbt");

    /** The master plan of a large base, as written by Design Studio. Read only by {@link MegabasePlan}. */
    static final String SECTIONS = "OlympusSections";
    static final int MAX_SECTIONS_TAG = 16 * 1024;
    /** The layer of a base that takes the place of the turf. What lies below is dug out. */
    static final String GROUND = "OlympusGround";
    static final int MAX_GROUND = 64;

    /** Palette indices per cell, X fastest, then Z, then Y. -1 marks an unspecified cell. {@code sections} is null for
     * an ordinary file. Ground is the survey floor relative to the bottom, or zero without a survey. */
    record Model(String format, int width, int height, int length, List<String> palette, short[] cells,
                 int specified, int entities, int blockEntities, int dataVersion, int regions, String sections, int ground) {
        Model(String format, int width, int height, int length, List<String> palette, short[] cells,
              int specified, int entities, int blockEntities, int dataVersion, int regions) {
            this(format, width, height, length, palette, cells, specified, entities, blockEntities, dataVersion, regions, null, 0);
        }
        Model withSections(String text, int ground) {
            return new Model(format, width, height, length, palette, cells, specified, entities, blockEntities, dataVersion,
                    regions, text, ground);
        }
        int index(int x, int y, int z) { return (y * length + z) * width + x; }
        String state(int x, int y, int z) {
            int id = cells[index(x, y, z)];
            return id < 0 ? null : palette.get(id);
        }
    }

    static Model read(Path file) throws IOException {
        if (file == null || file.getFileName() == null) throw new IOException("Expected a structure file");
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        String format = name.endsWith(".nbt") ? "nbt" : name.endsWith(".schem") || name.endsWith(".schematic") ? "schem"
                : name.endsWith(".litematic") ? "litematic" : null;
        if (format == null) throw new IOException("Unsupported structure extension");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Expected a regular structure file");
        long size = Files.size(file);
        if (size <= 0 || size > MAX_FILE) throw new IOException("Empty or oversized structure file");
        try (var raw = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return read(raw, format);
        }
    }

    static Model read(InputStream source, String format) throws IOException {
        var buffered = new BufferedInputStream(new Limited(source, MAX_FILE), 1 << 16);
        buffered.mark(2);
        int first = buffered.read();
        int second = buffered.read();
        buffered.reset();
        InputStream payload;
        if (first == 0x1f && second == 0x8b) {
            try {
                payload = new GZIPInputStream(buffered, 1 << 16);
            } catch (ZipException damaged) {
                throw new IOException("Invalid compressed structure");
            }
        } else if (first == 10) {
            payload = buffered;
        } else throw new IOException("Expected NBT or gzip data");
        var reader = new SchematicFile(new DataInputStream(new BufferedInputStream(new Limited(payload, MAX_NBT), 1 << 16)), format);
        try {
            return reader.decode();
        } catch (EOFException | UTFDataFormatException | ZipException malformed) {
            throw new IOException("Malformed or truncated NBT");
        }
    }

    /** Counts bytes and refuses to deliver more than the budget. */
    private static final class Limited extends FilterInputStream {
        private long left;
        Limited(InputStream in, long budget) { super(in); left = budget; }
        @Override public int read() throws IOException {
            if (left <= 0) {
                if (in.read() < 0) return -1;
                throw new IOException("Structure exceeds the size limit");
            }
            int b = in.read();
            if (b >= 0) left--;
            return b;
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (left <= 0) {
                if (in.read() < 0) return -1;
                throw new IOException("Structure exceeds the size limit");
            }
            int n = in.read(buffer, offset, (int) Math.min(length, left));
            if (n > 0) left -= n;
            return n;
        }
        @Override public long skip(long n) throws IOException { return super.skip(Math.min(n, left)); }
        long remaining() { return left; }
    }

    private final DataInputStream in;
    private final String format;
    private int tags;
    private int skippedEntities;
    private int skippedBlockEntities;
    /** Streamed vanilla template blocks: state, x, y, z. */
    private int[] streamed = new int[0];
    private int streamedCount;

    private SchematicFile(DataInputStream in, String format) {
        this.in = in;
        this.format = format;
    }

    private static void require(boolean condition, String reason) throws IOException {
        if (!condition) throw new IOException(reason);
    }

    private Model decode() throws IOException {
        require(in.readUnsignedByte() == 10, "Expected an NBT compound");
        String rootName = string();
        var root = compound(0, "");
        require(in.read() == -1, "Trailing NBT data");
        return switch (format) {
            case "nbt" -> vanilla(root);
            case "litematic" -> litematic(root);
            default -> sponge(rootName, root);
        };
    }

    // ---- Generic NBT ----

    private String string() throws IOException {
        in.mark(4);
        require(in.readUnsignedShort() <= 32767, "Oversized NBT string");
        in.reset();
        return in.readUTF();
    }

    private int length(int max) throws IOException {
        int n = in.readInt();
        require(n >= 0 && n <= max, "Invalid NBT collection size");
        return n;
    }

    private void count() throws IOException {
        require(++tags <= MAX_TAGS, "Exceeded NBT complexity limit");
    }

    private Map<String, Object> compound(int depth, String path) throws IOException {
        require(depth <= MAX_DEPTH, "Exceeded NBT nesting limit");
        var fields = new LinkedHashMap<String, Object>();
        for (int type; (type = in.readUnsignedByte()) != 0;) {
            String key = string();
            require(!fields.containsKey(key), "Duplicate NBT field");
            if (SKIPPED.contains(key)) {
                int items = skip(type, depth + 1);
                if (key.equalsIgnoreCase("entities")) skippedEntities += items;
                else if (!key.startsWith("Pending") && !key.equals("Biomes")) skippedBlockEntities += items;
                continue;
            }
            if (format.equals("nbt") && depth == 0 && key.equals("blocks") && type == 9) {
                streamBlocks(depth + 1);
                fields.put(key, Boolean.TRUE);
                continue;
            }
            fields.put(key, value(type, depth + 1, path + "/" + key));
        }
        count();
        return fields;
    }

    private Object value(int type, int depth, String path) throws IOException {
        count();
        return switch (type) {
            case 1 -> (int) in.readByte();
            case 2 -> (int) in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> (double) in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                var bytes = new byte[length(MAX_NBT)];
                in.readFully(bytes);
                yield bytes;
            }
            case 8 -> string();
            case 9 -> {
                int element = in.readUnsignedByte();
                int n = length(MAX_TAGS);
                require(element <= 12 && (element != 0 || n == 0), "Invalid list type");
                var items = new ArrayList<Object>(Math.min(n, 4096));
                for (int i = 0; i < n; i++) items.add(value(element, depth + 1, path));
                yield items;
            }
            case 10 -> compound(depth, path);
            case 11 -> {
                int n = length(MAX_NBT / 4);
                var ints = new int[n];
                for (int i = 0; i < n; i++) ints[i] = in.readInt();
                yield ints;
            }
            case 12 -> {
                int n = length(MAX_NBT / 8);
                var words = new long[n];
                for (int i = 0; i < n; i++) words[i] = in.readLong();
                yield words;
            }
            default -> throw new IOException("Unsupported NBT tag");
        };
    }

    /** Read past a tag without keeping it. Returns the number of list elements for reporting. */
    private int skip(int type, int depth) throws IOException {
        require(depth <= MAX_DEPTH, "Exceeded NBT nesting limit");
        count();
        switch (type) {
            case 1 -> in.skipNBytes(1);
            case 2 -> in.skipNBytes(2);
            case 3, 5 -> in.skipNBytes(4);
            case 4, 6 -> in.skipNBytes(8);
            case 7 -> in.skipNBytes(length(MAX_NBT));
            case 8 -> in.skipNBytes(in.readUnsignedShort());
            case 9 -> {
                int element = in.readUnsignedByte();
                int n = length(MAX_TAGS);
                require(element <= 12 && (element != 0 || n == 0), "Invalid list type");
                for (int i = 0; i < n; i++) skip(element, depth + 1);
                return n;
            }
            case 10 -> {
                for (int next; (next = in.readUnsignedByte()) != 0;) {
                    in.skipNBytes(in.readUnsignedShort());
                    skip(next, depth + 1);
                }
                return 1;
            }
            case 11 -> in.skipNBytes(4L * length(MAX_NBT / 4));
            case 12 -> in.skipNBytes(8L * length(MAX_NBT / 8));
            default -> throw new IOException("Unsupported NBT tag");
        }
        return 0;
    }

    /** Vanilla template blocks are streamed so large files never become a tree of compounds. */
    private void streamBlocks(int depth) throws IOException {
        int element = in.readUnsignedByte();
        int n = length(MAX_BLOCKS);
        require(element == 10 || n == 0, "Invalid template block list");
        streamed = new int[Math.min(n, MAX_BLOCKS) * 4];
        for (int i = 0; i < n; i++) {
            int state = -1;
            int[] pos = null;
            for (int type; (type = in.readUnsignedByte()) != 0;) {
                String key = string();
                count();
                if (key.equals("state") && type == 3) state = in.readInt();
                else if (key.equals("pos") && type == 9) {
                    require(in.readUnsignedByte() == 3 && in.readInt() == 3, "Expected local coordinates");
                    pos = new int[] { in.readInt(), in.readInt(), in.readInt() };
                } else if (key.equals("nbt")) {
                    skippedBlockEntities++;
                    skip(type, depth + 2);
                } else skip(type, depth + 2);
            }
            require(state >= 0 && pos != null, "Incomplete template block");
            streamed[streamedCount * 4] = state;
            System.arraycopy(pos, 0, streamed, streamedCount * 4 + 1, 3);
            streamedCount++;
        }
    }

    // ---- Field access ----

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> parent, String key) throws IOException {
        var value = parent.get(key);
        require(value instanceof Map, "Missing or mistyped structure field");
        return (Map<String, Object>) value;
    }

    private static int integer(Map<String, Object> parent, String key) throws IOException {
        var value = parent.get(key);
        require(value instanceof Integer, "Missing or mistyped structure field");
        return (Integer) value;
    }

    private static List<?> list(Map<String, Object> parent, String key) throws IOException {
        var value = parent.get(key);
        require(value instanceof List, "Missing or mistyped structure field");
        return (List<?>) value;
    }

    private static int dataVersion(Map<String, Object> parent, String key) throws IOException {
        if (!parent.containsKey(key)) return -1;
        int version = integer(parent, key);
        require(version >= 100 && version <= 5136, "Unsupported Minecraft data version");
        return version;
    }

    private static void dimensions(int w, int h, int l) throws IOException {
        require(w >= 1 && h >= 1 && l >= 1 && w <= MAX_SIDE && l <= MAX_SIDE && h <= MAX_HEIGHT
                && (long) w * h * l <= MAX_VOLUME, "Unsupported structure dimensions");
    }

    /** State strings with properties sorted by name. The registry check later rejects unknown keys. */
    @SuppressWarnings("unchecked")
    private static String state(Object entry, boolean modern) throws IOException {
        require(entry instanceof Map, "Invalid palette entry");
        var map = (Map<String, Object>) entry;
        String name = (String) map.get(modern ? "id" : "Name");
        if (name == null) name = (String) map.get(modern ? "Name" : "id");
        require(name != null && !name.isEmpty() && name.length() <= 96, "Invalid palette entry");
        Object props = map.get(modern ? "properties" : "Properties");
        if (props == null) props = map.get(modern ? "Properties" : "properties");
        if (props == null) return canonical(name, Map.of());
        require(props instanceof Map, "Invalid block properties");
        var values = new HashMap<String, String>();
        for (var e : ((Map<String, Object>) props).entrySet()) {
            require(e.getValue() instanceof String, "Invalid block property");
            values.put(e.getKey(), (String) e.getValue());
        }
        return canonical(name, values);
    }

    static String canonical(String name, Map<String, String> properties) throws IOException {
        String id = name.toLowerCase(Locale.ROOT).contains(":") ? name : "minecraft:" + name;
        require(id.matches("[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,64}"), "Invalid block name");
        if (properties.isEmpty()) return id;
        var keys = new ArrayList<>(properties.keySet());
        keys.sort(null);
        var text = new StringBuilder(id).append('[');
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i), value = properties.get(key);
            require(key.matches("[a-z0-9_]{1,32}") && value.matches("[a-z0-9_]{1,32}"), "Invalid block property");
            if (i > 0) text.append(',');
            text.append(key).append('=').append(value);
        }
        return text.append(']').toString();
    }

    static String canonical(String encoded) throws IOException {
        require(encoded.length() <= 512, "Invalid block state");
        int start = encoded.indexOf('[');
        if (start < 0) return canonical(encoded, Map.of());
        require(encoded.endsWith("]"), "Invalid block state");
        var properties = new HashMap<String, String>();
        String body = encoded.substring(start + 1, encoded.length() - 1);
        if (!body.isEmpty()) for (String pair : body.split(",", -1)) {
            String[] parts = pair.split("=", -1);
            require(parts.length == 2 && properties.put(parts[0], parts[1]) == null, "Invalid block property");
        }
        return canonical(encoded.substring(0, start), properties);
    }

    private static boolean air(String state) {
        return state.equals("minecraft:air") || state.equals("minecraft:cave_air") || state.equals("minecraft:void_air");
    }

    /** Merge duplicate canonical states so each distinct state has one index. */
    private static final class Palette {
        final List<String> states = new ArrayList<>();
        final Map<String, Short> ids = new HashMap<>();
        short add(String state) throws IOException {
            if (state.equals("minecraft:structure_void")) return -1;
            String key = air(state) ? "minecraft:air" : state;
            var known = ids.get(key);
            if (known != null) return known;
            require(states.size() < MAX_PALETTE, "Too many block states");
            short id = (short) states.size();
            states.add(key);
            ids.put(key, id);
            return id;
        }
    }

    private Model model(String kind, int w, int h, int l, Palette palette, short[] cells, int version, int regions)
            throws IOException {
        int specified = 0, blocks = 0;
        Short airId = palette.ids.get("minecraft:air");
        for (short id : cells) {
            if (id < 0) continue;
            specified++;
            if (airId == null || id != airId) blocks++;
        }
        require(blocks <= MAX_BLOCKS, "Too many blocks");
        return new Model(kind, w, h, l, List.copyOf(palette.states), cells, specified, skippedEntities,
                skippedBlockEntities, version, regions);
    }

    // ---- Formats ----

    private Model vanilla(Map<String, Object> root) throws IOException {
        int version = dataVersion(root, "DataVersion");
        var size = list(root, "size");
        require(size.size() == 3 && size.stream().allMatch(Integer.class::isInstance), "Expected local coordinates");
        int w = (Integer) size.get(0), h = (Integer) size.get(1), l = (Integer) size.get(2);
        dimensions(w, h, l);
        List<?> states;
        if (root.containsKey("palette")) states = list(root, "palette");
        else {
            // Shuffled variants share positions. Use the first palette, as a structure block would by default.
            var palettes = list(root, "palettes");
            require(!palettes.isEmpty() && palettes.getFirst() instanceof List, "Missing structure palette");
            states = (List<?>) palettes.getFirst();
        }
        require(!states.isEmpty() && states.size() <= MAX_PALETTE, "Invalid palette size");
        require(root.get("blocks") == Boolean.TRUE || streamedCount == 0, "Missing structure blocks");
        var palette = new Palette();
        short[] map = new short[states.size()];
        for (int i = 0; i < states.size(); i++) {
            @SuppressWarnings("unchecked") var entry = (Map<String, Object>) states.get(i);
            map[i] = palette.add(state(entry, entry.containsKey("id")));
        }
        var cells = new short[w * h * l];
        Arrays.fill(cells, (short) -1);
        for (int i = 0; i < streamedCount; i++) {
            int s = streamed[i * 4], x = streamed[i * 4 + 1], y = streamed[i * 4 + 2], z = streamed[i * 4 + 3];
            require(s < map.length, "Invalid block index");
            require(x >= 0 && x < w && y >= 0 && y < h && z >= 0 && z < l, "Position outside structure");
            int index = (y * l + z) * w + x;
            require(cells[index] == -1, "Duplicate structure cell");
            cells[index] = map[s];
        }
        streamed = null;
        return model("nbt", w, h, l, palette, cells, version, 1);
    }

    private Model sponge(String rootName, Map<String, Object> root) throws IOException {
        var data = root;
        if (root.containsKey("Schematic") && root.get("Schematic") instanceof Map) data = child(root, "Schematic");
        int version = data.containsKey("Version") ? integer(data, "Version") : 1;
        require(version >= 1 && version <= 3, "Unsupported Sponge version");
        int dv = dataVersion(data, version == 1 ? "DataVersion" : "DataVersion");
        int w = integer(data, "Width") & 0xffff, h = integer(data, "Height") & 0xffff, l = integer(data, "Length") & 0xffff;
        dimensions(w, h, l);
        Map<String, Object> blocks = version == 3 ? data.containsKey("Blocks") ? child(data, "Blocks") : null : data;
        var cells = new short[w * h * l];
        var palette = new Palette();
        if (blocks == null) {
            Arrays.fill(cells, (short) -1);
            return model("schem", w, h, l, palette, cells, dv, 1);
        }
        var table = child(blocks, "Palette");
        require(!table.isEmpty() && table.size() <= MAX_PALETTE, "Invalid palette size");
        short[] map = new short[table.size()];
        boolean[] seen = new boolean[table.size()];
        for (var entry : table.entrySet()) {
            require(entry.getValue() instanceof Integer, "Invalid palette mapping");
            int id = (Integer) entry.getValue();
            require(id >= 0 && id < map.length && !seen[id], "Invalid palette mapping");
            seen[id] = true;
            map[id] = palette.add(canonical(entry.getKey()));
        }
        var raw = blocks.get(version == 3 ? "Data" : "BlockData");
        require(raw instanceof byte[], "Missing Sponge block data");
        byte[] indices = (byte[]) raw;
        int cursor = 0;
        for (int i = 0; i < cells.length; i++) {
            int value = 0, shift = 0;
            while (true) {
                require(cursor < indices.length, "Missing Sponge block");
                int b = indices[cursor++];
                value |= (b & 0x7f) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
                require(shift <= 28, "Invalid block VarInt");
            }
            require(value >= 0 && value < map.length, "Invalid block index");
            cells[i] = map[value];
        }
        require(cursor == indices.length, "Extra Sponge blocks");
        String sections = sections(data);
        return model("schem", w, h, l, palette, cells, dv, 1).withSections(sections, sections == null ? siteFloor(data, h) : ground(data, h));
    }

    /** Other tools write their own metadata, so only our own field is looked at. */
    private static String sections(Map<String, Object> data) throws IOException {
        if (!(data.get("Metadata") instanceof Map<?, ?> meta) || !(meta.get(SECTIONS) instanceof String text)) return null;
        require(text.length() <= MAX_SECTIONS_TAG, "Oversized section plan");
        return text;
    }

    /** Single-site exports carry earthworks below their meeting level. The
     * origin and the decoded block fingerprint stay unchanged for resumes. */
    private static int siteFloor(Map<String, Object> data, int height) throws IOException {
        if (!(data.get("Metadata") instanceof Map<?, ?> meta) || !meta.containsKey("OlympusSiteFloor")) return 0;
        Object value = meta.get("OlympusSiteFloor");
        require(value instanceof Integer layer && layer >= 0 && layer < height, "Invalid surveyed floor");
        return (int) value;
    }

    private static int ground(Map<String, Object> data, int height) throws IOException {
        if (!(((Map<?, ?>) data.get("Metadata")).get(GROUND) instanceof Number layer)) return 0;
        require(layer.longValue() >= 0 && layer.longValue() <= MAX_GROUND && layer.longValue() < height, "Invalid ground layer");
        return layer.intValue();
    }

    private Model litematic(Map<String, Object> root) throws IOException {
        int version = integer(root, "Version");
        require(version >= 4 && version <= 7, "Unsupported Litematica version");
        int dv = dataVersion(root, "MinecraftDataVersion");
        var regions = child(root, "Regions");
        require(!regions.isEmpty() && regions.size() <= 64, "Expected one to 64 regions");
        record Region(int x, int y, int z, int w, int h, int l, Map<String, Object> data) {}
        var parts = new ArrayList<Region>();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var name : regions.keySet()) {
            var region = child(regions, name);
            var pos = child(region, "Position");
            var size = child(region, "Size");
            int sx = integer(size, "x"), sy = integer(size, "y"), sz = integer(size, "z");
            require(sx != 0 && sy != 0 && sz != 0, "Empty Litematica region");
            int px = integer(pos, "x"), py = integer(pos, "y"), pz = integer(pos, "z");
            require(Math.abs(px) <= 1 << 20 && Math.abs(py) <= 1 << 20 && Math.abs(pz) <= 1 << 20, "Region too far away");
            // A negative size extends from the stored corner toward negative coordinates.
            int x0 = sx < 0 ? px + sx + 1 : px, y0 = sy < 0 ? py + sy + 1 : py, z0 = sz < 0 ? pz + sz + 1 : pz;
            int w = Math.abs(sx), h = Math.abs(sy), l = Math.abs(sz);
            dimensions(w, h, l);
            parts.add(new Region(x0, y0, z0, w, h, l, region));
            minX = Math.min(minX, x0); minY = Math.min(minY, y0); minZ = Math.min(minZ, z0);
            maxX = Math.max(maxX, x0 + w); maxY = Math.max(maxY, y0 + h); maxZ = Math.max(maxZ, z0 + l);
        }
        int w = maxX - minX, h = maxY - minY, l = maxZ - minZ;
        dimensions(w, h, l);
        var cells = new short[w * h * l];
        Arrays.fill(cells, (short) -1);
        var palette = new Palette();
        for (var part : parts) {
            var states = list(part.data, "BlockStatePalette");
            require(!states.isEmpty() && states.size() <= MAX_PALETTE, "Invalid palette size");
            short[] map = new short[states.size()];
            for (int i = 0; i < states.size(); i++) map[i] = palette.add(state(states.get(i), false));
            var raw = part.data.get("BlockStates");
            require(raw instanceof long[], "Missing packed block states");
            long[] words = (long[]) raw;
            int bits = Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(states.size() - 1));
            long volume = (long) part.w * part.h * part.l;
            long total = volume * bits;
            require(words.length == (total + 63) / 64, "Incorrect packed block count");
            long mask = (1L << bits) - 1;
            for (int i = 0; i < volume; i++) {
                long bit = (long) i * bits;
                int word = (int) (bit >>> 6), offset = (int) (bit & 63);
                long value = words[word] >>> offset;
                if (offset + bits > 64) value |= words[word + 1] << (64 - offset);
                int id = (int) (value & mask);
                require(id < map.length, "Invalid block index");
                int x = i % part.w, z = i / part.w % part.l, y = i / (part.w * part.l);
                int index = ((part.y - minY + y) * l + (part.z - minZ + z)) * w + (part.x - minX + x);
                short mapped = map[id];
                // Air in a later region never erases a block from an earlier overlapping region.
                if (mapped >= 0 && (cells[index] < 0 || !palette.states.get(mapped).equals("minecraft:air")))
                    cells[index] = mapped;
            }
        }
        return model("litematic", w, h, l, palette, cells, dv, parts.size());
    }
}
