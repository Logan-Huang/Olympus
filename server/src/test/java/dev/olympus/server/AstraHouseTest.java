package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AstraHouseTest {
    private static final List<String> SAND = List.of("sandstone");
    private static final List<String> STROKES = List.of("sandstone 0 0 0 5 3 4", "air 1 1 1 4 2 3",
            "air 1 1 0 1 2 0", "sandstone 0 4 2 2 4 2");

    @Test void desertDoesNotInheritAnOakPalette() {
        assertEquals(SAND, AstraHouse.materials(new SiteMaterials(22, 21, 0, 0, 0, null), Map.of()));
        assertEquals(SAND, AstraHouse.materials(SiteMaterials.count(List.of("sand", "sandstone", "granite")), Map.of()));
        var forest = AstraHouse.materials(new SiteMaterials(22, 0, 0, 0, 12, "spruce"), Map.of("glass", 2));
        assertTrue(forest.containsAll(List.of("spruce_log", "spruce_planks", "spruce_slab", "spruce_fence", "glass")));
        assertFalse(forest.contains("glass_pane"));
        assertTrue(AstraHouse.materials(new SiteMaterials(22, 2, 0, 8, 12, "spruce"), Map.of()).contains("glass_pane"));
        assertFalse(forest.contains("oak_log"));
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
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("0 0 0", "-1 0 0")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"width\"", "\"plot\":0,\"width\"")));
    }
}
