package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class CutPlanTest {
    private static Recipe craft(String output, int count, String input, int slots) {
        return new Recipe("bench_" + output, Kind.CRAFT, output, count, 3, 3, Stream.generate(() -> List.of(input)).limit(slots).toList());
    }
    private static Recipe cut(String output, int count, String input) {
        return new Recipe("cut_" + output, Kind.STONECUT, output, count, 0, 0, List.of(List.of(input)));
    }

    private static final Function<String, List<Recipe>> BENCH = Stream.of(
            craft("stone_bricks", 4, "stone", 4), craft("stone_brick_stairs", 4, "stone_bricks", 6),
            craft("stone_brick_slab", 6, "stone_bricks", 3), craft("stone_brick_wall", 6, "stone_bricks", 6),
            craft("cut_copper", 4, "copper_block", 4), craft("cut_copper_stairs", 4, "cut_copper", 6),
            craft("copper_block", 1, "copper_ingot", 9))
            .collect(Collectors.groupingBy(Recipe::output))::get;
    private static final Function<String, List<Recipe>> CRAFTS = item -> BENCH.apply(item) == null ? List.of() : BENCH.apply(item);

    @Test void stairsSaveAThirdAndSlabsAndWallsNothing() {
        assertEquals(1.5, CutPlan.bench("stone_brick_stairs", "stone_bricks", CRAFTS, 0));
        assertEquals(1.5, CutPlan.bench("stone_brick_stairs", "stone", CRAFTS, 0));
        assertEquals(32, CutPlan.saved(cut("stone_brick_stairs", 1, "stone"), CRAFTS, 64));
        assertEquals(0, CutPlan.saved(cut("stone_brick_slab", 2, "stone_bricks"), CRAFTS, 64));
        assertEquals(0, CutPlan.saved(cut("stone_brick_wall", 1, "stone_bricks"), CRAFTS, 64));
        assertEquals(0, CutPlan.saved(cut("sandstone_slab", 2, "sandstone"), CRAFTS, 64));
    }

    @Test void cutCopperIsWorthAnIngotAtOnce() {
        // Sixteen blocks of copper instead of sixty-four, and of nine ingots each.
        assertEquals(48 * 9, CutPlan.saved(cut("cut_copper", 4, "copper_block"), CRAFTS, 64));
        assertEquals((96 - 16) * 9, CutPlan.saved(cut("cut_copper_stairs", 4, "copper_block"), CRAFTS, 64));
        assertTrue(CutPlan.use(CutPlan.Station.NONE, 48 * 9, true));
    }

    @Test void theStationHasToPayForItselfUnlessItStandsHere() {
        assertTrue(CutPlan.use(CutPlan.Station.STANDING, 0, true));
        assertFalse(CutPlan.use(CutPlan.Station.CARRIED, 2, true));
        assertTrue(CutPlan.use(CutPlan.Station.CARRIED, 4, true));
        assertFalse(CutPlan.use(CutPlan.Station.INGOT, 6, true));
        assertTrue(CutPlan.use(CutPlan.Station.INGOT, 8, true));
        // Nobody goes looking for iron to save thirty stones.
        assertFalse(CutPlan.use(CutPlan.Station.NONE, 32, true));
        assertTrue(CutPlan.use(CutPlan.Station.NONE, 0, false));
    }

    @Test void nobodyMakesAStonecutterForCobblestone() {
        assertTrue(SchematicRecipes.undoes(new Recipe("back", Kind.STONECUT, "cobblestone", 1, 0, 0, List.of(List.of("stone")))));
        assertTrue(SchematicRecipes.undoes(new Recipe("back", Kind.STONECUT, "cobbled_deepslate", 1, 0, 0, List.of(List.of("deepslate")))));
        assertFalse(SchematicRecipes.undoes(new Recipe("on", Kind.STONECUT, "cobblestone_stairs", 1, 0, 0, List.of(List.of("cobblestone")))));
        assertFalse(SchematicRecipes.undoes(new Recipe("burnt", Kind.SMELT, "stone", 1, 0, 0, List.of(List.of("cobblestone")))));
    }
}
