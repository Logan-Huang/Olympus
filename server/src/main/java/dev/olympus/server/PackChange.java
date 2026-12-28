package dev.olympus.server;

import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** What a step has taken out of a pack and what it has put in. Pure, unit tested. */
record PackChange(Map<String, Integer> took, Map<String, Integer> got) {
    static PackChange of(Map<String, Integer> before, Map<String, Integer> after) {
        Map<String, Integer> took = new TreeMap<>(), got = new TreeMap<>();
        before.forEach((item, count) -> { if (after.getOrDefault(item, 0) < count) took.put(item, count - after.getOrDefault(item, 0)); });
        after.forEach((item, count) -> { if (before.getOrDefault(item, 0) < count) got.put(item, count - before.getOrDefault(item, 0)); });
        return new PackChange(took, got);
    }

    /** This one, if it has made something out of blocks that the house still takes as they are. */
    Optional<PackChange> out(Map<String, Integer> due) {
        return got.isEmpty() || took.keySet().stream().noneMatch(item -> due.getOrDefault(item, 0) > 0) ? Optional.empty() : Optional.of(this);
    }
}
