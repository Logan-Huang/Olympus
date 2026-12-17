package dev.olympus.server;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

record Agent(String slot, String alias) {
    Agent {
        if (!alias.matches("[A-Za-z0-9_]{1,13}")) {
            throw new IllegalArgumentException("Invalid Olympus alias for " + slot);
        }
    }

    // The period is outside the authenticated Java username alphabet.
    String profileName() {
        return "AI." + alias;
    }

    UUID id() {
        String key = "olympus:agent:v1:" + slot.toLowerCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
