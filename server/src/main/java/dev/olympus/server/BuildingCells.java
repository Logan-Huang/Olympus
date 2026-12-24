package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The blocks one receipt pays for, by their place in its box. Immutable and small: only cells with a block are kept, so a
 * megabase section costs six bytes a block. Never reads a world.
 */
final class BuildingCells {
    static final int MAX = 1 << 20;
    private static final long MAX_FILE = 16L << 20;

    final int width, height, length;
    /** Box indices in rising order, so lowest row first, with the matching palette entry. */
    private final int[] at;
    private final short[] kind;
    private final List<BlockState> palette;
    /** The exact state is known. Older receipts name an item only and any state of that block will do. */
    final boolean exact;

    private BuildingCells(int width, int height, int length, int[] at, short[] kind, List<BlockState> palette, boolean exact) {
        this.width = width;
        this.height = height;
        this.length = length;
        this.at = at;
        this.kind = kind;
        this.palette = palette;
        this.exact = exact;
    }

    static BuildingCells of(int width, int height, int length, Map<Integer, BlockState> cells, boolean exact) {
        if (width < 1 || height < 1 || length < 1 || (long) width * height * length > Integer.MAX_VALUE || cells.size() > MAX)
            throw new IllegalArgumentException("Unsupported building size");
        var palette = new ArrayList<BlockState>();
        var known = new HashMap<BlockState, Short>();
        int[] at = new int[cells.size()];
        short[] kind = new short[at.length];
        int n = 0;
        for (var cell : new TreeMap<>(cells).entrySet()) {
            int index = cell.getKey();
            if (index < 0 || index >= width * height * length) throw new IllegalArgumentException("Cell outside its building");
            at[n] = index;
            var state = cell.getValue();
            var id = known.get(state);
            if (id == null) {
                if (palette.size() > Short.MAX_VALUE - 1) throw new IllegalArgumentException("Too many block states");
                known.put(state, id = (short) palette.size());
                palette.add(state);
            }
            kind[n++] = id;
        }
        return new BuildingCells(width, height, length, at, kind, List.copyOf(palette), exact);
    }

    /** Every block the crew places for a drawing, both halves of doors and beds included. Fluids run by themselves. */
    static BuildingCells of(SchematicFile.Model model, SchematicPlan.Entry[] entries) {
        var cells = new HashMap<Integer, BlockState>();
        var source = model.cells();
        for (int i = 0; i < source.length; i++) {
            if (source[i] < 0) continue;
            var entry = entries[source[i]];
            var state = switch (entry.mode()) {
                case PLACE, POT, TILL, PATH, SECONDARY -> entry.state();
                default -> null;
            };
            if (state != null && !(state.getBlock() instanceof LiquidBlock)) cells.put(i, state);
        }
        return of(model.width(), model.height(), model.length(), cells, true);
    }

    /** A file of the blueprint library, if it still holds the drawing the receipt names. Off the server thread. */
    static BuildingCells read(Path file, String fingerprint) throws IOException {
        var model = SchematicFile.read(file);
        var entries = new SchematicPlan.Entry[model.palette().size()];
        for (int i = 0; i < entries.length; i++) {
            var text = model.palette().get(i);
            entries[i] = SchematicPlan.classify(text, SchematicPlan.parse(text, model.dataVersion(), Map.of()), item -> true);
        }
        if (!SchematicPlan.fingerprint(model, entries).equals(fingerprint)) throw new IOException("The drawing has changed");
        return of(model, entries);
    }

    /** A place in the box and what stands there: an item or block, with its state where the plan names one. */
    record Part(int x, int y, int z, String block) {}

    /** An older house or a hall. Receipts there name items, so any state of the block will do. */
    static BuildingCells of(int width, int height, int length, List<Part> parts) {
        var cells = new HashMap<Integer, BlockState>();
        for (var part : parts) {
            var state = placed(part.block());
            if (state == null || part.x() < 0 || part.y() < 0 || part.z() < 0 || part.x() >= width || part.y() >= height
                    || part.z() >= length) continue;
            int index = (part.y() * length + part.z()) * width + part.x();
            cells.put(index, state);
            if (state.getBlock() instanceof DoorBlock && part.y() + 1 < height)
                cells.put(index + width * length, state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        }
        return of(width, height, length, cells, false);
    }

    private static BlockState placed(String text) {
        var state = parse(text);
        if (state != null) return state;
        var id = Identifier.tryParse(text);
        var block = id == null ? Blocks.AIR : Block.byItem(BuiltInRegistries.ITEM.getValue(id));
        return block == Blocks.AIR ? null : block.defaultBlockState();
    }

    int size() { return at.length; }
    int index(int n) { return at[n]; }
    BlockState state(int n) { return palette.get(kind[n]); }
    int x(int n) { return at[n] % width; }
    int y(int n) { return at[n] / (width * length); }
    int z(int n) { return at[n] / width % length; }

    /** The receipt's block at this place of the box, or null. */
    BlockState at(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) return null;
        int n = Arrays.binarySearch(at, (y * length + z) * width + x);
        return n < 0 ? null : state(n);
    }

    // ---- A copy beside the world, so that a repair years later does not depend on the owner's design file ----

    private record Saved(int version, int width, int height, int length, List<String> palette, String cells) {}

    void write(Path file) throws IOException {
        var raw = ByteBuffer.allocate(at.length * 6);
        for (int i : at) raw.putInt(i);
        for (short k : kind) raw.putShort(k);
        var packed = new ByteArrayOutputStream();
        try (var zip = new GZIPOutputStream(packed)) { zip.write(raw.array()); }
        var saved = new Saved(1, width, height, length, palette.stream().map(BlockStateParser::serialize).toList(),
                Base64.getEncoder().encodeToString(packed.toByteArray()));
        Files.createDirectories(file.getParent());
        var temp = Files.createTempFile(file.getParent(), ".receipt-", ".tmp");
        try {
            Files.writeString(temp, new com.google.gson.Gson().toJson(saved));
            LiveSnapshotWriter.replace(() -> Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static BuildingCells read(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE) throw new IOException("Unexpected receipt");
        try {
            var saved = new GsonBuilder().setStrictness(Strictness.STRICT).create().fromJson(Files.readString(file), Saved.class);
            if (saved == null || saved.version() != 1 || saved.palette().size() > Short.MAX_VALUE) throw new IOException("Unknown receipt");
            byte[] raw;
            try (var zip = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(saved.cells())))) {
                raw = zip.readNBytes(MAX * 6 + 1);
            }
            if (raw.length % 6 != 0 || raw.length > MAX * 6) throw new IOException("Damaged receipt");
            var states = new ArrayList<BlockState>();
            for (var text : saved.palette()) states.add(parse(text));
            var data = ByteBuffer.wrap(raw);
            int count = raw.length / 6;
            var cells = new HashMap<Integer, BlockState>(count * 2);
            for (int i = 0; i < count; i++) {
                int entry = data.getShort(count * 4 + i * 2);
                var state = entry < 0 || entry >= states.size() ? null : states.get(entry);
                // A block of another game version is left out, not guessed.
                if (state != null) cells.put(data.getInt(i * 4), state);
            }
            return of(saved.width(), saved.height(), saved.length(), cells, true);
        } catch (RuntimeException damaged) {
            throw new IOException("Damaged receipt", damaged);
        }
    }

    static BlockState parse(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException unknown) {
            return null;
        }
    }
}
