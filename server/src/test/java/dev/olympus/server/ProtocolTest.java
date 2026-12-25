package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProtocolTest {
    private static final String TOKEN = "a".repeat(64);
    private static final String NONCE = "b".repeat(64);
    private static final String PROPOSAL = """
            {"type":"proposal","proposal":{"requestId":"00000000-0000-4000-8000-000000000001",
            "worldId":"00000000-0000-4000-8000-000000000002","agentId":"030a57f3-e588-329f-b735-798aacfb8ff1",
            "source":"deterministic","action":%s}}
            """;

    @Test void fileRepliesAreBoundedAndAstraOnly() throws IOException {
        var file = "H4sI" + "A".repeat(25000);
        String frame = PROPOSAL.formatted("""
                {"type":"schematic","width":97,"depth":97,"file":"%s"}""".formatted(file));
        assertThrows(IOException.class, () -> Protocol.decode(frame));
        String allowed = frame.replace("deterministic","chatgpt");
        var drawing = (Protocol.Drawing) ((Protocol.Proposal)Protocol.decode(allowed)).action();
        assertEquals(file,drawing.file());
        assertThrows(IOException.class, () -> Protocol.decode(allowed.replace(file,"H4sI" + "A".repeat(30000))));
        assertThrows(IOException.class, () -> Protocol.decode(allowed.replace(file,"file://sunspire.schem")));
    }

    @Test void drawingFailuresAreClosedCodesOnFallbackWaitOnly() throws IOException {
        var frame = PROPOSAL.formatted("{\"type\":\"wait\"}")
                .replace("\"deterministic\"", "\"fallback\",\"drawingIssue\":\"ENTRY\"");
        var reply = (Protocol.Proposal) Protocol.decode(frame);
        assertEquals(Protocol.DrawingIssue.ENTRY, reply.drawingIssue());
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("ENTRY", "untrusted text")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("fallback", "chatgpt")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"wait\"", "\"collect_logs\",\"count\":1")));
    }

    @Test void studioAcceptsOnlyBoundedSettingsForASingleProjectPreview() throws IOException {
        String frame = PROPOSAL.formatted("""
                {"type":"design","style":"tidewest","width":15,"depth":9,"wood":"spruce","turns":0,
                "studio":{"facade":"clock","skyline":"grand","garden":"rose"}}""");
        var design = (Protocol.Design) ((Protocol.Proposal)Protocol.decode(frame)).action();
        assertEquals("grand", design.studio().skyline());
        for (var invalid : java.util.List.of(frame.replace("tidewest","lodge"),frame.replace("rose","unknown"),
                frame.replace("15,", "65,"),frame.replace("\"studio\"", "\"plot\":1,\"studio\""),
                frame.replace("\"garden\"", "\"x\":1,\"garden\"")))
            assertThrows(IOException.class, () -> Protocol.decode(invalid));
        String custom=frame.replace("15,","19,").replace("\"depth\":9","\"depth\":34");
        var hall=(Protocol.Design)((Protocol.Proposal)Protocol.decode(custom)).action();
        assertEquals(19,hall.width());
        assertEquals(34,hall.depth());
        assertThrows(IOException.class,()->Protocol.decode(custom.replace("\"turns\":0","\"turns\":-1")));
    }

    @Test void technicalBuildCarriesOnlyAClosedCanonicalCode() throws IOException {
        String frame = PROPOSAL.formatted("{\"type\":\"technical\",\"build\":\"spawner_xp/skeleton/south/11/latest\"}");
        var build = (Protocol.Technical) ((Protocol.Proposal) Protocol.decode(frame)).action();
        assertEquals("spawner_xp/skeleton/south/11/latest", build.build());
        // Like a preview, it never runs as a direct or automatic order.
        assertFalse(Protocol.allowed(build, false, false));
        assertFalse(Protocol.allowed(build, true, false));
        for (var invalid : java.util.List.of(frame.replace("skeleton", "spider"), frame.replace("/11/", "/12/"),
                frame.replace("latest", "nearest"), frame.replace("south", "SOUTH"),
                frame.replace("latest", "latest;stop"), frame.replace("\"build\"", "\"x\":1,\"build\""),
                frame.replace("spawner_xp/skeleton/south/11/latest", "creeper_farm/07/2/24/south"),
                frame.replace("spawner_xp/skeleton/south/11/latest", "")))
            assertThrows(IOException.class, () -> Protocol.decode(invalid), invalid);
        var farm = (Protocol.Technical) ((Protocol.Proposal) Protocol.decode(
                frame.replace("spawner_xp/skeleton/south/11/latest", "creeper_farm/7/2/24/south"))).action();
        assertEquals("creeper_farm/7/2/24/south", farm.build());
        assertThrows(IllegalArgumentException.class, () -> new Protocol.Technical("cane_farm/9/east"));
    }

    @Test void studioDraftMayCarryOnlyAClosedCanonicalConcept() throws IOException {
        String code = "castle/courtyard/flat/cone/3/4/slit/ornate/battlements+gatehouse+banners";
        String frame = PROPOSAL.formatted("""
                {"type":"design","style":"hearth","width":13,"depth":20,"wood":"spruce","turns":0,
                "studio":{"facade":"timber","skyline":"grand","garden":"meadow"},
                "finish":{"panel":"stone_bricks","tile":"mixed"},"concept":"%s"}""".formatted(code));
        var design = (Protocol.Design) ((Protocol.Proposal) Protocol.decode(frame)).action();
        assertEquals(code, design.concept());
        assertFalse(Protocol.allowed(design, false, false));
        var bare = (Protocol.Design) ((Protocol.Proposal) Protocol.decode(frame.replace(
                ",\n\"finish\":{\"panel\":\"stone_bricks\",\"tile\":\"mixed\"}", ""))).action();
        assertEquals(code, bare.concept());
        assertNull(bare.finish());
        for (var bad : java.util.List.of(code.replace("castle", "palace"), code.replace("/3/", "/5/"),
                code.replace("/4/", "/7/"), code.replace("banners", "banners+banners"), code.replace("banners", "moat"),
                code.replace("banners", "banners+ivy+bay+porch"), code + "/x", code.toUpperCase(), "", "none",
                code.replace("/slit", ""), code + "\\u0000"))
            assertThrows(IOException.class, () -> Protocol.decode(frame.replace(code, bad)), bad);
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"" + code + "\"", "{\"archetype\":\"castle\"}")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"" + code + "\"", "3")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"studio\":{\"facade\":\"timber\",\"skyline\":\"grand\",\"garden\":\"meadow\"},", "")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"concept\"", "\"plot\":1,\"concept\"")));
        assertThrows(IOException.class, () -> Protocol.decode(frame.replace("\"concept\"", "\"extra\":1,\"concept\"")));
        assertThrows(IllegalArgumentException.class, () -> new Protocol.Design("medieval", 11, 7, "oak", 0, null, null, null, null, code));

        String receipt = Protocol.studioReceipt(design, true);
        assertEquals("Studio · hearth · 13 × 20 · spruce · timber · grand · meadow · stone_bricks · mixed · concept "
                + code + ". Draft only in Design studio.", receipt);
        assertThrows(IllegalArgumentException.class, () -> Protocol.studioReceipt(design, false));
        var plain = new Protocol.Design("hearth", 13, 20, "spruce", 0, null, null, design.studio(), null, null);
        assertEquals("Studio · hearth · 13 × 20 · spruce · timber · grand · meadow. Review the survival preview in Projects.",
                Protocol.studioReceipt(plain, false));
        var longest = new Protocol.Design("hearthwest", 64, 64, "dark_oak", 0, null, null,
                new Protocol.StudioDecor("timber", "country", "lavender"), null,
                "tower_house/courtyard/cross_gable/battlement/4/6/arched/trimmed/battlements+gatehouse+buttress+lanterns+dormers");
        assertTrue(Protocol.studioReceipt(longest, true).length() <= 320);
    }

    @Test void aSurveyVoteMayAddAPortal() throws IOException {
        String frame = PROPOSAL.formatted("""
                {"type":"design","style":"hearth","width":7,"depth":7,"wood":"oak","turns":0,"plot":1,"portal":true}""");
        assertEquals(true, ((Protocol.Design) ((Protocol.Proposal) Protocol.decode(frame)).action()).portal());
        assertEquals(false, ((Protocol.Design) ((Protocol.Proposal) Protocol.decode(frame.replace("true", "false"))).action()).portal());
        var finished = frame.replace("\"portal\"", "\"finish\":{\"panel\":\"mixed\",\"tile\":\"mixed\"},\"portal\"");
        assertNotNull(((Protocol.Design) ((Protocol.Proposal) Protocol.decode(finished)).action()).finish());
        assertNull(((Protocol.Design) ((Protocol.Proposal) Protocol.decode(frame.replace(",\"portal\":true", ""))).action()).portal());
        for (var bad : java.util.List.of(frame.replace("true", "1"), frame.replace("true", "\"true\""), frame.replace("\"plot\":1,", ""),
                frame.replace("\"plot\"", "\"roof\":\"cobblestone\",\"plot\""), frame.replace("\"turns\":0", "\"turns\":true")))
            assertThrows(IOException.class, () -> Protocol.decode(bad), bad);
        assertThrows(IllegalArgumentException.class, () -> new Protocol.Design("hearth", 7, 7, "oak", 0, null, null, null, null, null, true));
    }

    @Test void studioConceptMayNameAClosedInterior() throws IOException {
        String shell = "manor/l/hip/pyramid/2/0/tall/trimmed/porch+lanterns";
        String code = shell + "/modern/checker/lounge+dining+bar";
        String frame = PROPOSAL.formatted("""
                {"type":"design","style":"hearth","width":24,"depth":24,"wood":"oak","turns":0,
                "studio":{"facade":"timber","skyline":"grand","garden":"meadow"},"concept":"%s"}""".formatted(code));
        assertEquals(code, ((Protocol.Design) ((Protocol.Proposal) Protocol.decode(frame)).action()).concept());
        assertTrue(Protocol.concept(shell + "/royal/border/none"));
        assertTrue(Protocol.concept(shell));
        for (var bad : java.util.List.of(shell + "/modern", shell + "/modern/checker", shell + "/gold/checker/bar",
                shell + "/modern/marble/bar", shell + "/modern/checker/spa", shell + "/modern/checker/bar+bar",
                shell + "/modern/checker/bar+lounge+dining+library", shell + "/modern/checker/bar/x", shell + "/modern/checker/chimney"))
            assertThrows(IOException.class, () -> Protocol.decode(frame.replace(code, bad)), bad);
        // When the longest finish meets the longest concept, the receipt keeps the building and drops the interior.
        var shellOnly = "tower_house/courtyard/cross_gable/battlement/4/6/arched/trimmed/battlements+gatehouse+buttress+lanterns+dormers";
        var longest = new Protocol.Design("hearthwest", 64, 64, "dark_oak", 0, null, null,
                new Protocol.StudioDecor("timber", "country", "lavender"),
                new Protocol.Finish("cracked_polished_blackstone_bricks", "polished_blackstone_bricks"),
                shellOnly + "/coastal/stripes/workshop+library+kitchen");
        var receipt = Protocol.studioReceipt(longest, true);
        assertTrue(receipt.length() <= 320, receipt);
        assertTrue(receipt.endsWith(" · concept " + shellOnly + ". Draft only in Design studio."), receipt);
        var fits = new Protocol.Design("hearth", 24, 24, "oak", 0, null, null, new Protocol.StudioDecor("timber", "grand", "meadow"),
                null, code);
        assertTrue(Protocol.studioReceipt(fits, true).contains(" · concept " + code + ". "));
    }

    @Test
    void checksProofDirectionAndFreshness() throws IOException {
        String frame = """
                {"type":"ready","version":1,"proof":"%s"}
                """;
        String correct = frame.formatted(Protocol.proof(TOKEN, "node:" + NONCE));
        Protocol.authenticate(correct, TOKEN, NONCE);
        assertThrows(IOException.class, () -> Protocol.authenticate(correct, TOKEN, "c".repeat(64)));
        assertThrows(IOException.class, () -> Protocol.authenticate(correct, "c".repeat(64), NONCE));
        assertThrows(IOException.class, () -> Protocol.authenticate(
                frame.formatted(Protocol.proof(TOKEN, "java:" + NONCE)), TOKEN, NONCE));
    }

    @Test
    void designMayNameASurveyedPlotOrAStoneRoofOnly() throws IOException {
        String frame = """
                {"type":"design","style":"medieval","wood":"oak","width":11,"depth":7,"turns":0,%s}
                """;
        var roof = (Protocol.Proposal) Protocol.decode(PROPOSAL.formatted(frame.formatted("\"roof\":\"cobbled_deepslate\"")));
        assertEquals("cobbled_deepslate", ((Protocol.Design)roof.action()).roof());
        var plot = (Protocol.Proposal) Protocol.decode(PROPOSAL.formatted(frame.formatted("\"plot\":2")));
        assertEquals(2, ((Protocol.Design)plot.action()).plot());
        assertFalse(Protocol.allowed(plot.action(), true, false));
        for (var bad : java.util.List.of("\"plot\":4", "\"plot\":-1", "\"plot\":1,\"roof\":\"cobblestone\"",
                "\"plot\":\"1\"", "\"execute\":1", "\"plot\":1,\"plot\":1")) {
            assertThrows(IOException.class, () -> Protocol.decode(PROPOSAL.formatted(frame.formatted(bad))));
        }
    }

    @Test
    void decodesAllowedActions() throws IOException {
        var output = Protocol.decode(PROPOSAL.formatted("{\"type\":\"collect_logs\",\"count\":4}"));
        var proposal = assertInstanceOf(Protocol.Proposal.class, output);
        assertEquals(new Protocol.Logs(4), proposal.action());
        assertInstanceOf(Protocol.Pong.class, Protocol.decode("{\"type\":\"pong\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"type\":\"exec\",\"command\":\"anything\"}",
            "{\"type\":\"wait\",\"extra\":\"ignored\"}",
            "{\"type\":\"wait\",\"type\":\"wait\"}",
            "{\"type\":\"speak\",\"text\":\"／op Bob\"}",
            "{\"type\":\"speak\",\"text\":\"a§bb\"}",
            "{\"type\":\"follow\",\"player\":\"Bob /give\"}",
            "{\"type\":\"collect_logs\",\"count\":1.0}",
            "{\"type\":\"collect_logs\",\"count\":0}",
            "{\"type\":\"collect_logs\",\"count\":\"1\"}",
            "{\"type\":\"craft\",\"recipe\":\"planks\",\"times\":65}",
            "{\"type\":\"place\",\"item\":\"torch\",\"x\":0,\"y\":-65,\"z\":0}",
            "{\"type\":\"wait\",\"nested\":{}}", "null", "[]"
    })
    void rejectsUntrustedActions(String input) {
        assertThrows(IOException.class, () -> Protocol.decode(PROPOSAL.formatted(input)));
    }

    private static final String PLAN = """
            {"type":"masterplan","name":"Harrowgate","style":"Stone walls and steep roofs","width":64,"depth":96,"entrance":"gate",
            "palette":["stone_bricks","spruce_log","lantern"],"sections":[
            {"id":"gate","kind":"gate","x":20,"y":0,"z":88,"width":16,"depth":8,"height":14,"phase":3,"purpose":"The way in","connects":["keep"]},
            {"id":"keep","kind":"keep","x":10,"y":-2,"z":40,"width":48,"depth":48,"height":40,"phase":3,"purpose":"Hall, rooms and a tower","connects":[]}]}""";

    private static Protocol.Action design(String source, String action) throws IOException {
        return ((Protocol.Proposal) Protocol.decode(PROPOSAL.replace("deterministic", source).formatted(action))).action();
    }

    @Test
    void aMasterPlanIsClosedDataForTheOwnersDesktop() throws IOException {
        var plan = (MasterPlan) design("chatgpt", PLAN);
        assertEquals(List.of("gate", "keep"), plan.sections().stream().map(MasterPlan.Section::id).toList());
        assertEquals(-2, plan.sections().getLast().y());
        assertEquals(plan, design("chatgpt", plan.receipt().substring(6)));
        assertFalse(Protocol.allowed(plan, true, true));
        for (var source : List.of("ollama", "deterministic", "fallback", "api"))
            assertThrows(IOException.class, () -> design(source, PLAN));
        for (var bad : List.of(PLAN.replace("Harrowgate", "/op me"), PLAN.replace("The way in", "a §4 b"), PLAN.replace("The way in", "\\n"),
                PLAN.replace("\"gate\",\"kind\"", "\"../gate\",\"kind\""), PLAN.replace("\"kind\":\"keep\"", "\"kind\":\"command\""),
                PLAN.replace("\"entrance\":\"gate\"", "\"entrance\":\"attic\""), PLAN.replace("[\"keep\"]", "[\"attic\"]"),
                PLAN.replace("[\"keep\"]", "[\"keep\",\"keep\"]"), PLAN.replace("[\"keep\"]", "\"keep\""), PLAN.replace("[\"keep\"]", "[1]"),
                PLAN.replace("\"width\":48", "\"width\":49"), PLAN.replace("\"x\":10", "\"x\":17"), PLAN.replace("\"y\":-2", "\"y\":1.5"),
                PLAN.replace("\"depth\":96", "\"depth\":257"), PLAN.replace("\"phase\":3,\"purpose\":\"The", "\"phase\":8,\"purpose\":\"The"),
                PLAN.replace("\"stone_bricks\",\"spruce_log\",", ""), PLAN.replace("stone_bricks", "minecraft:stone"),
                PLAN.replace("\"id\":\"keep\"", "\"id\":\"gate\""), PLAN.replace("\"x\":10", "\"x\":10,\"dimension\":\"end\""),
                PLAN.replace("\"name\"", "\"execute\":[],\"name\""), PLAN.replace("{\"id\":\"gate\"", "[],{\"id\":\"gate\"")))
            assertThrows(IOException.class, () -> design("chatgpt", bad), bad);
    }

    @Test
    void theLargestDrawingPassesAndOneStrokeMoreDoesNot() throws IOException {
        var stroke = "\"stone_bricks 0 0 0 63 0 63\"";
        var frame = "{\"type\":\"drawing\",\"width\":128,\"depth\":3,\"strokes\":[%s]}";
        var full = (Protocol.Drawing) design("chatgpt", frame.formatted(String.join(",", java.util.Collections.nCopies(512, stroke))));
        assertEquals(512, full.strokes().size());
        assertTrue(full.receipt().length() < Protocol.DESIGN_CHARS);
        for (var bad : List.of(frame.formatted(String.join(",", java.util.Collections.nCopies(513, stroke))),
                frame.formatted(stroke).replace("128", "129"), frame.formatted(stroke).replace(":3,", ":2,"),
                frame.formatted("\"/give @a stone\""), frame.formatted("[" + stroke + "]"), frame.formatted("{}")))
            assertThrows(IOException.class, () -> design("chatgpt", bad));
    }

    @Test
    void aRefusalOnlyExplains() throws IOException {
        var frame = "{\"type\":\"refused\",\"code\":\"drawing\",\"tries\":3,\"detail\":\"Refused after 3 tries: Floating blocks at 3 9 4\"}";
        var refused = (Protocol.Refused) design("fallback", frame);
        assertEquals("Refused after 3 tries: Floating blocks at 3 9 4", refused.detail());
        assertFalse(Protocol.allowed(refused, true, true));
        assertThrows(IOException.class, () -> design("chatgpt", frame));
        for (var bad : List.of(frame.replace("\"drawing\"", "\"other\""), frame.replace(":3,", ":4,"), frame.replace("Floating", "§4Floating"),
                frame.replace("Floating", "a".repeat(240)), frame.replace("Refused after", "\\n"), frame.replace("\"tries\"", "\"x\":1,\"tries\"")))
            assertThrows(IOException.class, () -> design("fallback", bad), bad);
    }

    @Test
    void framesAreStrictlyBounded() throws IOException {
        var reader = new ControllerLink.Frames(new ByteArrayInputStream(
                ("héllo\n" + "a".repeat(Protocol.FRAME_BYTES) + "\n" + "a".repeat(Protocol.FRAME_BYTES + 1) + "\n").getBytes(StandardCharsets.UTF_8)));
        assertEquals("héllo", reader.read());
        assertEquals(98_304, reader.read().length());
        assertThrows(IOException.class, reader::read);
        var invalid = new ControllerLink.Frames(new ByteArrayInputStream(new byte[]{(byte) 0xff, 10}));
        assertThrows(IOException.class, invalid::read);
    }

    /** The longest order a player can write, beside an offer of the whole block table, and the first one that is too long. */
    @Test void aRequestTooLongForTheLinkIsRefusedBeforeItIsSent() {
        var skills = MaterialGates.skills(VanillaBook.RECIPES);
        var known = Set.copyOf(BlockFamilies.rows().keySet());
        var offer = MaterialAccess.of(new MaterialAccess.Facts(known, Map.of(), Set.of("iron_pickaxe"),
                MaterialGates.shut(known, true, true, item -> true)), skills).offer(true);
        var longest = Map.of("instruction", "\u6728".repeat(Protocol.REQUEST_CHARS), "offer", offer);
        assertEquals("architecture", ControllerLink.frame("architecture", longest).getAsJsonObject().get("type").getAsString());
        var empty = ControllerLink.frame("a", "").toString().length();
        assertNotNull(ControllerLink.frame("a", "x".repeat(Protocol.FRAME_BYTES - empty)));
        var refused = assertThrows(IllegalStateException.class,
                () -> ControllerLink.frame("a", "x".repeat(Protocol.FRAME_BYTES - empty + 1)));
        assertEquals("The request is too long. Shorten the brief", refused.getMessage());
    }
}
