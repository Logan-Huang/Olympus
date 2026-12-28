package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShapesFirstTest {
    private static final String LOG = "oak_log", BOARD = "oak_planks", STAIR = "oak_stairs", SLAB = "oak_slab", STONE = "cobblestone", BRICK = "stone_stairs";
    private static final List<String> NONE = List.of(), B = List.of(BOARD), S = List.of("stone");
    private static final SchematicMaterials.Routes WAYS = SchematicMaterials.routes(List.of(
            new SchematicMaterials.Recipe("planks", SchematicMaterials.Kind.CRAFT, BOARD, 4, 0, 0, List.of(List.of(LOG))),
            new SchematicMaterials.Recipe("stairs", SchematicMaterials.Kind.CRAFT, STAIR, 4, 3, 3, List.of(B, NONE, NONE, B, B, NONE, B, B, B)),
            new SchematicMaterials.Recipe("slab", SchematicMaterials.Kind.CRAFT, SLAB, 6, 3, 1, List.of(B, B, B)),
            new SchematicMaterials.Recipe("coarse_dirt", SchematicMaterials.Kind.CRAFT, "coarse_dirt", 4, 2, 2, List.of(List.of("dirt"), List.of("gravel"), List.of("gravel"), List.of("dirt"))),
            new SchematicMaterials.Recipe("stone", SchematicMaterials.Kind.SMELT, "stone", 1, 0, 0, List.of(List.of(STONE))),
            new SchematicMaterials.Recipe("stone_stairs", SchematicMaterials.Kind.CRAFT, BRICK, 4, 3, 3, List.of(S, NONE, NONE, S, S, NONE, S, S, S))), SchematicPlan.SOURCES, SchematicPlan.SKILLS);

    /** @param now what could be laid at once, @param soon the next courses */
    private static SupplyPlan plan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> packs) {
        var stock = new SupplyPlan.Stock(packs, packs, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0, 0, Map.of(), Map.of(), 0, List.of(), AtHome.NONE);
        return new SupplyPlan(now, soon, soon, stock, 25, WAYS, LOG);
    }

    private static final SupplyPlan HOUSE = plan(Map.of(BOARD, 20), Map.of(BOARD, 60, STAIR, 36), Map.of(BOARD, 183, LOG, 100));

    @Test void aPackPaysForWholeTurnsOnly() {
        assertEquals(36, HOUSE.pays(STAIR, 36, Map.of(LOG, 14)), "54 boards");
        assertEquals(32, HOUSE.pays(STAIR, 36, Map.of(LOG, 13)));
        assertEquals(4, HOUSE.pays(STAIR, 36, Map.of(BOARD, 10)), "Artemis in the scene took on all 36 with that");
        assertEquals(0, HOUSE.pays(STAIR, 36, Map.of(BOARD, 5)));
        assertEquals(5, HOUSE.pays(SLAB, 5, Map.of(LOG, 1)), "one turn, and one is left over");
        assertEquals(36, HOUSE.pays(STAIR, 36, Map.of(LOG, 14, STAIR, 4)), "those that it has are not missing");
        assertEquals(0, HOUSE.pays(BRICK, 8, Map.of(STONE, 64)), "that has to burn first");
    }

    /** Without a bench {@link SupplyPlan#pays} knows nothing of it, and one at a time would be sixteen turns. */
    @Test void whoHasEverythingTakesOnAllOfThem() {
        assertEquals(16, HOUSE.own("coarse_dirt", 16, Map.of("dirt", 8, "gravel", 8)));
        assertEquals(4, HOUSE.own(STAIR, 36, Map.of(BOARD, 10)));
        assertEquals(36, HOUSE.own(STAIR, 36, Map.of(LOG, 14)));
        assertEquals(1, HOUSE.own(STAIR, 36, Map.of(BOARD, 5)), "never all of them with a pack that does not pay for one turn");
    }

    @Test void theOthersCellsComeFirst() {
        assertTrue(HOUSE.soon(STAIR));
        assertFalse(HOUSE.open(STAIR));
        assertTrue(HOUSE.spares(STAIR, 36, true));
        var poor = plan(Map.of(BOARD, 20), Map.of(BOARD, 60, STAIR, 36), Map.of(LOG, 20));
        assertFalse(poor.spares(STAIR, 36, true), "80 boards, and the next courses take 60");
        assertTrue(poor.spares(STAIR, 36, false), "a cell waits, and 20 boards are enough for the others that do");
    }

    /** Boards for which a cell is free are not for the bench. */
    @Test void whoLaysBoardsKeepsThem() {
        assertEquals(Map.of(LOG, 40), ShapesFirst.bench(Map.of(BOARD, 24, LOG, 40), Map.of(BOARD, 63)));
        assertEquals(Map.of(BOARD, 14, LOG, 40), ShapesFirst.bench(Map.of(BOARD, 24, LOG, 40), Map.of(BOARD, 10)));
        assertEquals(174, ShapesFirst.wood(Map.of(BOARD, 14, LOG, 40, STONE, 64)));
    }

    @Test void oneMakesAllOfThem() {
        assertEquals(36, ShapesFirst.makes(36, 36, 56, 200, false), "before a cell waits, and also when somebody else has more wood");
        assertEquals(0, ShapesFirst.makes(36, 4, 10, 0, false), "nobody begins with a few of them that early");
        assertEquals(0, ShapesFirst.makes(36, 4, 10, 40, true), "the one with the most wood does");
        assertEquals(24, ShapesFirst.makes(36, 24, 40, 40, true));
        assertEquals(0, ShapesFirst.makes(0, 36, 200, 0, true), "somebody is at it");
    }

    @Test void nobodyMakesAPieceBeforeThePacksOfTheOthersAreKnown() {
        assertFalse(ShapesFirst.heard(2, 0), "the first of three on a plan that is read in one tick");
        assertFalse(ShapesFirst.heard(1, ShapesFirst.WAITS));
        assertTrue(ShapesFirst.heard(0, 0));
        assertTrue(ShapesFirst.heard(1, ShapesFirst.WAITS + 1), "somebody who never comes holds nobody up");
    }
}
