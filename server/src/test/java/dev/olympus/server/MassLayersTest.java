package dev.olympus.server;

import org.junit.jupiter.api.BeforeAll;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class MassLayersTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    private static int count(String name, InputStream file) throws IOException {
        try (var in = file) {
            var plan = SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), List.of(), Map.of());
            var grid = new int[plan.model.cells().length];
            Arrays.fill(grid, -1);
            for (int t = 0; t < plan.targets.size(); t++) if (plan.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) grid[plan.targets.get(t).cell()] = t;
            var waits = MassLayers.waits(plan, grid);
            waits.forEach((t, first) -> assertTrue(Arrays.stream(first).allMatch(cell -> plan.rank[cell] < plan.rank[t])));
            assertEquals(waits.isEmpty(), MassLayers.stands(waits).isEmpty());
            return waits.size();
        }
    }

    /** The rule costs an ordinary house nothing. Four of the larger examples have a solid base or a solid tower. */
    @Test void onlyHousesWithASolidPartWait() throws IOException {
        for (var name : List.of("small", "default", "hamlet", "tiny")) assertEquals(0, count(name, Files.newInputStream(Path.of("src/smoke/resources/designs/" + name + ".schem"))), name);
        for (var house : Map.of("lodge", 0, "cottage", 0, "mossmere", 0, "villa", 0, "baths", 0, "keep", 1252, "teahouse", 374, "lighthouse", 1427, "aurelia", 2403).entrySet())
            assertEquals(house.getValue(), count(house.getKey(), MassLayersTest.class.getResourceAsStream("/studio/" + house.getKey() + ".schem")), house.getKey());
    }

    private interface Shape { boolean at(int x, int y, int z); }

    private static int[] grid(int side, int height, Shape shape) {
        var grid = new int[side * side * height];
        for (int y = 0; y < height; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
            int at = (y * side + z) * side + x;
            grid[at] = shape.at(x, y, z) ? at : -1;
        }
        return grid;
    }

    private static Map<Integer, int[]> waits(int side, int height, Shape shape) { return MassLayers.waits(side, height, side, grid(side, height, shape), t -> true, upwards(side * side * height)); }

    private static int[] upwards(int n) { return IntStream.range(0, n).toArray(); }

    @Test void nobodyClosesTheEdgeRoundAnOpenMiddle() {
        int side = 7, height = 5;
        var waits = waits(side, height, (x, y, z) -> true);
        // Lays all that may go in, the edge first, as somebody on a pillar outside does.
        var done = new BitSet();
        for (int round = 0; done.cardinality() < side * side * height; round++) {
            assertTrue(round < 100, "Something waits for ever");
            var next = new BitSet();
            for (int t = 0; t < side * side * height; t++) {
                boolean below = t < side * side || done.get(t - side * side);
                boolean free = true;
                for (int first : waits.getOrDefault(t, new int[0])) free &= done.get(first);
                if (!done.get(t) && below && free) next.set(t);
            }
            done.or(next);
            for (int z = 0; z < side; z++) for (int x = 0; x + 1 < side; x++)
                assertTrue(Math.abs(top(done, side, height, x, z) - top(done, side, height, x + 1, z)) <= 1, "A builder walks over it");
        }
    }

    /** Ten builders stayed on pillars outside for 8,000 ticks because each place on a layer has a cell over it that is due. */
    @Test void whoeverLaysSuchALayerStandsInItsMiddle() {
        int side = 13, height = 13, layer = side * side;
        var stands = MassLayers.stands(waits(side, height, (x, y, z) -> y >= 4 || x == 0 || x == 12 || z == 0 || z == 12));
        for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
            boolean middle = x > 0 && x < 12 && z > 0 && z < 12;
            for (int y = 5; y < 12; y++) assertEquals(middle, stands.get(y * layer + z * side + x), x + ", " + y + ", " + z);
            assertFalse(stands.get(3 * layer + z * side + x), "In the room below it is as in any other");
        }
    }

    /**
     * Builders lay a solid block in any order that the rules allow, wherever they stand, also on the outer edge and side by side. Nobody is ever shut in, and nobody is in
     * the way for good: whoever has the last open cells of a layer under its feet steps up onto a laid one beside it, or jumps and lays the block under itself.
     */
    @Test void nobodyIsShutInAndTheLastCellsOfALayerAreLaidAsWell() {
        int height = 9;
        for (int side : new int[]{3, 5, 7}) for (int seed = 0; seed < 200; seed++) {
            int layer = side * side, all = layer * height, wide = side;
            var waits = waits(side, height, (x, y, z) -> true);
            var random = new java.util.Random(seed);
            var done = new BitSet();
            // Five layers are laid, so the edge is higher than anybody steps down. The crew is on them, each in a cell of the next one.
            done.set(0, 5 * layer);
            int[] at = random.ints(0, layer).distinct().limit(1 + seed % side).toArray();
            for (int turn = 0; done.cardinality() < all; turn++) {
                String when = side + " wide, seed " + seed;
                assertTrue(turn < 60_000, "They wait for each other, " + when);
                int who = random.nextInt(at.length), here = at[who], x = here % side, z = here / side, feet = top(done, side, height, x, z);
                if (feet < height && !leaves(done, side, height, at, here, -1)) {
                    assertTrue(free(done, side, height, -1).test(new BlockPos(x, feet + 2, z)), "Shut in at " + x + ", " + feet + ", " + z + ", " + when);
                    if (random.nextInt(20) == 0) done.set(feet * layer + here);
                    continue;
                }
                int nx = x + random.nextInt(3) - 1, nz = z + random.nextInt(3) - 1;
                if (nx < 0 || nz < 0 || nx >= side || nz >= side) continue;
                int beside = nz * side + nx, up = top(done, side, height, nx, nz), cell = up * layer + beside;
                if (java.util.stream.IntStream.of(at).anyMatch(c -> c == beside)) continue;
                if (up < height && Arrays.stream(waits.getOrDefault(cell, new int[0])).allMatch(done::get)
                        && java.util.stream.IntStream.of(at).allMatch(c -> !beside(done, wide, height, c, beside, up) || leaves(done, wide, height, at, c, cell))) done.set(cell);
                else if ((nx == x || nz == z) && up <= feet + 1 && up >= feet - 4 && random.nextInt(4) == 0) {
                    at[who] = beside;
                    if (up < height && !leaves(done, side, height, at, beside, -1)) at[who] = here;
                }
            }
        }
    }

    /** The one block that is asked about: right beside the head of somebody. */
    private static boolean beside(BitSet done, int side, int height, int body, int column, int y) {
        int feet = top(done, side, height, body % side, body / side);
        return feet < height && y == feet + 1 && Math.abs(body % side - column % side) + Math.abs(body / side - column / side) == 1;
    }

    private static boolean leaves(BitSet done, int side, int height, int[] at, int body, int laid) {
        var feet = new BlockPos(body % side, top(done, side, height, body % side, body / side), body / side);
        return StepOff.open(free(done, side, height, laid), cell -> java.util.stream.IntStream.of(at).anyMatch(c -> c != body && c % side == cell.getX() && c / side == cell.getZ()
                && Math.abs(top(done, side, height, c % side, c / side) + 1 - cell.getY()) <= 1), feet, false);
    }

    /** @param laid a cell that is about to be laid, or -1 */
    private static java.util.function.Predicate<BlockPos> free(BitSet done, int side, int height, int laid) {
        return at -> {
            if (at.getX() < 0 || at.getZ() < 0 || at.getX() >= side || at.getZ() >= side || at.getY() >= height) return at.getY() >= 0;
            int cell = (at.getY() * side + at.getZ()) * side + at.getX();
            return cell != laid && !done.get(cell);
        };
    }

    private static int top(BitSet done, int side, int height, int x, int z) {
        int y = 0;
        while (y < height && done.get((y * side + z) * side + x)) y++;
        return y;
    }

    @Test void aWallAndAFloorUnderARoomWaitForNothing() {
        IntPredicate edge = i -> i == 0 || i == 8;
        assertTrue(waits(9, 8, (x, y, z) -> y == 0 || y == 4 || edge.test(x) || edge.test(z)).isEmpty(), "Two floors with walls");
        assertTrue(waits(9, 8, (x, y, z) -> y <= 1 || x == 4).isEmpty(), "A double floor with a wall on it");
        assertTrue(waits(9, 6, (x, y, z) -> x <= 3).isEmpty(), "The middle of a wall of four blocks is laid from its edge");
        assertFalse(waits(9, 6, (x, y, z) -> x <= 4).isEmpty(), "That of five is not");
    }

    /** Three courses that are fixed to a wall by the highest one. The lower ones have no face before those above them stand. */
    @Test void aPartThatHangsIsLaidDownwards() {
        int side = 7, layer = side * side, height = 3;
        var grid = grid(side, height, (x, y, z) -> true);
        assertFalse(MassLayers.waits(side, height, side, grid, t -> true, upwards(height * layer)).isEmpty());
        var downwards = IntStream.range(0, height * layer).map(t -> (height - 1 - t / layer) * layer + t % layer).toArray();
        assertTrue(MassLayers.waits(side, height, side, grid, t -> true, downwards).isEmpty());
    }
}
