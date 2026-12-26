package dev.olympus.server;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StairAccessTest {
    private static final int DUE = 19;
    private static final CrewStock.Hand<String> HOLDER = hand("Atlas", DUE);

    private static CrewStock.Hand<String> hand(String name, int count) {
        return new CrewStock.Hand<>(name, true, 2, 0, false, count, CrewStock.SOON + 1, CrewStock.Promise.NONE, 0, 0);
    }

    private static SchematicBuild.StairAccess stalled() {
        var access = new SchematicBuild.StairAccess();
        access.missed(DUE, ClickStats.Miss.STATE);
        access.handoffFailed(DUE);
        access.missed(DUE, ClickStats.Miss.STATE);
        return access;
    }

    @Test void aBlockedFundedRowCostsOneTableRecipeAfterTheWait() {
        var others = List.of(HOLDER);
        assertEquals(0, CrewStock.cover(others).counts(true));
        assertEquals(false, CrewStock.soon(others, DUE));
        int ask = stalled().request(DUE, DUE, others, name -> name);
        assertEquals(1, ask);
        var stone = "cobbled_deepslate";
        var slots = "#  ## ###".chars().mapToObj(c -> c == '#' ? List.of(stone) : List.<String>of()).toList();
        var recipe = new SchematicMaterials.Recipe("stairs", SchematicMaterials.Kind.CRAFT,
                "cobbled_deepslate_stairs", 4, 3, 3, slots);
        var run = SchematicMaterials.allocate(recipe, Map.of(stone, 60));
        int batches = SchematicMaterials.batches(recipe, run, ask);
        assertEquals(4, batches * recipe.count());
        assertEquals(6, batches * run.inputs().stream().filter(stone::equals).count());
        assertEquals(5, SchematicMaterials.batches(recipe, run, DUE));
    }

    @Test void bothFaceFailuresAndAnActualFailedGiftAreNecessary() {
        var access = new SchematicBuild.StairAccess();
        var others = List.of(HOLDER);
        access.missed(DUE, ClickStats.Miss.STATE);
        access.missed(DUE, ClickStats.Miss.MATE);
        access.missed(DUE, ClickStats.Miss.FAR);
        access.missed(DUE, ClickStats.Miss.NONE);
        access.handoffFailed(DUE);
        assertEquals(DUE, access.request(DUE, DUE, others, name -> name));
        access.missed(DUE, ClickStats.Miss.COVERED);
        assertEquals(1, access.request(DUE, DUE, others, name -> name));

        var noGift = new SchematicBuild.StairAccess();
        noGift.missed(DUE, ClickStats.Miss.STATE);
        noGift.missed(DUE, ClickStats.Miss.AWAY);
        assertEquals(DUE, noGift.request(DUE, DUE, others, name -> name));
    }

    @Test void onePaidBatchDoesNotAuthorizeMoreWhileItsCarrierCanTryIt() {
        var access = stalled();
        var others = List.of(HOLDER, hand("Hermes", 4));
        access.bought(DUE, "Hermes");
        for (int i = 0; i < 10; i++) {
            access.missed(DUE, ClickStats.Miss.STATE);
            access.handoffFailed(DUE);
            assertEquals(0, access.request(DUE, DUE, others, name -> name));
        }
        assertEquals(1, access.request(DUE, DUE, List.of(HOLDER), name -> name));
        assertEquals(18, access.request(18, 18, others, name -> name));
    }

    @Test void noStockPartialPacksAndInaccessibleOrStaleHandsKeepTheOrdinaryRun() {
        var access = stalled();
        access.bought(DUE, "Atlas");
        assertEquals(DUE, access.request(DUE, DUE, List.<CrewStock.Hand<String>>of(), name -> name));
        assertEquals(15, access.request(DUE, 15, List.of(hand("Atlas", 4)), name -> name));
        for (var hand : List.of(
                new CrewStock.Hand<>("Atlas", false, 2, 0, false, 19, 1300, CrewStock.Promise.NONE, 0, 0),
                new CrewStock.Hand<>("Atlas", true, CrewStock.YARD + 1, 0, false, 19, 1300, CrewStock.Promise.NONE, 0, 0),
                new CrewStock.Hand<>("Atlas", true, 2, CrewStock.QUIET + 1, false, 19, 1300, CrewStock.Promise.NONE, 0, 0),
                new CrewStock.Hand<>("Atlas", true, 2, 0, true, 19, 1300, CrewStock.Promise.TRIP, 19, 0)))
            assertEquals(DUE, access.request(DUE, DUE, List.of(hand), name -> name));
    }
}
