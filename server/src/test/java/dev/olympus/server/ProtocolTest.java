package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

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

    @Test
    void framesAreStrictlyBounded() throws IOException {
        var reader = new ControllerLink.Frames(new ByteArrayInputStream(
                ("héllo\n" + "a".repeat(32768) + "\n" + "a".repeat(32769) + "\n").getBytes(StandardCharsets.UTF_8)));
        assertEquals("héllo", reader.read());
        assertEquals(32768, reader.read().length());
        assertThrows(IOException.class, reader::read);
        var invalid = new ControllerLink.Frames(new ByteArrayInputStream(new byte[]{(byte) 0xff, 10}));
        assertThrows(IOException.class, invalid::read);
    }
}
