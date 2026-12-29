package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class InboxTest {
    private final UUID world = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();

    @Test void onlyStudioEnvelopesCanUseADesignerWithoutAPlayer() {
        String draft = "Studio draft Custom 13x20 · Build a gorgeous house · Concept";
        assertTrue(new Inbox.Message(id, "design", draft).studioDraft());
        var preview = new Inbox.Message(id, "design", "Studio Manor · A twin crest");
        assertTrue(preview.studio());
        assertFalse(preview.studioDraft());
        assertFalse(new Inbox.Message(id, "talk", draft).studio());
        for (String other : new String[]{"Studio draft Manor", "Studio mine · build", "design a farm", "Studio draft Manor · "})
            assertFalse(new Inbox.Message(id, "design", other).studio());
    }

    private String encode(String text) {
        return id + " " + world + " talk " + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test void roundTripAndRejectWrongWorld() {
        String text = "How’s the ridge looking? 🌲";
        var parsed = Inbox.decode(encode(text), world);
        assertEquals(text, parsed.body());
        assertEquals(id, parsed.nonce());
        assertThrows(IllegalArgumentException.class, () -> Inbox.decode(encode(text), UUID.randomUUID()));
    }

    @Test void malformedOrExecutableInputsStayOut() {
        for (String body : new String[]{"", "   ", "/gamemode creative", "／op self", "hi\nstop", "x".repeat(513),
                "abc\u202e123", "§cAdmin"}) {
            assertThrows(IllegalArgumentException.class, () -> Inbox.decode(encode(body), world));
        }
        for (String bad : new String[]{"not a command", encode("abc") + "x x", encode("hello") + "=",
                id + " " + world + " talk _w", encode("x").replace("talk", "execute")}) {
            assertThrows(IllegalArgumentException.class, () -> Inbox.decode(bad, world));
        }
    }

    @Test void aStudioDesignCarriesItsPlanAndMapWhereAChatMessageMayNot() {
        for (String head : new String[]{"Studio draft Custom 128x40 · ", "Studio master plan 256x96 · "}) {
            String full = head + "ü".repeat(8000 - head.length());
            var message = Inbox.decode(encode(full).replace(" talk ", " design "), world);
            assertEquals(full, message.body());
            assertTrue(message.studioDraft());
            assertThrows(IllegalArgumentException.class, () -> Inbox.decode(encode(full + "x").replace(" talk ", " design "), world));
            assertThrows(IllegalArgumentException.class, () -> Inbox.decode(encode(full), world));
        }
        String wide = "Studio draft Custom 48x48 · " + "\u20ac".repeat(7972);
        assertEquals(wide, Inbox.decode(encode(wide).replace(" talk ", " design "), world).body());
        for (String other : new String[]{"design a farm " + "x".repeat(600), "Studio draft Custom 48x48 · /x\n", "Studio draft Custom 48x48 · §c"})
            assertThrows(IllegalArgumentException.class, () -> Inbox.decode(encode(other).replace(" talk ", " design "), world));
        for (String other : new String[]{"Studio master plan 8x96 · x", "Studio master plan 96x96", "Studio master plan 1000x96 · x", "Studio draft Custom 1000x9 · x"})
            assertFalse(new Inbox.Message(id, "design", other).studioDraft());
    }

    @Test void theReplyFileKeepsWholeDesignsWithinItsWindow(@TempDir Path dir) {
        try (var inbox = new Inbox(world, dir.resolve("replies.json"))) {
            for (int i = 0; i < 12; i++) inbox.publish(UUID.randomUUID(), new Agent("Atlas", "Atlas"), "design", "succeeded",
                    "Astra " + i + " " + "a".repeat(Protocol.DESIGN_CHARS - 10), "chatgpt", 239_000);
            var kept = inbox.frame().replies();
            assertTrue(kept.size() == 8 && kept.getLast().text().startsWith("Astra 11 ") && kept.getLast().elapsedMs() == 239_000);
            inbox.publish(UUID.randomUUID(), new Agent("Atlas", "Atlas"), "design", "succeeded",
                    "Astra {}", "chatgpt", 898_000);
            assertEquals(898_000, inbox.frame().replies().getLast().elapsedMs());
            assertTrue(AstraHouse.DRAWING_TIMEOUT_NS > 900_000_000_000L);
        }
    }

    @Test void privateInboxRejectsDuplicatesAndClearsOnClose(@TempDir Path dir) throws IOException {
        var path = dir.resolve("replies.json");
        var agent = new Agent("Atlas", "Atlas");
        try (var inbox = new Inbox(world, path)) {
            var message = Inbox.decode(encode("Sensitive message"), world);
            inbox.reserve(message, agent);
            assertThrows(IllegalArgumentException.class, () -> inbox.reserve(message, agent));
            inbox.publish(id, agent, "talk", "succeeded", "Private answer", "ollama", 35);
        }
        assertTrue(Files.readString(path).contains("\"replies\":[]"));
        assertFalse(Files.readString(path).contains("Private answer"));
    }

    @Test void modelBlueprintCannotBeIssuedAsGameplay() throws IOException {
        String json = """
                {"type":"proposal","proposal":{"requestId":"%s","worldId":"%s","agentId":"%s",
                "source":"ollama","action":{"type":"design","style":"medieval","width":7,
                "depth":6,"wood":"oak","turns":-1}}}
                """.formatted(id, world, UUID.randomUUID());
        var action = ((Protocol.Proposal) Protocol.decode(json)).action();
        assertInstanceOf(Protocol.Design.class, action);
        assertFalse(Protocol.allowed(action, false, false));
        assertFalse(Protocol.allowed(action, false, true));
        assertFalse(Protocol.allowed(action, true, false));
        assertThrows(IOException.class, () -> Protocol.decode(json.replace("medieval", "give")));
        assertThrows(IOException.class, () -> Protocol.decode(json.replace("\"width\":7", "\"width\":6")));
        assertThrows(IOException.class, () -> Protocol.decode(json.replace("\"turns\":-1", "\"turns\":1,\"op\":true")));
    }
}
