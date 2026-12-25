package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteWaysTest {
    private static final Cell MIN = new Cell(-6, -1, -6), MAX = new Cell(14, 14, 14);

    /** Flat ground at y = 0 with a solid house on it, eight long, six wide and five high. */
    private static final class Yard implements SchematicRoute.Ground, SiteWays.House {
        final Set<Cell> solid = new HashSet<>(), planned = new HashSet<>(), unseen = new HashSet<>();
        Yard() { for (int x = 0; x < 8; x++) for (int z = 0; z < 6; z++) for (int y = 0; y < 5; y++) solid.add(new Cell(x, y, z)); }
        boolean solid(Cell c) { return c.y() < 0 || solid.contains(c); }
        @Override public double stand(Cell feet) {
            return known(feet) && solid(feet.offset(0, -1, 0)) && clear(feet) && clear(feet.offset(0, 1, 0)) ? feet.y() : Double.NaN;
        }
        @Override public boolean clear(Cell cell) { return known(cell) && !solid(cell); }
        @Override public boolean known(Cell cell) { return !unseen.contains(cell); }
        @Override public int top(int x, int z) { return x >= 0 && z >= 0 && x < 8 && z < 6 ? 5 : Integer.MIN_VALUE; }
        @Override public boolean room(int x, int y, int z) { return clear(new Cell(x, y, z)) && !planned.contains(new Cell(x, y, z)); }
    }

    @Test void onePillarLeadsOntoTheWholeRoof() {
        var yard = new Yard();
        var ways = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, MIN, MAX);
        assertNull(ways.to(3, 0, -5).board());
        assertEquals(2 * StationPlan.WALK, ways.to(3, 0, -5).ticks());
        assertEquals(8, ways.to(3, 0, -5).climb());
        for (int x = 0; x < 8; x++) for (int z = 0; z < 6; z++) {
            var way = ways.to(x, 5, z);
            assertNotNull(way.board());
            assertEquals(0, way.climb());
            assertEquals(5, way.board()[1].y() - way.board()[0].y());
        }
        assertEquals(new Cell(3, 0, -1), ways.to(3, 5, 0).board()[0]);
    }

    @Test void aFewPlacesWithNoWayOutAreAPocket() {
        var yard = new Yard();
        assertFalse(SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 0, MIN, MAX).pocket(3, 0, -3, 8));
        // Two cells between banks of two blocks.
        for (int x = 2; x <= 5; x++) for (int z = -4; z <= -2; z++) for (int y = 0; y < 2; y++)
            if (z != -3 || x == 2 || x == 5) yard.solid.add(new Cell(x, y, z));
        var ways = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 0, MIN, MAX);
        assertEquals(2, ways.places());
        assertTrue(ways.pocket(3, 0, -3, 8));
        assertTrue(ways.pocket(4, 0, -3, 8));
        // It has got away from there meanwhile.
        assertFalse(ways.pocket(8, 0, -3, 8));
        assertFalse(ways.pocket(3, 0, -3, 1));
    }

    private static boolean closed(Yard yard, Cell here) { return SiteWays.closed(yard, here, here.y(), 8, MIN, MAX); }

    /** As on the first ticks in an open field: six places have been looked at, and behind them the ground goes on. */
    @Test void groundThatNobodyHasLookedAtDoesNotCloseAnybodyIn() {
        var yard = new Yard();
        for (int x = -7; x <= 15; x++) for (int y = -7; y <= 15; y++) for (int z = -7; z <= 15; z++)
            if (x < 2 || x > 4 || z < -4 || z > -3) yard.unseen.add(new Cell(x, y, z));
        var here = new Cell(3, 0, -4);
        var ways = SiteWays.walking(yard, yard, here, 0, 0, MIN, MAX);
        assertEquals(6, ways.places());
        assertTrue(ways.pocket(3, 0, -4, 8));
        assertFalse(closed(yard, here));
        // A wall in plain view all round does, whatever lies behind it.
        for (int x = 1; x <= 5; x++) for (int z = -5; z <= -2; z++) for (int y = 0; y < 2; y++) if (x == 1 || x == 5 || z == -5 || z == -2) {
            yard.unseen.remove(new Cell(x, y, z));
            yard.solid.add(new Cell(x, y, z));
        }
        assertTrue(closed(yard, here));
        // And in the open field it is over once somebody has looked round.
        assertFalse(closed(new Yard(), here));
    }

    /** On top of a tower it takes a look down on every side. */
    @Test void aLedgeIsOneOnceSomebodyHasLookedDown() {
        var yard = new Yard();
        for (int y = 0; y < 6; y++) yard.solid.add(new Cell(-4, y, -4));
        assertTrue(closed(yard, new Cell(-4, 6, -4)));
        yard.unseen.add(new Cell(-3, 4, -4));
        assertFalse(closed(yard, new Cell(-4, 6, -4)));
    }

    /** One block up is a way out where there is room above it. */
    @Test void aLowBankIsNoEndBeforeSomebodyHasLookedOverIt() {
        var yard = new Yard();
        for (int x = 2; x <= 4; x++) for (int z = -5; z <= -3; z++) if (x != 3 || z != -4) for (int y = 0; y < 2; y++) yard.solid.add(new Cell(x, y, z));
        var here = new Cell(3, 0, -4);
        assertTrue(closed(yard, here));
        yard.solid.remove(new Cell(4, 1, -4));
        yard.unseen.add(new Cell(4, 2, -4));
        assertFalse(closed(yard, here));
    }

    @Test void knowsHowFarItIsToABlockWithoutAnotherSearch() {
        var yard = new Yard();
        var ways = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, MIN, MAX);
        assertEquals(0, ways.blocks(3, -3));
        double near = ways.blocks(3, 2), far = ways.blocks(8, 6);
        assertTrue(near > 0 && far > near && far < 20, near + " and " + far);
        assertTrue(Double.isNaN(ways.blocks(400, 400)));
    }

    @Test void withoutMaterialOrRoomForThePillarNobodyGetsUp() {
        var yard = new Yard();
        assertTrue(SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 4, MIN, MAX).boarded().isEmpty());
        for (int x = -1; x <= 8; x++) for (int z = -1; z <= 6; z++) yard.planned.add(new Cell(x, 3, z));
        assertTrue(SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, MIN, MAX).boarded().isEmpty());
    }

    @Test void noPillarStartsInACellThatTakesNoBlock() {
        var yard = new Yard();
        // Two layers of snow: one can stand there, but a block goes on top of them and not into the cell.
        yard.planned.add(new Cell(3, 0, -1));
        var ways = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, MIN, MAX);
        assertNotNull(ways.to(3, 5, 0).board());
        for (int x = 0; x < 8; x++) for (int z = 0; z < 6; z++) assertNotEquals(new Cell(3, 0, -1), ways.to(x, 5, z).board()[0]);
    }

    @Test void theCrewKnowsTheRoofItLaidEvenIfNobodyHasLookedOverIt() {
        var yard = new Yard();
        for (int x = 0; x < 8; x++) for (int z = 0; z < 6; z++) for (int y = 5; y < 8; y++) yard.unseen.add(new Cell(x, y, z));
        var ways = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, MIN, MAX);
        assertNotNull(ways.to(4, 5, 3).board());
        // From the top it sees for itself.
        assertNull(SiteWays.perched(yard, new Cell(3, 5, -1), 5, new Cell(3, 0, -1), new Cell(3, 5, -1), 8, MIN, MAX).to(4, 5, 3));
    }

    @Test void fromAPillarTheGroundIsTheWayDownAndTheRoofIsNot() {
        var yard = new Yard();
        Cell foot = new Cell(3, 0, -1), top = new Cell(3, 5, -1);
        for (int y = 0; y < 5; y++) yard.solid.add(new Cell(3, y, -1));
        var ways = SiteWays.perched(yard, top, 5, foot, top, 4, MIN, MAX);
        assertFalse(ways.to(3, 5, 4).down());
        assertEquals(5 * StationPlan.WALK, ways.to(3, 5, 4).ticks());
        assertEquals(0, ways.to(3, 5, 4).climb());
        assertEquals(4, ways.to(3, 5, -1).climb());
        assertTrue(ways.to(3, 0, -4).down());
        assertTrue(ways.to(3, 0, -4).ticks() >= 5 * StationPlan.DOWN);
        // From the far end of the roof it also has to walk back.
        assertTrue(SiteWays.perched(yard, new Cell(3, 5, 5), 5, foot, top, 4, MIN, MAX).to(3, 0, -4).ticks()
                > ways.to(3, 0, -4).ticks() + 5 * StationPlan.WALK);
    }

    /** A builder left on the roof leaves the door to the others, and the one below takes the roof over a pillar. */
    @Test void fromTheRoofThereIsNoWayToTheDoor() {
        var yard = new Yard();
        var above = SiteWays.walking(yard, yard, new Cell(3, 5, 3), 5, 8, MIN, MAX);
        assertTrue(above.whole());
        assertEquals(48, above.places());
        assertTrue(above.near(7, 6, 0));
        assertFalse(above.near(7, 1, 0) || above.near(3, -1, -1));
        var below = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, MIN, MAX);
        assertTrue(below.near(7, 0, 0) && below.near(3, 9, 3));
        assertFalse(below.near(40, 0, 0));
        // From its own pillar the ground is a way as well.
        for (int y = 0; y < 5; y++) yard.solid.add(new Cell(3, y, -1));
        assertTrue(SiteWays.perched(yard, new Cell(3, 5, -1), 5, new Cell(3, 0, -1), new Cell(3, 5, -1), 4, MIN, MAX).near(7, 0, 0));
    }

    @Test void aSearchThatStoppedAtItsLimitSaysNothingAboutTheRest() {
        var yard = new Yard();
        var ways = SiteWays.walking(yard, yard, new Cell(3, 0, -3), 0, 8, new Cell(-40, -1, -40), new Cell(60, 14, 60));
        assertFalse(ways.whole());
    }
}
