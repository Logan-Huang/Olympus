package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NetherErrandTest {
    private static final Set<Kind> SKILLS = Set.of(Kind.CRAFT, Kind.SMELT);
    private static final Set<String> SOURCES = Set.of("quartz", "netherrack", "glowstone_dust", "gold_nugget", "cobblestone");

    private static Recipe craft(String out, int count, String in, int amount) {
        return new Recipe(out, Kind.CRAFT, out, count, 2, 2, Collections.nCopies(amount, List.of(in)));
    }

    private static final List<Recipe> RECIPES = List.of(craft("quartz_block", 1, "quartz", 4), craft("quartz_stairs", 4, "quartz_block", 6),
            craft("glowstone", 1, "glowstone_dust", 4), craft("gold_ingot", 1, "gold_nugget", 9), craft("gold_block", 1, "gold_ingot", 9),
            new Recipe("nether_brick", Kind.SMELT, "nether_brick", 1, 0, 0, List.of(List.of("netherrack"))), craft("nether_bricks", 1, "nether_brick", 4));

    @Test void aWholeBillBecomesItsRawNetherGoods() {
        assertEquals(Map.of("quartz", 800), NetherErrand.need(Map.of("quartz_block", 200, "cobblestone", 500), Map.of(), RECIPES, SOURCES, SKILLS));
        assertEquals(Map.of("quartz", 24, "netherrack", 400, "glowstone_dust", 32, "gold_nugget", 162),
                NetherErrand.need(Map.of("quartz_stairs", 4, "nether_bricks", 100, "glowstone", 8, "gold_block", 2), Map.of(), RECIPES, SOURCES, SKILLS));
    }

    @Test void whatThePacksHoldIsNotFetchedAgain() {
        assertEquals(Map.of("quartz", 400), NetherErrand.need(Map.of("quartz_block", 200), Map.of("quartz_block", 60, "quartz", 160), RECIPES, SOURCES, SKILLS));
        assertEquals(Map.of(), NetherErrand.need(Map.of("quartz_block", 10), Map.of("quartz", 40), RECIPES, SOURCES, SKILLS));
    }
}
