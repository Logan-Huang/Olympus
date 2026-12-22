package dev.olympus.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which animal, if any, a hungry hunter may take. The server-side caller fills each
 * candidate from what the player can see and from the shared protection checks.
 * Nothing here reads the world.
 */
final class HuntEthics {
    private HuntEthics() {}

    /** Visible wild adults of a species that must survive the hunt. */
    static final int BREEDING_PAIR = 2;
    static final int MAX_KILLS = 2;
    static final int ENOUGH_RAW = 3;

    /**
     * One animal in plain sight. {@code wild} is false for anything named, leashed, kept, ridden,
     * protected, claimed, in a yard, near a finished house or behind a visible fence: those are never
     * targets and never count as wild breeding stock. {@code eligible} adds the hunt's transient checks
     * (age, love mode, water, reach), so an eligible animal is always wild.
     */
    record Candidate(String species, boolean adult, boolean wild, boolean eligible, double distance) {}

    /** Prefer the most food per kill. Chickens can carry Hunger raw; rabbits are quick and small. */
    static int value(String species) {
        return switch (species) {
            case "cow", "pig" -> 3;
            case "sheep" -> 2;
            case "rabbit", "chicken" -> 1;
            default -> 0;
        };
    }

    /** Never take one of the last two wild adults of a species in sight. */
    static boolean spare(int wildAdults) {
        return wildAdults <= BREEDING_PAIR;
    }

    static Map<String, Integer> herds(List<Candidate> seen) {
        var counts = new HashMap<String, Integer>();
        for (var c : seen) if (c.wild() && c.adult()) counts.merge(c.species(), 1, Integer::sum);
        return counts;
    }

    private static boolean usable(Candidate c, double leash) {
        return value(c.species()) > 0 && c.adult() && c.wild() && c.eligible() && c.distance() <= leash;
    }

    /** Index of the animal to hunt, or −1. Distances beyond the leash are never chosen. */
    static int choose(List<Candidate> seen, double leash) {
        return choose(seen, leash, false);
    }

    /** Prefer a herd with surplus adults. When actually hungry and empty-handed,
     * allow one isolated wild adult as a fallback. Keep visible pairs together. */
    static int choose(List<Candidate> seen, double leash, boolean needMeal) {
        var counts = herds(seen);
        int best = -1, lone = -1;
        double score = Double.POSITIVE_INFINITY, loneScore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < seen.size(); i++) {
            var c = seen.get(i);
            if (!usable(c, leash)) continue;
            double cost = c.distance() - value(c.species()) * 8;
            int count = counts.getOrDefault(c.species(), 0);
            if (spare(count)) {
                if (needMeal && count == 1 && cost < loneScore) {
                    loneScore = cost;
                    lone = i;
                }
                continue;
            }
            if (cost < score) {
                score = cost;
                best = i;
            }
        }
        return best < 0 ? lone : best;
    }

    /** A species passed over only because it is down to a breeding pair, or null. */
    static String spared(List<Candidate> seen, double leash) {
        var counts = herds(seen);
        for (var c : seen)
            if (usable(c, leash) && spare(counts.getOrDefault(c.species(), 0))) return c.species();
        return null;
    }

    /** Hunt again only while the bag is light. Never take more than two animals on one trip. */
    static boolean another(int kills, int raw) {
        return kills < MAX_KILLS && raw < ENOUGH_RAW;
    }

    /**
     * Leave on a long hunt in daylight when hungry. After dark go only when hunger is critical and
     * the hunter is armed. Combat permission and some health in reserve are always required.
     */
    static boolean permit(boolean day, int food, float health, boolean armed, boolean combat) {
        if (!combat || health <= 6 || food >= 18) return false;
        if (day) return MealPolicy.low(food, health);
        return armed && food <= 6 && health >= 10;
    }

    /**
     * Too hurt to work and nothing to eat. No wound heals below 18 food, so waiting changes nothing
     * once nobody has come: walk out in daylight and find an animal. The worst wounds wait longer for help.
     */
    static boolean rescue(boolean day, int food, float health, boolean combat, int waited) {
        return combat && day && food < 18 && waited >= (health >= 4 ? 300 : 1200);
    }
}
