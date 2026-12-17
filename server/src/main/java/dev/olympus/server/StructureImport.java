package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import dev.olympus.server.StructureNbt.Compound;

import static dev.olympus.server.StructureNbt.require;

/** Decode an administrator-selected local file off the server thread. No access to game state. */
final class StructureImport {
    private StructureImport() {}

    static Blueprint read(Path file) throws IOException {
        require(file != null && file.getFileName() != null, "Expected a structure file");
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean vanilla = name.endsWith(".nbt");
        boolean sponge = name.endsWith(".schem");
        require(vanilla || sponge || name.endsWith(".litematic"), "Unsupported structure extension");
        StructureNbt.Root root = StructureNbt.read(file, vanilla);
        require(root.name().isEmpty() || sponge && root.name().equals("Schematic"), "Unexpected NBT root");
        if (vanilla) return vanilla(root.data());
        if (sponge) return sponge(root);
        return litematic(root.data());
    }

    private static void dataVersion(int number) throws IOException {
        // Block states since Java 1.13, through the project's pinned 26.4 server.
        require(number >= 1519 && number <= 5136, "Unsupported Minecraft data version");
    }

    private static int[] triple(List<Object> values) throws IOException {
        require(values.size() == 3, "Expected local coordinates");
        return new int[] { (int) values.get(0), (int) values.get(1), (int) values.get(2) };
    }

    private static Blueprint vanilla(Compound root) throws IOException {
        root.only("DataVersion", "size", "palette", "blocks", "entities");
        dataVersion(root.integer("DataVersion"));
        root.emptyLists("entities");
        int[] size = triple(root.list("size", 3));
        var palette = root.list("palette", 10);
        var grid = new StructureGrid(size[0], size[1], size[2], palette.size());
        grid.readPalette(palette);
        for (Object entry : root.list("blocks", 10)) {
            var block = (Compound) entry;
            block.only("state", "pos");
            int[] xyz = triple(block.list("pos", 3));
            grid.put(xyz[0], xyz[1], xyz[2], block.integer("state"));
        }
        return grid.blueprint();
    }

    private static Blueprint sponge(StructureNbt.Root root) throws IOException {
        var data = root.data();
        boolean v3 = data.has("Schematic");
        Compound blocks;
        if (v3) {
            require(root.name().isEmpty(), "Unexpected Sponge wrapper");
            data.only("Schematic");
            data = data.child("Schematic");
            data.only("Version", "DataVersion", "Width", "Height", "Length", "Offset", "Metadata", "Entities", "Blocks");
            blocks = data.child("Blocks");
            blocks.only("Palette", "Data", "BlockEntities");
        } else {
            data.only("Version", "DataVersion", "Width", "Height", "Length", "Offset", "Metadata", "Entities",
                    "PaletteMax", "Palette", "BlockData", "BlockEntities");
            blocks = data;
        }
        require(data.integer("Version") == (v3 ? 3 : 2), "Unsupported Sponge version");
        dataVersion(data.integer("DataVersion"));
        if (data.has("Offset")) checkOrigin(data.get("Offset", int[].class));
        if (data.has("Metadata")) {
            var meta = data.child("Metadata");
            meta.only("Name", "Author", "Date", "WEOffsetX", "WEOffsetY", "WEOffsetZ");
            checkMetadata(meta, "Date");
            for (String key : List.of("WEOffsetX", "WEOffsetY", "WEOffsetZ")) {
                require(!meta.has(key) || meta.integer(key) == 0, "Unexpected metadata offset");
            }
        }
        data.emptyLists("Entities");
        blocks.emptyLists("BlockEntities");
        Compound palette = blocks.child("Palette");
        int count = palette.fields().size();
        require(v3 || data.integer("PaletteMax") == count, "Unexpected Sponge palette size");
        var grid = new StructureGrid(data.get("Width", Short.class), data.get("Height", Short.class),
                data.get("Length", Short.class), count);
        grid.readPalette(palette);
        byte[] indices = blocks.get(v3 ? "Data" : "BlockData", byte[].class);
        int cursor = 0;
        for (int i = 0; i < grid.volume(); i++) {
            require(cursor < indices.length, "Missing Sponge block");
            int id = Byte.toUnsignedInt(indices[cursor++]);
            // Only IDs 0 through 255 are admitted. For 128..255 the second VarInt byte is always 1.
            if (id >= 128) require(cursor < indices.length && indices[cursor++] == 1, "Invalid block VarInt");
            grid.put(i, id);
        }
        require(cursor == indices.length, "Extra Sponge blocks");
        return grid.blueprint();
    }

    private static int[] vector(Compound pos) throws IOException {
        pos.only("x", "y", "z");
        return new int[] { pos.integer("x"), pos.integer("y"), pos.integer("z") };
    }

    private static void checkOrigin(int[] offset) throws IOException {
        require(offset[0] == 0 && offset[1] == 0 && offset[2] == 0, "Expected zero origin");
    }

    private static void checkMetadata(Compound meta, String... times) throws IOException {
        for (String key : List.of("Name", "Author", "Description")) {
            if (meta.has(key)) meta.get(key, String.class);
        }
        for (String key : times) {
            require(!meta.has(key) || meta.get(key, Long.class) >= 0, "Invalid metadata timestamp");
        }
    }

    private static Blueprint litematic(Compound root) throws IOException {
        root.only("Version", "SubVersion", "MinecraftDataVersion", "Metadata", "Regions");
        int version = root.integer("Version");
        int sub = root.has("SubVersion") ? root.integer("SubVersion") : 0;
        require(version >= 5 && version <= 7 && sub >= 0 && sub <= 1, "Unsupported Litematica version");
        dataVersion(root.integer("MinecraftDataVersion"));
        var regions = root.child("Regions");
        require(regions.fields().size() == 1, "Expected exactly one region");
        var region = regions.child(regions.fields().keySet().iterator().next());
        region.only("Position", "Size", "BlockStatePalette", "BlockStates", "Entities", "TileEntities",
                "PendingBlockTicks", "PendingFluidTicks");
        region.emptyLists("Entities", "TileEntities", "PendingBlockTicks", "PendingFluidTicks");
        checkOrigin(vector(region.child("Position")));
        int[] size = vector(region.child("Size"));
        var palette = region.list("BlockStatePalette", 10);
        var grid = new StructureGrid(size[0], size[1], size[2], palette.size());
        grid.readPalette(palette);
        if (root.has("Metadata")) {
            var meta = root.child("Metadata");
            meta.only("Name", "Author", "Description", "RegionCount", "TotalVolume", "TotalBlocks",
                    "TimeCreated", "TimeModified", "EnclosingSize");
            checkMetadata(meta, "TimeCreated", "TimeModified");
            require(!meta.has("RegionCount") || meta.integer("RegionCount") == 1, "Invalid region count");
            require(!meta.has("TotalVolume") || meta.integer("TotalVolume") == grid.volume(), "Invalid volume");
            require(!meta.has("TotalBlocks") || meta.integer("TotalBlocks") >= 0
                    && meta.integer("TotalBlocks") <= grid.volume(), "Invalid block count");
            require(!meta.has("EnclosingSize") || Arrays.equals(size, vector(meta.child("EnclosingSize"))),
                    "Invalid enclosing size");
        }
        long[] words = region.get("BlockStates", long[].class);
        int bits = Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(palette.size() - 1));
        int total = grid.volume() * bits;
        require(words.length == (total + 63) / 64, "Incorrect packed block count");
        require(total % 64 == 0 || words[words.length - 1] >>> (total % 64) == 0, "Invalid packed padding");
        for (int i = 0; i < grid.volume(); i++) {
            int word = i * bits / 64;
            int offset = i * bits % 64;
            long value = words[word] >>> offset;
            if (offset + bits > 64) value |= words[word + 1] << (64 - offset);
            grid.put(i, (int) value & ((1 << bits) - 1));
        }
        return grid.blueprint();
    }
}
