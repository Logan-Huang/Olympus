package dev.olympus.server;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.zip.GZIPOutputStream;

/** Test-only NBT writer. Fixtures describe the same 3 by 4 oak shelter without using the importer. */
final class StructureFixtures {
    private StructureFixtures() {}

    static final class Tag extends LinkedHashMap<String, Object> {
        Tag child(String name) { return (Tag) get(name); }
        Tag first(String name) { return (Tag) ((List<?>) get(name)).getFirst(); }
    }

    static Tag tag(Object... values) {
        var result = new Tag();
        for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]);
        return result;
    }

    private static Tag door(String half) {
        return tag("Name", "minecraft:oak_door", "Properties", tag("facing", "north", "half", half,
                "hinge", "left", "open", "false", "powered", "false"));
    }

    private static List<Tag> palette() {
        return List.of(tag("Name", "minecraft:air"), door("lower"), door("upper"),
                tag("Name", "minecraft:torch"), tag("Name", "minecraft:oak_planks"));
    }

    // Cell 21 is ID 4, so it requires bits on the far side of a packed 64-bit word boundary.
    private static byte[] cells() {
        return new byte[] {
                4, 1, 4,  4, 0, 4,  4, 3, 4,  4, 4, 4,
                4, 2, 4,  4, 0, 4,  4, 0, 4,  4, 4, 4,
                4, 4, 4,  4, 4, 4,  4, 4, 4,  4, 4, 4
        };
    }

    static Tag vanilla() {
        var blocks = new ArrayList<Tag>();
        byte[] cells = cells();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] == 0) continue;
            blocks.add(tag("state", (int) cells[i], "pos", List.of(i % 3, i / 12, (i / 3) % 4)));
        }
        var states = palette();
        for (var state : states) {
            state.put("id", state.remove("Name"));
            if (state.containsKey("Properties")) state.put("properties", state.remove("Properties"));
        }
        return tag("DataVersion", 5136, "size", List.of(3, 3, 4), "palette", states,
                "blocks", blocks, "entities", List.of());
    }

    static Tag sponge(int version) {
        String door = "minecraft:oak_door[facing=north,half=";
        String suffix = ",hinge=left,open=false,powered=false]";
        var palette = tag("minecraft:air", 0, door + "lower" + suffix, 1, door + "upper" + suffix, 2,
                "minecraft:torch", 3, "minecraft:oak_planks", 4);
        var data = tag("Version", version, "DataVersion", 5136, "Width", (short) 3,
                "Height", (short) 3, "Length", (short) 4, "Offset", new int[3], "Entities", List.of(),
                "Metadata", tag("Name", "Starter", "Author", "Olympus", "Date", 0L));
        if (version == 2) {
            data.put("PaletteMax", palette.size());
            data.put("Palette", palette);
            data.put("BlockData", cells());
            data.put("BlockEntities", List.of());
            return data;
        }
        data.put("Blocks", tag("Palette", palette, "Data", cells(), "BlockEntities", List.of()));
        return tag("Schematic", data);
    }

    /** Independent five-by-five house fixture with two gable slopes, panes and a masonry base. */
    static Tag framed(int version) {
        var root = sponge(version);
        var data = version == 2 ? root : root.child("Schematic");
        var blocks = version == 2 ? root : data.child("Blocks");
        data.put("Width", (short) 5);
        data.put("Length", (short) 5);
        data.put("Height", (short) 5);
        data.child("Metadata").put("Name", "Timber gable");
        var palette = tag("minecraft:air", 0, "minecraft:spruce_door[half=lower]", 1,
                "minecraft:spruce_door[half=upper]", 2, "minecraft:spruce_log[axis=y]", 3,
                "minecraft:stone_bricks", 4, "minecraft:birch_planks", 5,
                "minecraft:glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]", 6,
                "minecraft:oak_planks", 7, "minecraft:dark_oak_planks", 8,
                "minecraft:spruce_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]", 9,
                "minecraft:spruce_stairs[facing=west,half=bottom,shape=straight,waterlogged=false]", 10,
                "minecraft:spruce_slab[type=bottom,waterlogged=false]", 11);
        blocks.put("Palette", palette);
        if (version == 2) blocks.put("PaletteMax", palette.size());
        var cells = new byte[125];
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
            int offset = z * 5 + x;
            boolean side = x == 0 || x == 4;
            boolean end = z == 0 || z == 4;
            if (side && end) cells[offset] = cells[25 + offset] = cells[50 + offset] = 3;
            else if (side || end) {
                cells[offset] = (byte) (x == 2 && z == 0 ? 1 : 4);
                cells[offset + 25] = (byte) (cells[offset] == 1 ? 2 : side && z % 2 == 1 ? 6 : 5);
                cells[offset + 50] = 7;
            } else cells[offset + 50] = 8;
            if (!side) cells[offset + 75] = (byte) (x == 1 ? 9 : x == 3 ? 10 : 8);
            if (x == 2) cells[offset + 100] = 11;
        }
        blocks.put(version == 2 ? "BlockData" : "Data", cells);
        return root;
    }

    static Tag litematic(int version) {
        long[] words = new long[2];
        byte[] cells = cells();
        for (int bit = 0; bit < cells.length * 3; bit++) {
            if ((cells[bit / 3] & 1 << (bit % 3)) != 0) words[bit / 64] |= 1L << (bit % 64);
        }
        var size = tag("x", 3, "y", 3, "z", 4);
        var region = tag("Position", tag("x", 0, "y", 0, "z", 0), "Size", size,
                "BlockStatePalette", palette(), "BlockStates", words,
                "Entities", List.of(), "TileEntities", List.of(), "PendingBlockTicks", List.of(),
                "PendingFluidTicks", List.of());
        var metadata = tag("EnclosingSize", size, "RegionCount", 1, "TotalVolume", 36,
                "TotalBlocks", 33, "TimeCreated", 0L, "TimeModified", 0L,
                "Name", "Starter", "Description", "Tiny shelter", "Author", "Olympus");
        return tag("MinecraftDataVersion", 5136, "Version", version, "SubVersion", 1,
                "Metadata", metadata, "Regions", tag("Shelter", region));
    }

    static byte[] nbt(String name, Tag tag) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(10);
            out.writeUTF(name);
            write(out, tag);
        }
        return bytes.toByteArray();
    }

    static byte[] gzip(byte[] raw) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new GZIPOutputStream(bytes)) {
            stream.write(raw);
        }
        return bytes.toByteArray();
    }

    private static int type(Object value) {
        return switch (value) {
            case Short s -> 2;
            case Integer i -> 3;
            case Long l -> 4;
            case byte[] bytes -> 7;
            case String s -> 8;
            case List<?> list -> 9;
            case Tag tag -> 10;
            case int[] ints -> 11;
            case long[] longs -> 12;
            default -> throw new AssertionError("Unsupported test tag");
        };
    }

    private static void write(DataOutputStream out, Object value) throws IOException {
        switch (value) {
            case Short s -> out.writeShort(s);
            case Integer i -> out.writeInt(i);
            case Long l -> out.writeLong(l);
            case String s -> out.writeUTF(s);
            case Tag tag -> {
                for (var entry : tag.entrySet()) {
                    out.writeByte(type(entry.getValue()));
                    out.writeUTF(entry.getKey());
                    write(out, entry.getValue());
                }
                out.writeByte(0);
            }
            case List<?> list -> {
                out.writeByte(list.isEmpty() ? 0 : type(list.getFirst()));
                out.writeInt(list.size());
                for (Object item : list) write(out, item);
            }
            case byte[] bytes -> {
                out.writeInt(bytes.length);
                out.write(bytes);
            }
            case int[] ints -> {
                out.writeInt(ints.length);
                for (int i : ints) out.writeInt(i);
            }
            case long[] longs -> {
                out.writeInt(longs.length);
                for (long l : longs) out.writeLong(l);
            }
            default -> throw new AssertionError("Unsupported test tag");
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Provide a new output directory");
        Path target = Path.of(args[0]).toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path dir = Files.createDirectory(target);
        Files.write(dir.resolve("starter.nbt"), gzip(nbt("", vanilla())), StandardOpenOption.CREATE_NEW);
        Files.write(dir.resolve("starter-v2.schem"), gzip(nbt("Schematic", sponge(2))), StandardOpenOption.CREATE_NEW);
        Files.write(dir.resolve("starter.schem"), gzip(nbt("", sponge(3))), StandardOpenOption.CREATE_NEW);
        Files.write(dir.resolve("specimen.schem"), gzip(nbt("", framed(3))), StandardOpenOption.CREATE_NEW);
        Files.write(dir.resolve("starter.litematic"), gzip(nbt("", litematic(7))), StandardOpenOption.CREATE_NEW);
    }
}
