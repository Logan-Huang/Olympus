package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The plot takes x 0 to 25 and z 0 to 13. Behind it is z below 0. */
class NeighbourTreeTest {
    private final Map<BlockPos, NeighbourTree.Is> cells = new HashMap<>();

    private static boolean inside(BlockPos pos) { return pos.getX() >= 0 && pos.getX() < 26 && pos.getZ() >= 0 && pos.getZ() < 14; }

    private static boolean yard(BlockPos pos) {
        return pos.getX() >= -NeighbourTree.BESIDE && pos.getX() < 26 + NeighbourTree.BESIDE && pos.getZ() >= -NeighbourTree.BESIDE && pos.getZ() < 14 + NeighbourTree.BESIDE;
    }

    /** Six logs from the foot, and leaves two or so to each side of the upper three. */
    private void oak(int x, int y, int z) {
        for (int up = 3; up <= 6; up++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
            if (Math.abs(dx) + Math.abs(dz) < 4) cells.put(new BlockPos(x + dx, y + up, z + dz), NeighbourTree.Is.LEAF);
        for (int up = 0; up < 6; up++) cells.put(new BlockPos(x, y + up, z), NeighbourTree.Is.LOG);
    }

    private List<NeighbourTree.Trunk> trees() {
        var over = cells.keySet().stream().filter(pos -> cells.get(pos) == NeighbourTree.Is.LEAF && inside(pos)).toList();
        return NeighbourTree.over(over, NeighbourTreeTest::inside, begun::contains, wood());
    }

    private final Set<BlockPos> begun = new HashSet<>();

    @Test void aTreeBehindThePlotGoesFromTheFoot() {
        oak(3, 4, -1);
        var trees = trees();
        assertEquals(1, trees.size());
        assertEquals(new BlockPos(3, 4, -1), trees.getFirst().foot());
        assertEquals(6, trees.getFirst().logs());
        assertEquals(32, trees.getFirst().leaves());
    }

    /** The upper logs stand inside the crown, and nobody sees them. */
    private void hide(int x, int y, int z) {
        for (int up = 3; up <= 5; up++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (up > 3 || dx == 0 && dz == 0) {
            cells.remove(new BlockPos(x + dx, y + up, z + dz));
            hidden.add(new BlockPos(x + dx, y + up, z + dz));
        }
    }

    private final Set<BlockPos> hidden = new HashSet<>();

    /** The bare trunk meets the lowest leaves only across a corner. Two such oaks stood to the end of a scene. */
    @Test void aCrownThatHidesItsWoodStillLeadsToTheTrunk() {
        oak(3, 4, -1);
        hide(3, 4, -1);
        var trees = trees();
        assertEquals(1, trees.size());
        assertEquals(new BlockPos(3, 4, -1), trees.getFirst().foot());
        assertEquals(3, trees.getFirst().logs());
    }

    /** Its foot is in reach of the yard, but none of its leaves are over the plot. */
    @Test void aTreeWhoseCrownTouchesThisOneAtACornerStays() {
        oak(3, 4, -1);
        hide(3, 4, -1);
        oak(8, 4, -4);
        hide(8, 4, -4);
        assertEquals(NeighbourTree.Is.LEAF, cells.get(new BlockPos(5, 8, -2)));
        assertEquals(NeighbourTree.Is.LEAF, cells.get(new BlockPos(6, 8, -3)));
        assertTrue(yard(new BlockPos(8, 4, -4)));
        assertEquals(List.of(new BlockPos(3, 4, -1)), trees().stream().map(NeighbourTree.Trunk::foot).toList());
    }

    /** A trunk that ends across a corner from these leaves, with air on top, holds none of them. */
    @Test void aTrunkThatEndsBelowTheCrownStays() {
        oak(3, 4, -1);
        hide(3, 4, -1);
        for (int up = 0; up < 3; up++) cells.put(new BlockPos(6, 4 + up, -1), NeighbourTree.Is.LOG);
        assertEquals(NeighbourTree.Is.LEAF, cells.get(new BlockPos(5, 7, -1)));
        assertEquals(List.of(new BlockPos(3, 4, -1)), trees().stream().map(NeighbourTree.Trunk::foot).toList());
    }

    private final Set<BlockPos> cut = new HashSet<>(), lying = new HashSet<>(), glimpsed = new HashSet<>(), closed = new HashSet<>();

    private void branch(int... at) {
        for (int i = 0; i < at.length; i += 3) {
            cells.put(new BlockPos(at[i], at[i + 1], at[i + 2]), NeighbourTree.Is.LOG);
            lying.add(new BlockPos(at[i], at[i + 1], at[i + 2]));
        }
    }

    private void fell(int... at) {
        for (int i = 0; i < at.length; i += 3) {
            cells.remove(new BlockPos(at[i], at[i + 1], at[i + 2]));
            cut.add(new BlockPos(at[i], at[i + 1], at[i + 2]));
        }
    }

    /** Ground is wherever nothing else is below height 4. */
    private List<NeighbourTree.Part> rest() { return NeighbourTree.rest(cut, glimpsed::contains, wood()); }

    private NeighbourTree.Wood wood() {
        return new NeighbourTree.Wood() {
            @Override public NeighbourTree.Is what(BlockPos pos) { return cells.getOrDefault(pos, NeighbourTree.Is.OTHER); }
            @Override public boolean seen(BlockPos pos) { return !hidden.contains(pos); }
            @Override public boolean lies(BlockPos log) { return lying.contains(log); }
            @Override public boolean hangs(BlockPos log) { return log.getY() > 4 && what(log.below()) != NeighbourTree.Is.LOG; }
            @Override public boolean ours(BlockPos foot) { return yard(foot); }
            @Override public boolean closed(BlockPos log) { return closed.contains(log); }
        };
    }

    /** The oak at 9,3,0 of a lodge of the 26th. Its trunk was gone, and of two branches behind the plot five logs hung there to the end. */
    @Test void theBranchesBehindThePlotBelongToTheTree() {
        branch(11, 7, -2, 11, 8, -3, 12, 8, -4, 8, 10, -1, 7, 11, -2);
        fell(9, 3, 0, 9, 4, 0, 9, 5, 0, 9, 6, 0, 9, 7, 0, 10, 7, -1, 9, 8, 0, 9, 9, 0, 9, 10, 0);
        var parts = rest();
        assertEquals(2, parts.size());
        assertTrue(parts.stream().allMatch(part -> part.why() == null));
        assertEquals(5, parts.stream().mapToInt(part -> part.logs().size()).sum());
    }

    /** Somebody has cut a branch over the plot, and the tree stands behind it. */
    @Test void aTreeWithOneBranchCutComesDownWhole() {
        oak(3, 4, -2);
        branch(3, 8, -1);
        fell(3, 8, 0);
        assertEquals(7, rest().getFirst().logs().size());
        assertNull(rest().getFirst().why());
    }

    @Test void theTreeBesideItStays() {
        oak(4, 4, -1);
        fell(3, 4, 0, 3, 5, 0, 3, 6, 0);
        assertEquals("stands by itself, or nobody has seen what is under it", rest().getFirst().why());
    }

    @Test void aTreeOfThePlotIsOnTheListAlready() {
        oak(3, 4, 0);
        assertTrue(trees().isEmpty());
    }

    /** The trunk on the plot is gone, and the branch behind it still holds leaves. It is no tree of its own. */
    @Test void aHangingPieceIsNoTree() {
        branch(3, 8, -1, 3, 8, -2);
        for (int x = 1; x <= 5; x++) for (int z = -1; z <= 0; z++) cells.put(new BlockPos(x, 9, z), NeighbourTree.Is.LEAF);
        assertTrue(trees().isEmpty());
        // What is left of a tree that the crew has begun from the foot keeps its turn.
        begun.add(new BlockPos(3, 8, -2));
        assertEquals(1, trees().size());
    }

    /** Its own leaves hide most of a branch. What somebody has seen through them once is enough. */
    @Test void aBranchBehindItsLeavesIsFoundThroughThem() {
        fell(9, 7, 0);
        glimpsed.add(new BlockPos(10, 7, -1));
        lying.add(new BlockPos(10, 7, -1));
        assertEquals(Set.of(new BlockPos(10, 7, -1)), rest().getFirst().logs());
        assertNull(rest().getFirst().why());
    }

    @Test void oneLogOnTheGroundOfOthersKeepsTheWholePart() {
        branch(11, 7, -2, 11, 8, -3, 12, 8, -4);
        fell(10, 7, -1);
        closed.add(new BlockPos(12, 8, -4));
        assertEquals("protected, or in another yard or a building", rest().getFirst().why());
    }

    @Test void noMoreThanEightPartsInOneGo() {
        for (int x = 0; x < 24; x += 2) {
            fell(x, 9, 0);
            branch(x, 9, -1);
        }
        assertEquals(NeighbourTree.PARTS, rest().size());
    }

    @Test void aTreeThatStandsOutsideTheYardStays() {
        oak(3, 4, -6);
        branch(3, 8, -5, 3, 8, -4, 3, 8, -3, 3, 8, -2, 3, 8, -1);
        fell(3, 8, 0);
        assertEquals("its foot is not ours to fell", rest().getFirst().why());
    }

    @Test void twoOrThreeLeavesAreNotWorthATree() {
        oak(3, 4, -3);
        assertTrue(trees().isEmpty());
        for (int x = 2; x <= 4; x++) cells.put(new BlockPos(x, 8, 0), NeighbourTree.Is.LEAF);
        assertTrue(trees().isEmpty());
        cells.put(new BlockPos(3, 9, 0), NeighbourTree.Is.LEAF);
        assertEquals(4, cells.keySet().stream().filter(NeighbourTreeTest::inside).count());
        for (int x = 2; x <= 4; x++) cells.put(new BlockPos(x, 8, -1), NeighbourTree.Is.LEAF);
        cells.put(new BlockPos(3, 9, -1), NeighbourTree.Is.LEAF);
        assertEquals(4, trees().getFirst().leaves());
    }

    @Test void aTreeOutsideTheYardStays() {
        oak(3, 4, -5);
        for (int z = -4; z <= 0; z++) for (int x = 1; x <= 5; x++) cells.put(new BlockPos(x, 9, z), NeighbourTree.Is.LEAF);
        assertTrue(trees().isEmpty());
    }

    /** Leaves that no wood holds fall by themselves. */
    @Test void leavesWithoutATreeAskForNothing() {
        oak(3, 4, -1);
        cells.values().removeIf(NeighbourTree.Is.LOG::equals);
        assertTrue(trees().isEmpty());
    }

    @Test void theTreeWithMoreLeavesGoesFirst() {
        oak(3, 4, -2);
        oak(15, 4, -1);
        var trees = trees();
        assertEquals(List.of(15, 3), trees.stream().map(tree -> tree.foot().getX()).toList());
    }
}
