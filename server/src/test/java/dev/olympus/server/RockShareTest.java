package dev.olympus.server;

import dev.olympus.server.RockShare.Diggers;
import dev.olympus.server.RockShare.Ground;
import dev.olympus.server.RockShare.Take;
import dev.olympus.server.ToolTurn.Has;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RockShareTest {
    @Test void pickaxesAreMadeAFewAtATimeWhileTheOthersDigEarth() {
        // 29 of 58 open cells were rock at the lodge, and fifteen dug.
        int rock = 0;
        while (RockShare.take(Has.WOOD, new Ground(29, 0, 58), new Diggers(14, rock, 14 - rock)) == Take.ROCK) rock++;
        assertEquals(8, rock);
    }

    @Test void everybodyWithWoodMakesOneWhenOnlyRockIsLeft() {
        assertEquals(Take.ROCK, RockShare.take(Has.WOOD, new Ground(45, 10, 45), new Diggers(7, 7, 0)));
        assertEquals(Take.ANY, RockShare.take(Has.WOOD, new Ground(2, 0, 2), new Diggers(1, 1, 0)));
    }

    @Test void whatTheWallNeedsComesFirstForWhoeverHasAPickaxe() {
        assertEquals(Take.STONE, RockShare.take(Has.TOOL, new Ground(20, 3, 60), new Diggers(8, 4, 4)));
        assertEquals(Take.ROCK, RockShare.take(Has.TOOL, new Ground(20, 0, 60), new Diggers(8, 4, 4)));
        // Everybody has one. Then the nearest cell is the best one.
        assertEquals(Take.ANY, RockShare.take(Has.TOOL, new Ground(20, 0, 60), new Diggers(8, 2, 0)));
    }

    @Test void nobodyWithoutWoodIsSentToTheRock() {
        assertEquals(Take.ANY, RockShare.take(Has.NOTHING, new Ground(45, 45, 45), new Diggers(3, 0, 3)));
        assertTrue(RockShare.leaves(Has.NOTHING, true));
        assertFalse(RockShare.leaves(Has.NOTHING, false));
        assertFalse(RockShare.leaves(Has.WOOD, true));
    }

    @Test void nobodyIsHeldWhereOnlyAPickaxeHelps() {
        assertFalse(RockShare.finds(Has.NOTHING, new Ground(30, 30, 30)));
        assertTrue(RockShare.finds(Has.WOOD, new Ground(30, 30, 30)));
        assertTrue(RockShare.finds(Has.NOTHING, new Ground(30, 20, 30)));
        assertTrue(RockShare.finds(Has.NOTHING, new Ground(30, 30, 80)));
        // Not looked at yet, or only a crown is left.
        assertTrue(RockShare.finds(Has.NOTHING, new Ground(0, 0, 0)));
    }

    @Test void whoeverIsDueAtAPitGoesAndTheOthersTakeThePlot() {
        assertFalse(RockShare.stays(Has.TOOL, true, true));
        assertTrue(RockShare.stays(Has.TOOL, true, false));
    }

    @Test void stoneThatNobodyCanGetAtNowKeepsNobody() {
        assertFalse(RockShare.stays(Has.TOOL, false, false));
        assertFalse(RockShare.stays(Has.WOOD, true, false));
    }

    /** While no stone is open, a pickaxe goes to the earth over the next one, and before the sandstone. Open stone comes first, and bare hands stay where they are. */
    @Test void aPickaxeUncoversTheNextStone() {
        var none = new RockShare.Diggers(4, 0, 4);
        assertEquals(RockShare.Take.SOIL, RockShare.take(ToolTurn.Has.TOOL, new RockShare.Ground(6, 0, 60), none, true));
        assertEquals(RockShare.Take.SOIL, RockShare.take(ToolTurn.Has.TOOL, new RockShare.Ground(0, 0, 60), none, true));
        assertEquals(RockShare.Take.STONE, RockShare.take(ToolTurn.Has.TOOL, new RockShare.Ground(6, 2, 60), none, true));
        assertEquals(RockShare.Take.ROCK, RockShare.take(ToolTurn.Has.TOOL, new RockShare.Ground(6, 0, 60), none, false));
        assertEquals(RockShare.Take.ANY, RockShare.take(ToolTurn.Has.NOTHING, new RockShare.Ground(0, 0, 60), none, true));
    }

    @Test void aPlaceIsClearedBeforeTheNextWalkOnceTheFirstStonesAreOut() {
        for (var take : new RockShare.Take[]{RockShare.Take.STONE, RockShare.Take.SOIL}) {
            assertTrue(RockShare.clearsHere(true, take, RockShare.FIRST));
            assertFalse(RockShare.clearsHere(true, take, RockShare.FIRST - 1), "the furnaces wait for these");
            assertFalse(RockShare.clearsHere(false, take, RockShare.FIRST), "a new place begins with the kind that this one is there for");
        }
        assertTrue(RockShare.clearsHere(true, RockShare.Take.ROCK, 0), "a plot without stones for the house");
        assertFalse(RockShare.clearsHere(true, RockShare.Take.ANY, 90), "that look was for everything already");
    }
}
