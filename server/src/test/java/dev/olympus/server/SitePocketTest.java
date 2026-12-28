package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class SitePocketTest {
    /** Soil below zero, air above, with holes and blocks by position. */
    private static final class Plot implements SchematicRoute.Ground {
        final Set<Cell> holes = new HashSet<>(), blocks = new HashSet<>(), unseen = new HashSet<>();

        void hole(int x, int z, int deep) { for (int y = 1; y <= deep; y++) holes.add(new Cell(x, -y, z)); }

        private boolean solid(Cell c) { return blocks.contains(c) || c.y() < 0 && !holes.contains(c); }
        @Override public boolean known(Cell c) { return !unseen.contains(c); }
        @Override public boolean clear(Cell c) { return known(c) && !solid(c); }
        @Override public double stand(Cell c) {
            var below = c.offset(0, -1, 0);
            return clear(c) && clear(c.offset(0, 1, 0)) && known(below) && solid(below) ? c.y() : Double.NaN;
        }
    }

    private static boolean closes(Plot plot, Cell feet, Cell block) {
        return SitePocket.closes(plot, SitePocket.room(plot, feet, feet.y()), feet, feet.y(), block);
    }

    private static SitePocket.Room room(Plot plot, int x, int y, int z) { return SitePocket.room(plot, new Cell(x, y, z), y); }

    @Test
    void openGroundLeadsOutAndADeepHoleDoesNot() {
        var plot = new Plot();
        assertTrue(room(plot, 0, 0, 0).open());
        plot.hole(0, 0, 1);
        assertTrue(room(plot, 0, -1, 0).open(), "One block is a step");
        plot.hole(0, 0, 2);
        plot.hole(1, 0, 2);
        var pocket = room(plot, 0, -2, 0);
        assertFalse(pocket.open());
        assertEquals(Set.of(new Cell(0, -2, 0), new Cell(1, -2, 0)), pocket.cells());
        // A step in one of the two cells leads out.
        plot.blocks.add(new Cell(1, -2, 0));
        assertTrue(room(plot, 0, -2, 0).open());
    }

    @Test
    void unseenCellsAndDeepFallsAreNoWalls() {
        var plot = new Plot();
        plot.hole(0, 0, 2);
        plot.unseen.add(new Cell(1, -1, 0));
        assertTrue(room(plot, 0, -2, 0).open());
        var tower = new Plot();
        for (int y = 0; y < 6; y++) tower.blocks.add(new Cell(0, y, 0));
        assertTrue(room(tower, 0, 6, 0).open(), "A pillar is no pocket");
    }

    @Test
    void theLastFillBesideABodyClosesItsWayOut() {
        // A strip two blocks low, filled up around somebody from the yard.
        var plot = new Plot();
        for (int x = -3; x <= 3; x++) plot.hole(x, 0, 2);
        plot.hole(4, 0, 1);
        var feet = new Cell(0, -2, 0);
        assertTrue(SitePocket.room(plot, feet, -2).open());
        plot.blocks.add(new Cell(-1, -2, 0));
        plot.blocks.add(new Cell(-1, -1, 0));
        assertFalse(closes(plot, feet, new Cell(1, -2, 0)), "One block is still a step");
        plot.blocks.add(new Cell(1, -2, 0));
        var last = new Cell(1, -1, 0);
        assertTrue(closes(plot, feet, last));
        var out = SitePocket.out(plot, SitePocket.room(plot, feet, -2), feet, -2, last);
        assertEquals(new Cell(2, -2, 0), out, "Over the step and away from it");
        assertFalse(closes(plot, feet, new Cell(3, -2, 5)), "Far work goes on");
    }

    @Test
    void nobodyCapsAPocketWithSomebodyInIt() {
        var plot = new Plot();
        plot.hole(0, 0, 2);
        var feet = new Cell(0, -2, 0);
        assertTrue(closes(plot, feet, new Cell(0, 0, 0)));
        plot.hole(1, 0, 2);
        assertFalse(closes(plot, feet, new Cell(1, -2, 0)), "A teammate may put in a step");
        plot.hole(0, 0, 3);
        plot.hole(1, 0, 3);
        assertFalse(closes(plot, new Cell(0, -3, 0), new Cell(1, -3, 0)), "Or raise the floor one block at a time");
    }

    @Test
    void theOnlyStepStaysWhileSomebodyNeedsIt() {
        var plot = new Plot();
        plot.hole(0, 0, 2);
        plot.hole(1, 0, 2);
        var step = new Cell(1, -2, 0);
        plot.blocks.add(step);
        var feet = new Cell(0, -2, 0);
        assertTrue(SitePocket.strands(plot, SitePocket.room(plot, feet, -2), feet, -2, step));
        // With a second way up it can go, and nobody outside minds.
        plot.hole(0, 1, 1);
        assertFalse(SitePocket.strands(plot, SitePocket.room(plot, feet, -2), feet, -2, step));
        var outside = new Cell(3, 0, 0);
        assertFalse(SitePocket.strands(plot, SitePocket.room(plot, outside, 0), outside, 0, step));
    }

    @Test
    void aColumnInAHoleStaysUnderTheFeetAndOneBesideItComesDown() {
        var plot = new Plot();
        plot.hole(0, 0, 3);
        for (int y = -3; y < 2; y++) plot.blocks.add(new Cell(0, y, 0));
        var top = new Cell(0, 1, 0);
        // Down to a step below the rim, and no further.
        assertFalse(SitePocket.sinks(plot, room(plot, 0, 2, 0), top));
        plot.blocks.remove(top);
        plot.blocks.remove(new Cell(0, 0, 0));
        assertFalse(SitePocket.sinks(plot, room(plot, 0, 0, 0), new Cell(0, -1, 0)));
        plot.blocks.remove(new Cell(0, -1, 0));
        assertTrue(SitePocket.sinks(plot, room(plot, 0, -1, 0), new Cell(0, -2, 0)));
        // A hollow with a step out holds nobody.
        plot.hole(1, 0, 3);
        plot.hole(2, 0, 2);
        plot.hole(3, 0, 1);
        assertFalse(SitePocket.sinks(plot, room(plot, 0, -1, 0), new Cell(0, -2, 0)));
    }

    @Test
    void aFloorGoesOverAHoleButForItsLastOpening() {
        for (int deep : new int[]{3, 5}) {
            var plot = new Plot();
            for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) plot.hole(x, z, deep);
            var feet = new Cell(0, -deep, 0);
            for (var tile : new Cell[]{new Cell(1, -1, 0), new Cell(0, -1, 1), new Cell(1, -1, 1)}) {
                assertFalse(closes(plot, feet, tile), "There is an opening left");
                plot.blocks.add(tile);
            }
            assertTrue(closes(plot, feet, new Cell(0, -1, 0)));
            assertTrue(closes(plot, new Cell(1, -deep, 1), new Cell(0, -1, 0)), "Also from another corner of it");
        }
    }

    @Test
    void aPorchRoofIsALedgeAndGroundIsNot() {
        var plot = new Plot();
        for (int x = 0; x < 7; x++) {
            plot.blocks.add(new Cell(x, 3, 0));
            // The roof behind it is two higher.
            for (int y = 0; y < 6; y++) plot.blocks.add(new Cell(x, y, 1));
        }
        var feet = new Cell(2, 4, 0);
        assertTrue(SitePocket.room(plot, feet, 4).open(), "A fall is no wall");
        assertEquals(7, SitePocket.ledge(plot, feet, 4, 12).size());
        assertTrue(SitePocket.ledge(plot, feet, 4, 6).isEmpty());
        assertTrue(SitePocket.ledge(plot, new Cell(0, 0, -3), 0, 12).isEmpty());
        // With steps down it leads somewhere.
        plot.blocks.add(new Cell(7, 0, 0));
        plot.blocks.add(new Cell(7, 1, 0));
        assertTrue(SitePocket.ledge(plot, feet, 4, 12).isEmpty());
    }

    @Test
    void aDitchNobodyHasLookedIntoIsPlaceToLook() {
        // A floor of two places with walls round it, and a ditch three below it before the only door.
        var plot = new Plot();
        for (int z = -1; z <= 2; z++) for (int x = -1; x <= 1; x++) for (int y = 0; y <= 3; y++)
            if (y == 0 || x != 0 || z == 2) plot.blocks.add(new Cell(x, y, z));
        for (int x = -1; x <= 1; x++) for (int y = 0; y <= 3; y++) plot.blocks.remove(new Cell(x, y, -1));
        for (int x = -1; x <= 1; x++) plot.hole(x, -1, 2);
        plot.unseen.add(new Cell(0, -2, -1));
        var room = room(plot, 0, 1, 1);
        assertTrue(room.open(), "Nothing is concluded from hidden terrain");
        assertEquals(new Cell(0, 1, 0), room.edge());
        assertEquals(new Cell(0, 1, -1), room.beyond());
        plot.unseen.clear();
        room = room(plot, 0, 1, 1);
        assertFalse(room.open());
        assertEquals(5, room.cells().size());
        assertFalse(room.sunken(1));
        // The side of the ditch right under the sill shows from nowhere in the house. Somebody has to go down for that.
        plot.unseen.addAll(Set.of(new Cell(0, -2, 0), new Cell(0, -1, 0)));
        room = room(plot, 0, 1, 1);
        assertTrue(room.open());
        assertEquals(new Cell(0, -2, -1), room.edge());
        assertTrue(room.sunken(1));
        // A gap in the wall is nearer to hand.
        plot.unseen.addAll(Set.of(new Cell(1, 1, 1), new Cell(1, 2, 1)));
        assertEquals(new Cell(0, 1, 1), room(plot, 0, 1, 1).edge());
        assertFalse(room(plot, 0, 1, 1).sunken(1));
        plot.unseen.clear();
        // A fall seen to the end needs no look, and neither does open ground.
        for (int x = -1; x <= 1; x++) plot.hole(x, -1, 7);
        assertEquals(new SitePocket.Room(Set.of(new Cell(0, 1, 1), new Cell(0, 1, 0)), true), room(plot, 0, 1, 1));
        assertEquals(null, room(plot, 5, 0, 5).edge());
    }

    @Test
    void theOnlyDoorOfAWholeHouseIsAPlaceToLook() {
        // Eight by nine places inside, walls all round, one gap to the west and nobody has seen the ground before it.
        var plot = new Plot();
        for (int x = -1; x <= 8; x++) for (int z = -1; z <= 9; z++) for (int y = 0; y <= 2; y++)
            if ((x == -1 || x == 8 || z == -1 || z == 9) && !(x == -1 && z == 4)) plot.blocks.add(new Cell(x, y, z));
        plot.unseen.add(new Cell(-2, -1, 4));
        var feet = new Cell(6, 0, 7);
        assertEquals(null, SitePocket.room(plot, feet, 0).edge(), "More places than a hole has count as open ground");
        var house = SitePocket.room(plot, feet, 0, 600);
        assertEquals(new Cell(-1, 0, 4), house.edge());
        assertEquals(new Cell(-2, 0, 4), house.beyond());
        assertEquals(73, house.cells().size());
        // Seen, it is open ground like any other.
        plot.unseen.clear();
        assertEquals(null, SitePocket.room(plot, feet, 0, 600).edge());
    }

    /** The east gable of a lodge at the end: one place open in it beside the vent, the north slope of the roof, and a deep fall to both sides. */
    private static Plot gable() {
        var plot = new Plot();
        for (int z = -4; z <= 3; z++) for (int y = 0; y <= (z == 1 || z == 2 ? 7 : z == 0 ? 9 : 10); y++) plot.blocks.add(new Cell(0, y, z));
        for (int x = -6; x <= 1; x++) for (int k = 2; k <= 5; k++) plot.blocks.add(new Cell(x, 12 - k, -k));
        return plot;
    }
    private static final Cell GAP = new Cell(0, 10, 0);

    private static boolean perches(Plot plot, Cell feet, Cell block) { return SitePocket.perches(plot, feet, feet.y(), block, 3); }

    @Test
    void theRidgeWaitsForWhoeverStandsInTheLastGapUnderIt() {
        var plot = gable();
        var over = new Cell(0, 11, -1);
        assertFalse(closes(plot, GAP, over), "The deep fall on the open side counts as a way out there");
        assertTrue(perches(plot, GAP, over), "But nobody gets down that way");
        // Over the vent it may close, and beside the way up as well.
        assertFalse(perches(plot, GAP, new Cell(0, 11, 1)));
        assertFalse(perches(plot, GAP, new Cell(-1, 11, -1)));
        // It is called out to a place on the slope, and once there nothing keeps the ridge open.
        var out = SitePocket.off(plot, GAP, 10, over, 3);
        assertTrue(out != null && out.z() <= -2, "Called out to " + out);
        assertFalse(perches(plot, out, over));
        // Already caught: the rest of the ridge goes on, and only its own place stays open.
        plot.blocks.add(over);
        assertFalse(perches(plot, GAP, new Cell(0, 11, 1)));
    }

    @Test
    void whoeverWalksOnAWallHoldsUpNobody() {
        // A long wall ten blocks high. The next course begins beside the body, and it can still step up onto it.
        var plot = new Plot();
        for (int x = -6; x <= 6; x++) for (int y = 0; y < 10; y++) plot.blocks.add(new Cell(x, y, 0));
        assertFalse(perches(plot, GAP, new Cell(1, 10, 0)));
        // Two high on one side, and the other side is still a way.
        plot.blocks.add(new Cell(1, 10, 0));
        assertFalse(perches(plot, GAP, new Cell(1, 11, 0)));
        // On top of a lone post there never was one.
        var post = new Plot();
        for (int y = 0; y < 10; y++) post.blocks.add(new Cell(0, y, 0));
        assertFalse(perches(post, GAP, new Cell(1, 10, 0)));
        assertFalse(perches(post, GAP, new Cell(1, 11, 0)));
        // On the ground a wall right beside somebody is no matter.
        assertFalse(perches(new Plot(), new Cell(0, 0, 0), new Cell(1, 1, 0)));
    }
}
