package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.ToIntFunction;

/**
 * What a column is laid of out of the earth and rock in one pack: all the earth first, and then the kind that comes down the fastest. The pieces are back in the pack
 * afterwards, so only the time counts: with iron tools a block of earth is down in 10 ticks, cobblestone in 17 and cobbled deepslate in 25. As long as one kind had to do for the
 * whole column, four blocks of earth and a column of five made five of deepslate. Pure.
 */
final class EarthColumn {
    private EarthColumn() {}

    /** Cobblestone burns to bricks and deepslate does not. As long as the house lacks some it stays in the pack while there is anything else. */
    static List<String> order(boolean lacksStone) {
        return lacksStone ? List.of("dirt", "netherrack", "cobbled_deepslate", "cobblestone") : List.of("dirt", "netherrack", "cobblestone", "cobbled_deepslate");
    }

    /**
     * The steps from the foot up, fewer than asked for when the pack has no more. At most three questions for each step.
     * @param spare how many of a kind the house does not take
     * @param existing steps that stand already. Nobody knows here what they are, so they count as rock
     * @param down whether the tools in the pack take down so many of a kind
     */
    static List<String> steps(List<String> order, int height, int existing, ToIntFunction<String> spare, BiPredicate<String, Integer> down) {
        var steps = new ArrayList<String>();
        int rock = existing;
        for (var kind : order) {
            int count = Math.min(height - steps.size(), spare.applyAsInt(kind));
            // One pickaxe takes down all of the rock, whatever kind it is.
            while (count > 0 && !down.test(kind, rock + count)) count--;
            for (int i = 0; i < count; i++) steps.add(kind);
            if (count > 0 && !kind.equals("dirt")) rock += count;
        }
        return steps;
    }
}
