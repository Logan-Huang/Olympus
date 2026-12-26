package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SchematicBuildTest {
    private static final String STAIR = "cobbled_deepslate_stairs";

    @BeforeAll static void registry() { ClickBench.start(); }

    @Test void aResumedPorchCanHideTheWalkToAFundedEave() throws Exception {
        var origin = new BlockPos(80, -64, 80);
        var porch = origin.offset(19, 15, 19);
        var roof = origin.offset(24, 18, 18);
        var cells = new short[37 * 26 * 29];
        cells[(17 * 29 + 18) * 37 + 24] = 1;
        cells[(18 * 29 + 18) * 37 + 24] = 2;
        var palette = List.of("minecraft:air", "minecraft:spruce_log", "minecraft:" + STAIR + "[facing=north]");
        var model = new SchematicFile.Model("schem", 37, 26, 29, palette, cells, 2, 0, 0, 0, 1).withSections(null, 13);
        var plan = SchematicPlan.analyze("Studio-Site-Eave.schem", model, List.of(), Map.of());
        var build = new SchematicBuild(plan, origin, List.of(new Agent("Atlas", "Atlas")), null, null, List.of(), null);
        var sight = new SchematicSight(origin, origin.offset(36, 25, 28));
        var field = SchematicBuild.class.getDeclaredField("sight");
        field.setAccessible(true);
        field.set(build, sight);
        verified(build, 0);
        assertTrue(sight.known(roof.below()));

        // The last known porch column is x99. The next four-block square is still unseen.
        var ground = new SchematicRoute.Ground() {
            @Override public boolean known(SchematicRoute.Cell c) { return c.x() <= porch.getX(); }
            @Override public boolean clear(SchematicRoute.Cell c) { return known(c) && c.y() >= porch.getY(); }
            @Override public double stand(SchematicRoute.Cell c) { return known(c) && c.y() == porch.getY() ? c.y() : Double.NaN; }
        };
        var start = new SchematicRoute.Cell(porch.getX(), porch.getY(), porch.getZ());
        var ways = SiteWays.walking(ground, null, start, start.y(), 0, start.offset(-3, -2, -2), start.offset(6, 4, 3));
        assertTrue(ways.whole());
        assertFalse(ways.near(roof.getX(), roof.getY(), roof.getZ()));
        var pack = Map.of(STAIR, 1);
        assertTrue(build.surveyInset(1, porch, pack, ways));
        assertFalse(build.surveyInset(1, porch, Map.of(), ways));
        assertFalse(build.surveyInset(1, porch.above(), pack, ways));
        var ledge = SiteWays.walking(ground, null, start, start.y(), 0, start, start.offset(6, 4, 1));
        assertFalse(build.surveyInset(1, porch, pack, ledge));
        for (int x = 23; x <= 25; x++) for (int z = 20; z <= 21; z++) sight.learn(origin.offset(x, 15, z));
        assertFalse(build.surveyInset(1, porch, pack, ways));
    }

    private static SchematicBuild column(int grade, String... states) {
        var palette = Arrays.stream(states).map(s -> "minecraft:" + s).distinct().toList();
        short[] cells = new short[states.length];
        for (int i = 0; i < cells.length; i++) cells[i] = (short) palette.indexOf("minecraft:" + states[i]);
        var model = new SchematicFile.Model("schem", 1, states.length, 1, palette, cells, cells.length, 0, 0, 0, 1)
                .withSections(null, grade);
        var plan = SchematicPlan.analyze("Studio-Site-test.schem", model, List.of(), Map.of());
        return new SchematicBuild(plan, new BlockPos(-65, 94, -2), List.of(new Agent("Iris", "Iris")),
                null, null, List.of(), null);
    }

    /** Stage verified receipts without starting a server or adding a test entrypoint to production. */
    private static void verified(SchematicBuild build, int... indices) throws ReflectiveOperationException {
        var mark = SchematicBuild.class.getDeclaredMethod("markDone", int.class);
        mark.setAccessible(true);
        for (int i : indices) mark.invoke(build, i);
    }

    /** Join through the real volunteer path without a running server. */
    private static Skill volunteer(SchematicBuild site, Agent helper) throws ReflectiveOperationException {
        var player = Class.forName("carpet.patches.EntityPlayerMPFake", false, SchematicBuild.class.getClassLoader());
        var join = SchematicBuild.class.getDeclaredMethod("join", Agent.class, player, String.class);
        join.setAccessible(true);
        return (Skill) join.invoke(site, helper, null, "construction and supplies");
    }

    private static void route(Skill worker, Skill approach, Skill child) throws ReflectiveOperationException {
        var planned = worker.getClass().getDeclaredField("siteApproach");
        var active = worker.getClass().getDeclaredField("child");
        planned.setAccessible(true);
        active.setAccessible(true);
        planned.set(worker, approach);
        active.set(worker, child);
    }

    @Test void repeatedEscapeDelaysOnlyThatVolunteerAtThatSite() throws Exception {
        var site = column(0, "dirt", "spruce_log");
        var other = column(0, "oak_planks");
        var helper = new Agent("bot16", "bot16");
        var worker = volunteer(site, helper);
        var walk = new Walk(site.rally(), 4);
        route(worker, walk, walk);
        int now = 1000;
        SchematicBuild.stuckApproach(worker, now, Map::of);
        assertFalse(site.approaches.ready(helper, now + 244));
        assertFalse(site.approaches.ready(helper, now + 599));
        assertTrue(site.approaches.ready(helper, now + 600));
        assertTrue(other.approaches.ready(helper, now + 244));
        assertTrue(site.approaches.ready(new Agent("Iris", "Iris"), now + 244));
        SchematicBuild.stuckApproach(worker, now + 600, () -> Map.of("dirt", 1));
        assertFalse(site.approaches.ready(helper, now + 844), "incidental fill is not a timber delivery");
    }

    @Test void aReplacedWalkRegularWorkerOrTimberLoadKeepsItsEligibility() throws Exception {
        var site = column(0, "spruce_log", "mangrove_slab");
        var helper = new Agent("bot16", "bot16");
        var iris = new Agent("Iris", "Iris");
        var worker = volunteer(site, helper);
        var regular = site.member(iris);
        var walk = new Walk(site.rally(), 4);
        route(regular, walk, walk);
        SchematicBuild.stuckApproach(regular, 1000, () -> fail("regular worker"));
        SchematicBuild.stuckApproach(worker, 1000, () -> fail("no approach"));
        route(worker, walk, new Walk(site.rally(), 4));
        SchematicBuild.stuckApproach(worker, 1000, () -> fail("different walk"));
        route(worker, walk, walk);
        for (var item : List.of("spruce_log", "mangrove_log", "mangrove_planks", "mangrove_slab"))
            SchematicBuild.stuckApproach(worker, 1000, () -> Map.of(item, 1));
        assertTrue(site.approaches.ready(helper, 1244));
        assertTrue(site.approaches.ready(iris, 1244));
    }

    @Test void aPaidCourseGetsJustOneAdjacentTurnBeforeMaintenance() throws Exception {
        var build = column(1, "stone_bricks", "glass", "glass", "glass");
        var first = build.rally();
        var feet = first.east(2);
        var turn = new SchematicBuild.CourseTurn();
        assertFalse(turn.due(1040));
        turn.arrived(1041);
        assertTrue(turn.due(1041));
        assertTrue(turn.keep(true));
        assertFalse(turn.due(1042));

        verified(build, 0, 1);
        turn.confirmed(1043, first);
        assertTrue(turn.due(1043));
        assertTrue(turn.eligible(first.south()));
        assertFalse(turn.eligible(first.south().east()));
        assertFalse(turn.eligible(first.above(2)));
        assertFalse(build.arrivalCourse(turn, feet, 1043, 0, Map.of(), t -> true));
        assertFalse(build.arrivalCourse(turn, feet, 1043, 0, Map.of("glass", 2), t -> false));
        assertTrue(turn.keep(build.arrivalCourse(turn, feet, 1043, 0, Map.of("glass", 2), t -> t == 2)));
        assertFalse(turn.due(1043));
        assertFalse(turn.due(1044)); // no renewal on a missed click

        verified(build, 2);
        turn.confirmed(1045, first.above());
        assertTrue(build.arrivalCourse(turn, feet, 1045, 0, Map.of("glass", 1), t -> t == 3));
        assertFalse(turn.due(1045)); // even a payable third block must yield
    }

    @Test void onlyAnAvailablePaidCourseCanDelayTheOutsideRepair() throws Exception {
        var turn = new SchematicBuild.CourseTurn();
        var build = column(1, "stone_bricks", "glass");
        var feet = build.rally().east(2);
        var pack = Map.of("glass", 1);
        var looks = new AtomicInteger();
        java.util.function.IntPredicate clear = t -> { looks.incrementAndGet(); return t == 1; };
        assertFalse(build.arrivalCourse(turn, feet, 40, 0, pack, clear)); // absent floor
        verified(build, 0);
        assertFalse(build.arrivalCourse(turn, feet, 40, 0, Map.of(), clear));
        assertFalse(build.arrivalCourse(turn, feet.east(3), 40, 0, pack, clear));
        assertFalse(column(1, "dirt", "glass").arrivalCourse(turn, feet, 40, 0, Map.of("dirt", 3), clear));
        var field = SchematicBuild.class.getDeclaredField("stations");
        field.setAccessible(true);
        var stations = (SiteStations) field.get(build);
        stations.keep(1, new int[]{1}, 41);
        assertFalse(build.arrivalCourse(turn, feet, 40, 0, pack, clear));
        assertEquals(0, looks.get());
        assertFalse(build.arrivalCourse(turn, feet, 41, 0, pack, t -> false));
        assertTrue(build.arrivalCourse(turn, feet, 41, 0, pack, clear));
        assertTrue(build.arrivalCourse(turn, feet, 41, 1, pack, clear)); // no claim or payment in the check
        assertEquals(1, build.verified());
        verified(build, 1);
        assertFalse(build.arrivalCourse(turn, feet, 42, 0, pack, clear));
        assertEquals(2, looks.get());
    }

    @Test void anUpstairsLoadCanReturnFromTheLowYardBeforeSixMisses() throws Exception {
        var states = new String[19];
        Arrays.fill(states, "air");
        states[1] = "dirt";
        states[13] = "mossy_cobblestone";
        states[14] = "flowering_azalea";
        states[18] = STAIR;
        var build = column(13, states);
        var yard = new BlockPos(-64, 96, 31);
        assertEquals(107, build.rally().getY());
        assertFalse(build.needsApproach(new BlockPos(-64, 96, -2), 0));
        assertEquals(108, build.arrival(yard).getY());
        var pack = Map.of(STAIR, 19);
        assertTrue(build.carriesCourse(pack, t -> true));
        assertFalse(build.carriesCourse(pack, t -> false));
        assertFalse(build.carriesCourse(Map.of("dirt", 4, STAIR, 19), t -> true));
        verified(build, 3);
        assertFalse(build.carriesCourse(pack, t -> true));
    }

    @Test void aMissingTileKeepsItsCapAndTheWallAboveItOpen() throws Exception {
        var build = column(1, "dirt", "mossy_cobblestone", "oak_planks", "spruce_log");
        assertTrue(build.coversGap(2));
        assertTrue(build.coversGap(3));
        verified(build, 1);
        assertFalse(build.coversGap(2));
        assertFalse(build.coversGap(3));
        assertFalse(column(0, "mossy_cobblestone", "oak_planks").coversGap(1));
        for (var unsafe : List.of("chest", "barrel", "sand", "oak_slab", "furnace"))
            assertFalse(column(1, "dirt", "mossy_cobblestone", unsafe).coversGap(2), unsafe);
    }

    @Test void aWholeBandOfMissingLightsCannotHideTheOnlyFundedStair() throws Exception {
        int area = 20 * 20;
        short[] cells = new short[5 * area];
        Arrays.fill(cells, 0, area, (short) 1);
        Arrays.fill(cells, area, 2 * area, (short) 2);
        cells[4 * area] = 3;
        var palette = List.of("minecraft:air", "minecraft:oak_planks", "minecraft:lantern", "minecraft:" + STAIR);
        var model = new SchematicFile.Model("schem", 20, 5, 20, palette, cells, 801, 0, 0, 0, 1)
                .withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-lights.schem", model, List.of(), Map.of());
        var build = new SchematicBuild(plan, BlockPos.ZERO, List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
        verified(build, java.util.stream.IntStream.range(0, area).toArray());
        assertEquals(800, plan.rank[800]);
        assertTrue(build.carriesCourse(Map.of(STAIR, 1), t -> t == 800));
        assertTrue(build.carriesCourse(Map.of("lantern", 1), t -> true));
        assertFalse(build.carriesCourse(Map.of(), t -> true));
    }

    @Test void theTwoEavesHaveVanillaSideClicksFromTheOutsideEvenWithoutSpruce() {
        for (var look : List.of(Direction.NORTH, Direction.SOUTH)) {
            var bench = new ClickBench();
            var cell = ClickBench.CELL;
            var want = ClickBench.state(STAIR + "[facing=" + look + ",half=bottom]");
            bench.set(cell.west(), want);
            var outside = cell.relative(look.getOpposite(), 2).below();
            bench.set(outside.below(), ClickBench.state("dirt"));
            var found = new java.util.ArrayList<ClickBench.Shot>();
            bench.shots(new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS), cell, want, shot ->
                    shot.feet().equals(outside) && shot.state() == want && found.add(shot));
            assertFalse(found.isEmpty(), look.toString());
        }
    }

    @Test void liftedDeckCanBeFilledFromTheOriginalRimWithoutFollowingTheDrop() {
        var bench = new ClickBench();
        var gap = ClickBench.CELL;
        var tile = ClickBench.state("spruce_planks");
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            bench.set(gap.offset(x, -1, z), tile);
            if (x == 0 && z == 0) continue;
            bench.set(gap.offset(x, 0, z), tile);
            bench.set(gap.offset(x, 1, z), tile);
        }
        bench.set(gap.south().above(2), ClickBench.state(STAIR + "[facing=south,half=bottom]"));
        mossyShot(bench, gap.north().above(2));
    }

    private static void mossyShot(ClickBench bench, BlockPos rim) {
        var want = ClickBench.state("mossy_cobblestone");
        var found = new java.util.ArrayList<ClickBench.Shot>();
        bench.shots(new ItemStack(Items.MOSSY_COBBLESTONE), ClickBench.CELL, want, shot ->
                shot.feet().equals(rim) && shot.state() == want && found.add(shot));
        assertFalse(found.isEmpty(), rim.toShortString());
    }

    @Test void oneSideColumnIsEnoughEvenWithNoFloorUnderTheBuriedBlock() {
        for (var side : List.of(Direction.NORTH, Direction.EAST, Direction.WEST)) {
            var bench = new ClickBench();
            var gap = ClickBench.CELL;
            var stone = ClickBench.state("cobblestone");
            boolean garden = side != Direction.NORTH;
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                var at = gap.offset(x, 0, z);
                if (at.equals(gap.relative(side))) continue;
                if (!at.equals(gap)) bench.set(at, stone);
                bench.set(at.above(), stone);
            }
            bench.set(gap.above(2), ClickBench.state("spruce_log"));
            var rim = gap.relative(side, 2).above(garden ? 0 : 2);
            bench.set(rim.below(), garden ? ClickBench.state("grass_block") : ClickBench.state("oak_planks"));
            if (garden) bench.set(gap.relative(side).above(3), ClickBench.state(
                    "spruce_trapdoor[open=true,facing=" + side + "]"));
            // After the rim cut, the center ray used for the second break must hit
            // the adjacent base first. The masonry is still inaccessible from here.
            var base = gap.relative(side);
            bench.set(base, stone);
            var eye = Vec3.atBottomCenterOf(rim).add(0, 1.62, 0);
            BlockGetter world = bench.level;
            var hit = world.clip(new ClipContext(eye, Vec3.atCenterOf(base), ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, CollisionContext.empty()));
            assertEquals(HitResult.Type.BLOCK, hit.getType());
            assertEquals(base, hit.getBlockPos());
            assertFalse(hit.isInside());
            assertTrue(eye.distanceTo(hit.getLocation()) < 4.4);
            var moss = ClickBench.state("mossy_cobblestone");
            bench.shots(new ItemStack(Items.MOSSY_COBBLESTONE), gap, moss, shot -> {
                assertFalse(shot.feet().equals(rim) && shot.state() == moss);
                return false;
            });
            bench.set(base, ClickBench.state("air"));
            mossyShot(bench, rim);
            bench.set(gap, moss);
            var backfill = new java.util.ArrayList<ClickBench.Shot>();
            bench.shots(new ItemStack(Items.COBBLESTONE), base, stone, shot ->
                    shot.feet().equals(rim) && shot.state() == stone && backfill.add(shot));
            assertFalse(backfill.isEmpty(), "no base replacement from " + rim.toShortString());
        }
    }

    // Pairs of cells, from bottom up. Indices 2 and 3 are the buried masonry and adjacent stone.
    private static SchematicBuild deck(String cover, String above, String rim) {
        var palette = List.of("minecraft:air", "minecraft:dirt", "minecraft:mossy_cobblestone",
                "minecraft:cobblestone", "minecraft:" + cover, "minecraft:" + rim, "minecraft:" + above,
                "minecraft:oak_pressure_plate");
        short[] cells = {1,1, 2,3, 4,5, 6,0, (short) (above.equals("oak_fence") ? 7 : 0),0};
        var model = new SchematicFile.Model("schem", 2, 5, 1, palette, cells, 8, 0, 0, 0, 1)
                .withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-deck.schem", model, List.of(), Map.of());
        return new SchematicBuild(plan, BlockPos.ZERO, List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
    }

    private static void receipts(SchematicBuild build, int... indices) throws ReflectiveOperationException {
        verified(build, indices);
        var field = SchematicBuild.class.getDeclaredField("restoredCovers");
        field.setAccessible(true);
        for (int t : indices) ((java.util.BitSet) field.get(build)).set(t);
    }

    @Test void failedSecondLiftCannotFallThroughToPlacementOrReadTheHiddenTarget() throws Exception {
        var build = deck("oak_planks", "oak_fence", "oak_planks");
        receipts(build, 0,1,3,4,6);
        assertEquals(3, build.liftTile(2));
        // A competing claim or occupant prevents the second lift. There is no level to query.
        assertNull(build.afterLift(2, null));
        var busy = SchematicBuild.class.getDeclaredField("busy");
        busy.setAccessible(true);
        ((java.util.BitSet) busy.get(build)).set(3);
        assertEquals(-1, build.liftTile(2));
        assertNull(build.afterLift(2, null));
        // The furniture can disappear while the neighboring rim is being lifted.
        var capped = deck("oak_planks", "oak_fence", "oak_planks");
        receipts(capped, 0,1,3,4);
        assertEquals(4, capped.liftTile(2));
        assertNull(capped.afterLift(2, null));
        var open = deck("oak_planks", "oak_fence", "oak_planks");
        receipts(open, 0,1,4,6);
        assertNotNull(open.afterLift(2, null));
    }

    @Test void anInterruptedSideOpeningResumesInOrderAndKeepsThePostAndTable() throws Exception {
        for (var above : List.of("spruce_log[axis=z]", "spruce_log[axis=x]", "oak_fence", "spruce_stairs[facing=east]")) {
            var cover = above.startsWith("spruce_log") ? "cobblestone" : "oak_planks";
            var rim = above.endsWith("z]") ? "mossy_cobblestone" : "oak_planks";
            var build = deck(cover, above, rim);
            receipts(build, 0,1,3,4,5,6);
            assertEquals(5, build.liftTile(2), above);
            // Restart after the first cut. The missing rim cannot be resealed by a teammate.
            build = deck(cover, above, rim);
            receipts(build, 0,1,3,4,6);
            assertTrue(build.coversGap(5));
            assertEquals(3, build.liftTile(2));
            // Restart after both cuts. Leave the opening for a real placement, then backfill bottom first.
            build = deck(cover, above, rim);
            receipts(build, 0,1,4,6);
            assertEquals(-1, build.liftTile(2));
            assertTrue(build.coversGap(3));
            assertTrue(build.coversGap(5));
            verified(build, 2);
            assertFalse(build.coversGap(3));
            assertTrue(build.coversGap(5));
            verified(build, 3);
            assertFalse(build.coversGap(5));
        }
    }

    @Test void unrecordedSideTilesAndContainersDoNotAuthorizeAnOpening() throws Exception {
        var build = deck("oak_planks", "oak_fence", "oak_planks");
        receipts(build, 0,1,4,5,6);
        verified(build, 3);
        assertEquals(-1, build.liftTile(2));
        build = deck("oak_planks", "oak_fence", "oak_planks");
        receipts(build, 0,1,3,4,6);
        verified(build, 5);
        assertEquals(-1, build.liftTile(2));
        build = deck("oak_planks", "oak_fence", "barrel");
        receipts(build, 0,1,3,4,5,6);
        assertEquals(-1, build.liftTile(2));
        assertFalse(build.coversGap(3));
    }

    @Test void cleanupRechecksOnlyABoundedBatchAndWaitsForMissingObservations() throws Exception {
        String[] cells = new String[129];
        Arrays.fill(cells, "cobblestone");
        var build = column(0, cells);
        verified(build, java.util.stream.IntStream.range(0, cells.length).toArray());
        var reads = new AtomicInteger();
        var stone = ClickBench.state("cobblestone");
        assertNull(build.checkTargets(pos -> { reads.incrementAndGet(); return stone; }));
        assertEquals(128, reads.get());
        assertNull(build.checkTargets(pos -> null));
        var last = build.origin.above(128);
        assertEquals(last, build.checkTargets(pos -> ClickBench.state("air")));
        assertEquals(128, build.verified());
        assertEquals(Map.of("cobblestone", 1), build.due());
        assertTrue(build.carriesCourse(Map.of("cobblestone", 1), t -> true));
    }

    @Test void trampledFarmlandReopensItsWheatBeforeAnotherCleanupPass() throws Exception {
        var build = column(1, "dirt", "farmland[moisture=0]", "wheat[age=0]");
        verified(build, 0, 1, 2);
        var plot = build.origin.above();
        assertNull(build.checkTargets(pos -> pos.equals(build.origin) ? ClickBench.state("dirt") : null));
        assertEquals(3, build.verified());
        assertEquals(plot, build.checkTargets(pos -> ClickBench.state(pos.equals(plot) ? "dirt" : "air")));
        assertEquals(Map.of("wheat_seeds", 1), build.due());
        assertEquals(1, build.verified(), "Trampling reopens both the till and the crop");
        build.reviewSoil(pos -> ClickBench.state("air"));
        assertEquals(Map.of("dirt", 1, "wheat_seeds", 1), build.due());
        build.reviewSoil(pos -> ClickBench.state("dirt"));
        assertEquals(Map.of("wheat_seeds", 1), build.due());
        assertEquals(1, build.verified());
        verified(build, 1);
        assertEquals(Map.of("wheat_seeds", 1), build.due());
    }

    @Test void wetSoilAndGrowingWheatStandButHarvestedWheatNeedsSeedAlone() throws Exception {
        for (String actual : List.of("wheat[age=7]", "air")) {
            var build = column(1, "dirt", "farmland[moisture=0]", "wheat[age=0]");
            verified(build, 0, 1, 2);
            var wheat = build.origin.above(2);
            var changed = build.checkTargets(pos -> ClickBench.state(pos.equals(build.origin) ? "dirt"
                    : pos.equals(wheat) ? actual : "farmland[moisture=7]"));
            assertEquals(actual.equals("air") ? wheat : null, changed);
            assertEquals(actual.equals("air") ? Map.of("wheat_seeds", 1) : Map.of(), build.due());
        }
    }

    @Test void changedPotReopensBothPartsOfOneTarget() throws Exception {
        var build = column(0, "oak_planks", "potted_poppy");
        verified(build, 0, 1);
        var tile = build.origin.above();
        assertEquals(tile, build.checkTargets(pos -> ClickBench.state(pos.equals(tile) ? "flower_pot" : "oak_planks")));
        assertEquals(1, build.verified());
        assertEquals(Map.of("flower_pot", 1, "poppy", 1), build.due());
    }

    @Test void aDrySlabReopensOnlyTheBucketButALostSlabNeedsBoth() throws Exception {
        for (var actual : List.of("oak_slab", "air")) {
            var build = column(0, "oak_slab[waterlogged=true]");
            assertEquals(2, build.total());
            verified(build, 0, 1);
            assertEquals(build.origin, build.checkTargets(pos -> ClickBench.state(actual)));
            assertEquals(actual.equals("air") ? Map.of("water_bucket", 1, "oak_slab", 1) : Map.of("water_bucket", 1),
                    build.due());
        }
    }
}
