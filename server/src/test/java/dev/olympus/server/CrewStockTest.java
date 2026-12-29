package dev.olympus.server;

import dev.olympus.server.CrewStock.Hand;
import dev.olympus.server.CrewStock.Promise;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CrewStockTest {
    @Test void wrenstepCountsPartialIngredientsOnceAndRoundsRecipeBatches() {
        var bill = Map.of("bricks", 6, "brick_wall", 1, "flower_pot", 1, "mossy_cobblestone", 34, "glass_pane", 4);
        var needs = CrewStock.inputs(bill, Map.of("glass", 4));
        assertEquals(new CrewStock.Inputs(51, 34, 2, 0), needs);
        assertEquals(23, needs.brings(Map.of("clay_ball", 20, "moss_block", 1, "glass", 2), 0));
        assertEquals(new CrewStock.Inputs(31, 33, 0, 0), CrewStock.inputs(bill,
                Map.of("clay_ball", 20, "moss_block", 1, "glass", 6)));
        assertEquals(0, needs.brings(Map.of("moss_carpet", 16, "clay", 4, "glass_bottle", 4), 0));
    }

    @Test void existingProductsAndAlternativesReduceTheIngredientCall() {
        var bill = Map.of("brick_wall", 1, "flower_pot", 1, "mossy_stone_bricks", 2, "glass_pane", 17);
        var partial = CrewStock.inputs(bill, Map.of("bricks", 5, "brick", 5, "vine", 1, "glass_pane", 1, "glass", 5));
        assertEquals(new CrewStock.Inputs(2, 1, 1, 0), partial);
        assertEquals(4, partial.brings(Map.of("clay_ball", 64, "moss_block", 64, "vine", 64, "glass", 64), 0));
        assertFalse(CrewStock.inputs(bill, Map.of("brick_wall", 1, "flower_pot", 1, "vine", 2, "glass", 12)).missing());
    }

    private static Hand<String> hand(String who, int held) {
        return new Hand<>(who, true, 0, 1, false, held, 0, Promise.NONE, 0, 0);
    }
    private static Hand<String> scout(String who, double away, int held, int promised, int since) {
        return new Hand<>(who, true, away, 1, true, held, 0, Promise.TRIP, promised, since);
    }
    private static Hand<String> maker(String who, int held, int promised, int since) {
        return new Hand<>(who, true, 0, 1, false, held, 0, Promise.MAKING, promised, since);
    }

    @Test void aNearbyHolderWhoLaysItCoversItsOwnPiecesOnly() {
        var cover = CrewStock.cover(List.of(hand("Atlas", 7), hand("Hermes", 2)));
        assertEquals(9, cover.atHand());
        assertEquals(0, cover.missing(9, false));
        // Two short with a crew of four was "covered" before. Nobody fetched those two.
        assertEquals(2, cover.missing(11, false));
    }

    @Test void whatLiesIdleIsStillInStock() {
        // Four chests for four cells that nobody can fill. They cover nothing, but a fifth would not either.
        var idle = new Hand<>("Atlas", true, 3, 1, false, 4, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        assertEquals(4, CrewStock.cover(List.of(idle)).missing(4, false));
        assertEquals(4, CrewStock.stock(List.of(idle)));
        assertEquals(0, CrewStock.stock(List.of(scout("Ares", 900, 3, 0, 0))));
    }

    @Test void nobodyOutOnATripIsAskedWhateverIsInThePack() {
        assertTrue(new Hand<>("Atlas", true, 3, 1, false, 12, 0, Promise.NONE, 0, 0).near());
        assertFalse(new Hand<>("Atlas", true, 3, 1, true, 12, 0, Promise.TRIP, 0, 0).near(), "at the trees with twelve stairs");
        assertFalse(new Hand<>("Atlas", true, CrewStock.YARD + 1, 1, false, 12, 0, Promise.NONE, 0, 0).near());
        assertFalse(new Hand<>("Atlas", true, 3, 1, false, 0, 0, Promise.NONE, 0, 0).near(), "it has none");
        assertTrue(CrewStock.patience(true) < CrewStock.patience(false), "new ones are made sooner when the others are away for something else");
    }

    @Test void whoeverComesHomeOverASlopeIsAskedAgainInAMoment() {
        assertEquals(CrewStock.COMING, CrewStock.closed(4, 0));
        assertEquals(CrewStock.NO_WAY, CrewStock.closed(0, 0), "up on the house nothing changes in a moment");
        assertEquals(CrewStock.NO_WAY, CrewStock.closed(4, CrewStock.HOLD + 1), "stays out there");
    }

    @Test void severalWithoutWorkShareWhatIsMissing() {
        assertEquals(23, CrewStock.part(23, 1, 0), "nobody else stands by");
        assertEquals(4, CrewStock.part(23, 1, 4), "the owner takes a part as well");
        assertEquals(8, CrewStock.part(23, 8, 4), "all of its own row");
        assertEquals(20, CrewStock.part(80, 1, 2));
        assertEquals(3, CrewStock.part(3, 1, 4), "no more than is missing");
    }

    @Test void severalTogetherPayForOneClimb() {
        var one = new Hand<>("Atlas", true, 3, 1, false, 5, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        var two = new Hand<>("Iris", true, 9, 1, false, 4, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        var away = new Hand<>("Hades", true, 40, 1, false, 12, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        assertEquals(9, CrewStock.spare(List.of(one, two, away, hand("Ares", 30), scout("Hermes", 3, 12, 0, 0)), CrewStock.YARD));
        assertEquals(one, CrewStock.donor(List.of(two, one), 9, CrewStock.YARD));
    }

    @Test void sandForTheFireCountsForAsLongAsItsOwnerIsAbout() {
        var idle = new Hand<>("Artemis", true, 3, 1, false, 64, 2000, Promise.NONE, 0, 0);
        assertEquals(0, CrewStock.cover(List.of(idle)).counts(false));
        assertEquals(64, CrewStock.raw(List.of(idle)));
        // Out for more of it, and one that is far away with some.
        assertEquals(64 + 30, CrewStock.raw(List.of(idle, scout("Ares", 900, 18, 30, 100))));
        assertEquals(0, CrewStock.raw(List.of(new Hand<>("Atlas", true, 300, 1, false, 9, 0, Promise.NONE, 0, 0))));
    }

    @Test void nobodySetsOutForWhatATeammateHasOnAPillar() {
        // One stone is missing and Athena has it. From up there nothing is handed over, and it is still the shorter way.
        var idle = new Hand<>("Athena", true, 1, 1, false, 1, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        assertTrue(CrewStock.soon(List.of(idle), 1));
        assertFalse(CrewStock.soon(List.of(idle), 2));
        // Not for ever, and not for somebody who is out or in a shelter.
        assertFalse(CrewStock.soon(List.of(new Hand<>("Athena", true, 1, 1, false, 1, CrewStock.SOON + 1, Promise.NONE, 0, 0)), 1));
        assertFalse(CrewStock.soon(List.of(scout("Ares", 900, 3, 0, 0)), 1));
        assertFalse(CrewStock.soon(List.of(new Hand<>("Atlas", true, 0, CrewStock.QUIET + 1, false, 3, 500, Promise.NONE, 0, 0)), 1));
    }

    @Test void anOutOfRangeCarrierIsOnItsWayAndNotAtHand() {
        var cover = CrewStock.cover(List.of(scout("Ares", 900, 0, 8, 1000)));
        assertEquals(0, cover.atHand());
        assertEquals(8, cover.coming());
        // A second scout waits. Somebody with the sand in the pack does not.
        assertEquals(0, cover.missing(8, false));
        assertEquals(8, cover.missing(8, true));
        assertEquals(3, cover.missing(11, false));
    }

    @Test void aPromiseThatComesNoCloserExpires() {
        assertEquals(8, CrewStock.cover(List.of(scout("Ares", 900, 0, 8, CrewStock.TRIP))).coming());
        assertEquals(0, CrewStock.cover(List.of(scout("Ares", 900, 0, 8, CrewStock.TRIP + 1))).coming());
        int furnace = CrewStock.MAKE + 8 * CrewStock.BURN;
        assertEquals(8, CrewStock.cover(List.of(maker("Hermes", 0, 8, furnace))).atHand());
        assertEquals(0, CrewStock.cover(List.of(maker("Hermes", 0, 8, furnace + 1))).atHand());
    }

    @Test void deadReassignedAndShutInMembersCoverNothing() {
        for (var promise : Promise.values()) {
            var lost = new Hand<>("Atlas", false, 0, 1, promise == Promise.TRIP, 12, 0, promise, 12, 0);
            assertEquals(new CrewStock.Cover(0, 0), CrewStock.cover(List.of(lost)));
            assertNull(CrewStock.donor(List.of(lost), 12, CrewStock.YARD));
        }
        // In a shelter or a fight: still on the crew, and no turn at the site for a while.
        var hiding = new Hand<>("Atlas", true, 0, CrewStock.QUIET + 1, false, 12, 0, Promise.NONE, 0, 0);
        assertEquals(0, CrewStock.cover(List.of(hiding)).atHand());
        var strayed = new Hand<>("Atlas", true, CrewStock.YARD + 1, 1, false, 12, 0, Promise.NONE, 0, 0);
        assertEquals(0, CrewStock.cover(List.of(strayed)).atHand());
    }

    @Test void aHolderWhoGetsNothingLaidStopsCountingAndHandsOver() {
        var busy = new Hand<>("Athena", true, 0, 1, false, 4, CrewStock.HOLD, Promise.NONE, 0, 0);
        assertEquals(4, CrewStock.cover(List.of(busy)).atHand());
        assertNull(CrewStock.donor(List.of(busy), 4, CrewStock.YARD));
        var stalled = new Hand<>("Athena", true, 0, 1, false, 4, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        assertEquals(0, CrewStock.cover(List.of(stalled)).atHand());
        assertSame(stalled, CrewStock.donor(List.of(busy, stalled), 4, CrewStock.YARD));
    }

    @Test void piecesAlreadyMadeAreNotCountedOnTopOfTheirPromise() {
        assertEquals(8, CrewStock.cover(List.of(maker("Hermes", 3, 8, 0))).atHand());
        assertEquals(8, CrewStock.cover(List.of(scout("Ares", 40, 5, 8, 0))).coming());
        assertEquals(0, CrewStock.cover(List.of(scout("Ares", 40, 5, 8, 0))).atHand());
    }

    @Test void theDonorBringsTheWholeNeedBeforeItIsTheNearest() {
        int idle = CrewStock.HOLD + 1;
        var near = new Hand<>("Hermes", true, 0, 1, false, 2, idle, Promise.NONE, 0, 0);
        var full = new Hand<>("Atlas", true, 10, 1, false, 12, idle, Promise.NONE, 0, 0);
        var far = new Hand<>("Apollo", true, 23, 1, false, 12, idle, Promise.NONE, 0, 0);
        assertSame(full, CrewStock.donor(List.of(near, full, far), 11, CrewStock.YARD));
        // One is wanted: the shorter way decides.
        assertSame(near, CrewStock.donor(List.of(near, full, far), 1, CrewStock.YARD));
        assertNull(CrewStock.donor(List.of(far), 11, CrewStock.YARD));
        assertSame(far, CrewStock.donor(List.of(far), 11, CrewStock.NEAR));
        var away = new Hand<>("Ares", true, 5, 1, true, 12, idle, Promise.TRIP, 12, 0);
        assertNull(CrewStock.donor(List.of(away), 11, CrewStock.NEAR));
    }

    @Test void theWayToTheOneWhoAsksDecidesAndNotTheOneToThePlot() {
        int idle = CrewStock.HOLD + 1;
        var roof = new Hand<>("Apollo", true, 0, 1, false, 54, idle, Promise.NONE, 0, 0);
        var yard = new Hand<>("Hades", true, 6, 1, false, 3, idle, Promise.NONE, 0, 0);
        assertSame(roof, CrewStock.donor(List.of(roof, yard), 3, CrewStock.YARD), "over the plot, twelve blocks up");
        var way = Map.of("Apollo", 27.0, "Hades", 5.0);
        assertSame(yard, CrewStock.donor(List.of(roof, yard), 3, CrewStock.YARD, hand -> way.get(hand.who()), hand -> true));
        assertSame(roof, CrewStock.donor(List.of(roof, yard), 16, CrewStock.YARD, hand -> way.get(hand.who()), hand -> true), "the whole need is worth the way");
    }

    @Test void aNeighbourIsNotAskedForWhatItsOwnHouseStillNeeds() {
        var recipes = List.of(new SchematicMaterials.Recipe("sandstone", SchematicMaterials.Kind.CRAFT, "sandstone", 1, 2, 2,
                List.of(List.of("sand"), List.of("sand"), List.of("sand"), List.of("sand"))));
        assertTrue(CrewStock.uses("sandstone", Map.of("sandstone", 3), recipes));
        assertTrue(CrewStock.uses("sand", Map.of("sandstone", 3), recipes));
        assertFalse(CrewStock.uses("sand", Map.of("sandstone", 0, "spruce_planks", 9), recipes));
        assertTrue(CrewStock.personal("white_bed") && CrewStock.personal("torch") && !CrewStock.personal("sandstone"));
    }

    @Test void aHolderWithoutAWayIsPassedOverForTheNextOne() {
        var roof = new Hand<>("Hades", true, 2, 1, false, 40, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        var yard = new Hand<>("Iris", true, 9, 1, false, 4, CrewStock.HOLD + 1, Promise.NONE, 0, 0);
        assertSame(roof, CrewStock.donor(List.of(roof, yard), 4, CrewStock.YARD));
        assertSame(yard, CrewStock.donor(List.of(roof, yard), 4, CrewStock.YARD, hand -> hand != roof));
        assertNull(CrewStock.donor(List.of(roof), 4, CrewStock.YARD, hand -> false));
    }

    @Test void noMoreThanThreeWaysAreLookedUpForOneRequest() {
        var many = new java.util.ArrayList<Hand<String>>();
        for (int i = 0; i < 10; i++) many.add(new Hand<>("a" + i, true, i, 1, false, 8, CrewStock.HOLD + 1, Promise.NONE, 0, 0));
        var asked = new java.util.ArrayList<String>();
        assertNull(CrewStock.donor(many, 8, CrewStock.YARD, hand -> { asked.add(hand.who()); return false; }));
        assertEquals(List.of("a0", "a1", "a2"), asked);
    }

    @Test void whoLaysBoardsStillSparesSixForAFire() {
        // The lodge of the 25th: twelve who asked for wood were sent away because its owner had just laid some, and nobody got any.
        assertFalse(CrewStock.keeps(true, true, 0));
        assertTrue(CrewStock.keeps(true, false, 0));
        assertTrue(CrewStock.keeps(true, false, CrewStock.HOLD));
        assertFalse(CrewStock.keeps(true, false, CrewStock.HOLD + 1));
        assertFalse(CrewStock.keeps(false, false, 0), "earth and coal are nobody's next block");
    }

    @Test void twoRestsJoinWhenTheyMakeOneTurnTogether() {
        assertTrue(CrewStock.joins(2, 2, 4));
        assertTrue(CrewStock.joins(1, 3, 4));
        assertFalse(CrewStock.joins(1, 2, 4), "still too few");
        assertFalse(CrewStock.joins(0, 3, 4));
        assertFalse(CrewStock.joins(2, 4, 4), "the other one makes it alone");
        assertFalse(CrewStock.joins(5, 3, 4), "this one does");
        // Two, one and one: the largest pack takes them one after the other.
        assertTrue(CrewStock.joins(2, 1, 4, 4, false));
        assertFalse(CrewStock.joins(1, 2, 4, 4, true));
        assertFalse(CrewStock.joins(2, 1, 4, 3, true), "all of them are too few");
        assertTrue(CrewStock.joins(1, 1, 4, 4, true));
        assertFalse(CrewStock.joins(1, 1, 4, 4, false), "one of the two");
        assertTrue(CrewStock.joins(1, 3, 4, 4, false), "together they are enough");
        assertFalse(CrewStock.joins(4, 1, 4, 5, true));
    }

    /** The last four stones of a house once lay in three packs, so the old way stays for the end. */
    @Test void nobodyWaitsForThreeBurntStonesWhileThereIsOtherWork() {
        assertFalse(CrewStock.waitsForRest(true, false));
        assertTrue(CrewStock.waitsForRest(true, true));
        assertTrue(CrewStock.waitsForRest(false, false), "raw stones for a furnace, as before");
    }
}
