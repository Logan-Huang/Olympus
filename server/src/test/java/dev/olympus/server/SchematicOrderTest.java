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
