package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static dev.olympus.server.StructureFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class SchematicFileTest {
    @TempDir Path dir;

    private static SchematicFile.Model decode(String format, Tag root) throws IOException {
        return SchematicFile.read(new ByteArrayInputStream(gzip(nbt("", root))), format);
    }

    private static void starter(SchematicFile.Model model) {
        assertEquals(3, model.width());
        assertEquals(3, model.height());
        assertEquals(4, model.length());
        assertEquals("minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]", model.state(1, 0, 0));
        assertEquals("minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]", model.state(1, 1, 0));
        assertEquals("minecraft:torch", model.state(1, 0, 2));
        assertEquals("minecraft:oak_planks", model.state(0, 0, 0));
        assertEquals("minecraft:oak_planks", model.state(2, 2, 3));
    }

    @Test void gradedSiteKeepsFloorDistinctFromBottom() throws IOException {
        var root = sponge(3);
        var data = root.child("Schematic");
        assertEquals(0, decode("schem", root).ground());
        data.put("Metadata", tag("OlympusSiteFloor", 2));
        var graded = decode("schem", root);
        starter(graded);
        assertEquals(2, graded.ground());
        assertNull(graded.sections());
        for (Object invalid : List.of(-1, 3, "1")) {
            data.put("Metadata", tag("OlympusSiteFloor", invalid));
            assertThrows(IOException.class, () -> decode("schem", root));
        }
    }

    @Test void readsEveryFormatOfTheSameShelter() throws IOException {
        starter(decode("schem", sponge(3)));
        var v2 = SchematicFile.read(new ByteArrayInputStream(gzip(nbt("Schematic", sponge(2)))), "schem");
        starter(v2);
        var vanilla = decode("nbt", vanilla());
        starter(vanilla);
        // A template lists only placed cells. Air is simply absent, so it stays unspecified.
        assertNull(vanilla.state(1, 0, 1));
        starter(decode("litematic", litematic(7)));
        assertEquals("litematic", decode("litematic", litematic(6)).format());
    }

    @Test void acceptsEntitiesAndBlockEntitiesButCountsThemWithoutKeepingThem() throws IOException {
        var root = sponge(3);
        var data = root.child("Schematic");
        data.put("Entities", List.of(tag("Id", "minecraft:pig", "Pos", new int[]{1, 2, 3})));
        data.child("Blocks").put("BlockEntities", List.of(tag("Id", "minecraft:chest", "Pos", new int[]{0, 0, 0},
                "Items", List.of(tag("id", "minecraft:diamond", "Count", 64))), tag("Id", "minecraft:sign", "Pos", new int[]{1, 0, 0})));
        var model = SchematicFile.read(new ByteArrayInputStream(gzip(nbt("", root))), "schem");
        assertEquals(1, model.entities());
        assertEquals(2, model.blockEntities());
        starter(model);
    }

    @Test void decodesMultiByteVarIntsForLargePalettes() throws IOException {
        int w = 20, h = 1, l = 20;
        var palette = tag();
        palette.put("minecraft:air", 0);
        // Distinct ids push the palette past 127 so indices need two-byte VarInts.
        palette.clear();
        palette.put("minecraft:air", 0);
        for (int i = 1; i < 300; i++) palette.put("minecraft:candle[candles=" + (1 + i % 4) + ",lit=false,waterlogged=false]#" + i, i);
        var bytes = new ByteArrayOutputStream();
        for (int i = 0; i < w * h * l; i++) {
            int v = i % 300;
            while ((v & ~0x7f) != 0) { bytes.write(v & 0x7f | 0x80); v >>>= 7; }
            bytes.write(v);
        }
        var data = tag("Version", 3, "DataVersion", 5136, "Width", (short) w, "Height", (short) h, "Length", (short) l,
                "Blocks", tag("Palette", palette, "Data", bytes.toByteArray()));
        // Invalid state strings are refused rather than silently kept.
        assertThrows(IOException.class, () -> decode("schem", tag("Schematic", data)));
        palette.clear();
        palette.put("minecraft:air", 0);
        for (int i = 1; i < 300; i++) palette.put("minecraft:stone_brick_wall[east=low,north=none,south=tall,up=true,west=none,waterlogged=false,pad=v" + i + "]", i);
        var model = decode("schem", tag("Schematic", data));
        assertEquals(400, model.cells().length);
        assertEquals(300, model.palette().size());
        assertEquals(model.palette().get(model.cells()[299]), model.state(19, 0, 14));
        assertTrue(model.state(19, 0, 14).endsWith("pad=v299,south=tall,up=true,waterlogged=false,west=none]"));
    }

    @Test void canonicalStatesSortPropertiesAndMergeAirVariants() throws IOException {
        assertEquals("minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]",
                SchematicFile.canonical("minecraft:oak_stairs[waterlogged=false,shape=straight,half=bottom,facing=east]"));
        assertEquals("minecraft:stone", SchematicFile.canonical("stone"));
        var palette = tag("minecraft:air", 0, "minecraft:cave_air", 1, "minecraft:structure_void", 2, "minecraft:stone", 3);
        var data = tag("Version", 3, "DataVersion", 3700, "Width", (short) 4, "Height", (short) 1, "Length", (short) 1,
                "Blocks", tag("Palette", palette, "Data", new byte[]{0, 1, 2, 3}));
        var model = decode("schem", tag("Schematic", data));
        assertEquals(List.of("minecraft:air", "minecraft:stone"), model.palette());
        assertEquals("minecraft:air", model.state(1, 0, 0));
        assertNull(model.state(2, 0, 0), "structure void leaves the world as it is");
        assertEquals(3700, model.dataVersion());
    }

    @Test void mergesNegativeAndOverlappingLitematicaRegions() throws IOException {
        var size = tag("x", -2, "y", 1, "z", 1);
        // Two bits per cell. Cells: stone, air.
        var first = tag("Position", tag("x", 1, "y", 0, "z", 0), "Size", size,
                "BlockStatePalette", List.of(tag("Name", "minecraft:air"), tag("Name", "minecraft:stone")),
                "BlockStates", new long[]{0b0001L});
        var second = tag("Position", tag("x", 2, "y", 0, "z", 0), "Size", tag("x", 1, "y", 1, "z", 1),
                "BlockStatePalette", List.of(tag("Name", "minecraft:air"), tag("Name", "minecraft:glass")),
                "BlockStates", new long[]{0b01L});
        var root = tag("MinecraftDataVersion", 4000, "Version", 7, "SubVersion", 1,
                "Metadata", tag("Name", "two"), "Regions", tag("A", first, "B", second));
        var model = decode("litematic", root);
        assertEquals(3, model.width());
        assertEquals(2, model.regions());
        assertEquals("minecraft:stone", model.state(0, 0, 0));
        assertEquals("minecraft:air", model.state(1, 0, 0));
        assertEquals("minecraft:glass", model.state(2, 0, 0));
    }

    @Test void rejectsMalformedTruncatedAndOversizedInput(@TempDir Path folder) throws IOException {
        byte[] good = gzip(nbt("", sponge(3)));
        assertThrows(IOException.class, () -> SchematicFile.read(new ByteArrayInputStream(java.util.Arrays.copyOf(good, good.length / 2)), "schem"));
        assertThrows(IOException.class, () -> SchematicFile.read(new ByteArrayInputStream(new byte[]{1, 2, 3}), "schem"));
        var huge = sponge(3);
        huge.child("Schematic").put("Width", (short) 600);
        assertThrows(IOException.class, () -> decode("schem", huge));
        var wrong = sponge(3);
        wrong.child("Schematic").child("Blocks").put("Data", new byte[]{0, 1});
        assertThrows(IOException.class, () -> decode("schem", wrong));
        var future = sponge(3);
        future.child("Schematic").put("DataVersion", 9000);
        assertThrows(IOException.class, () -> decode("schem", future));
        // Compressed bombs stop at the expanded budget instead of filling memory.
        var bomb = tag("Version", 3, "DataVersion", 5136, "Width", (short) 1, "Height", (short) 1, "Length", (short) 1,
                "Blocks", tag("Palette", tag("minecraft:air", 0), "Data", new byte[SchematicFile.MAX_NBT + 16]));
        assertThrows(IOException.class, () -> decode("schem", tag("Schematic", bomb)));
        var file = Files.write(folder.resolve("x.txt"), good);
        assertThrows(IOException.class, () -> SchematicFile.read(file));
        var ok = Files.write(folder.resolve("ok.schem"), good);
        starter(SchematicFile.read(ok));
    }

    @Test void handlesALargeTemplateWithinBudget() throws IOException {
        int side = 64;
        var blocks = new ArrayList<Tag>();
        for (int y = 0; y < 30; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++)
            if ((x + y + z) % 3 != 0) blocks.add(tag("state", 1 + (x + z) % 2, "pos", List.of(x, y, z)));
        var root = tag("DataVersion", 4500, "size", List.of(side, 30, side),
                "palette", List.of(tag("Name", "minecraft:air"), tag("Name", "minecraft:stone"), tag("Name", "minecraft:spruce_planks")),
                "blocks", blocks, "entities", List.of());
        long start = System.nanoTime();
        var model = decode("nbt", root);
        assertTrue(blocks.size() > 80_000);
        assertEquals(blocks.size(), model.specified());
        assertTrue(System.nanoTime() - start < 5_000_000_000L);
    }
}
