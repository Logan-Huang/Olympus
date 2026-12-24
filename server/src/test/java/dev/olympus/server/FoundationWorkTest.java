package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class FoundationWorkTest {
    private static final double EYE = 1.62, REACH = 5;

    /** Sound ground below a floor at zero. Walls stand where the test puts them. Cells in {@code hidden} were never seen. */
    private static final class Site implements FoundationWork.View {
        final Set<Cell> solid = new HashSet<>(), dug = new HashSet<>(), missing = new HashSet<>(), hidden = new HashSet<>();
        int asked;

        @Override public boolean open(Cell at) {
            asked++;
            return !hidden.contains(at) && !solid.contains(at) && (at.y() >= 0 || dug.contains(at));
        }
        @Override public boolean solid(Cell at) { return !hidden.contains(at) && !open(at); }
        @Override public boolean missing(Cell at) { return missing.contains(at); }
        void tiles(int fromX, int fromZ, int toX, int toZ) {
            for (int x = fromX; x <= toX; x++) for (int z = fromZ; z <= toZ; z++) missing.add(new Cell(x, 0, z));
        }
        void lay(Cell tile) { missing.remove(tile); solid.add(tile); }
    }

    /** A wall from one block up along z = 0, a hillside behind it, and two rows of the floor still open. */
    private static Site lip() {
        var site = new Site();
        for (int x = -3; x <= 7; x++) for (int y = 0; y <= 4; y++) {
            site.solid.add(new Cell(x, y, -1));
            if (y > 0) site.solid.add(new Cell(x, y, 0));
        }
        for (int x : new int[]{-1, 5}) for (int z = 0; z <= 1; z++) site.solid.add(new Cell(x, 0, z));
        for (int x = 0; x <= 4; x++) site.solid.add(new Cell(x, 0, 2));
        site.tiles(0, 0, 4, 1);
        return site;
    }

    @Test
    void theTileUnderAWallComesBeforeTheOneThatShowsIt() {
        var site = lip();
        assertTrue(new FoundationWork(site).seals(new Cell(2, 0, 1)));
        assertFalse(new FoundationWork(site).seals(new Cell(2, 0, 0)));
        site.lay(new Cell(2, 0, 0));
        assertFalse(new FoundationWork(site).seals(new Cell(2, 0, 1)));
    }

    @Test
    void aFloorUnderWallsIsNeverLockedAndNeverSealed() {
        // Everything but one row lies under a roof one block up, so most tiles have no view of their own.
        var site = new Site();
        site.tiles(0, 0, 4, 4);
        for (int x = -1; x <= 5; x++) for (int z = -1; z <= 5; z++) {
            if (z < 4 || x < 0 || x > 4 || z > 4) site.solid.add(new Cell(x, 1, z));
            if (x < 0 || x > 4 || z < 0 || z > 4) site.solid.add(new Cell(x, 0, z));
        }
        var work = new FoundationWork(site);
        while (!site.missing.isEmpty()) {
            var free = new ArrayList<Cell>();
            for (var tile : site.missing) if (!work.seals(tile)) free.add(tile);
            assertFalse(free.isEmpty(), "Every tile waits for another one: " + site.missing);
            free.sort((a, b) -> a.x() != b.x() ? a.x() - b.x() : b.z() - a.z());
            site.lay(free.getFirst());
            for (var left : site.missing) assertTrue(daylight(site, left), left + " was shut in by " + free.getFirst());
        }
    }

    private static boolean daylight(Site site, Cell from) {
        var seen = new HashSet<>(Set.of(from));
        var queue = new ArrayList<>(seen);
        for (int i = 0; i < queue.size(); i++) {
            var at = queue.get(i);
            if (site.open(at.offset(0, 1, 0))) return true;
            for (var next : List.of(at.offset(1, 0, 0), at.offset(-1, 0, 0), at.offset(0, 0, 1), at.offset(0, 0, -1)))
                if (site.open(next) && seen.add(next)) queue.add(next);
        }
        return false;
    }

    @Test
    void anOpenFloorHasNoOrderAndNothingToFill() {
        var site = new Site();
        site.tiles(0, 0, 6, 6);
        var work = new FoundationWork(site);
        for (var tile : site.missing) assertFalse(work.seals(tile));
        assertNull(work.next(List.of(), new Cell(3, 0, 3), 0, gap -> 0, false));
        assertNull(work.next(List.of(), new Cell(3, 0, 3), 0, gap -> 0, true));
    }

    @Test
    void aGapUnderALipShowsFromBesideItOnly() {
        var site = lip();
        var gap = new Cell(2, -1, 0);
        site.dug.add(gap);
        var work = new FoundationWork(site);
        var far = new Cell(2, 1, 4);
        var beside = new Cell(2, 0, 1);
        assertNull(work.vantage(List.of(far), EYE, REACH, gap));
        assertEquals(beside, work.vantage(List.of(far, beside), EYE, REACH, gap));
    }

    @Test
    void nobodyLooksThroughAFloorOrThroughCellsNobodySaw() {
        var site = lip();
        var gap = new Cell(2, -1, 0);
        var beside = new Cell(2, 0, 1);
        // The tile over the gap was never seen: nothing is known about what is behind it.
        site.hidden.add(new Cell(2, 0, 0));
        assertNull(new FoundationWork(site).vantage(List.of(beside), EYE, REACH, gap));
        site.hidden.clear();
        site.lay(new Cell(2, 0, 0));
        assertNull(new FoundationWork(site).vantage(List.of(beside, new Cell(2, 1, 1), new Cell(2, 1, 2)), EYE, REACH, gap));
        // A closed cavity one deeper stays unknown as well.
        var open = lip();
        assertNull(new FoundationWork(open).vantage(List.of(beside), EYE, REACH, new Cell(2, -2, 0)));
    }

    @Test
    void theSearchForAViewIsBounded() {
        var site = lip();
        var stances = new ArrayList<Cell>();
        for (int i = 0; i < 5000; i++) stances.add(new Cell(2, 1, 4));
        assertNull(new FoundationWork(site).vantage(stances, EYE, REACH, new Cell(2, -1, 0)));
        assertTrue(site.asked <= FoundationWork.STANCES * FoundationWork.POINTS.length * 32, "asked " + site.asked);
    }

    @Test
    void aMissedGapWaitsForTheWallsAndAConcealedOneComesFirst() {
        var site = lip();
        var work = new FoundationWork(site);
        var here = new Cell(2, 0, 4);
        var open = new Cell(2, -1, 1);
        var concealed = new Cell(2, -1, 0);
        var gaps = List.of(open, concealed);
        assertEquals(concealed, work.next(gaps, here, 0, gap -> 0, false));
        assertEquals(concealed, work.next(List.of(concealed), here, 0, gap -> FoundationWork.NEAR, false));
        var missed = Map.of(concealed, 2 * FoundationWork.NEAR);
        assertEquals(open, work.next(gaps, here, 0, gap -> missed.getOrDefault(gap, 0), false));
        assertEquals(concealed, work.next(gaps, here, 0, gap -> missed.getOrDefault(gap, 0), true));
        assertNull(work.next(List.of(concealed), here, 0, gap -> missed.getOrDefault(gap, 0), false));
        assertNotNull(work.next(List.of(concealed), here, 0, gap -> missed.getOrDefault(gap, 0), true));
    }

    @Test
    void aGapWithNothingToPutABlockAgainstWaitsForItsNeighbours() {
        var site = new Site();
        // A hollow two deep and five wide. Only its rim and its bottom have a face.
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) for (int y = -2; y < 0; y++) site.dug.add(new Cell(x, y, z));
        var work = new FoundationWork(site);
        var middle = new Cell(2, -1, 2);
        var here = new Cell(2, 0, 3);
        assertNull(work.next(List.of(middle), here, 0, gap -> 0, false));
        assertEquals(middle, work.next(List.of(middle), here, 0, gap -> 0, true));
        assertEquals(new Cell(0, -1, 0), work.next(List.of(middle, new Cell(0, -1, 0)), here, 0, gap -> 0, false));
        site.dug.remove(new Cell(2, -2, 2));
        assertEquals(middle, work.next(List.of(middle), here, 0, gap -> 0, false));
        // What nobody has seen is no face.
        site.hidden.add(new Cell(2, -2, 2));
        assertNull(work.next(List.of(middle), here, 0, gap -> 0, false));
    }

    @Test
    void aNeededSupportIsNeverGivenUpAndAFarMissCountsLess() {
        assertEquals(FoundationWork.NEAR, FoundationWork.miss(2, -1, 3));
        assertEquals(FoundationWork.FAR, FoundationWork.miss(2, -1, 9));
        assertFalse(FoundationWork.given(3 * FoundationWork.NEAR, 1, false));
        assertTrue(FoundationWork.given(4 * FoundationWork.NEAR, 1, false));
        assertFalse(FoundationWork.given(1000, 1, true));
        // One look from across the yard is no reason to leave the second layer out.
        assertFalse(FoundationWork.given(FoundationWork.FAR, 2, false));
        assertTrue(FoundationWork.given(FoundationWork.NEAR, 2, false));
    }

    @Test
    void oldBlocksUnderTheFloorAreInNobodysWay() {
        // The three cells of the stalled lodge, two below its floor.
        assertTrue(FoundationWork.remains(62, 64));
        assertTrue(FoundationWork.remains(63, 64));
        assertFalse(FoundationWork.remains(64, 64));
        assertFalse(FoundationWork.remains(70, 64));
    }
}
