package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What a pillar is laid of when the pack has not enough earth for it: what there is of that, and wood for the rest. At the end of a
 * cottage two builders looked for earth for 1,080 and 1,600 ticks, with eight and five logs in their packs and the house waiting for
 * nothing but them. One log is four planks to step on, and then the other logs are still in the pack up there. Pure.
 */
final class ClimbSteps {
    private ClimbSteps() {}

    /** Kinds of wood in one pack that are looked at, and kinds of logs to cut. */
    private static final int KINDS = 4, CUTS = 2, BOARDS = 4;

    /** The steps from the foot up, or the planks to cut first when there are none yet. */
    record Climb(List<String> steps, String planks, int cut) {
        static Climb on(List<String> steps) { return new Climb(List.copyOf(steps), null, 0); }
        boolean ready() { return planks == null; }
    }

    /**
     * Earth and rock, then planks, then planks out of a log or two, and whole logs only when the house takes those as they are. Null
     * when the pack does not have so many. Asks at most nine times.
     * @param ground earth and rock that this pack has to spare, @param wood logs and planks in the pack
     * @param sawn the planks that each kind of log gives
     * @param lends whether the house can do without these until the pillar is down again. What is cut anew counts below zero
     */
    static Climb of(Map<String, Integer> ground, Map<String, Integer> wood, Map<String, String> sawn, int height, Predicate<Map<String, Integer>> lends) {
        var steps = new ArrayList<String>();
        ground.forEach((item, spare) -> lay(steps, item, spare, height));
        int rest = height - steps.size();
        if (rest == 0) return Climb.on(steps);
        var kinds = wood.entrySet().stream().filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(KINDS).map(Map.Entry::getKey).toList();
        var planks = new TreeMap<String, Integer>();
        var boards = kinds.stream().filter(kind -> !sawn.containsKey(kind)).toList();
        int left = rest;
        for (var kind : boards) {
            int count = Math.min(left, wood.get(kind));
            if (count > 0) planks.put(kind, count);
            left -= count;
        }
        if (left == 0 && lends.test(planks)) {
            planks.forEach((kind, count) -> lay(steps, kind, count, height));
            return Climb.on(steps);
        }
        for (var log : kinds.stream().filter(sawn::containsKey).limit(CUTS).toList()) {
            // With the planks that are there, or with new ones alone when the house takes those.
            if (left > 0 && left < rest && cuts(planks, log, wood.get(log), sawn.get(log), left, lends)) return new Climb(List.of(), sawn.get(log), boards(left));
            if (cuts(Map.of(), log, wood.get(log), sawn.get(log), rest, lends)) return new Climb(List.of(), sawn.get(log), boards(rest));
        }
        int foot = steps.size();
        for (int first = 0; first < kinds.size(); first++) {
            steps.subList(foot, steps.size()).clear();
            var taken = new TreeMap<String, Integer>();
            for (int k = 0; k < kinds.size(); k++) {
                var kind = kinds.get((first + k) % kinds.size());
                int laid = lay(steps, kind, wood.get(kind), height);
                if (laid > 0) taken.put(kind, laid);
            }
            if (steps.size() < height) return null;
            if (lends.test(taken)) return Climb.on(steps);
        }
        return null;
    }

    private static int boards(int steps) { return Math.ceilDiv(steps, BOARDS) * BOARDS; }

    /** Whether enough of these logs can go under the saw for so many steps, beside the planks that are taken as well. */
    private static boolean cuts(Map<String, Integer> planks, String log, int have, String into, int steps, Predicate<Map<String, Integer>> lends) {
        int logs = boards(steps) / BOARDS;
        if (logs > have) return false;
        var taken = new TreeMap<>(planks);
        taken.put(log, logs);
        taken.merge(into, steps - boards(steps), Integer::sum);
        return lends.test(taken);
    }

    private static int lay(List<String> steps, String item, int most, int height) {
        int count = Math.clamp(height - steps.size(), 0, Math.max(0, most));
        steps.addAll(Collections.nCopies(count, item));
        return count;
    }
}
