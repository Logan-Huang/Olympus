package dev.olympus.server;

import dev.olympus.server.PortalFrame.Seen;
import dev.olympus.server.PortalFrame.Site;
import dev.olympus.server.PortalFrame.Kind;
import dev.olympus.server.PortalFrame.Verdict;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class NetherLogicTest {
    /** A sparse grid: listed cells are seen, everything else is not looked at yet. */
    private static final class Grid implements PortalFrame.Known {
        final Map<List<Integer>, Seen> cells = new HashMap<>();

        Grid put(int x, int y, int z, Seen seen) { cells.put(List.of(x, y, z), seen); return this; }

        /** Flat ground at y over a square, seen air for six blocks above it. */
        Grid flat(int x0, int x1, int z0, int z1, int y) {
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
                put(x, y, z, Seen.SOLID);
                for (int v = 1; v <= 6; v++) put(x, y + v, z, Seen.AIR);
            }
            return this;
        }

        @Override public Seen at(int x, int y, int z) { return cells.get(List.of(x, y, z)); }
    }

    private static final Site EAST = new Site(0, 0, 0, 1, 0, 0, 1);

    @Test
    void framePlanPlacesTenObsidianAndFourFillersEachOnASupportThatTouchesIt() {
        int obsidian = 0, filler = 0;
        Set<List<Integer>> placed = new HashSet<>();
        var frame = new HashSet<List<Integer>>();
        for (int u = 0; u <= 3; u++) for (int v = 0; v <= 4; v++)
            if ((u == 0 || u == 3 || v == 0 || v == 4) && !((u == 0 || u == 3) && (v == 0 || v == 4))) frame.add(List.of(u, v, 0));
        // The ground row's corners stay as ground, so they count as placed support from the start.
        placed.add(List.of(0, 0, 0));
        placed.add(List.of(3, 0, 0));
        for (var step : PortalFrame.STEPS) {
            if (step.kind() == Kind.OBSIDIAN || step.kind() == Kind.FILLER || step.kind() == Kind.LIGHT) {
                int distance = Math.abs(step.u() - step.su()) + Math.abs(step.v() - step.sv()) + Math.abs(step.n() - step.sn());
                assertEquals(1, distance, "support must touch its target: " + step);
                if (step.sv() > 0) assertTrue(placed.contains(List.of(step.su(), step.sv(), step.sn())),
                        "support placed before use: " + step);
            }
            if (step.kind() == Kind.OBSIDIAN) {
                obsidian++;
                assertTrue(frame.remove(List.of(step.u(), step.v(), step.n())), "obsidian on the frame: " + step);
                placed.add(List.of(step.u(), step.v(), step.n()));
            } else if (step.kind() == Kind.FILLER) {
                filler++;
                placed.add(List.of(step.u(), step.v(), step.n()));
            }
        }
        assertEquals(PortalFrame.OBSIDIAN, obsidian);
        assertEquals(PortalFrame.FILLER, filler + 2, "two filler corners plus two scaffold blocks");
        assertTrue(frame.isEmpty(), "every frame cell is planned: " + frame);
        // The scaffold goes up before the high placements and comes down after lighting.
        var kinds = PortalFrame.STEPS.stream().map(PortalFrame.Step::kind).toList();
        assertTrue(kinds.indexOf(Kind.RAISE) < kinds.indexOf(Kind.FILLER));
        assertTrue(kinds.indexOf(Kind.LIGHT) < kinds.indexOf(Kind.LOWER));
        assertEquals(Kind.LOWER, kinds.getLast());
        assertEquals(6, PortalFrame.interior().size());
    }

    @Test
    void siteCheckNeedsSeenGroundAndSeenOpenSpace() {
        var grid = new Grid().flat(-2, 6, -2, 6, 0);
        assertEquals(Verdict.OK, PortalFrame.check(grid, EAST));
        // A tree trunk in the frame rejects the site at once, even with unseen cells elsewhere.
        grid.put(2, 3, 0, Seen.SOLID);
        assertEquals(Verdict.BLOCKED, PortalFrame.check(grid, EAST));
        grid.put(2, 3, 0, Seen.AIR);
        // A hole in the ground row is never filled.
        grid.put(1, 0, 0, Seen.AIR);
        assertEquals(Verdict.BLOCKED, PortalFrame.check(grid, EAST));
        grid.put(1, 0, 0, Seen.FLUID);
        assertEquals(Verdict.BLOCKED, PortalFrame.check(grid, EAST));
        grid.put(1, 0, 0, Seen.SOLID);
        // A cell the ray could not reach is not trusted.
        grid.put(1, 0, 2, Seen.UNKNOWN);
        assertEquals(Verdict.UNKNOWN, PortalFrame.check(grid, EAST));
        // A cell not yet looked at keeps the check pending.
        grid.cells.remove(List.of(1, 0, 2));
        assertEquals(Verdict.PENDING, PortalFrame.check(grid, EAST));
        // Cells far outside the plan do not matter.
        grid.put(1, 0, 2, Seen.SOLID).put(5, 1, 5, Seen.SOLID);
        assertEquals(Verdict.OK, PortalFrame.check(grid, EAST));
    }

    @Test
    void candidateSitesPutTheLowStanceNearTheBuilderOnItsOwnLevel() {
        var sites = PortalFrame.around(10, 64, -3, 2);
        assertEquals(4 * 25, sites.size());
        for (var site : sites.subList(0, 4)) {
            var low = site.at(PortalFrame.LOW_U, 0, PortalFrame.LOW_N);
            assertArrayEquals(new int[]{10, 64, -3}, low);
        }
        for (var site : sites) {
            assertEquals(64, site.y());
            assertEquals(0, site.ux() * site.nx() + site.uz() * site.nz(), "front is perpendicular to the frame");
        }
    }

    @Test
    void pourRimCoversTheMostLavaAndTheStanceIsNeverBesideLava() {
        var grid = new Grid().flat(-4, 12, -4, 8, 0);
        var lava = new ArrayList<int[]>();
        for (int x = 2; x <= 7; x++) for (int z = 2; z <= 4; z++) {
            grid.put(x, 0, z, Seen.FLUID);
            lava.add(new int[]{x, 0, z});
        }
        var cast = PortalFrame.cast(grid, lava, 0, 0, 0);
        assertNotNull(cast);
        assertEquals(Seen.SOLID, grid.at(cast.rx(), 0, cast.rz()));
        for (var source : lava) {
            assertFalse(Math.abs(source[0] - cast.sx()) <= 1 && Math.abs(source[2] - cast.sz()) <= 1,
                    "stance beside lava at " + cast);
        }
        assertEquals(1, Math.abs(cast.rx() - cast.sx()) + Math.abs(cast.rz() - cast.sz()), "stance beside the rim");
        assertTrue(cast.covered() >= 10, "a long-side rim covers most of the pool: " + cast);
        // Lava below the builder's ground level is not poured on from here.
        assertNull(PortalFrame.cast(grid, List.of(new int[]{3, -1, 3}), 0, 0, 0));
        // Without seen headroom over the rim there is no cast.
        var closed = new Grid().put(1, 0, 0, Seen.SOLID).put(1, 1, 0, Seen.SOLID);
        assertNull(PortalFrame.cast(closed, List.of(new int[]{0, 0, 0}), 0, 0, 0));
    }

    @Test
    void obsidianIsOpenedOnlyWithSeenSidesAndNothingFlowingAbove() {
        var grid = new Grid();
        grid.put(0, 0, 0, Seen.SOLID).put(1, 0, 0, Seen.SOLID).put(-1, 0, 0, Seen.AIR)
                .put(0, 0, 1, Seen.SOLID).put(0, 0, -1, Seen.SOLID).put(0, 1, 0, Seen.AIR);
        assertTrue(PortalFrame.safeToOpen(grid, 0, 0, 0));
        grid.put(1, 0, 0, Seen.FLUID);
        assertFalse(PortalFrame.safeToOpen(grid, 0, 0, 0), "a lava source beside would flow in");
        grid.put(1, 0, 0, Seen.UNKNOWN);
        assertFalse(PortalFrame.safeToOpen(grid, 0, 0, 0), "an unseen side is not trusted");
        grid.put(1, 0, 0, Seen.SOLID).put(0, 1, 0, Seen.FLUID);
        assertFalse(PortalFrame.safeToOpen(grid, 0, 0, 0), "water above would pour into the hole");
    }

    @Test
    void blazeFightBlocksVolleysStrikesInReachAndShootsBetweenVolleys() {
        assertFalse(NetherRules.volley(0));
        assertTrue(NetherRules.volley(48));
        assertTrue(NetherRules.volley(72));
        assertFalse(NetherRules.volley(90));
        assertEquals(60, NetherRules.ticksToVolley(-1));
        assertEquals(0, NetherRules.ticksToVolley(55));
        assertEquals(60, NetherRules.ticksToVolley(90));
        // A due shot raises the shield even with a target at range and a bow ready.
        assertEquals(NetherRules.Action.SHIELD, NetherRules.choose(true, false, true, false, true, true, 60));
        // A charged sword strikes a target in reach between shots.
        assertEquals(NetherRules.Action.STRIKE, NetherRules.choose(false, true, true, false, true, true, 60));
        // An uncharged sword with a mob in reach keeps the shield up.
        assertEquals(NetherRules.Action.SHIELD, NetherRules.choose(false, true, false, true, true, true, 60));
        // At range with time to finish a draw: shoot. Too close to a volley: wait.
        assertEquals(NetherRules.Action.SHOOT, NetherRules.choose(false, false, true, false, true, true, 40));
        assertEquals(NetherRules.Action.WAIT, NetherRules.choose(false, false, true, false, true, true, 10));
        assertEquals(NetherRules.Action.WAIT, NetherRules.choose(false, false, true, false, true, false, 60));
        assertEquals(NetherRules.Action.WAIT, NetherRules.choose(false, false, true, false, false, true, 60));
    }

    @Test
    void rodCountsAndTheTurnHome() {
        assertEquals(7, NetherRules.rods(null));
        assertEquals(3, NetherRules.rods(3));
        assertThrows(IllegalArgumentException.class, () -> NetherRules.rods(0));
        assertThrows(IllegalArgumentException.class, () -> NetherRules.rods(65));
        assertTrue(NetherRules.goHome(8, 0, 7));
        assertTrue(NetherRules.goHome(20, 7, 7));
        assertFalse(NetherRules.goHome(9, 6, 7));
    }
}
