package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class AgentTest {
    /** Worlds are saved with these ids. Whoever gets another one has lost its pack. */
    @Test void theIdComesFromTheSlotAndStaysTheSame() {
        var id = UUID.nameUUIDFromBytes("olympus:agent:v1:hermes".getBytes(StandardCharsets.UTF_8));
        assertEquals(id, new Agent("Hermes", "Hermes").id());
        assertEquals(id, new Agent("Hermes", "Renamed").id());
        assertEquals(id, new Agent("hermes", "Hermes").id());
        assertNotEquals(id, new Agent("Athena", "Hermes").id());
    }

    @Test void aNameOutsideTheRulesIsRefused() {
        for (var name : new String[]{"", "with space", "fourteen_chars", "a.b"}) assertThrows(IllegalArgumentException.class, () -> new Agent("Hermes", name));
    }
}
