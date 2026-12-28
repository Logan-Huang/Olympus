package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import dev.olympus.server.CrewStock.Hand;
import dev.olympus.server.CrewStock.Promise;
import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Stock;
import dev.olympus.server.SupplyPlan.Work;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The lodge of the 25th at 1,236 of 1,240 blocks: both doors in the pack of somebody in the loft, and boards in other packs. */
class SparePiecesTest {
    private static final List<Recipe> BOOK = List.of(
            new Recipe("planks", Kind.CRAFT, "oak_planks", 4, 0, 0, List.of(List.of("oak_log"))),
            new Recipe("door", Kind.CRAFT, "oak_door", 3, 0, 0, java.util.Collections.nCopies(6, List.of("oak_planks"))));
    private static final SchematicMaterials.Routes WAYS = SchematicMaterials.routes(BOOK, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
    private static final Map<String, Integer> DOORS = Map.of("oak_door", 2);
    private static final String LOFT = "bot19 oak_door", BENCH = "Athena oak_door";
    private static final Map<String, Integer> BOARDS = Map.of("oak_planks", 10);

    private final SparePieces spares = new SparePieces();
    private final Map<String, Map<String, Integer>> packs = new HashMap<>(Map.of("bot19", DOORS, "Athena", BOARDS, "Hermes", BOARDS));

    /** What one of them does next by the plan of the site, with the doors wanted since tick 0. */
    private Load next(String who, int now) {
        var counted = new HashMap<String, Integer>();
        packs.forEach((owner, pack) -> pack.forEach((item, count) -> {
            if (!item.equals("oak_door") || spares.counts(owner + " " + item, false, now, now)) counted.merge(item, count, Integer::sum);
        }));
        return new SupplyPlan(DOORS, DOORS, DOORS, new Stock(counted, counted, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0), 25, WAYS, "oak_log")
                .next(packs.get(who), load -> spares.free(load.item(), who, now));
    }

    /** The doors as whoever asks for them sees them. */
    private Hand<String> loft(int idle) {
        return new Hand<>("bot19", !spares.lost(LOFT), 0, 1, false, 2, idle, Promise.NONE, 0, 0);
    }

    @Test void twoDoorsInTheLoftAreMadeAnewAsSoonAsNobodyKnowsAWay() {
        int refused = 420;
        for (int now = 0; now <= refused; now++) assertNull(next("Athena", now));
        assertTrue(CrewStock.soon(List.of(loft(refused)), 2));
        spares.lose(LOFT);
        int begun = refused;
        while (next("Athena", begun) == null) assertTrue(++begun <= refused + 20);
        assertEquals(new Load(Work.CRAFT, "oak_door", 3), next("Athena", begun));
        // Whoever has asked for them does not wait for them any more, either. That took 1,200 ticks.
        assertFalse(CrewStock.soon(List.of(loft(refused)), 2));
        assertEquals(2, CrewStock.cover(List.of(loft(0))).missing(2, true));
        assertNull(CrewStock.donor(List.of(loft(refused)), 2, CrewStock.YARD));
    }

    @Test void oneMakesTheSpareForAll() {
        spares.lose(LOFT);
        assertNotNull(next("Hermes", 500));
        spares.order("oak_door", "Athena", 500);
        assertNull(next("Hermes", 501));
        assertNotNull(next("Athena", 501));
        // Three doors for two places. The two in the loft stay over.
        packs.put("Athena", Map.of("oak_door", 3, "oak_planks", 4));
        spares.made(BENCH, 540);
        for (int now = 540; now < 540 + CrewStock.HOLD; now++) assertNull(next("Hermes", now));
        assertNull(next("Athena", 541));
    }

    /** A lodge with two furnaces in its plan. One was on order for the wall, and the site wanted 25 for its bricks. */
    @Test void aFurnaceForTheFireIsNoSparePiece() {
        assertTrue(SparePieces.few(2), "the two of the plan are the last of their kind from the first day on");
        spares.order("furnace", "Hades", 500);
        assertFalse(spares.free("furnace", "Iris", 600));
        for (int standing = 0; standing < 25; standing++) assertTrue(SparePieces.tool("furnace", standing, 25), "furnace " + (standing + 1));
        assertFalse(SparePieces.tool("furnace", 25, 25), "all of them stand, and the next one is for the wall");
        assertFalse(SparePieces.tool("oak_door", 0, 25));
        assertFalse(SparePieces.tool("crafting_table", 0, 25), "nobody makes one of these by the bill of the house for the work");
    }

    @Test void theNextOneGoesWhenTheFirstGetsNowhere() {
        spares.lose(LOFT);
        spares.order("oak_door", "Athena", 500);
        spares.over("oak_door", "Hermes");
        assertNull(next("Hermes", 510));
        spares.over("oak_door", "Athena");
        assertNotNull(next("Hermes", 510));
        spares.order("oak_door", "Athena", 510);
        assertNull(next("Hermes", 510 + SparePieces.ORDER));
        assertNotNull(next("Hermes", 511 + SparePieces.ORDER));
    }

    @Test void anOwnerWhoLaysOneCountsAgain() {
        spares.lose(LOFT);
        assertFalse(spares.counts(LOFT, false, 0, 500));
        spares.moves(LOFT);
        assertTrue(spares.counts(LOFT, false, 0, 500));
        assertNull(next("Athena", 500));
    }

    @Test void anOwnerWhoGoesForTheDoorwayAgainAndAgainKeepsItForAWhileOnly() {
        assertTrue(spares.counts(LOFT, true, 5_000, 5_000));
        spares.lose(LOFT);
        assertTrue(spares.counts(LOFT, true, CrewStock.HOLD, 500));
        assertFalse(spares.counts(LOFT, true, CrewStock.HOLD + 1, 501));
        assertFalse(spares.counts(LOFT, false, 0, 501));
    }

    @Test void withoutAGiftThatFailedOnlyALongWaitSaysSo() {
        assertNull(next("Athena", CrewStock.SOON));
        assertNotNull(next("Athena", CrewStock.SOON + 1));
    }

    @Test void onlyTheLastFewOfAKind() {
        assertFalse(SparePieces.few(0));
        assertTrue(SparePieces.few(1));
        assertTrue(SparePieces.few(4));
        assertFalse(SparePieces.few(5));
    }
}
