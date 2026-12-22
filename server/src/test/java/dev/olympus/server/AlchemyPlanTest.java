package dev.olympus.server;

import dev.olympus.server.AlchemyPlan.Brew;
import dev.olympus.server.AlchemyPlan.Effect;
import dev.olympus.server.AlchemyPlan.Modifier;
import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class AlchemyPlanTest {
    @Test void everyBrewNamesItsVanillaStagesInOrder() {
        var fire = Brew.named("long_fire_resistance");
        assertEquals(new Brew(Effect.FIRE_RESISTANCE, Modifier.LONG), fire);
        assertEquals(List.of("nether_wart", "magma_cream", "redstone"), fire.ingredients());
        assertEquals(List.of("awkward", "fire_resistance", "long_fire_resistance"), fire.results());
        assertEquals(List.of("nether_wart", "glistering_melon_slice", "glowstone_dust"), Brew.named("strong_healing").ingredients());
        assertEquals(List.of("awkward", "strength"), Brew.named("strength").results());
        assertEquals("long fire resistance", fire.title());
        // Vanilla has no strong fire resistance and no long healing.
        assertThrows(IllegalArgumentException.class, () -> new Brew(Effect.FIRE_RESISTANCE, Modifier.STRONG));
        assertThrows(IllegalArgumentException.class, () -> Brew.named("long_healing"));
        assertThrows(IllegalArgumentException.class, () -> Brew.named("invisibility"));
    }

    @Test void aBrewJobExistsForEveryVanillaBrew() {
        int brews = 0;
        for (var order : WorkOrder.values()) {
            if (!order.id().startsWith("brew_")) continue;
            brews++;
            assertEquals(order.id(), "brew_" + Brew.named(order.id().substring(5)).id());
        }
        assertEquals(7, brews);
    }

    @Test void aWorkerWithRawMaterialsCraftsEverythingFirst() {
        // Two rods: one builds the stand, the other grinds into the powder for the cream and the fuel.
        var need = AlchemyPlan.need(Brew.named("fire_resistance"), Map.of("glass", 3, "nether_wart", 1,
                "slime_ball", 1, "blaze_rod", 2, "cobblestone", 3), 0, false);
        assertTrue(need.ready(), need.missing().toString());
        assertEquals(3, need.bottles());
        assertEquals(3, need.fill());
        assertEquals(1, need.glassCrafts());
        assertEquals(1, need.rods());
        assertTrue(need.magma());
        assertTrue(need.stand());
        assertEquals(1, need.fuel());
    }

    @Test void aStandInSightNeedsNoRodAndNoNewFuel() {
        var need = AlchemyPlan.need(Brew.named("strong_healing"), Map.of("nether_wart", 1, "glistering_melon_slice", 1,
                "glowstone_dust", 1), 2, true);
        assertTrue(need.ready(), need.missing().toString());
        assertEquals(2, need.bottles());
        assertEquals(0, need.fill());
        assertFalse(need.stand());
        assertEquals(0, need.fuel());
        assertEquals(0, need.rods());
    }

    @Test void bottlesComeFromWaterThenEmptiesThenGlass() {
        var need = AlchemyPlan.need(Brew.named("strength"), Map.of("glass_bottle", 1, "glass", 5, "nether_wart", 1,
                "blaze_powder", 1), 1, true);
        assertEquals(3, need.bottles());
        assertEquals(2, need.fill());
        assertEquals(1, need.glassCrafts());
        // Five glass make one craft of three bottles; two left over do not count.
        assertEquals(1, AlchemyPlan.need(Brew.named("strength"), Map.of("glass", 2, "glass_bottle", 1), 0, true).bottles());
    }

    @Test void melonAndNuggetsBecomeGlisteringMelon() {
        var need = AlchemyPlan.need(Brew.named("healing"), Map.of("glass_bottle", 3, "nether_wart", 1, "melon_slice", 1,
                "gold_nugget", 8, "brewing_stand", 1, "blaze_powder", 1), 0, false);
        assertTrue(need.ready(), need.missing().toString());
        assertTrue(need.melon());
        assertFalse(need.stand());
        assertEquals(0, need.rods());
    }

    @Test void missingIngredientsAreNamedTogether() {
        var brew = Brew.named("long_fire_resistance");
        var need = AlchemyPlan.need(brew, Map.of("gold_nugget", 3), 0, false);
        assertFalse(need.ready());
        assertEquals(List.of("a glass bottle or three glass", "nether wart", "magma cream, or a slime ball and blaze powder",
                "redstone", "a brewing stand, or a blaze rod and three cobblestone", "1 more blaze powder, or a blaze rod for every two"),
                need.missing());
        assertEquals("need nether wart and redstone to brew long fire resistance",
                AlchemyPlan.reason(brew, List.of("nether wart", "redstone")));
        assertEquals("need a, b and c to brew long fire resistance", AlchemyPlan.reason(brew, List.of("a", "b", "c")));
        assertEquals("", AlchemyPlan.reason(brew, List.of()));
        assertEquals("need nether wart; a brewing stand, or a blaze rod and three cobblestone; and redstone to brew long fire resistance",
                AlchemyPlan.reason(brew, List.of("nether wart", "a brewing stand, or a blaze rod and three cobblestone", "redstone")));
    }

    @Test void theStandRodIsNotGroundIntoPowder() {
        // One rod, an empty new stand and strength: the rod builds the stand, so powder for fuel and the stage is short.
        var need = AlchemyPlan.need(Brew.named("strength"), Map.of("glass_bottle", 3, "nether_wart", 1, "blaze_rod", 1,
                "cobblestone", 3), 0, false);
        assertTrue(need.stand());
        assertEquals(0, need.rods());
        assertEquals(List.of("2 more blaze powder, or a blaze rod for every two"), need.missing());
    }

    @Test void stationAndIngredientRecipesUseVanillaShapes() {
        var table = CraftPlan.prepare("enchanting_table", 1, 3, List.of(new Stack("book", 1), new Stack("diamond", 2),
                new Stack("obsidian", 4))).orElseThrow().getFirst();
        assertEquals("enchanting_table", table.output());
        assertTrue(CraftPlan.prepare("enchanting_table", 1, 2, List.of(new Stack("book", 1), new Stack("diamond", 2),
                new Stack("obsidian", 4))).isEmpty());
        assertTrue(CraftPlan.prepare("enchanting_table", 1, 3, List.of(new Stack("book", 1), new Stack("diamond", 2),
                new Stack("obsidian", 3))).isEmpty());
        assertEquals(3, CraftPlan.prepare("glass_bottle", 1, 3, List.of(new Stack("glass", 3))).orElseThrow().getFirst().amount());
        assertTrue(CraftPlan.prepare("brewing_stand", 1, 3, List.of(new Stack("blaze_rod", 1),
                new Stack("cobbled_deepslate", 3))).isPresent());
        assertTrue(CraftPlan.prepare("magma_cream", 1, 2, List.of(new Stack("slime_ball", 1),
                new Stack("blaze_powder", 1))).isPresent());
        assertTrue(CraftPlan.prepare("glistering_melon_slice", 1, 3, List.of(new Stack("melon_slice", 1),
                new Stack("gold_nugget", 8))).isPresent());
        assertTrue(CraftPlan.prepare("glistering_melon_slice", 1, 3, List.of(new Stack("melon_slice", 1),
                new Stack("gold_nugget", 7))).isEmpty());
        // A renamed or enchanted book is never consumed.
        assertTrue(CraftPlan.prepare("enchanting_table", 1, 3, List.of(new Stack("reserved:minecraft:book", 1),
                new Stack("diamond", 2), new Stack("obsidian", 4))).isEmpty());
        // Internal recipes stay outside the model vocabulary.
        for (var recipe : List.of("enchanting_table", "brewing_stand", "glass_bottle", "magma_cream", "glistering_melon_slice")) {
            assertTrue(CraftPlan.kitRecipe(recipe), recipe);
            assertFalse(CraftPlan.recipes().contains(recipe), recipe);
        }
    }
}
