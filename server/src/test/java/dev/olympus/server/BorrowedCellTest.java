package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class BorrowedCellTest {
    /** The purlin of the lodge begins with 2,7,1 at place 776 of the order. It had a face on its other side already when
     * somebody wanted its cell for the log after it, at place 777. */
    @Test void theFirstLogOfARowKeepsItsCell() {
        assertFalse(BorrowedCell.may(777, 776, true, 2, false));
        assertFalse(BorrowedCell.may(777, 776, false, 0, false));
        // Nobody finds a click for the first one. Then the row may begin at the second.
        assertTrue(BorrowedCell.may(777, 776, false, 2, false));
        assertTrue(BorrowedCell.may(776, 777, false, 0, false));
        assertFalse(BorrowedCell.may(776, 777, false, 0, true), "Nobody gets it out again");
    }

    /** The beam over the back wall runs from 10,7,12 at place 683 over 9 at 685 to 8 at 687. The one in the middle had a face
     * of its own on the way when both neighbours asked for its cell. */
    @Test void aLogWithAFaceOfItsOwnLendsItsCellToNeitherNeighbour() {
        assertFalse(BorrowedCell.may(683, 685, true, 0, false));
        assertFalse(BorrowedCell.may(687, 685, true, 0, false));
        assertTrue(BorrowedCell.may(683, 685, false, 0, false));
    }

    private static final int W = 5, H = 6, L = 5, ALONG_X = SchematicOrder.side(1, 0, 0) | SchematicOrder.side(-1, 0, 0),
            ALONG_Z = SchematicOrder.side(0, 0, 1) | SchematicOrder.side(0, 0, -1);

    /** A crew that keeps to the order only roughly, and takes a temporary block out again up to 24 blocks later. */
    @Test void noTemporaryBlockIsShutInByACrewThatWorksAtSeveralPlaces() {
        int lent = 0, without = 0;
        for (int seed = 0; seed < 600; seed++) {
            var heap = new Heap(seed);
            heap.build(true);
            assertEquals(0, heap.shutIn, "Seed " + seed);
            assertTrue(heap.waiting.isEmpty(), "Seed " + seed + ", nobody can lay " + heap.waiting);
            lent += heap.lent;
            var careless = new Heap(seed);
            careless.build(false);
            without += careless.shutIn;
        }
        assertTrue(lent > 200, "Too easy: " + lent);
        assertTrue(without > 20, "The rule changes nothing: " + without);
    }

    private static final class Heap {
        final Random random;
        final List<SchematicOrder.Target> targets = new ArrayList<>();
        final int[] grid = new int[W * H * L];
        final SchematicOrder.Result plan;
        final BitSet stands = new BitSet();
        /** Temporary blocks by cell: the block each is for, and the step after which somebody takes it out. */
        final HashMap<BlockPos, int[]> temps = new HashMap<>();
        final List<Integer> waiting = new ArrayList<>();
        int lent, shutIn;

        Heap(int seed) {
            random = new Random(seed);
            Arrays.fill(grid, -1);
            double full = 0.4 + 0.4 * random.nextDouble();
            for (int y = 0; y < H; y++) for (int z = 0; z < L; z++) for (int x = 0; x < W; x++) if (y == 0 || random.nextDouble() < full) {
                int sides = y == 0 || random.nextInt(3) == 0 ? SchematicOrder.ANY : y % 2 == 0 ? ALONG_X : ALONG_Z;
                grid[(y * L + z) * W + x] = targets.size();
                targets.add(new SchematicOrder.Target(x, y, z, 1, new int[0], true, false, sides, 3));
            }
            var free = new BitSet();
            for (int i = 0; i < grid.length; i++) if (grid[i] < 0) free.set(i);
            plan = SchematicOrder.order(targets, W, H, L, grid, free);
            for (int i : plan.order()) waiting.add(i);
        }

        BlockPos at(int i) { return new BlockPos(targets.get(i).x(), targets.get(i).y(), targets.get(i).z()); }

        int target(BlockPos at) {
            return at.getX() < 0 || at.getY() < 0 || at.getZ() < 0 || at.getX() >= W || at.getY() >= H || at.getZ() >= L ? -1
                    : grid[(at.getY() * L + at.getZ()) * W + at.getX()];
        }

        boolean stands(BlockPos at) { return at.getY() < 0 || target(at) >= 0 && stands.get(target(at)); }

        void build(boolean careful) {
            for (int step = 0, idle = 0; !waiting.isEmpty() && idle < 200; step++, idle++) {
                int now = step;
                for (var e : List.copyOf(temps.entrySet())) if (stands.get(e.getValue()[0]) && e.getValue()[1] <= now) {
                    if (BorrowedCell.shut(e.getKey(), e.getKey(), e.getKey(), this::stands)) shutIn++;
                    temps.remove(e.getKey());
                    idle = 0;
                }
                int k = random.nextInt(Math.min(waiting.size(), idle > 60 ? waiting.size() : 8)), t = waiting.get(k);
                var pos = at(t);
                if (temps.containsKey(pos) || careful && shutsOne(t, pos)) continue;
                if (idle <= 120 && !clickable(t, pos) && !lend(t, pos, step, careful)) continue;
                // Whoever finds nothing at all in the end builds a column, which is not what this is about.
                stands.set(t);
                waiting.remove(k);
                idle = 0;
            }
        }

        boolean clickable(int t, BlockPos pos) {
            for (var side : Direction.values()) if ((targets.get(t).sides() & SchematicOrder.side(side.getStepX(), side.getStepY(), side.getStepZ())) != 0
                    && (stands(pos.relative(side)) || temps.containsKey(pos.relative(side)))) return true;
            return false;
        }

        boolean lend(int t, BlockPos pos, int step, boolean careful) {
            int sides = targets.get(t).sides();
            if (sides == SchematicOrder.ANY) return false;
            for (var side : Direction.values()) if ((sides & SchematicOrder.side(side.getStepX(), side.getStepY(), side.getStepZ())) != 0) {
                var cell = pos.relative(side);
                int owner = target(cell);
                if (owner < 0 || stands.get(owner) || temps.containsKey(cell) || targets.get(owner).sides() != sides || !stands(cell.below())) continue;
                boolean helped = temps.values().stream().anyMatch(e -> e[0] == owner);
                if (careful && !BorrowedCell.may(plan.rank()[t], plan.rank()[owner], helped, 0, BorrowedCell.shut(cell, pos, pos, this::stands))) continue;
                temps.put(cell, new int[]{t, step + random.nextInt(24)});
                lent++;
                return true;
            }
            return false;
        }

        boolean shutsOne(int t, BlockPos pos) {
            for (var side : Direction.values()) {
                var temp = temps.get(pos.relative(side));
                if (temp != null && temp[0] != t && BorrowedCell.shut(pos.relative(side), at(temp[0]), pos, this::stands)) return true;
            }
            return false;
        }
    }
}
