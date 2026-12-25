package dev.olympus.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Allocate the new shift and any backfills before touching a task or consuming a preview. */
record CrewOrder<T>(List<T> crew, Map<T,T> replacements, Set<T> release) {
    static final int MIN = 3;

    /**
     * Who may be sent back to a site without an order. Somebody in manual mode waits for the player's own one, also when
     * that leaves a crew short: then the site waits as well.
     */
    static <T> List<T> volunteers(List<T> here, Predicate<T> independent) {
        var free = here.stream().filter(independent).toList();
        if (free.size() < MIN && free.size() < here.size())
            throw new IllegalStateException("It takes three builders, and " + (here.size() - free.size()) + " of those here are in manual mode");
        return free;
    }

    /** Compare open work per hand without attracting an entire crew to a narrow tower. */
    static double volunteerDemand(int width, int depth, int remaining, int hands) {
        return Math.min(width * depth, remaining) / (hands + 1.0);
    }

    static <T> CrewOrder<T> plan(List<T> selected, List<T> ranked, List<List<T>> shifts) {
        var crew = new LinkedHashSet<>(selected);
        if (crew.isEmpty() || crew.size() != selected.size())
            throw new IllegalArgumentException("Choose distinct builders");
        if (!ranked.containsAll(crew)) throw new IllegalStateException("A selected builder is offline or stopped");
        var free = new ArrayList<>(ranked);
        free.removeAll(crew);
        for (var shift : shifts) free.removeAll(shift);
        var release = new LinkedHashSet<T>();
        var replace = new LinkedHashMap<T,T>();
        var spare = new ArrayList<T>();
        var needed = new ArrayList<T>();
        for (var shift : shifts) {
            var staying = new ArrayList<>(shift);
            staying.removeAll(crew);
            // Only release extra hands. A three-person core stays on every earlier site.
            int extras = Math.max(0, shift.size() - MIN);
            for (var a : shift) if (crew.contains(a)) {
                if (extras-- > 0) release.add(a);
                else needed.add(a);
            }
            if (staying.size() > MIN) spare.addAll(staying.subList(MIN, staying.size()));
        }
        int missing = Math.max(0, MIN - crew.size()) + needed.size();
        if (missing > free.size() + spare.size())
            throw new IllegalStateException("Need " + (missing - free.size() - spare.size())
                    + " more online builders to keep three on each project");
        while (free.size() < missing) {
            T a = spare.removeFirst();
            release.add(a);
            free.add(a);
        }
        for (var a : needed) replace.put(a, free.removeFirst());
        while (crew.size() < MIN) crew.add(free.removeFirst());
        return new CrewOrder<>(List.copyOf(crew), Map.copyOf(replace), Set.copyOf(release));
    }
}
