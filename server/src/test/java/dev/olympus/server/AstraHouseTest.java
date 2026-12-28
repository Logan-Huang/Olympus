package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AstraHouseTest {
    private static final List<String> SAND = List.of("sandstone");
    private static final List<String> STROKES = List.of("sandstone 0 0 0 5 3 4", "air 1 1 1 4 2 3",
            "air 1 1 0 1 2 0", "sandstone 0 4 2 2 4 2");

    /** The ground as "count block" pairs, one for each seen column. */
    private static AstraHouse.Survey survey(String seen, Map<String, Integer> stock, String... families) {
        var ground = new java.util.ArrayList<String>();
        for (var pair : seen.split(", ")) ground.addAll(java.util.Collections.nCopies(Integer.parseInt(pair.split(" ")[0]), pair.split(" ")[1]));
        return new AstraHouse.Survey(ground, List.of(), MaterialAccessTest.judge(MaterialAccessTest.known(families), stock, Map.of()), 0, false);
    }

    @Test void aYoungCrewDrawsWithWhatLiesBesideTheSite() {
        var desert = survey("21 sand, 1 grass_block", Map.of(), "oak", "spruce");
        assertTrue(desert.materials().containsAll(List.of("sandstone", "cut_sandstone", "sandstone_stairs", "glass")));
        assertFalse(desert.materials().contains("oak_planks"), "a desert does not inherit an oak palette");
        var forest = survey("10 grass_block, 12 spruce_leaves", Map.of("glass", 2), "oak", "spruce");
        assertTrue(forest.materials().containsAll(List.of("spruce_log", "stripped_spruce_log", "spruce_planks", "spruce_slab",
                "spruce_stairs", "spruce_fence", "spruce_door", "crafting_table", "torch", "glass")));
        assertFalse(forest.materials().contains("glass_pane"));
        // No rock in sight, yet the crew digs up a footing and a furnace. Smelted stone can wait.
        assertEquals(64, forest.offer().stream().filter(l -> l.blocks().contains("cobblestone")).findFirst().orElseThrow().limit());
        assertTrue(forest.materials().contains("furnace"));
        assertFalse(forest.materials().contains("stone_bricks"));
        assertFalse(forest.materials().contains("oak_log"));
        assertTrue(survey("4 sand, 8 stone, 10 spruce_log", Map.of(), "spruce").materials().contains("glass_pane"));
    }

    @Test void theCheckFollowsTheOffer() {
        var survey = survey("14 stone, 8 spruce_leaves", Map.of("purpur_block", 5, "gold_ingot", 20), "spruce", "quartz");
        assertTrue(survey.covers(Map.of("spruce_planks", 300, "stone_bricks", 200, "purpur_block", 5)));
        assertFalse(survey.covers(Map.of("purpur_block", 6)));
        assertFalse(survey.covers(Map.of("oak_planks", 1)), "never offered");
        assertFalse(survey.covers(Map.of("command_block", 1)));
        for (var line : survey.offer()) for (var block : line.blocks())
            assertTrue(survey.covers(Map.of(BlockFamilies.row(block).item(), line.limit() == null ? 384 : line.limit())), block);
        // The judgement itself never leaves the server.
        var wire = new com.google.gson.Gson().toJsonTree(survey).getAsJsonObject();
        assertEquals(java.util.Set.of("resources", "surroundings", "materials", "gatherable", "stock", "homes", "portal", "offer"), wire.keySet());
        assertTrue(wire.toString().length() < 40_000);
    }

    /** The whole way of an automatic house: the offer, the drawing and the crew's own plan. */
    @Test void aQuartzRoofWaitsForThePortal(@TempDir Path config) throws IOException {
        VanillaBook.blocks();
        var drawing = new Protocol.Drawing(5, 5, List.of("cobblestone 0 0 0 4 0 4", "walls cobblestone 0 1 0 4 2 4", "air 2 1 0 2 2 0",
                "quartz_block 0 3 0 4 3 4"));
        var ground = java.util.Collections.nCopies(22, "grass_block");
        var known = MaterialAccessTest.known("quartz");
        var closed = new AstraHouse.Survey(ground, List.of(), MaterialAccessTest.judge(known, Map.of(), Map.of("quartz", "needs a Nether trip")), 0, false);
        assertThrows(IOException.class, () -> AstraDrawing.prepare(config, drawing, closed, VanillaBook.RECIPES));
        var lit = new AstraHouse.Survey(ground, List.of(), MaterialAccessTest.judge(known, Map.of(), Map.of()), 0, false);
        assertEquals(25, AstraDrawing.prepare(config, drawing, lit, VanillaBook.RECIPES).bill.get("quartz_block"));
        // Seven blocks in a chest are no roof while nobody can fetch more.
        var few = new AstraHouse.Survey(ground, List.of(), MaterialAccessTest.judge(known, Map.of("quartz_block", 7), Map.of("quartz", "needs a Nether trip")), 0, false);
        assertTrue(few.materials().contains("quartz_block"));
        assertThrows(IOException.class, () -> AstraDrawing.prepare(config, drawing, few, VanillaBook.RECIPES));
    }

    private static String timber(List<String> ground, String wood) {
        VanillaBook.blocks();
        var known = MaterialAccessTest.known("oak_log", "birch_log", "spruce_log");
        return new AstraHouse.Survey(ground, List.of(), MaterialAccessTest.judge(known, Map.of(), Map.of()), wood, 0, false).resources().timber();
    }

    @Test void theArchitectIsToldTheWoodOfWhichThereIsEnough() {
        var mixed = List.of("oak_leaves", "oak_leaves", "oak_log", "birch_leaves", "grass_block");
        assertEquals("birch", timber(mixed, "birch"));
        assertEquals("oak", timber(mixed, null), "nobody knows, so what grows here most");
    }

    @Test void stockOnlyMaterialsAreLimitedToTheCountInHand() {
        var forest = new SiteMaterials(22, 0, 0, 0, 12, "spruce");
        var survey = new AstraHouse.Survey(forest, List.of(), List.of("spruce_log", "glass"),
                List.of("spruce_log"), Map.of("glass", 2), 0, false);
        assertTrue(survey.covers(Map.of("spruce_log", 75, "glass", 2)));
        assertFalse(survey.covers(Map.of("glass", 3)));
        assertFalse(survey.covers(Map.of("oak_log", 1)));
    }

    @Test void asymmetricRoofDoorAndAirSurviveExport() throws IOException {
        var file = AstraDrawing.encode(new Protocol.Drawing(6, 5, STROKES), SAND);
        var model = SchematicFile.read(new ByteArrayInputStream(file), "schem");
        assertEquals("minecraft:sandstone", model.state(2, 4, 2));
        assertEquals("minecraft:air", model.state(3, 4, 2));
        assertEquals("minecraft:air", model.state(1, 1, 0));
        assertEquals("minecraft:sandstone", model.state(3, 1, 0));
    }

    @Test void schematicRetainsItsExactBytesOnlyInsideTheAutomaticSurvey() throws IOException {
        byte[] bytes = AstraDrawing.encode(new Protocol.Drawing(6,5,STROKES), SAND);
        String file = java.util.Base64.getEncoder().encodeToString(bytes);
        var design = new Protocol.Drawing(6,5,List.of(),file);
        assertEquals("Schem " + file, design.receipt());
        assertArrayEquals(bytes, AstraDrawing.encode(design,SAND));
        assertThrows(IOException.class, () -> AstraDrawing.encode(design, List.of("dirt")));
        assertThrows(IOException.class, () -> AstraDrawing.encode(new Protocol.Drawing(7,5,List.of(),file),SAND));
        assertThrows(IOException.class, () -> AstraDrawing.encode(new Protocol.Drawing(6,5,STROKES,file),SAND));
        assertThrows(IOException.class, () -> AstraDrawing.encode(new Protocol.Drawing(6,5,List.of(),"???"),SAND));
    }

    @Test void rejectMissingMaterialsFloatingBlocksSealedRoomsAndOversize() {
        var plan = new Protocol.Drawing(6, 5, STROKES);
        assertThrows(IOException.class, () -> AstraDrawing.encode(plan, List.of("oak_planks")));
        assertThrows(IOException.class, () -> AstraDrawing.encode(new Protocol.Drawing(64, 5, STROKES), SAND));
        for (var extra : List.of("sandstone 0 5 4 0 5 4", "sandstone 1 1 0 1 2 0",
                "sandstone 1 0 0 6 1 4", "air 0 3 0 5 4 4", "command_block 1 1 0 1 1 0")) {
            var strokes = new java.util.ArrayList<>(STROKES);
            strokes.add(extra);
            assertThrows(IOException.class, () -> AstraDrawing.encode(new Protocol.Drawing(6, 5, strokes), SAND));
        }
    }

    @Test void drawingIsOnlyDataFromAnAuthorizedSource() throws IOException {
        String frame = """
                {"type":"proposal","proposal":{"requestId":"00000000-0000-4000-8000-000000000001",
                "worldId":"00000000-0000-4000-8000-000000000002","agentId":"030a57f3-e588-329f-b735-798aacfb8ff1",
                "source":"chatgpt","action":%s}}
                """.formatted(new Protocol.Drawing(6, 5, STROKES).receipt().substring(6));
        var reply = (Protocol.Proposal) Protocol.decode(frame);
        assertEquals(new Protocol.Drawing(6, 5, STROKES), reply.action());
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("chatgpt", "fallback")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("sandstone", "/give")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("0 0 0", "0;0 0")));
        // Version 2 has negative numbers for eaves and turned parts. What lies outside the plot is refused by the drawing itself.
        var outside = (Protocol.Proposal) Protocol.decode(frame.replace("sandstone 0 0 0 5 3 4", "sandstone -9 0 0 -1 3 4"));
        assertThrows(IOException.class, () -> AstraDrawing.encode((Protocol.Drawing) outside.action(), SAND));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"width\"", "\"plot\":0,\"width\"")));
    }

    @Test void aRefusedHouseIsAskedForAgainLaterTheMoreItHasCost() {
        assertEquals(20 * 20, AstraHouse.pause(1, 0));
        assertEquals(60 * 20, AstraHouse.pause(3, 0));
        assertEquals(16 * 60 * 20, AstraHouse.pause(3, 4));
        assertEquals(AstraHouse.pause(3, 4), AstraHouse.pause(3, 90));
    }
}
