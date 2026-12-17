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
