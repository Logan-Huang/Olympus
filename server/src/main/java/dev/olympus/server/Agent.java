package dev.olympus.server;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

record Agent(String slot, String alias) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,13}");
    /** One for each slot of the crew. Everybody asks for them many times in a tick, and each is a sum over the name. */
    private static final Map<String, UUID> IDS = new ConcurrentHashMap<>();

    Agent {
        if (!NAME.matcher(alias).matches()) {
            throw new IllegalArgumentException("Invalid Olympus alias for " + slot);
        }
    }

    // The period is outside the authenticated Java username alphabet.
    String profileName() {
        return "AI." + alias;
    }

    UUID id() { return IDS.computeIfAbsent(slot, Agent::id); }

    private static UUID id(String slot) {
        String key = "olympus:agent:v1:" + slot.toLowerCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
