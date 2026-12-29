package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Recipe;

import java.util.List;
import java.util.function.Function;

/** Whether a shape is worth a stonecutter: plain arithmetic over the server's recipes. */
final class CutPlan {
    private CutPlan() {}

    /** Raw pieces the station has to save before somebody sets one down, makes one, or goes looking for the iron. */
    static final int PLACE = 4, MAKE = 8, SEEK = 64;
    enum Station { STANDING, CARRIED, INGOT, NONE }

    /** Raw pieces in one block, as they come out of the ground or the furnace. */
    static int worth(String block) {
        if (block.contains("copper")) return 9;
        if (block.contains("quartz") || block.equals("prismarine")) return 4;
        return block.equals("prismarine_bricks") ? 9 : 1;
    }

    /** Pieces of the input that the bench takes for one of the item, through at most two crafts in between, or infinity. */
    static double bench(String item, String input, Function<String, List<Recipe>> crafts, int depth) {
        if (item.equals(input)) return 1;
        double best = Double.POSITIVE_INFINITY;
        if (depth > 2) return best;
        for (var recipe : crafts.apply(item)) {
            double pieces = 0;
            for (var slot : recipe.slots()) {
                if (slot.isEmpty() || Double.isInfinite(pieces)) continue;
                double option = Double.POSITIVE_INFINITY;
                for (var o : slot) option = Math.min(option, bench(o, input, crafts, depth + 1));
                pieces += option;
            }
            best = Math.min(best, pieces / recipe.count());
        }
        return best;
    }

    /** What the bench would take for so many of the item and the stonecutter would not, in raw pieces. */
    static int saved(Recipe cut, Function<String, List<Recipe>> crafts, int due) {
        String input = cut.slots().getFirst().getFirst();
        // A brick wall costs a whole row pair even when the drawing needs just one.
        if (cut.output().equals("brick_wall") && input.equals("bricks")) {
            int blocks = Integer.MAX_VALUE;
            for (var r : crafts.apply(cut.output())) {
                if (r.slots().stream().allMatch(slot -> slot.contains(input)))
                    blocks = Math.min(blocks, Math.ceilDiv(due, r.count()) * r.slots().size());
            }
            if (blocks != Integer.MAX_VALUE) return blocks - Math.ceilDiv(due, cut.count());
        }
        double bench = bench(cut.output(), input, crafts, 0);
        return Double.isInfinite(bench) ? 0 : (int) ((Math.ceil(bench * due) - Math.ceilDiv(due, cut.count())) * worth(input));
    }

    /** One that stands here is always the better place. Anything else has to be worth it, unless the bench cannot do it. */
    static boolean use(Station station, int saved, boolean bench) {
        return switch (station) {
            case STANDING -> true;
            case CARRIED -> !bench || saved >= PLACE;
            case INGOT -> !bench || saved >= MAKE;
            case NONE -> !bench || saved >= SEEK;
        };
    }
}
