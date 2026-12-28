package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WholeKitTest {
    private static final List<String> PLANK = List.of("oak_planks"), STICK = List.of("stick"), NONE = List.of();
    private static final List<Recipe> BOOK = List.of(
            new Recipe("planks", Kind.CRAFT, "oak_planks", 4, 0, 0, List.of(List.of("oak_log"))),
            new Recipe("sticks", Kind.CRAFT, "stick", 4, 1, 2, List.of(PLANK, PLANK)),
            new Recipe("slab", Kind.CRAFT, "oak_slab", 6, 3, 1, List.of(PLANK, PLANK, PLANK)),
            new Recipe("ladder", Kind.CRAFT, "ladder", 3, 3, 3, List.of(STICK, NONE, STICK, STICK, STICK, STICK, STICK, NONE, STICK)));

    private static WholeKit kit(Map<String, Integer> due, Map<String, Integer> packs) {
        return new WholeKit(due, packs, SchematicMaterials.routes(BOOK, SchematicPlan.SOURCES, SchematicPlan.SKILLS), null);
    }

    /** The mixed house of the resume test, 500 ticks after its restart: eight logs for eight, and sixteen slabs with somebody far away. */
    @Test void nobodyMakesTheSlabsOfAMateOutOfTheLastLogs() {
        var due = Map.of("oak_log", 8, "oak_planks", 3, "oak_slab", 16, "ladder", 1);
        var kit = kit(due, Map.of("oak_log", 8, "oak_planks", 3, "oak_slab", 16, "ladder", 1));
        assertEquals(0, kit.most("oak_slab", Map.of()));
        assertEquals(0, kit.most("ladder", Map.of()));
        assertTrue(kit.covers("oak_slab"));
        // Without that pack they are made, and somebody goes for the wood.
        var lost = kit(due, Map.of("oak_log", 8, "oak_planks", 3));
        assertTrue(lost.most("oak_slab", Map.of()) >= 16);
        assertFalse(lost.covers("oak_slab"));
    }

    /** The end of a lodge with its boards and logs counted to the piece: thirty boards are steps under nine builders. */
    @Test void boardsUnderSomebodysFeetAreNotSawnAgainOutOfTheBeams() {
        var due = Map.of("oak_log", 80, "oak_planks", 210, "oak_slab", 8);
        var packs = new java.util.HashMap<>(Map.of("oak_log", 80, "oak_planks", 180, "oak_slab", 8));
        assertTrue(kit(due, packs).most("oak_planks", Map.of()) >= 30);
        packs.merge("oak_planks", 30, Integer::sum);
        assertEquals(0, kit(due, packs).most("oak_planks", Map.of()));
        assertEquals(0, kit(due, packs).most("oak_slab", Map.of()));
    }

    /** A mate has thrown sixteen logs to another one, and for a moment they are in no pack. All boards of the house are in the packs. */
    @Test void logsInTheAirAreNoReasonToSawTheOthers() {
        var due = Map.of("oak_log", 63, "oak_planks", 168, "oak_slab", 8);
        var kit = kit(due, Map.of("oak_log", 47, "oak_planks", 168, "oak_slab", 8));
        assertEquals(0, kit.most("oak_planks", Map.of()));
        assertEquals(0, kit.most("oak_slab", Map.of()));
        // Twenty boards are short as well: those are sawn, and no more.
        assertEquals(20, kit(due, Map.of("oak_log", 47, "oak_planks", 148, "oak_slab", 8)).most("oak_planks", Map.of()));
    }

    /** Tick 9,200 of the lodge of the 26th: the last logs have come, and the bench stood for 1,000 ticks more until the last door hung. */
    @Test void withEveryPieceInAPackNobodyNeedsTheBench() {
        var due = Map.of("oak_log", 5, "oak_planks", 8, "oak_slab", 3);
        assertTrue(kit(due, Map.of("oak_log", 6, "oak_planks", 14, "oak_slab", 3)).whole());
        assertFalse(kit(due, Map.of("oak_log", 9, "oak_planks", 14, "oak_slab", 2)).whole(), "one slab is still to be made");
        assertTrue(kit(Map.of(), Map.of()).whole());
    }

    @Test void whatNobodyHasIsMadeAllTheSame() {
        var kit = kit(Map.of("oak_log", 8, "oak_slab", 22), Map.of("oak_log", 9, "oak_slab", 16));
        assertEquals(6, kit.most("oak_slab", Map.of()));
    }

    /** Three boards for the wall are there, and three more are sawn for the slabs that nobody has. */
    @Test void theStepOnTheWayToAnotherPieceIsMadeAsWell() {
        var kit = kit(Map.of("oak_log", 8, "oak_planks", 3, "oak_slab", 6), Map.of("oak_log", 9, "oak_planks", 3));
        assertTrue(kit.most("oak_planks", Map.of()) >= 4);
        assertTrue(kit.most("oak_slab", Map.of()) >= 6);
    }

    @Test void spareWoodIsForAnything() {
        assertTrue(kit(Map.of("oak_log", 8, "oak_slab", 16), Map.of("oak_log", 12, "oak_slab", 16)).most("oak_slab", Map.of()) >= 16);
        assertTrue(kit(Map.of("oak_slab", 16), Map.of("oak_planks", 9, "oak_slab", 16)).most("oak_slab", Map.of()) >= 16);
    }

    /** At a lodge that still takes a hundred logs a mate on the way to the sand holds up no slab. */
    @Test void whoeverHasToGoForWoodAnywayMakesThemToo() {
        assertTrue(kit(Map.of("oak_log", 100, "oak_slab", 16), Map.of("oak_log", 20, "oak_slab", 16)).most("oak_slab", Map.of()) >= 16);
    }

    /**
     * The end of a lodge: twenty logs for twenty cells, boards to spare in other packs and under the feet, and the last two stairs with a mate. Whoever has nothing but a
     * log and two boards does not make them anew, and whoever has the spare boards may.
     */
    @Test void theLastLogIsNotSawnBecauseOthersHaveBoards() {
        var book = new java.util.ArrayList<>(BOOK);
        book.add(new Recipe("stairs", Kind.CRAFT, "oak_stairs", 4, 3, 3, List.of(PLANK, NONE, NONE, PLANK, PLANK, NONE, PLANK, PLANK, PLANK)));
        var routes = SchematicMaterials.routes(book, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var due = Map.of("oak_log", 20, "oak_planks", 43, "oak_stairs", 2);
        var kit = new WholeKit(due, Map.of("oak_log", 20, "oak_planks", 55, "oak_stairs", 2), routes, null);
        assertEquals(0, kit.most("oak_stairs", Map.of("oak_log", 1, "oak_planks", 2)));
        assertTrue(kit.most("oak_stairs", Map.of("oak_log", 1, "oak_planks", 12)) >= 2);
        // A log too many is there for it, and without the mate they are made of whatever there is.
        assertTrue(new WholeKit(due, Map.of("oak_log", 21, "oak_planks", 55, "oak_stairs", 2), routes, null).most("oak_stairs", Map.of("oak_log", 1, "oak_planks", 2)) >= 2);
        assertTrue(new WholeKit(due, Map.of("oak_log", 20, "oak_planks", 55), routes, null).most("oak_stairs", Map.of("oak_log", 1, "oak_planks", 2)) >= 2);
    }

    /** Boards that are due themselves are sawn of the logs that are there for it, also while a mate has some. */
    @Test void boardsThatAreShortAreSawnAllTheSame() {
        var kit = kit(Map.of("oak_log", 8, "oak_planks", 40), Map.of("oak_log", 13, "oak_planks", 20));
        assertTrue(kit.most("oak_planks", Map.of("oak_log", 5)) >= 20);
    }
}
