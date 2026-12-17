package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ConsultationTest {
    @Test void aDialogueResponseHasNoPhysicalAuthority() {
        assertTrue(Protocol.allowed(new Protocol.Speech("Hello"), false, true));
        assertTrue(Protocol.allowed(new Protocol.Wait(), false, true));
        assertFalse(Protocol.allowed(new Protocol.Logs(1), false, true));
        assertFalse(Protocol.allowed(new Protocol.Placement("dirt", 1, 2, 3), false, true));
    }

    @Test void aBackgroundEventCanOnlyRequestSmallLocalSupplyTasks() {
        assertTrue(Protocol.allowed(new Protocol.Logs(3), true, false));
        assertFalse(Protocol.allowed(new Protocol.Logs(4), true, false));
        assertTrue(Protocol.allowed(new Protocol.CraftItem("planks", 2), true, false));
        assertFalse(Protocol.allowed(new Protocol.CraftItem("planks", 3), true, false));
        assertFalse(Protocol.allowed(new Protocol.CraftItem("furnace", 1), true, false));
        assertFalse(Protocol.allowed(new Protocol.FollowPlayer("Alex"), true, false));
        assertFalse(Protocol.allowed(new Protocol.Speech("Hello"), true, false));
    }
}
