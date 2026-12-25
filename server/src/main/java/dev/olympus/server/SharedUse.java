package dev.olympus.server;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Who is at a crafting table or on the way to it. Everybody has a grid of their own there, so any number may use one at the same time.
 * Only whoever wants to take it down needs it alone. Pure.
 * @param <K> place, @param <T> task, by identity
 */
final class SharedUse<K, T> {
    private final Map<K, Set<T>> at = new HashMap<>();

    void join(K place, T task) { at.computeIfAbsent(place, k -> Collections.newSetFromMap(new IdentityHashMap<>())).add(task); }

    /** Somebody besides {@code task} is there. */
    boolean others(K place, T task) {
        var tasks = at.get(place);
        return tasks != null && (tasks.size() > 1 || !tasks.contains(task));
    }

    void leave(T task) {
        if (at.isEmpty()) return;
        at.values().removeIf(tasks -> tasks.remove(task) && tasks.isEmpty());
    }
}
