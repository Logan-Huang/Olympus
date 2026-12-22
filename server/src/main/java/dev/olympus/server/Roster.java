package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

record Roster(List<Agent> members) {
    // Slot keys are permanent. Existing player data, roles and controller grants use their UUIDs.
    static final List<String> SLOTS = List.of("Atlas", "Athena", "Apollo", "Hephaestus",
            "Hades", "Demeter", "Artemis", "Ares", "Hermes", "Poseidon",
            "Iris", "Daedalus", "Persephone", "Orion", "Hestia",
            "bot16", "bot17", "bot18", "bot19", "bot20", "bot21", "bot22", "bot23", "bot24", "bot25");

    private static String defaultName(String slot) {
        return "bot" + (SLOTS.indexOf(slot) + 1);
    }

    static boolean known(java.util.UUID id) {
        return SLOTS.stream().anyMatch(slot -> new Agent(slot, slot).id().equals(id));
    }

    static Roster read(Path file) throws IOException {
        var names = new Properties();
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                names.load(reader);
            }
        }
        if (!SLOTS.containsAll(names.stringPropertyNames())) {
            throw new IllegalArgumentException("Unknown slot in " + file);
        }
        var seen = new HashSet<String>();
        var agents = SLOTS.stream().map(slot -> {
            var alias = names.getProperty(slot, defaultName(slot));
            if (!seen.add(alias.toLowerCase(Locale.ROOT)) || SLOTS.stream().anyMatch(other ->
                    !slot.equals(other) && other.equalsIgnoreCase(alias) && !names.containsKey(other))) {
                throw new IllegalArgumentException("Duplicate Olympus alias for " + slot);
            }
            return new Agent(slot, alias);
        }).toList();
        return new Roster(agents);
    }

    Optional<Agent> find(String alias) {
        // Receipts and project orders saved before numbered aliases still name the original crew.
        return members.stream().filter(agent -> agent.alias().equalsIgnoreCase(alias)
                || agent.slot().equalsIgnoreCase(alias) && agent.alias().equals(defaultName(agent.slot()))).findFirst();
    }

    /** A single unambiguous letter correction is only a hint. It never selects a worker. */
    String unknown(String alias) {
        var close = members.stream().map(Agent::alias).filter(name -> {
            if (name.length() != alias.length()) return false;
            int changes = 0;
            for (int i = 0; i < name.length(); ++i)
                if (Character.toLowerCase(name.charAt(i)) != Character.toLowerCase(alias.charAt(i))) changes++;
            return changes == 1;
        }).toList();
        return close.size() == 1 ? "Did you mean @" + close.getFirst() + "? Try that name."
                : "Unknown crew member. Check the name in Olympus.";
    }
}
