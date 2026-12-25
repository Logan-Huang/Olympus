package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * What a crew has looked for in vain, so that the next one looks elsewhere. A long wait is only for a look that has another
 * way beside it: a bare spot sends the next one to reported wood, no stone under the soil sends it to a mine far out. Without another
 * way the wait is short, because nobody may stand idle over it. Pure, unit tested.
 */
final class EmptyTrips {
    static final int FIRST = 600, LONGEST = 4800;
    /** Without another way. */
    static final int BRIEF = 200, LIMIT = 600;
    /** Scouts for one item leave in another direction each time. Only a whole round without any says something. */
    static final int ROUND = 4;
    private record Miss(int times, int until) {}
    private final Map<String, Miss> missed = new HashMap<>();

    /** Several who set out together and all find nothing count once. */
    void empty(String what, int now, boolean known) {
        var last = missed.get(what);
        if (last != null && now < last.until) return;
        int times = known || last == null ? 1 : last.times + 1;
        missed.put(what, new Miss(times, now + Math.min(LONGEST, FIRST << Math.min(times - 1, 3))));
    }

    /** There is no other way than to try again. The first few cost no wait at all when each of them goes somewhere else. */
    void again(String what, int now, int free) {
        var last = missed.get(what);
        if (last != null && now < last.until) return;
        int times = last == null ? 1 : last.times + 1;
        missed.put(what, new Miss(times, times < free ? now : now + Math.min(LIMIT, BRIEF << Math.min(times - free, 2))));
    }

    void found(String what) { missed.remove(what); }

    /** Ticks until it is worth another look. */
    int wait(String what, int now) {
        var last = missed.get(what);
        return last == null ? 0 : Math.max(0, last.until - now);
    }

    /** A look around or a shaft says something about the sixteen blocks where it began, not about the rest of the land. */
    static String near(String what, BlockPos at) { return what + " near " + (at.getX() >> 4) + "," + (at.getZ() >> 4); }

    static String goal(Skill step, BlockPos at) {
        return step instanceof Gather || step instanceof Procure ? near(goal(step), at) : goal(step);
    }

    /** What a step looks for, or null when it does not set out for anything. */
    static String goal(Skill step) {
        return switch (step) {
            case null -> null;
            case RockFaces rock -> rock.slate() ? "deepslate in sight" : "stone in sight";
            case StoneTrip stone -> "stone";
            case Procure dig -> "a shaft for " + dig.wants().getFirst().item();
            case Gather tree -> tree.local() ? "a tree in sight" : "a tree";
            case MaterialTrip trip -> trip.item();
            default -> null;
        };
    }
}
