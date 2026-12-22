package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class RosterTest {
    @TempDir Path directory;

    @Test void defaultIdentitiesAreDistinctAndReserved() throws IOException {
        var roster = Roster.read(directory.resolve("missing"));
        assertEquals(25, roster.members().size());
        for (int i = 1; i <= 25; i++) {
            var bot = roster.find("bot" + i).orElseThrow();
            assertEquals("AI.bot" + i, bot.profileName());
            assertEquals(bot.id(), roster.find(bot.slot()).orElseThrow().id());
        }
        assertEquals(roster.find("Atlas"), roster.find("bot1"));
        assertEquals(roster.find("Hestia"), roster.find("bot15"));
        assertEquals(25, roster.members().stream().map(Agent::id).distinct().count());
        for (var agent : roster.members()) {
            assertTrue(agent.profileName().matches("AI\\.[A-Za-z0-9_]{1,13}"));
            assertTrue(Roster.known(agent.id()));
            assertFalse(agent.profileName().matches("[A-Za-z0-9_]{3,16}"));
        }
        assertTrue(roster.find("Someone").isEmpty());
        assertEquals(UUID.fromString("030a57f3-e588-329f-b735-798aacfb8ff1"),
                roster.find("aTLAS").orElseThrow().id());
    }

    @Test void aliasCanChangeWithoutLosingPlayerData() throws IOException {
        var file = directory.resolve("olympus.properties");
        var original = Roster.read(file).find("Atlas").orElseThrow();
        Files.writeString(file, "Atlas=Pioneer_1");
        var updated = Roster.read(file);
        assertTrue(updated.find("Atlas").isEmpty());
        var renamed = updated.find("pioneer_1").orElseThrow();
        assertEquals(original.id(), renamed.id());
        assertEquals("AI.Pioneer_1", renamed.profileName());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Atlas=aThEnA", "Atlas=Bot25", "bot16=bot2", "Atlas=", "Atlas=12345678901234", "Atlas=/op",
            "Atlas=AI.Ares", "Atlas=two words", "Zeus=NewSlot"})
    void invalidConfigurationFailsClosed(String config) throws IOException {
        var file = Files.writeString(directory.resolve("olympus.properties"), config);
        assertThrows(IllegalArgumentException.class, () -> Roster.read(file));
    }
}
