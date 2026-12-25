package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static dev.olympus.server.StructureFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

final class FramedImportTest {
    @TempDir Path dir;

    private Blueprint load(String name, Tag data) throws IOException {
        return StructureImport.read(Files.write(dir.resolve(name), gzip(nbt("", data))));
    }

    private static byte[] data(Tag house) {
        return (byte[]) house.child("Schematic").child("Blocks").get("Data");
    }

    private static Tag palette(Tag house) {
        return house.child("Schematic").child("Blocks").child("Palette");
    }

    private static void replace(Tag house, int id, String state) {
        var palette = palette(house);
        palette.values().remove(id);
        palette.put(state, id);
    }

    private static List<Tag> blockStates() {
        return List.of(tag("Name", "minecraft:air"),
                tag("Name", "minecraft:spruce_door", "Properties", tag("half", "lower")),
                tag("Name", "minecraft:spruce_door", "Properties", tag("half", "upper")),
                tag("Name", "minecraft:spruce_log", "Properties", tag("axis", "y")),
                tag("Name", "minecraft:stone_bricks"), tag("Name", "minecraft:birch_planks"),
                tag("Name", "minecraft:glass_pane"), tag("Name", "minecraft:oak_planks"),
                tag("Name", "minecraft:dark_oak_planks"),
                tag("Name", "minecraft:spruce_stairs", "Properties", tag("facing", "east")),
                tag("Name", "minecraft:spruce_stairs", "Properties", tag("facing", "west")),
                tag("Name", "minecraft:spruce_slab", "Properties", tag("type", "bottom")));
    }

    private static Tag vanillaFrame() {
        var cells = data(framed(3));
        var blocks = new ArrayList<Tag>();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] != 0) blocks.add(tag("state", (int) cells[i], "pos", List.of(i % 5, i / 25, i / 5 % 5)));
        }
        return tag("DataVersion", 5136, "size", List.of(5, 5, 5), "palette", blockStates(), "blocks", blocks);
    }

    private static Tag litematicFrame() {
        var cells = data(framed(3));
        var words = new long[8];
        for (int i = 0; i < cells.length; i++) words[i / 16] |= (long) cells[i] << (4 * (i % 16));
        var region = tag("Position", tag("x", 0, "y", 0, "z", 0), "Size", tag("x", 5, "y", 5, "z", 5),
                "BlockStatePalette", blockStates(), "BlockStates", words);
        return tag("MinecraftDataVersion", 5136, "Version", 7, "Regions", tag("house", region));
    }

    @Test void allReadersPreserveTheExactHouseAndWorkerAssignments() throws IOException {
        var expected = Map.of("spruce_log", 12, "stone_bricks", 11, "birch_planks", 7,
                "glass_pane", 4, "oak_planks", 12, "dark_oak_planks", 14,
                "spruce_stairs", 10, "spruce_slab", 5, "spruce_door", 1);
        var reference = load("framed.schem", framed(3));
        for (var plan : List.of(reference, load("framed-v2.schem", framed(2)),
                load("house.nbt", vanillaFrame()), load("house.litematic", litematicFrame()))) {
            assertEquals(76, plan.blocks().size());
            assertEquals(reference.blocks(), plan.blocks());
            assertTrue(plan.house() && plan.imported());
            assertFalse(plan.automatic());
            assertEquals(expected, plan.materials());
            var kits = new BlueprintLibrary.Selection("house.schem", plan).snapshot().crewMaterials();
            assertEquals(List.of(8, 29, 39), kits.stream()
                    .map(kit -> kit.values().stream().mapToInt(Integer::intValue).sum()).toList());
            assertEquals(5, kits.get(2).get("spruce_slab"));
            assertEquals(plan.blocks(), Blueprint.receipt(5, 5, plan.blocks()).blocks());
            for (int turn = 0; turn < 4; turn++) {
                var layout = new BuildLayout(plan.rotate(turn).onFootings(List.of()), false);
                assertTrue(layout.exact() && layout.supported());
                var total = new TreeMap<String, Integer>();
                for (int w = 0; w < 3; w++) layout.cost(w).forEach((id, n) -> total.merge(id, n, Integer::sum));
                assertEquals(expected, total);
                assertEquals(plan.blocks(), layout.local().blocks());
            }
        }
    }

    @Test void acceptsMasonryRoofWindowsAndVerticalStrippedPosts() throws IOException {
        var house = framed(3);
        replace(house, 3, "minecraft:stripped_spruce_log[axis=y]");
        replace(house, 6, "minecraft:light_blue_stained_glass");
        replace(house, 9, "minecraft:stone_brick_stairs[facing=east]");
        replace(house, 10, "minecraft:stone_brick_stairs[facing=west]");
        replace(house, 11, "minecraft:stone_brick_slab[type=bottom]");
        var costs = load("stone.schem", house).materials();
        assertEquals(12, costs.get("stripped_spruce_log"));
        assertEquals(4, costs.get("light_blue_stained_glass"));
        assertEquals(10, costs.get("stone_brick_stairs"));
        assertEquals(5, costs.get("stone_brick_slab"));
    }

    @ParameterizedTest @ValueSource(strings = {
            "minecraft:spruce_stairs[facing=north]", "minecraft:spruce_stairs[facing=east,shape=outer_left]",
            "minecraft:stone_stairs[facing=east,half=top]", "minecraft:spruce_stairs[facing=east,waterlogged=true]",
            "minecraft:iron_door[half=lower]", "minecraft:gravel", "minecraft:stone_slab[type=double]",
            "minecraft:spruce_log[axis=x]", "minecraft:oak_log[foo=bar]", "minecraft:repeating_command_block",
            "minecraft:glass_pane[west=garbage]", "minecraft:black_concrete_powder", "minecraft:chest",
            "minecraft:trapped_chest", "minecraft:tnt", "minecraft:oak_sign", "minecraft:lava"
    })
    void rejectsBadStateOrUnapprovedMaterial(String state) {
        var house = framed(3);
        replace(house, 9, state);
        assertThrows(IOException.class, () -> load("bad.schem", house));
    }

    @Test void unsafeGeometryAndUnusedTagsStayRejected() {
        for (int index : new int[]{0, 1, 2, 25, 27, 50, 55, 77}) {
            var broken = framed(3);
            data(broken)[index] = 0;
            assertThrows(IOException.class, () -> load("incomplete.schem", broken));
        }
        var straight = framed(3);
        data(straight)[100] = 7;
        assertThrows(IOException.class, () -> load("eave.schem", straight));
        var hidden = framed(3);
        palette(hidden).put("minecraft:command_block", 12);
        assertThrows(IOException.class, () -> load("unused.schem", hidden));
        var blockData = framed(3);
        blockData.child("Schematic").child("Blocks").put("BlockEntities", List.of(tag("id", "minecraft:chest")));
        assertThrows(IOException.class, () -> load("block-data.schem", blockData));
    }

    @Test void unsafePreviewExplainsTheRejectionWithoutEchoingThePalette() throws Exception {
        // With the game's registry loaded, as on a server. Another test may have loaded it already.
        BlockTableWriter.table();
        for (var name : List.of("minecraft:untrusted_cmd", "evil:untrusted_cmd", "minecraft:untrusted cmd")) {
            var unsafe = framed(3);
            palette(unsafe).put(name, 12);
            data(unsafe)[0] = 12;
            String status = preview(unsafe);
            assertTrue(name.contains(" ") ? status.startsWith("Blueprint rejected.") : status.contains("0 unsupported, 1 impossible"), status);
            assertTrue(status.length() < 200);
            assertFalse(status.contains("untrusted"));
        }
        for (var reason : List.of("Unsupported shelter block", "Expected a vanilla block"))
            assertTrue(BlueprintLibrary.explain(new IOException(reason)).contains("materials"));
        assertFalse(BlueprintLibrary.explain(new IOException("minecraft:untrusted_cmd")).contains("untrusted"));
    }

    private String preview(Tag structure) throws Exception {
        Path folder = Files.createDirectories(dir.resolve("olympus-blueprints"));
        Files.write(folder.resolve("house.schem"), gzip(nbt("", structure)));
        try (var library = new BlueprintLibrary(dir)) {
            library.preview("house.schem");
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (library.poll() == null) {
                assertTrue(System.nanoTime() < until);
                Thread.sleep(5);
            }
            assertNull(library.selection());
            return library.status();
        }
    }

    @Test void exactKitsReservePostAndPanelCountsEvenWhenAnotherSpeciesIsPlentiful() {
        var cost = Map.of("spruce_log", 6, "spruce_stairs", 5, "spruce_planks", 4,
                "glass", 2, "glass_pane", 2);
        var stock = List.of(new CraftPlan.Stack("oak_log", 48), new CraftPlan.Stack("oak_planks", 64),
                new CraftPlan.Stack("spruce_log", 10), new CraftPlan.Stack("glass", 8));
        var kit = FrameKit.prepare(cost, stock);
        assertNull(kit.shortage());
        assertEquals(List.of("spruce_planks", "glass_pane", "spruce_stairs"),
                kit.batches().stream().map(FrameKit.Batch::output).toList());
        var logs = kit.batches().getFirst();
        assertEquals(4, logs.times());
        assertEquals(List.of(CraftPlan.Stack.EMPTY, CraftPlan.Stack.EMPTY,
                new CraftPlan.Stack("spruce_log", 4), CraftPlan.Stack.EMPTY), logs.inputs(stock));
        assertEquals(6, kit.batches().get(1).inputs(stock).get(3).count());
        assertEquals(2, kit.batches().getLast().times());
        var shortKit = FrameKit.prepare(cost, List.of(new CraftPlan.Stack("spruce_log", 9),
                new CraftPlan.Stack("oak_log", 48), new CraftPlan.Stack("glass", 8)));
        assertTrue(shortKit.batches().isEmpty());
        assertTrue(shortKit.shortage().contains("spruce_planks"));
    }

    @Test void kitsNeverTreatDyesOrModifiedStocksAsInterchangeable() {
        var stock = List.of(new CraftPlan.Stack("white_stained_glass", 8),
                new CraftPlan.Stack("reserved:minecraft:red_stained_glass", 1));
        assertNotNull(FrameKit.prepare(Map.of("red_stained_glass", 1), stock).shortage());
        assertNotNull(FrameKit.prepare(Map.of("glass_pane", 1), stock).shortage());
        assertNotNull(FrameKit.prepare(Map.of("stone_bricks", 1), stock).shortage());
        assertNotNull(FrameKit.prepare(Map.of("oak_fence", 6), List.of(new CraftPlan.Stack("oak_planks", 9),
                new CraftPlan.Stack("stick", 3))).shortage());
    }
}
