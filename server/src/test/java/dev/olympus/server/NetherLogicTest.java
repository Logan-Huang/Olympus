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
    void aTunnelMouthOnALavaLakeIsPouredFromTwoBlocksBack() {
        // A tunnel two high and one wide along x, opening on a lake at x = 5.
        var grid = new Grid();
        var lava = new ArrayList<int[]>();
        for (int x = 0; x <= 4; x++) {
            grid.put(x, 0, 0, Seen.SOLID).put(x, 1, 0, Seen.AIR).put(x, 2, 0, Seen.AIR);
            for (int y = 1; y <= 4; y++) grid.put(x, y, 1, Seen.SOLID).put(x, y, -1, Seen.SOLID);
            grid.put(x, 3, 0, Seen.SOLID).put(x, 4, 0, Seen.SOLID);
        }
        for (int x = 5; x <= 12; x++) for (int z = -5; z <= 5; z++) lava.add(new int[]{x, 0, z});
        assertNull(PortalFrame.cast(grid, lava, 0, 4, 0), "no room to raise a block under the roof as it is");
        var cast = PortalFrame.cast(grid, lava, 0, 4, 0, 2);
        assertNotNull(cast, "the roof can be opened");
        assertEquals(4, cast.rx());
        assertEquals(0, cast.rz());
        assertTrue(cast.sx() == 3 || cast.sx() == 2, "back along the tunnel: " + cast);
        assertEquals(0, cast.sz());
    }

    @Test
    void aCooledSheetOverDeepLavaIsMinedFromTheFarSideBackToTheRim() {
        // Every cell of the lake within five of the rim has set. Each block taken shows more lava under it.
        var sheet = new java.util.HashSet<List<Integer>>();
        var open = new java.util.HashSet<List<Integer>>();
        for (int x = 1; x <= 9; x++) for (int z = -9; z <= 9; z++)
            (Math.abs(x) + Math.abs(z) <= 5 ? sheet : open).add(List.of(x, z));
        int[] here = {0, 0};
        int mined = 0;
        while (mined < PortalFrame.OBSIDIAN + 4) {
            PortalFrame.Standing safe = (x, z) -> {
                if (x > 0 && !sheet.contains(List.of(x, z))) return false;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    if (open.contains(List.of(x + dx, z + dz))) return false;
                return true;
            };
            int[] block = null, stance = null;
            var order = new ArrayList<>(sheet);
            order.sort(java.util.Comparator.comparingDouble(c -> -Math.hypot(c.get(0), c.get(1))));
            for (var c : order) {
                stance = PortalFrame.inside(0, 0, c.get(0), c.get(1), safe);
                if (stance == null) continue;
                block = new int[]{c.get(0), c.get(1)};
                break;
            }
            assertNotNull(block, "ran out after " + mined);
            assertTrue(Math.abs(block[0] - stance[0]) <= 1 && Math.abs(block[1] - stance[1]) <= 1, "close enough to catch the drop");
            assertFalse(block[0] == stance[0] && block[1] == stance[1], "never the block underfoot");
            assertTrue(Math.hypot(stance[0], stance[1]) < Math.hypot(block[0], block[1]), "always on the rim's side of the hole");
            sheet.remove(List.of(block[0], block[1]));
            open.add(List.of(block[0], block[1]));
            here = stance;
            mined++;
        }
        assertTrue(Math.hypot(here[0], here[1]) < 5);
    }

    /** A lake along x > 0, cooled within five cells of the rim at (0, 0). Ground at x <= 0. */
    private static Grid lake(java.util.Set<List<Integer>> sheet) {
        var grid = new Grid().flat(-3, 0, -9, 9, 0);
        for (int x = 1; x <= 9; x++) for (int z = -9; z <= 9; z++) {
            boolean cooled = x + Math.abs(z) <= 5;
            grid.put(x, 0, z, cooled ? Seen.SOLID : Seen.FLUID);
            for (int y = 1; y <= 4; y++) grid.put(x, y, z, Seen.AIR);
            if (cooled) sheet.add(List.of(x, z));
        }
        return grid;
    }

    private static PortalFrame.Pit pit(Grid grid, java.util.Set<List<Integer>> sheet, PortalFrame.Standing open) {
        return PortalFrame.pit(grid, sheet.stream().map(c -> new int[]{c.get(0), c.get(1)}).toList(),
                (x, z) -> sheet.contains(List.of(x, z)), 0, 0, 0, open);
    }

    @Test
    void obsidianIsTakenFromAHoleThatNoLavaCanReach() {
        var sheet = new java.util.HashSet<List<Integer>>();
        var grid = lake(sheet);
        var pit = pit(grid, sheet, (x, z) -> true);
        assertNotNull(pit);
        assertEquals(5, pit.sure(), "two sides, the far side and the two far corners: " + pit);
        assertEquals(1, Math.abs(pit.x() - pit.ledgeX()) + Math.abs(pit.z() - pit.ledgeZ()));
        for (var block : pit.take()) {
            assertTrue(Math.abs(block[0] - pit.ledgeX()) > 1 || Math.abs(block[1] - pit.ledgeZ()) > 1
                    || Math.abs(block[0] - pit.ledgeX()) + Math.abs(block[1] - pit.ledgeZ()) == 2, "the ledge stays");
            for (var side : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                assertTrue(grid.at(block[0] + side[0], 0, block[1] + side[1]) != Seen.FLUID, "nothing runs in through " + List.of(block[0], block[1]));
        }
        var other = pit(grid, sheet, (x, z) -> x != pit.x() || z != pit.z());
        assertNotNull(other);
        assertFalse(other.x() == pit.x() && other.z() == pit.z(), "a hole that failed is not tried again");
    }

    @Test
    void theFarEndIsEmptiedFirstAndTheMinerClimbsOutTowardHome() {
        var sheet = new java.util.HashSet<List<Integer>>();
        var grid = new Grid().flat(-3, 0, -3, 3, 0);
        for (int x = 1; x <= 12; x++) for (int z = -3; z <= 3; z++) {
            boolean cooled = x <= 11 && Math.abs(z) <= 2;
            if (cooled) sheet.add(List.of(x, z));
            grid.put(x, 0, z, cooled ? Seen.SOLID : Seen.FLUID).put(x, 1, z, Seen.AIR).put(x, 2, z, Seen.AIR);
        }
        var pit = pit(grid, sheet, (x, z) -> true);
        assertNotNull(pit);
        assertTrue(pit.x() >= 8, "the near end is the way back: " + pit);
        assertTrue(Math.hypot(pit.ledgeX(), pit.ledgeZ()) < Math.hypot(pit.x(), pit.z()), "out on the near side: " + pit);
    }

    @Test
    void stonesAreLaidOverToObsidianBehindAHoleButNeverBesideLava() {
        // Rim at x 0, three open holes, then obsidian. Lava has come back into the row at z 1.
        var grid = new Grid().flat(-3, 0, -3, 3, 0);
        for (int x = 1; x <= 3; x++) for (int z = -2; z <= 1; z++)
            grid.put(x, 0, z, z == 1 ? Seen.FLUID : Seen.AIR).put(x, 1, z, Seen.AIR).put(x, 2, z, Seen.AIR);
        var filled = new java.util.HashSet<List<Integer>>();
        PortalFrame.Standing floor = (x, z) -> x <= 0 && x >= -3 && Math.abs(z) <= 3 || x == 4 && Math.abs(z) <= 1 || filled.contains(List.of(x, z));
        PortalFrame.Standing left = (x, z) -> x == 4 && Math.abs(z) <= 1;
        int stones = 0;
        for (PortalFrame.Span span; (span = PortalFrame.causeway(grid, floor, left, (x, z) -> !filled.contains(List.of(x, z)), 0, 0, 0)) != null; stones++) {
            assertEquals(1, Math.abs(span.x() - span.fromX()) + Math.abs(span.z() - span.fromZ()));
            assertTrue(floor.at(span.fromX(), span.fromZ()), "each stone is laid from firm footing: " + span);
            assertTrue(span.z() <= -1, "not beside the lava: " + span);
            filled.add(List.of(span.x(), span.z()));
            grid.put(span.x(), 0, span.z(), Seen.SOLID);
            assertTrue(stones < 5, "no more stones than the gap is wide");
        }
        assertEquals(3, stones);
        assertNull(PortalFrame.causeway(grid, floor, (x, z) -> false, (x, z) -> true, 0, 0, 0), "nothing left to fetch");
    }

    @Test
    void noHoleIsOpenedBesideLavaOrWithoutRoomToClimbOut() {
        var narrow = new java.util.HashSet<List<Integer>>(List.of(List.of(1, 0), List.of(2, 0), List.of(3, 0)));
        var grid = new Grid().flat(-3, 0, -3, 3, 0);
        for (int x = 1; x <= 5; x++) for (int z = -3; z <= 3; z++)
            grid.put(x, 0, z, narrow.contains(List.of(x, z)) ? Seen.SOLID : Seen.FLUID).put(x, 1, z, Seen.AIR).put(x, 2, z, Seen.AIR);
        assertNull(pit(grid, narrow, (x, z) -> true), "lava on both sides");
        var sheet = new java.util.HashSet<List<Integer>>();
        var low = lake(sheet);
        for (int x = -3; x <= 9; x++) for (int z = -9; z <= 9; z++) low.put(x, 2, z, Seen.SOLID);
        assertNull(pit(low, sheet, (x, z) -> true), "a roof too low to stand under");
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
        assertTrue(Math.hypot(cast.rx() - cast.sx(), cast.rz() - cast.sz()) <= 2, "the rim is in easy reach");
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
