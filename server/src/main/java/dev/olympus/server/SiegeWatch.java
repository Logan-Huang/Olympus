package dev.olympus.server;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** The look round for monsters at damaged buildings: one a second for all of them together, however many are damaged. */
final class SiegeWatch {
    /** Every one of them costs a ray from each resident nearby. */
    static final int MOST = 16, EVERY = 20;
    private int next;

    boolean due(int now) {
        if (now < next) return false;
        next = now + EVERY;
        return true;
    }

    /** Those of the nearest few that somebody sees. */
    static <M> List<M> seen(Collection<M> monsters, ToDoubleFunction<M> distance, Predicate<M> visible) {
        return monsters.stream().sorted(Comparator.comparingDouble(distance)).limit(MOST).filter(visible).toList();
    }
}
