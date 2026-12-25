package dev.olympus.server;

import dev.olympus.server.SchematicOrder.Target;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SchematicOrderTest {
    @Test void lookoutRequiresUpperWorkAndAChangedSite() {
        assertFalse(SchematicOrder.needsLookout(0, 0, 50, -1, 199));
        assertFalse(SchematicOrder.needsLookout(1, 1, 50, -1, 199));
        assertFalse(SchematicOrder.needsLookout(4, -1, 3, -1, 0));
        assertFalse(SchematicOrder.needsLookout(4, 3, 1, -1, 0));
        assertTrue(SchematicOrder.needsLookout(4, 3, 2, -1, 0));
        assertFalse(SchematicOrder.needsLookout(4, 3, 3, 0, 0));
        assertTrue(SchematicOrder.needsLookout(4, 3, 4, 0, 1));
    }

    private static final class Grid {
        final int w, h, l;
        final int[] at;
        final List<Target> targets = new ArrayList<>();
        final BitSet free = new BitSet();
        Grid(int w, int h, int l) {
            this.w = w; this.h = h; this.l = l;
            at = new int[w * h * l];
            Arrays.fill(at, -1);
        }
        int cell(int x, int y, int z) { return (y * l + z) * w + x; }
        int add(int x, int y, int z, int stage, int[] deps, boolean support) {
            at[cell(x, y, z)] = targets.size();
            targets.add(new Target(x, y, z, stage, deps, support, deps.length > 0));
            return targets.size() - 1;
        }
        int beam(int x, int y, int z, int sides) {
            at[cell(x, y, z)] = targets.size();
            targets.add(new Target(x, y, z, SchematicOrder.SOLID, new int[0], true, false, sides, SchematicOrder.BOTH));
            return targets.size() - 1;
        }
        SchematicOrder.Result order() {
            for (int i = 0; i < at.length; i++) if (at[i] < 0) free.set(i);
            return SchematicOrder.order(targets, w, h, l, at, free);
        }
    }

    @Test void buildsBottomUpAndPutsAttachmentsAfterTheirSupport() {
        var g = new Grid(3, 4, 1);
        int floor = g.add(1, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        int wall = g.add(1, 1, 0, SchematicOrder.SOLID, new int[0], true);
        int torch = g.add(0, 1, 0, SchematicOrder.ATTACHED, new int[]{wall}, false);
        int top = g.add(1, 2, 0, SchematicOrder.SOLID, new int[0], true);
        var r = g.order();
        assertTrue(r.rank()[floor] < r.rank()[wall]);
        assertTrue(r.rank()[wall] < r.rank()[torch]);
        assertTrue(r.rank()[wall] < r.rank()[top]);
        // Within a band the wall above comes before the torch on the lower wall: fittings follow structure.
        assertTrue(r.rank()[top] < r.rank()[torch]);
        assertTrue(r.temps().isEmpty());
        assertTrue(r.unsupported().isEmpty());
    }

    @Test void anOverhangGrowsFromItsNeighborWithoutTemporarySupport() {
        var g = new Grid(4, 4, 1);
        int a = g.add(0, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        int b = g.add(0, 1, 0, SchematicOrder.SOLID, new int[0], true);
        int c = g.add(0, 2, 0, SchematicOrder.SOLID, new int[0], true);
        int ledge1 = g.add(1, 2, 0, SchematicOrder.SOLID, new int[0], true);
        int ledge2 = g.add(2, 2, 0, SchematicOrder.SOLID, new int[0], true);
        var r = g.order();
        assertTrue(r.rank()[c] < r.rank()[ledge1] && r.rank()[ledge1] < r.rank()[ledge2]);
        assertTrue(r.temps().isEmpty());
        assertTrue(r.rank()[a] < r.rank()[b]);
    }

    @Test void aFloatingBlockGetsATemporaryColumnFromTheGround() {
        var g = new Grid(3, 5, 1);
        g.add(0, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        int floating = g.add(2, 3, 0, SchematicOrder.SOLID, new int[0], true);
        var r = g.order();
        assertEquals(3, r.temps().size());
        for (var temp : r.temps()) {
            assertEquals(2, temp.x());
            assertEquals(floating, temp.forTarget());
        }
        assertEquals(List.of(0, 1, 2), r.temps().stream().map(SchematicOrder.Temp::y).toList());
        assertFalse(r.unsupported().get(floating));
    }

    /** A neighbour above or below a lying beam turns it upright. Only one at its ends does, or a paid block there for a while. */
    @Test void aBeamWaitsForANeighbourAtItsEnd() {
        int ends = SchematicOrder.side(1, 0, 0) | SchematicOrder.side(-1, 0, 0);
        var g = new Grid(5, 2, 2);
        int post = g.add(1, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        // In front of the post, where nothing touches its ends.
        int beam = g.beam(1, 0, 1, ends), second = g.beam(2, 0, 1, ends), third = g.beam(3, 0, 1, ends);
        var r = g.order();
        assertTrue(r.rank()[post] < r.rank()[beam]);
        assertEquals(1, r.temps().size());
        assertEquals(new SchematicOrder.Temp(0, 0, 1, beam), r.temps().getFirst());
        assertTrue(r.rank()[beam] < r.rank()[second] && r.rank()[second] < r.rank()[third]);
        assertTrue(r.unsupported().isEmpty());
    }

    /** The post beside a window that lies back in the wall: only a click from below or above keeps it upright. */
    @Test void aPostOverAGapNeedsOneBlockAtHandAndNoColumn() {
        int upright = SchematicOrder.side(0, 1, 0) | SchematicOrder.side(0, -1, 0);
        var g = new Grid(3, 9, 2);
        int foot = -1, wall = -1, top = -1;
        for (int y = 0; y < 8; y++) {
            wall = g.add(1, y, 0, y == 0 ? SchematicOrder.FOUNDATION : SchematicOrder.SOLID, new int[0], true);
            if (y == 5) foot = g.beam(1, y, 1, upright);
            if (y == 6) top = g.beam(1, y, 1, upright);
        }
        var r = g.order();
        assertTrue(r.temps().isEmpty());
        assertTrue(r.unsupported().isEmpty());
        // Among its own layer, and not behind the whole wall.
        assertTrue(r.rank()[foot] < r.rank()[top] && r.rank()[top] < r.rank()[wall]);
    }

    /** A row of beams in front of the wall: the first one is started from the next cell of its own row. */
    @Test void aRowOfBeamsOnTopOfAWallStartsWithinTheRow() {
        int ends = SchematicOrder.side(1, 0, 0) | SchematicOrder.side(-1, 0, 0);
        var g = new Grid(6, 5, 1);
        for (int y = 0; y < 3; y++) for (int x = 1; x < 5; x++) g.add(x, y, 0, y == 0 ? SchematicOrder.FOUNDATION : SchematicOrder.SOLID, new int[0], true);
        for (int x = 1; x < 5; x++) g.beam(x, 3, 0, ends);
        int roof = g.add(2, 4, 0, SchematicOrder.SOLID, new int[0], true);
        var r = g.order();
        assertTrue(r.temps().isEmpty());
        for (int i = 12; i < 16; i++) assertTrue(r.rank()[i] < r.rank()[roof]);
    }

    /** Whatever does need a column still comes in its own layer, because the column stands long before the roof does. */
    @Test void aBlockWithAColumnIsNotKeptForTheEnd() {
        var g = new Grid(4, 8, 1);
        int top = -1;
        for (int y = 0; y < 8; y++) top = g.add(0, y, 0, y == 0 ? SchematicOrder.FOUNDATION : SchematicOrder.SOLID, new int[0], true);
        int floating = g.add(2, 3, 0, SchematicOrder.SOLID, new int[0], true);
        var r = g.order();
        assertEquals(3, r.temps().size());
        assertTrue(r.rank()[floating] < r.rank()[top]);
        assertEquals(g.targets.size(), Arrays.stream(r.order()).distinct().count());
    }

    @Test void aBeamAlongTheWallNeedsNoHelp() {
        int ends = SchematicOrder.side(1, 0, 0) | SchematicOrder.side(-1, 0, 0);
        var g = new Grid(4, 1, 1);
        int far = g.beam(3, 0, 0, ends), near = g.beam(1, 0, 0, ends), middle = g.beam(2, 0, 0, ends);
        int post = g.add(0, 0, 0, SchematicOrder.SOLID, new int[0], true);
        var r = g.order();
        assertTrue(r.temps().isEmpty());
        assertArrayEquals(new int[]{post, near, middle, far}, r.order());
    }

    @Test void anUpperSlabGetsItsHelpBesideItAndNotBelow() {
        int hanging = SchematicOrder.ANY & ~SchematicOrder.GROUND;
        var g = new Grid(3, 3, 1);
        int slab = g.beam(1, 2, 0, hanging);
        var r = g.order();
        assertEquals(3, r.temps().size());
        for (var temp : r.temps()) assertNotEquals(1, temp.x());
        assertEquals(List.of(0, 1, 2), r.temps().stream().map(SchematicOrder.Temp::y).toList());
        assertTrue(r.temps().stream().allMatch(t -> t.forTarget() == slab));
        // A lower slab beside it is no help either, a full block is.
        for (int grip : new int[]{SchematicOrder.LOW, SchematicOrder.BOTH}) {
            var ramp = new Grid(4, 1, 1);
            ramp.at[ramp.cell(0, 0, 0)] = 0;
            ramp.targets.add(new Target(0, 0, 0, SchematicOrder.SHAPED, new int[0], true, false, SchematicOrder.ANY, grip));
            ramp.beam(1, 0, 0, hanging);
            assertEquals(grip == SchematicOrder.LOW ? List.of(new SchematicOrder.Temp(2, 0, 0, 1)) : List.of(), ramp.order().temps());
        }
        // In a drawing without any spare cell the crew looks for a face outside of it.
        var tight = new Grid(1, 1, 1);
        tight.beam(0, 0, 0, hanging);
        var alone = tight.order();
        assertTrue(alone.temps().isEmpty() && alone.unsupported().isEmpty());
        assertEquals(1, alone.order().length);
    }

    @Test void doorsAndLanternsWaitForTheirFloorOrCeiling() {
        var g = new Grid(2, 5, 1);
        int floor = g.add(0, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        int door = g.add(0, 1, 0, SchematicOrder.CLOSING, new int[]{floor}, true);
        int wall = g.add(1, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        int w1 = g.add(1, 1, 0, SchematicOrder.SOLID, new int[0], true);
        int w2 = g.add(1, 2, 0, SchematicOrder.SOLID, new int[0], true);
        int lintel = g.add(1, 3, 0, SchematicOrder.SOLID, new int[0], true);
        int ceiling = g.add(0, 3, 0, SchematicOrder.SOLID, new int[0], true);
        int lantern = g.add(0, 2, 0, SchematicOrder.ATTACHED, new int[]{ceiling}, false);
        var r = g.order();
        assertTrue(r.rank()[floor] < r.rank()[door]);
        // A closed door would shut workers in, so it waits for every solid band, even the roof.
        assertTrue(r.rank()[ceiling] < r.rank()[door] && r.rank()[lintel] < r.rank()[door]);
        assertTrue(r.rank()[ceiling] < r.rank()[lantern]);
        assertTrue(r.rank()[lintel] < r.rank()[ceiling]);
        assertTrue(r.rank()[w1] < r.rank()[w2]);
        assertTrue(r.rank()[wall] < r.rank()[w1]);
        assertEquals(g.targets.size(), Arrays.stream(r.order()).distinct().count());
    }

    @Test void fluidsComeLastAndCyclesStillTerminate() {
        var g = new Grid(3, 2, 1);
        int basin = g.add(0, 0, 0, SchematicOrder.FOUNDATION, new int[0], true);
        int water = g.add(1, 0, 0, SchematicOrder.FLUID, new int[0], false);
        int wall = g.add(2, 1, 0, SchematicOrder.SOLID, new int[0], true);
        // A malformed file can describe two attachments holding each other up.
        int a = g.add(0, 1, 0, SchematicOrder.ATTACHED, new int[]{4}, false);
        g.targets.set(a, new Target(0, 1, 0, SchematicOrder.ATTACHED, new int[]{4}, false, true));
        int b = g.add(1, 1, 0, SchematicOrder.ATTACHED, new int[]{a}, false);
        assertEquals(4, b);
        var r = g.order();
        assertEquals(g.targets.size(), r.order().length);
        assertTrue(r.rank()[water] > r.rank()[basin]);
        assertTrue(r.rank()[water] > r.rank()[wall]);
        assertTrue(r.unsupported().get(a) || r.unsupported().get(b));
    }

    /** Lays heaps of blocks in the order of the plan. Each one has to find a face at its turn, or the help planned for it. */
    @Test void everyBlockHasAFaceOrItsHelpWhenItsTurnComes() {
        int across = SchematicOrder.side(1, 0, 0) | SchematicOrder.side(-1, 0, 0), along = SchematicOrder.side(0, 0, 1) | SchematicOrder.side(0, 0, -1),
                upright = SchematicOrder.side(0, 1, 0) | SchematicOrder.side(0, -1, 0);
        int[] shapes = {SchematicOrder.ANY, SchematicOrder.ANY, across, along, upright, SchematicOrder.ANY & ~SchematicOrder.GROUND};
        int helped = 0;
        for (int seed = 0; seed < 600; seed++) {
            var random = new java.util.Random(seed);
            var g = new Grid(5, 6, 5);
            double full = 0.15 + 0.5 * random.nextDouble();
            for (int y = 0; y < 6; y++) for (int z = 0; z < 5; z++) for (int x = 0; x < 5; x++)
                if (random.nextDouble() < full) g.beam(x, y, z, shapes[random.nextInt(shapes.length)]);
            var r = g.order();
            var placed = new BitSet();
            for (int i : r.order()) {
                assertTrue(r.unsupported().get(i) || laid(g, r, placed, i), "Seed " + seed + ", nothing to click for " + g.targets.get(i));
                placed.set(i);
            }
            assertEquals(g.targets.size(), placed.cardinality());
            helped += r.temps().size();
        }
        assertTrue(helped > 1000, "Too easy: " + helped);
    }

    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    private static boolean stands(Grid g, BitSet placed, int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < g.w && y < g.h && z < g.l && g.at[g.cell(x, y, z)] >= 0 && placed.get(g.at[g.cell(x, y, z)]);
    }

    private static boolean laid(Grid g, SchematicOrder.Result r, BitSet placed, int i) {
        var t = g.targets.get(i);
        var column = r.temps().stream().filter(temp -> temp.forTarget() == i).toList();
        if (!column.isEmpty()) {
            // The column is left out when a neighbour gives the face by then.
            var foot = column.getFirst();
            if (foot.y() == 0 || stands(g, placed, foot.x(), foot.y() - 1, foot.z())) return true;
        }
        for (var d : SIDES) {
            if ((t.sides() & SchematicOrder.side(d[0], d[1], d[2])) == 0) continue;
            int x = t.x() + d[0], y = t.y() + d[1], z = t.z() + d[2];
            // The ground, and what the crew finds beyond the edge of the drawing.
            if (y < 0 || x < 0 || z < 0 || x >= g.w || z >= g.l || stands(g, placed, x, y, z)) return true;
            if (y >= g.h || placed.get(g.at[g.cell(x, y, z)] < 0 ? g.targets.size() : g.at[g.cell(x, y, z)])) continue;
            // One temporary block in this cell, against something that stands.
            for (var e : SIDES) if (stands(g, placed, x + e[0], y + e[1], z + e[2])) return true;
        }
        return false;
    }

    @Test void ordersTensOfThousandsOfBlocksQuickly() {
        var g = new Grid(64, 30, 64);
        for (int y = 0; y < 30; y++) for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++)
            if (x == 0 || z == 0 || x == 63 || z == 63 || y % 3 == 0)
                g.add(x, y, z, y == 0 ? SchematicOrder.FOUNDATION : SchematicOrder.SOLID, new int[0], true);
        assertTrue(g.targets.size() > 45_000);
        long start = System.nanoTime();
        var r = g.order();
        assertTrue(System.nanoTime() - start < 3_000_000_000L);
        assertEquals(g.targets.size(), r.order().length);
        assertTrue(r.temps().isEmpty());
        for (int i = 1; i < r.order().length; i++)
            assertTrue(SchematicOrder.bandOf(g.targets.get(r.order()[i])) >= SchematicOrder.bandOf(g.targets.get(r.order()[i - 1])) - 0);
    }
}
