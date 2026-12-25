package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SupportPlan.Body;
import org.junit.jupiter.api.Test;

class SupportPlanTest {
    /** Full blocks over a floor at y = -1, and cells nobody has seen. */
    private static final class Site implements SchematicRoute.Ground {
        final Set<Cell> solid = new HashSet<>(), hidden = new HashSet<>();

        void block(int x, int y, int z) { solid.add(new Cell(x, y, z)); }

        private boolean full(Cell c) { return c.y() < 0 || solid.contains(c); }
        @Override public boolean known(Cell c) { return !hidden.contains(c); }
        @Override public boolean clear(Cell c) { return known(c) && !full(c); }
        @Override public boolean floor(Cell feet) { var below = feet.offset(0, -1, 0); return known(below) && full(below); }
        @Override public double stand(Cell feet) {
            return clear(feet) && clear(feet.offset(0, 1, 0)) && floor(feet) ? feet.y() : Double.NaN;
        }
    }

    /** A house of 7x7 with walls to y = 7 and no roof yet. */
    private static Site house() {
        var site = new Site();
        for (int y = 0; y < 8; y++) for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++)
            if ((x == 0 || x == 6 || z == 0 || z == 6) && !(z == 0 && x == 3 && y < 2)) site.block(x, y, z);
        return site;
    }

    @Test
    void looksFirstAtTheAirRightBesideTheWorkAndLeavesOutClosedColumns() {
        var site = house();
        var target = new Cell(3, 8, 6);
        for (int x = -6; x <= 12; x++) for (int y = 6; y <= 12; y++) for (int z = 7; z <= 12; z++) site.hidden.add(new Cell(x, y, z));
        var unseen = SupportPlan.unseen(site, target, 0);
        assertFalse(unseen.isEmpty());
        assertTrue(unseen.stream().allMatch(c -> c.z() > 6 && c.y() == 9), unseen.toString());
        assertTrue(Math.hypot(unseen.getFirst().x() - 3, unseen.getFirst().z() - 6) <= 2, unseen.toString());
        // The top of it is seen and closed. Whatever is under it does not matter.
        site.hidden.remove(new Cell(3, 9, 7));
        site.block(3, 9, 7);
        assertTrue(SupportPlan.unseen(site, target, 0).stream().noneMatch(c -> c.x() == 3 && c.z() == 7));
        site.hidden.clear();
        assertTrue(SupportPlan.unseen(site, target, 0).isEmpty());
    }

    @Test
    void goesRoundToTheSideNobodyHasSeenAndNotToItsOwn() {
        var min = new Cell(0, 0, 0);
        var max = new Cell(6, 0, 6);
        var target = new Cell(3, 5, 6);
        var north = new Cell(3, 0, -4);
        assertEquals(new Cell(3, 0, 10), SupportPlan.lookout(List.of(new Cell(3, 6, 7)), target, north, min, max, 4));
        assertNull(SupportPlan.lookout(List.of(new Cell(3, 6, 7)), target, new Cell(2, 0, 9), min, max, 4));
        assertNull(SupportPlan.lookout(List.of(new Cell(3, 6, 5)), target, north, min, max, 4), "Only unseen air inside the house");
        // Of two such sides the nearer one.
        assertEquals(new Cell(-4, 0, 6), SupportPlan.lookout(List.of(new Cell(3, 6, 7), new Cell(-1, 6, 6)), target, new Cell(-4, 0, -4), min, max, 4));
    }

    /** The corner of a lodge: a column under the edge of the roof, and beside its top the last log of the wall. */
    @Test
    void takesAPlannedSupportAwayFromTheTopOnceItsOwnBlockStands() {
        java.util.function.Predicate<Cell> column = c -> c.x() == 1 && c.z() == 1 && c.y() >= 0 && c.y() <= 7;
        var log = new Cell(2, 7, 1);
        var top = new Cell(1, 7, 1);
        assertTrue(SupportPlan.spent(top, true, column, log::equals, log::equals), "The log has the next one in its row");
        assertFalse(SupportPlan.spent(top, false, column, log::equals, log::equals), "Its own block is open");
        assertFalse(SupportPlan.spent(new Cell(1, 6, 1), true, column, c -> false, c -> false), "More of the column above it");
        assertTrue(SupportPlan.spent(top, true, column, c -> false, c -> false));
    }

    @Test
    void leavesAPlannedSupportThatIsTheOnlyFaceOfAnOpenBlock() {
        var top = new Cell(1, 7, 1);
        for (var open : List.of(new Cell(2, 7, 1), new Cell(0, 7, 1), new Cell(1, 7, 2), new Cell(1, 7, 0), new Cell(1, 8, 1), new Cell(1, 6, 1)))
            assertFalse(SupportPlan.spent(top, true, top::equals, open::equals, c -> false), open.toString());
        assertTrue(SupportPlan.spent(top, true, top::equals, new Cell(3, 7, 1)::equals, c -> false), "Not beside it");
    }

    @Test
    void waitsForOneBodyUpToTheLimitAndNoLonger() {
        var support = new Cell(2, 3, 2);
        var guest = new java.util.UUID(0, 1);
        var stays = new SupportPlan.Stay();
        for (int now = 100; now < 100 + SupportPlan.Stay.LIMIT; now += 60) assertFalse(stays.over(support, guest, now), "At " + now);
        assertFalse(stays.over(support, guest, 99 + SupportPlan.Stay.LIMIT));
        assertTrue(stays.over(support, guest, 100 + SupportPlan.Stay.LIMIT));
        // Another support has its own count.
        assertFalse(stays.over(new Cell(5, 3, 2), guest, 100 + SupportPlan.Stay.LIMIT));
    }

    @Test
    void countsAnewForAnotherBodyAndAfterABreak() {
        var support = new Cell(2, 3, 2);
        var stays = new SupportPlan.Stay();
        for (int now = 0; now <= 1140; now += 60) assertFalse(stays.over(support, new java.util.UUID(0, 1), now));
        assertFalse(stays.over(support, new java.util.UUID(0, 2), 1200), "Somebody else");
        for (int now = 1260; now <= 2340; now += 60) assertFalse(stays.over(support, new java.util.UUID(0, 2), now));
        assertFalse(stays.over(support, new java.util.UUID(0, 2), 2340 + SupportPlan.Stay.GAP + 1), "Was away meanwhile");
    }

    @Test
    void leavesASupportWhileSomebodyStandsOnItOrOnWhatItCarries() {
        var site = new Site();
        for (int y = 0; y <= 3; y++) site.block(2, y, 2);
        java.util.function.Predicate<Cell> own = c -> c.x() == 2 && c.z() == 2 && c.y() >= 0 && c.y() <= 3;
        var onTop = List.of(new Body(2.5, 4, 2.5));
        assertTrue(SupportPlan.carries(site, new Cell(2, 3, 2), own, onTop));
        assertTrue(SupportPlan.carries(site, new Cell(2, 0, 2), own, onTop), "The foot of the same pillar");
        assertTrue(SupportPlan.carries(site, new Cell(2, 3, 2), own, List.of(new Body(2.5, 5.1, 2.5))), "In a jump");
        assertTrue(SupportPlan.carries(site, new Cell(2, 3, 2), own, List.of(new Body(3.2, 4, 2.5))), "Over the edge");
        assertFalse(SupportPlan.carries(site, new Cell(2, 3, 2), own, List.of(new Body(2.5, 0, 3.6))), "Beside it on the ground");
        // Leaning over it from finished footing.
        site.block(3, 3, 2);
        assertFalse(SupportPlan.carries(site, new Cell(2, 3, 2), own, List.of(new Body(3.2, 4, 2.5))));
    }

    @Test
    void leavesAStepInAHoleOfTheFieldAsGround() {
        var site = new Site();
        // A shaft of two cells in ground that reaches up to y = 1, and a step in one of them.
        for (int x = -1; x <= 2; x++) for (int z = -1; z <= 1; z++) for (int y = 0; y < 2; y++) if (z != 0 || x < 0 || x > 1) site.block(x, y, z);
        assertTrue(SupportPlan.fills(site, new Cell(0, 0, 0)));
        // The post of a crew stands free, and one beside a wall as well.
        assertFalse(SupportPlan.fills(site, new Cell(0, 2, 0)));
        assertFalse(SupportPlan.fills(site, new Cell(5, 0, 5)));
        assertFalse(SupportPlan.fills(site, new Cell(3, 0, 0)));
        // What nobody has seen is not taken for air.
        for (var c : List.of(new Cell(6, 0, 5), new Cell(4, 0, 5))) site.hidden.add(c);
        assertTrue(SupportPlan.fills(site, new Cell(5, 0, 5)));
    }
}
