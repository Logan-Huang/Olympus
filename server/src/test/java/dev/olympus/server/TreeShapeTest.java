package dev.olympus.server;

import dev.olympus.server.TreeShape.Cell;
import dev.olympus.server.TreeShape.Look;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TreeShapeTest {
    private static final Cell ROOT = new Cell(0, 0, 0);

    /** A small drawn world. Everything not drawn is open air above y = 0 and soil below. */
    private static final class Drawing implements TreeShape.View {
        final Map<Cell, Look> cells = new HashMap<>();
        final Set<Cell> hidden = new HashSet<>();
        final Set<Cell> foliage = new HashSet<>();
        final Set<Cell> inside = new HashSet<>();

        Drawing put(Look look, int... xyz) {
            for (int i = 0; i < xyz.length; i += 3) cells.put(new Cell(xyz[i], xyz[i + 1], xyz[i + 2]), look);
            return this;
        }

        Drawing column(int x, int z, int from, int to) {
            for (int y = from; y <= to; y++) put(Look.LOG, x, y, z);
            return this;
        }

        @Override public Look at(Cell cell) {
            if (hidden.contains(cell)) return Look.HIDDEN;
            return cells.getOrDefault(cell, cell.y() < 0 ? Look.SOLID : Look.OPEN);
        }

        @Override public boolean ground(Cell cell) { return cell.y() < 0; }

        /** Logs in {@code foliage} have leaves all over their top. Those in {@code inside} also have them on every side. */
        @Override public int crowned(Cell cell) { return foliage.contains(cell) || inside.contains(cell) ? 8 : 0; }

        @Override public int wrapped(Cell cell) { return inside.contains(cell) ? 3 : 0; }

        Set<Cell> wood() {
            return cells.entrySet().stream().filter(e -> e.getValue() != Look.SOLID && e.getValue() != Look.OPEN)
                    .map(Map.Entry::getKey).collect(Collectors.toSet());
        }
    }

    private static TreeShape cutAt(Cell root, boolean thick, Drawing world) { return cutAt(root, thick, true, world); }

    private static TreeShape cutAt(Cell root, boolean thick, boolean limbs, Drawing world) {
        var shape = new TreeShape(root, thick, limbs);
        shape.cut(root);
        world.cells.remove(root);
        for (int i = 0; i < 40 && !shape.look(world, 96); i++) assertTrue(i < 39, "never settles");
        return shape;
    }

    /** After the first cut, every remaining log of the drawing is recorded and nothing else. */
    private static void assertTaken(Drawing world, boolean thick) {
        var standing = cutAt(ROOT, thick, world).standing();
        assertEquals(world.wood(), standing);
    }

    /** The bend starts one block up and the second fork leaves the trunk the other way. */
    private static Drawing acacia() {
        return new Drawing().column(0, 0, 0, 2).put(Look.LOG, 1, 3, 0, 2, 4, 0, 2, 5, 0, -1, 2, 0, -2, 3, 0);
    }

    @Test void bentAndForkedTrunkBelongsToOneTree() {
        var world = acacia();
        assertTaken(world, false);
    }

    @Test void trunkBendingRightAboveTheGroundIsFollowed() {
        var world = new Drawing().put(Look.LOG, 0, 0, 0, 1, 1, 0, 2, 2, 0, 2, 3, 0);
        assertTaken(world, false);
    }

    @Test void eitherForkLeadsDownToTheSameFoot() {
        var world = acacia();
        for (var start : List.of(new Cell(2, 5, 0), new Cell(-2, 3, 0), new Cell(0, 2, 0)))
            assertEquals(new TreeShape.Foot(ROOT, true), TreeShape.foot(start, true, world, 160));
    }

    @Test void footIsUnsureWhileTheTrunkIsOutOfSight() {
        var world = acacia();
        for (int y = 0; y <= 2; y++) world.hidden.add(new Cell(0, y, 0));
        var foot = TreeShape.foot(new Cell(2, 4, 0), true, world, 160);
        assertFalse(foot.sure());
        assertEquals(new Cell(1, 3, 0), foot.cell());
    }

    @Test void hangingRemnantHasItsLowestLogForAFoot() {
        var world = new Drawing().put(Look.LOG, 1, 4, 0, 2, 5, 0);
        assertEquals(new TreeShape.Foot(new Cell(1, 4, 0), true), TreeShape.foot(new Cell(2, 5, 0), true, world, 160));
    }

    @Test void abandonedCrownIsCertainThoughItsOwnLogsHideTheFarSide() {
        var world = new Drawing().column(0, 0, 3, 6);
        for (int y = 3; y <= 6; y++) for (int x = -1; x <= 1; x++) world.hidden.add(new Cell(x, y, 1));
        assertEquals(new TreeShape.Foot(new Cell(0, 3, 0), true), TreeShape.foot(new Cell(0, 3, 0), true, world, 160));
        // A trunk could stand there if the ground below is out of sight as well.
        for (int y = -2; y < 3; y++) world.hidden.add(new Cell(0, y, 1));
        assertFalse(TreeShape.foot(new Cell(0, 3, 0), true, world, 160).sure());
    }

    @Test void beamDoesNotLeadToThePostUnderIt() {
        var world = new Drawing().put(Look.LOG, 0, 4, 0, 0, 5, 0).put(Look.BEAM, 1, 4, 0).column(2, 0, 0, 3);
        assertEquals(new Cell(0, 4, 0), TreeShape.foot(new Cell(0, 5, 0), false, world, 160).cell());
    }

    @Test void giantTrunkHasFourColumns() {
        var world = new Drawing().column(0, 0, 0, 6).column(1, 0, 0, 6).column(0, 1, 0, 6).column(1, 1, 0, 6);
        assertTaken(world, true);
    }

    @Test void fourColumnsOfAThinSpeciesAreNotOneTrunk() {
        var world = new Drawing().column(0, 0, 0, 5).column(1, 0, 0, 5);
        assertEquals(Set.of(new Cell(0, 1, 0), new Cell(0, 2, 0), new Cell(0, 3, 0), new Cell(0, 4, 0), new Cell(0, 5, 0)),
                cutAt(ROOT, false, world).standing());
    }

    @Test void thirdColumnInARowIsNotPartOfAGiantTrunk() {
        var world = new Drawing().column(0, 0, 0, 4).column(1, 0, 0, 4).column(2, 0, 0, 4);
        var standing = cutAt(ROOT, true, world).standing();
        // Which neighbour completes the trunk does not matter. Never all three in one row.
        assertTrue(standing.stream().map(Cell::x).distinct().count() <= 2, standing::toString);
    }

    @Test void neighbouringTrunkStays() {
        var world = new Drawing().column(0, 0, 0, 5).column(1, 1, 0, 5);
        assertTrue(cutAt(ROOT, false, world).standing().stream().noneMatch(cell -> cell.x() == 1));
    }

    @Test void touchingCrownGoesToTheCloserTrunk() {
        // The neighbour stands four blocks away and one of its limbs reaches our own.
        var world = new Drawing().column(0, 0, 0, 5).column(4, 0, 0, 5).put(Look.LOG, 1, 5, 0, 2, 5, 0, 3, 5, 0);
        var standing = cutAt(ROOT, false, world).standing();
        assertTrue(standing.contains(new Cell(1, 5, 0)));
        assertFalse(standing.contains(new Cell(3, 5, 0)));
        assertTrue(standing.stream().noneMatch(cell -> cell.x() == 4));
    }

    @Test void postBesideTheTrunkStays() {
        var world = new Drawing().column(0, 0, 0, 5).column(1, 0, 0, 2);
        assertTrue(cutAt(ROOT, false, world).standing().stream().noneMatch(cell -> cell.x() == 1));
    }

    @Test void lowBeamStaysEvenUnderTheLeavesOfTheTree() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.BEAM, 1, 2, 0, 2, 2, 0);
        world.foliage.addAll(List.of(new Cell(1, 2, 0), new Cell(2, 2, 0)));
        assertTrue(cutAt(ROOT, false, world).standing().stream().noneMatch(cell -> cell.x() > 0));
    }

    @Test void shortStubInsideItsOwnLeavesIsTaken() {
        var world = new Drawing().column(0, 0, 0, 4).put(Look.BEAM, 1, 2, 0);
        world.inside.add(new Cell(1, 2, 0));
        assertTaken(world, false);
    }

    @Test void columnBetweenKnownLogsIsFilledIn() {
        var world = new Drawing().column(0, 0, 0, 5).column(1, 0, 0, 5);
        for (int y = 1; y <= 2; y++) world.hidden.add(new Cell(1, y, 0));
        var shape = cutAt(ROOT, true, world);
        for (int y : new int[] {0, 3, 4, 5}) {
            world.cells.remove(new Cell(1, y, 0));
            shape.cut(new Cell(1, y, 0));
        }
        world.hidden.clear();
        shape.lookAgain();
        shape.look(world, 600);
        assertEquals(world.wood(), shape.standing());
    }

    @Test void giantTrunkIsWholeFromEveryCorner() {
        for (var root : List.of(ROOT, new Cell(1, 0, 0), new Cell(0, 0, 1), new Cell(1, 0, 1))) {
            var world = new Drawing().column(0, 0, 0, 6).column(1, 0, 0, 6).column(0, 1, 0, 6).column(1, 1, 0, 6);
            var shape = cutAt(root, true, world);
            shape.lookAgain();
            shape.look(world, 600);
            assertEquals(world.wood(), shape.standing(), root::toString);
        }
    }

    @Test void lowBeamBesideARealLimbStays() {
        // The limb starts at the trunk by itself, so it does not vouch for the beam under it.
        var world = new Drawing().column(0, 0, 0, 5).put(Look.BEAM, 1, 1, 0).put(Look.LOG, 0, 3, 1, 0, 4, 1, 1, 3, 1);
        assertFalse(cutAt(ROOT, false, world).standing().contains(new Cell(1, 1, 0)));
    }

    @Test void beamUnderALowLimbStays() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.BEAM, 1, 1, 0, 2, 1, 0, 1, 2, 0, 2, 2, 0).put(Look.LOG, 3, 3, 0, 3, 4, 0);
        // The limb rests on it. Leaving both is better than cutting into somebody's frame.
        assertTrue(cutAt(ROOT, false, world).standing().stream().allMatch(cell -> cell.x() == 0));
    }

    @Test void lowLimbThatClimbsIsFollowed() {
        assertTaken(new Drawing().column(0, 0, 0, 2).put(Look.BEAM, 1, 2, 0, 2, 2, 0).put(Look.LOG, 2, 3, 0, 2, 4, 0), false);
        assertTaken(new Drawing().column(0, 0, 0, 2).put(Look.BEAM, 1, 2, 0).put(Look.LOG, 1, 3, 0, 1, 4, 0), false);
    }

    @Test void shortLowForkNeedsFoliageOnTop() {
        var fork = new Cell(-1, 1, 0);
        var bare = new Drawing().column(0, 0, 0, 5).put(Look.LOG, -1, 1, 0);
        assertFalse(cutAt(ROOT, false, bare).standing().contains(fork));
        var natural = new Drawing().column(0, 0, 0, 5).put(Look.LOG, -1, 1, 0);
        natural.foliage.add(fork);
        assertTrue(cutAt(ROOT, false, natural).standing().contains(fork));
    }

    @Test void columnHangingFromAGiantCrownIsTakenToItsEnd() {
        var world = new Drawing().column(0, 0, 0, 6).column(1, 0, 0, 6).column(0, 1, 0, 6).column(1, 1, 0, 6).column(-1, 0, 1, 5);
        var shape = cutAt(ROOT, true, world);
        // The upper part was cut before the lower end came into view.
        shape.lookAgain();
        shape.look(world, 600);
        assertEquals(world.wood(), shape.standing());
        var post = new Drawing().column(0, 0, 0, 6).column(-1, 0, 1, 2);
        assertTrue(cutAt(ROOT, false, post).standing().stream().allMatch(cell -> cell.x() == 0));
    }

    @Test void lowForkOfTwoLogsIsTakenWhole() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.LOG, -1, 1, 0, -2, 2, 0);
        world.foliage.add(new Cell(-2, 2, 0));
        assertTaken(world, false);
    }

    @Test void speciesWithoutSidewaysLogsNeverOwnsABeam() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.BEAM, 1, 5, 0, 2, 5, 0);
        assertTrue(cutAt(ROOT, false, false, world).standing().stream().noneMatch(cell -> cell.x() > 0));
        assertTrue(cutAt(ROOT, false, true, world).standing().contains(new Cell(2, 5, 0)));
    }

    @Test void highSidewaysLimbIsFollowed() {
        var world = new Drawing().column(0, 0, 0, 6).put(Look.BEAM, 1, 5, 0, 2, 5, 0, 3, 6, 0, 4, 6, 0, 5, 7, 0);
        assertTaken(world, false);
    }

    @Test void woodJoinedToCarpentryStays() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.JOINED, 1, 4, 0).put(Look.LOG, 2, 5, 0);
        assertTrue(cutAt(ROOT, false, world).standing().stream().noneMatch(cell -> cell.x() > 0));
    }

    @Test void nothingIsTakenAcrossAGap() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.LOG, 3, 5, 0);
        assertFalse(cutAt(ROOT, false, world).standing().contains(new Cell(3, 5, 0)));
    }

    @Test void hiddenLogIsRecordedOnlyOnceSeen() {
        var world = acacia();
        var fork = new Cell(-1, 2, 0);
        world.hidden.add(fork);
        var shape = cutAt(ROOT, false, world);
        assertFalse(shape.standing().contains(fork));
        assertFalse(shape.standing().contains(new Cell(-2, 3, 0)));
        world.hidden.clear();
        shape.lookAgain();
        assertTrue(shape.look(world, 400));
        assertEquals(world.wood(), shape.standing());
    }

    @Test void hiddenGapUnderALimbIsNotAssumed() {
        var world = new Drawing().column(0, 0, 0, 5).put(Look.LOG, 1, 4, 0);
        world.hidden.add(new Cell(1, 3, 0));
        assertFalse(cutAt(ROOT, false, world).standing().contains(new Cell(1, 4, 0)));
    }

    @Test void interruptedTreeIsPickedUpFromItsRecords() {
        var world = acacia();
        var shape = new TreeShape(ROOT, false, false);
        for (var cell : List.of(ROOT, new Cell(0, 1, 0), new Cell(0, 2, 0))) world.cells.remove(cell);
        shape.recall(List.of(ROOT, new Cell(0, 1, 0), new Cell(0, 2, 0)), List.of(new Cell(1, 3, 0)));
        assertTrue(shape.look(world, 600));
        assertEquals(world.wood(), shape.standing());
    }

    @Test void restoredGiantTrunkKeepsItsFarCorner() {
        // Three columns are down already. Only the records say that they were part of this trunk.
        var world = new Drawing().column(1, 1, 0, 6);
        var shape = new TreeShape(ROOT, true, false);
        var cut = new java.util.ArrayList<Cell>();
        for (int y = 0; y <= 6; y++) for (var foot : List.of(new Cell(0, y, 0), new Cell(1, y, 0), new Cell(0, y, 1))) cut.add(foot);
        shape.recall(cut, List.of());
        assertTrue(shape.look(world, 600));
        assertEquals(world.wood(), shape.standing());
    }

    @Test void logTakenBySomebodyElseIsForgotten() {
        var world = acacia();
        var shape = cutAt(ROOT, false, world);
        var taken = new Cell(2, 5, 0);
        world.cells.remove(taken);
        shape.gone(taken);
        shape.lookAgain();
        shape.look(world, 400);
        assertFalse(shape.standing().contains(taken));
    }

    @Test void spreadAndSizeStayBounded() {
        var world = new Drawing();
        for (int x = -20; x <= 20; x++) for (int z = -20; z <= 20; z++) world.put(Look.BEAM, x, 5, z);
        world.column(0, 0, 0, 5);
        var standing = cutAt(ROOT, false, world).standing();
        assertTrue(standing.size() <= TreeShape.LIMIT);
        assertTrue(standing.stream().allMatch(cell -> Math.abs(cell.x()) <= TreeShape.SPREAD && Math.abs(cell.z()) <= TreeShape.SPREAD));
    }
}
