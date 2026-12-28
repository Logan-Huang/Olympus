package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class FireKitTest {
    @Test void whoeverHasNoWoodGivesTheJobToEachMateOnceAndGoesInTheEnd() {
        var kit = new FireKit();
        assertTrue(kit.gives("Hestia", false));
        assertFalse(kit.gives("Hestia", false), "she was told and has not gone");
        assertTrue(kit.gives("Apollo", false));
        assertFalse(kit.gives("Apollo", false), "nobody is left, so this one goes for wood");
        assertTrue(kit.gives("Hestia", true), "she is on the way after all");
        assertTrue(kit.gives("Hestia", false), "back at the wall with some more");
        kit.lit();
        assertTrue(kit.gives("Apollo", false), "that was about another load");
    }

    @Test void aMateWithMoreCoalThanItsOwnPiecesNeedLightsTheFireOfSomebodyElse() {
        assertTrue(FireKit.coal(java.util.Map.of("coal", 5, "sand", 10)));
        assertTrue(FireKit.coal(java.util.Map.of("coal", 1)));
        assertFalse(FireKit.coal(java.util.Map.of("coal", 2, "sand", 10)), "that is for its own ten");
        assertFalse(FireKit.coal(java.util.Map.of("oak_planks", 64)), "boards are counted elsewhere");
    }

    @Test void oneSetsOutForEachFurnaceThatIsFree() {
        assertTrue(FireKit.free(1, 0));
        assertFalse(FireKit.free(1, 1), "a mate is on the way to it");
        assertTrue(FireKit.free(3, 2));
        assertFalse(FireKit.free(0, 0));
    }

    @Test void nobodyWalksForOnePieceOnTopUnlessThatIsAllThereIs() {
        assertFalse(FireKit.worth(1, 44, 30));
        assertTrue(FireKit.worth(4, 44, 30));
        assertTrue(FireKit.worth(1, 1, 30), "the last one of the pack");
        assertTrue(FireKit.worth(1, 44, 1), "the last one of the house");
        assertTrue(FireKit.worth(1, 44, 0));
        assertFalse(FireKit.worth(0, 44, 1));
    }

    @Test void sandMakesAFurnaceOnlyOutOfStonesThatAreThere() {
        assertFalse(FireKit.makes(19, 0, 735), "those who have the stones make it");
        assertTrue(FireKit.makes(19, 8, 735));
        assertTrue(FireKit.makes(0, 0, 735), "no fire at all yet");
        assertTrue(FireKit.makes(1, 0, 0), "a house in the desert: nobody has any");
        assertTrue(FireKit.makes(1, 0, FireKit.LIES - 1), "a few in many packs make none");
    }
}
