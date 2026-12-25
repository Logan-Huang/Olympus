package dev.olympus.server;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.*;

/** The same golden drawings as controller/test/drawing.test.ts. That test writes the file, this one only reads it. */
class AstraDrawingTest {
    record Expected(boolean legacy, int height, int blocks, List<String> issues, List<String> notes, List<String> advice,
                    List<String> night, List<String> storeys, String bill, String palette, long cells) {}
    record Given(String limits, List<String> allowed, boolean open, List<int[]> doorways, int forgive) {
        AstraDrawing.Options options() {
            var kind = limits == null ? allowed == null ? "studio" : "house" : limits;
            var boxes = doorways == null ? List.<DrawingStrokes.Box>of()
                    : doorways.stream().map(b -> new DrawingStrokes.Box(b[0], b[1], b[2], b[3], b[4], b[5])).toList();
            return new AstraDrawing.Options(switch (kind) {
                case "house" -> AstraDrawing.HOUSE;
                case "section" -> AstraDrawing.SECTION;
                default -> AstraDrawing.STUDIO;
            }, allowed == null ? null : new HashSet<>(allowed), open, boxes, forgive);
        }
    }
    record Vector(String name, Protocol.Drawing drawing, Given options, Map<String, String> at, Expected expect) {}

    static List<Vector> vectors() throws IOException {
        var file = Path.of("..", "controller", "test", "fixtures", "drawing-vectors.json");
        try (var reader = Files.newBufferedReader(file)) {
            return new Gson().fromJson(reader, new TypeToken<List<Vector>>() {}.getType());
        }
    }
    private static List<String> lines(List<DrawingStrokes.Remark> remarks) {
        return remarks.stream().map(r -> r.code() + " " + r.text()).toList();
    }
    private static Expected summary(AstraDrawing.Reviewed r) {
        var crc = new CRC32();
        for (char v : r.cells()) { crc.update(v & 255); crc.update(v >> 8); }
        return new Expected(r.legacy(), r.height(), r.blocks(), lines(r.issues()), lines(r.notes()), lines(r.advice()),
                r.night().stream().map(DrawingStrokes.Remark::text).toList(),
                r.storeys().stream().map(s -> s.y() + " " + s.floor() + " " + s.reached()).toList(),
                r.bill().entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", ")),
                String.join(" ", r.palette()), crc.getValue());
    }

    @Test void goldenDrawingsGiveTheSameCellsCorrectionsAndRefusalsInBothLanguages() throws IOException {
        var vectors = vectors();
        assertTrue(vectors.size() > 150);
        assertAll(vectors.stream().map(v -> () -> assertEquals(v.expect(), summary(AstraDrawing.review(v.drawing(), v.options().options())), v.name())));
    }

    record Example(String file, String section, int width, int depth, Given options, Expected expect) {
        String name() { return section == null ? file : file + " " + section; }
        /** The strokes stay in the file of the design. */
        Protocol.Drawing drawing() throws IOException {
            try (var reader = Files.newBufferedReader(Path.of("..", "controller", "src", "examples", file))) {
                var all = new Gson().fromJson(reader, com.google.gson.JsonObject.class);
                var strokes = section == null ? all.getAsJsonArray("strokes") : all.getAsJsonObject("drawings").getAsJsonArray(section);
                return new Protocol.Drawing(width, depth, strokes.asList().stream().map(e -> e.getAsString()).toList());
            }
        }
    }
    static List<Example> examples() throws IOException {
        try (var reader = Files.newBufferedReader(Path.of("..", "controller", "test", "fixtures", "example-results.json"))) {
            return new Gson().fromJson(reader, new TypeToken<List<Example>>() {}.getType());
        }
    }

    @Test void theExampleDesignsGiveTheSameCellsInBothLanguages() throws IOException {
        var examples = examples();
        assertTrue(examples.size() > 20);
        for (var e : examples) assertEquals(e.expect(), summary(AstraDrawing.review(e.drawing(), e.options().options())), e.name());
    }

    @Test void cellsCheckedByHand() throws IOException {
        for (var v : vectors()) {
            var r = AstraDrawing.review(v.drawing(), v.options().options());
            v.at().forEach((place, wanted) -> {
                var at = place.split(" ");
                int i = (Integer.parseInt(at[1]) * r.depth() + Integer.parseInt(at[2])) * r.width() + Integer.parseInt(at[0]);
                assertEquals(wanted, r.palette().get(r.cells()[i]), v.name() + " at " + place);
            });
        }
    }

    @Test void acceptedDrawingsReadBackAsTheyWereDrawn() throws IOException {
        int read = 0;
        for (var v : vectors()) {
            var r = AstraDrawing.review(v.drawing(), v.options().options());
            if (!r.issues().isEmpty()) {
                assertThrows(IOException.class, () -> AstraDrawing.encode(r, "Test"));
                continue;
            }
            var model = SchematicFile.read(new ByteArrayInputStream(AstraDrawing.encode(r, "Test")), "schem");
            for (int i = 0; i < r.cells().length; i++) {
                int x = i % r.width(), z = i / r.width() % r.depth(), y = i / (r.width() * r.depth()), state = r.cells()[i];
                var wanted = state > 1 ? "minecraft:" + r.palette().get(state) : state == 0 && y == 0 ? null : "minecraft:air";
                assertEquals(wanted, model.state(x, y, z), v.name() + " at " + x + " " + y + " " + z);
            }
            read++;
        }
        assertTrue(read > 40);
    }

    @Test void turnsAndMirrorsLeadBackToTheSameState() {
        var states = new DrawingStates();
        for (var entry : BlockFamilies.rows().entrySet()) {
            List<Map<String, String>> all = List.of(Map.of());
            for (var prop : entry.getValue().props().entrySet()) all = all.stream().flatMap(known -> prop.getValue().stream().map(value -> {
                var more = new java.util.HashMap<>(known);
                more.put(prop.getKey(), value);
                return (Map<String, String>) more;
            })).toList();
            for (var props : all) {
                int n = states.number(entry.getKey(), props), turned = n;
                for (int i = 0; i < 4; i++) turned = states.turned(turned, 1);
                assertEquals(n, turned);
                assertEquals(states.turned(n, 3), states.turned(states.turned(n, 1), 2));
                for (int mirror = 4; mirror < 8; mirror++) assertEquals(n, states.turned(states.turned(n, mirror), mirror));
            }
        }
        for (int outer = 0; outer < 8; outer++) for (int inner = 0; inner < 8; inner++) {
            int stairs = states.number("oak_stairs", Map.of("facing", "east"));
            assertEquals(states.turned(states.turned(stairs, inner), outer), states.turned(stairs, DrawingPaint.joined(outer, inner)));
        }
    }

    @Test void randomStrokesNeverCrashOrPassALimit() {
        var random = new Random(7);
        var words = ("stone oak_stairs[facing=east] oak_door lantern red_bed gable x z o2 hip shed north oak_slab oak_log walls cone part a b end put "
                + "repeat mirror mix stone,bricks checker spiral stairs_up sphere r90 mx -3 0 1 2 5 9 90 255 [ ] * air").split(" ");
        for (int n = 0; n < 4000; n++) {
            var strokes = new ArrayList<String>();
            for (int i = 4 + random.nextInt(12); i > 0; i--) {
                var stroke = new ArrayList<String>();
                boolean loose = random.nextInt(3) == 0;
                for (int k = loose ? 1 + random.nextInt(12) : 1 + random.nextInt(2); k > 0; k--) stroke.add(words[random.nextInt(words.length)]);
                for (int k = 0; !loose && k < 6; k++) stroke.add(String.valueOf(random.nextInt(16) - 2));
                strokes.add(String.join(" ", stroke));
            }
            var limits = random.nextBoolean() ? AstraDrawing.STUDIO : AstraDrawing.HOUSE;
            var r = AstraDrawing.review(new Protocol.Drawing(7 + random.nextInt(9), 7 + random.nextInt(9), strokes),
                    new AstraDrawing.Options(limits, null));
            assertEquals(r.width() * r.depth() * r.height(), r.cells().length);
            assertTrue(r.height() <= limits.height() && r.issues().size() <= 8 && r.notes().size() <= 48 && r.advice().size() <= 8);
        }
    }

    @Test void aFullStudioPlotIsReviewedWellUnderTwoSeconds() {
        var strokes = List.of("hollow stone_bricks 0 0 0 127 95 127", "floor oak_planks 1 8 1 126 8 126", "repeat 9 0 8 0", "oak_door 60 1 0 60 1 0",
                "part tower", "tube mix stone*3,andesite 0 0 0 20 80 20", "cylinder oak_planks 0 7 0 20 7 20", "repeat 8 0 8 0", "end", "put tower 5 1 5",
                "put tower 100 1 5 r90", "put tower 5 1 100 r180", "put tower 100 1 100 mx", "torch 40 1 40 40 1 40", "repeat 6 8 0 0", "repeat 6 0 0 8",
                "repeat 10 0 8 0", "mirror x", "mirror z");
        // Processor time of this thread, so that a busy machine does not count.
        var threads = ManagementFactory.getThreadMXBean();
        long from = threads.getCurrentThreadCpuTime();
        var r = AstraDrawing.review(new Protocol.Drawing(128, 128, strokes), new AstraDrawing.Options(AstraDrawing.STUDIO, null));
        long ms = (threads.getCurrentThreadCpuTime() - from) / 1_000_000;
        assertEquals(List.of(), r.issues());
        assertTrue(r.blocks() > 200_000 && r.blocks() <= 262_144, String.valueOf(r.blocks()));
        System.out.println("full studio plot: " + r.blocks() + " blocks in " + ms + " ms");
        assertTrue(ms < 2000, ms + " ms");
    }
}
