package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicMaterials.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Stone and copper shapes from a stonecutter or from the bench, whichever wastes less. Stairs cost one block each at the
 * stonecutter and one and a half at the bench, and cut copper a quarter of what the bench takes. The station costs an
 * ingot, so a crew with little to cut goes on at the bench.
 */
final class Stonecutting {
    private Stonecutting() {}

    /** How far a worker walks to the one that the crew has set down. */
    static final int NEAR = 40;

    static CutPlan.Station station(EntityPlayerMPFake p, Map<String, Integer> held) {
        if (Workshop.visible(p, Blocks.STONECUTTER) != null || Stations.shared(p, Blocks.STONECUTTER, NEAR) != null) return CutPlan.Station.STANDING;
        if (held.getOrDefault("stonecutter", 0) > 0) return CutPlan.Station.CARRIED;
        return held.getOrDefault("iron_ingot", 0) > 0 && held.getOrDefault("stone", 0) >= 3 ? CutPlan.Station.INGOT : CutPlan.Station.NONE;
    }

    /** A cut at a stonecutter within reach, for whoever has the blocks in the pack. */
    static StonecutterCut here(Tasks tasks, EntityPlayerMPFake p, String item, int due) {
        if (due < 1 || Workshop.withinReach(p, Blocks.STONECUTTER, at -> true) == null) return null;
        var held = SchematicSupply.held(p);
        var cut = SchematicRecipes.cut(item, held);
        return cut == null ? null : cut(tasks, cut, held, due);
    }

    private static StonecutterCut cut(Tasks tasks, Recipe cut, Map<String, Integer> held, int due) {
        return new StonecutterCut(tasks.claims(), cut, SchematicMaterials.allocate(cut, held).inputs().getFirst(), Math.ceilDiv(due, cut.count()));
    }

    /** The next step toward this cut with the blocks in the pack, or null when the bench is the better place for it. */
    static Skill step(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                      Map<String, Integer> held, List<Recipe> recipes, BlockPos from, BlockPos to) {
        var cut = SchematicRecipes.cut(item, held);
        if (cut == null) return null;
        int have = Math.min(due, SchematicMaterials.allocate(cut, held).affordable() * cut.count());
        return prepare(tasks, agent, p, cut, have, attempts, held, recipes, from, to);
    }

    /** What is missing here for a stonecutter that would save this pack a lot of blocks: itself, the ingot or the stone. Null when nothing is. */
    static String lacks(EntityPlayerMPFake p, String item, int due, Map<String, Integer> held) {
        var cut = SchematicRecipes.cut(item, held);
        if (cut == null || station(p, held) != CutPlan.Station.NONE || CutPlan.saved(cut, SchematicRecipes::crafts, due) < CutPlan.SEEK) return null;
        return held.getOrDefault("iron_ingot", 0) == 0 ? "iron_ingot" : "stone";
    }

    /** Get a stonecutter ready for this recipe and cut what is there. Null when the saving does not pay for the station. */
    static Skill prepare(Tasks tasks, Agent agent, EntityPlayerMPFake p, Recipe cut, int due, int attempts,
                         Map<String, Integer> held, List<Recipe> recipes, BlockPos from, BlockPos to) {
        var station = station(p, held);
        int saved = CutPlan.saved(cut, SchematicRecipes::crafts, due);
        boolean bench = !SchematicRecipes.crafts(cut.output()).isEmpty();
        // A worker who gets nowhere with the station goes back to the bench.
        if (bench && attempts >= 6) return null;
        if (station == CutPlan.Station.NONE && attempts < 2 && agent != null && saved >= CutPlan.MAKE) {
            var visit = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, "stonecutter", 1));
            if (visit != null) return visit;
        }
        if (!CutPlan.use(station, saved, bench)) return null;
        return switch (station) {
            case STANDING -> SchematicMaterials.allocate(cut, held).affordable() < 1 ? null : cut(tasks, cut, held, due);
            case CARRIED -> {
                var spot = SchematicSupply.bench(p, tasks.claims(), from, to);
                yield spot == null ? SchematicSupply.drift(p, tasks.claims(), from, to) : new SchematicSupply.Bench(tasks.place("stonecutter", spot), spot.immutable());
            }
            case INGOT, NONE -> SchematicSupply.next(tasks, agent, p, "stonecutter", 1, attempts, recipes, from, to);
        };
    }
}
