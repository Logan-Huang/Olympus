package dev.olympus.server;

import dev.olympus.server.SchematicBuild.Tilling;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class TillingAssignmentTest {
    @BeforeAll static void registry() { ClickBench.start(); }

    private static SchematicBuild garden(String soil) {
        return garden(soil, 1);
    }

    private static SchematicBuild garden(String soil, int beds) {
        // Wrenstep's surveyed footprint with just the outstanding garden actions.
        var cells = new short[37 * 15 * 29];
        Arrays.fill(cells, (short) -1);
        var model = new SchematicFile.Model("schem", 37, 15, 29, List.of("minecraft:" + soil, "minecraft:wheat"),
                cells, 2 * beds, 0, 0, 0, 1, null, 13);
        for (int x = 23; x < 23 + beds; x++) {
            cells[model.index(x, 13, 20)] = 0;
            cells[model.index(x, 14, 20)] = 1;
        }
        var plan = SchematicPlan.analyze("Studio-Site-Garden.schem", model, List.of(), Map.of());
        return new SchematicBuild(plan, new BlockPos(-65, 94, -2), List.of(new Agent("Iris", "Iris")),
                null, null, List.of(), null);
    }

    @Test void aNearbyTillerCanQualifyBeforeTheSeedIsReadyForTheHouseFloor() {
        var build = garden("farmland");
        var low = new BlockPos(-43, 96, 31);
        assertEquals(5, build.away(low));
        assertTrue(Tilling.available(null, null, build.away(low), 1));
        assertFalse(build.atSiteFloor(low));
        assertFalse(build.needsApproach(low.south(5), 0), "ten blocks from the footprint");
        assertTrue(build.needsApproach(low.south(6), 0));
        assertFalse(build.needsApproach(low, 5));
        assertTrue(build.needsApproach(low, 6));
        var pack = Map.of("wooden_hoe", 1, "wheat_seeds", 6);
        assertFalse(build.carriesCourse(pack, t -> t == 0), "tilling is not a payable seed placement");
        assertTrue(build.carriesCourse(pack, t -> t == 1), "the seed qualifies once the soil is ready");
        assertTrue(build.atSiteFloor(new BlockPos(-50, 108, 17)));
    }

    private static SiteWays northView(BlockPos here, int span) {
        var start = new SchematicRoute.Cell(here.getX(), here.getY(), here.getZ());
        // A worker sees a strip along the north wall. Its own receipts identify
        // the bed, but do not make the far side into reachable ground.
        var ground = new SchematicRoute.Ground() {
            @Override public boolean known(SchematicRoute.Cell c) { return c.z() <= start.z() + 1; }
            @Override public boolean clear(SchematicRoute.Cell c) { return known(c) && c.y() >= start.y(); }
            @Override public double stand(SchematicRoute.Cell c) { return known(c) && c.y() == start.y() ? c.y() : Double.NaN; }
        };
        return SiteWays.walking(ground, null, start, start.y(), 0, start.offset(-span, -2, 0), start.offset(span, 2, 16));
    }

    @Test void readyBedBehindTheHouseIsCutOffFromTheNorthernStrip() throws ReflectiveOperationException {
        var build = garden("farmland");
        var here = new BlockPos(-44, 109, 3);
        var bed = new BlockPos(-42, 107, 18);
        var worker = build.member(new Agent("Iris", "Iris"));
        var ways = northView(here, 4);
        var reach = worker.getClass().getDeclaredField("reach");
        var until = worker.getClass().getDeclaredField("reachUntil");
        var cut = worker.getClass().getDeclaredMethod("cutOff", BlockPos.class, BlockPos.class, int.class);
        var ready = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
        for (var part : List.of(reach, until, cut, ready)) part.setAccessible(true);
        reach.set(worker, ways);
        until.setInt(worker, 210);
        assertTrue(ways.whole());
        assertTrue(ways.places() > 8);
        assertFalse(ways.near(bed.getX(), bed.getY(), bed.getZ()));
        assertEquals(true, ready.invoke(build, 0, 10));
        assertEquals(false, ready.invoke(build, 1, 10));
        assertEquals(true, cut.invoke(worker, bed, here, 10));
        var seen = Map.of(bed, ClickBench.state("dirt"), bed.above(), ClickBench.state("air"));
        var seeds = Map.of("wheat_seeds", 1);
        withHoe(hoe -> {
            var pack = List.of(hoe, new ItemStack(Items.WHEAT_SEEDS));
            assertEquals(0, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), seen::get, t -> t == 0));
            assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), seen::get, t -> false));
            assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), pos -> seen.get(bed), t -> true));
            assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), pos -> null, t -> true));
            assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(0, 2), seen::get, t -> true));
            assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(1, 2), seen::get, t -> true));
            assertEquals(-1, build.surveyTill(here, ways, Map.of(), List.of(hoe), 10, Map.of(), seen::get, t -> true));
            assertEquals(-1, build.surveyTill(here, ways, seeds, List.of(pack.getLast()), 10, Map.of(), seen::get, t -> true));
            assertEquals(-1, build.surveyTill(here, northView(here, 1), seeds, pack, 10, Map.of(), seen::get, t -> true));
            for (var other : List.of(here.north(), here.above(), here.below(3), bed.offset(-4, 2, -1)))
                assertEquals(-1, build.surveyTill(other, northView(other, 4), seeds, pack, 10, Map.of(), seen::get, t -> true));
        });
    }

    @Test void onlyTheExactMatchingBedCanWinTheWalk() {
        var build = garden("farmland", 2);
        var here = new BlockPos(-44, 109, 3);
        var ways = northView(here, 4);
        var bed = new BlockPos(-42, 107, 18);
        var seen = Map.of(bed, ClickBench.state("dirt"), bed.above(), ClickBench.state("wheat"),
                bed.east(), ClickBench.state("grass_block"), bed.east().above(), ClickBench.state("air"));
        withHoe(hoe -> {
            var seeds = Map.of("wheat_seeds", 1);
            var pack = List.of(hoe, new ItemStack(Items.WHEAT_SEEDS));
            assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), seen::get, t -> t == 0));
            assertEquals(1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), seen::get, t -> true));
        });
    }

    @Test void theFencedSideBlocksTheGroundedHoeButThePathSideHasARealShot() {
        var bench = new ClickBench();
        var bed = ClickBench.CELL;
        bench.set(bed, ClickBench.state("dirt"));
        for (int x = -2; x <= 1; x++) for (int z = 0; z <= 1; z++) {
            if (x == 0 && z == 0) continue;
            var next = bed.offset(x, 0, z);
            bench.set(next, ClickBench.state("farmland"));
            bench.set(next.above(), ClickBench.state("wheat"));
        }
        for (int z = -1; z <= 2; z++) {
            bench.set(bed.offset(2, 0, z), ClickBench.state("grass_block"));
            bench.set(bed.offset(2, 1, z), ClickBench.state("spruce_fence[north=true,south=true]"));
        }
        var point = Vec3.atBottomCenterOf(bed).add(0, .9995, 0);
        BlockGetter level = bench.level;
        java.util.function.Function<BlockPos, BlockHitResult> hit = feet -> {
            var eye = SchematicPlace.eye(level, feet);
            assertTrue(eye.distanceTo(point) <= SchematicPlace.REACH);
            return level.clip(new ClipContext(eye, point, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
        };
        assertEquals(bed.east(2).above(), hit.apply(bed.east(3)).getBlockPos());
        var clear = hit.apply(bed.offset(-2, 0, 1));
        assertTrue(Sight.hits(clear, bed));
        assertEquals(Direction.UP, clear.getDirection());
    }

    @Test void onlyAConfirmedPathAtTheFootOfTheStairChangesTheBearing() {
        var bed = new BlockPos(23, 13, 20);
        for (var out : Direction.Plane.HORIZONTAL) {
            var side = out.getClockWise();
            var path = bed.relative(out, 2).relative(side, 4);
            var inward = out.getOpposite();
            var step = path.relative(inward).above();
            var known = new HashMap<BlockPos, BlockState>();
            known.put(bed.relative(out), ClickBench.state("farmland"));
            known.put(bed.relative(out, 2).above(), ClickBench.state("spruce_fence"));
            known.put(path, ClickBench.state("dirt_path"));
            known.put(step, ClickBench.state("cobblestone_stairs[facing=" + inward.getName() + "]"));
            var approach = Tilling.entrance(bed, known::get);
            assertEquals(new Tilling.Entrance(path, side.getOpposite(), inward), approach);
            assertEquals(bed.relative(out, 2).relative(side, 3), approach.landing());
            assertEquals(bed.relative(out).relative(side, 3), approach.corner());
            assertEquals(bed.relative(out).relative(side, 2).above(2), approach.head());
            for (var missing : known.keySet())
                assertNull(Tilling.entrance(bed, pos -> pos.equals(missing) ? null : known.get(pos)));
            known.put(step, ClickBench.state("cobblestone_stairs[facing=" + out.getName() + "]"));
            assertNull(Tilling.entrance(bed, known::get));
            known.put(step, ClickBench.state("cobblestone_stairs[half=top,facing=" + inward.getName() + "]"));
            assertNull(Tilling.entrance(bed, known::get));
        }
    }

    @Test void keepTheSeedCarrierForObservedTillableSoilOnly() {
        var build = garden("farmland");
        var pos = new BlockPos(-42, 107, 18);
        var seen = new HashMap<>(Map.of(pos, ClickBench.state("dirt"), pos.above(), ClickBench.state("air")));
        var seeds = Map.of("wheat_seeds", 6);
        withHoe(tool -> {
            var pack = List.of(tool, new ItemStack(Items.WHEAT_SEEDS, 6));
            assertTrue(build.carriesTilling(seeds, pack, 10, Map.of(0, 1), seen::get));
            assertFalse(build.carriesTilling(Map.of(), List.of(tool), 10, Map.of(), seen::get));
            assertFalse(build.carriesTilling(seeds, List.of(pack.getLast()), 10, Map.of(), seen::get));
            assertFalse(garden("dirt").carriesTilling(seeds, pack, 10, Map.of(), seen::get));
            assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(0, 2), seen::get));
            assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(1, 2), seen::get));
            seen.remove(pos);
            assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(), seen::get));
            seen.put(pos, ClickBench.state("farmland"));
            assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(), seen::get));
            seen.put(pos, ClickBench.state("grass_block"));
            assertTrue(build.carriesTilling(seeds, pack, 10, Map.of(), seen::get));
            seen.remove(pos.above());
            assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(), seen::get));
            seen.put(pos.above(), ClickBench.state("stone"));
            assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(), seen::get));
        });
    }

    @Test void anotherJobOrAParkedTileLeavesTheCarrierFreeToExplore() throws ReflectiveOperationException {
        var build = garden("farmland");
        var here = new BlockPos(-44, 109, 3);
        var ways = northView(here, 4);
        var busy = SchematicBuild.class.getDeclaredField("busy");
        var parked = SchematicBuild.class.getDeclaredField("parked");
        var until = SchematicBuild.class.getDeclaredField("parkedUntil");
        busy.setAccessible(true);
        parked.setAccessible(true);
        until.setAccessible(true);
        var jobs = (BitSet) busy.get(build);
        var resting = (BitSet) parked.get(build);
        var retry = (int[]) until.get(build);
        var pos = new BlockPos(-42, 107, 18);
        var seen = Map.of(pos, ClickBench.state("dirt"), pos.above(), ClickBench.state("air"));
        var seeds = Map.of("wheat_seeds", 1);
        withHoe(tool -> {
            var pack = List.of(tool, new ItemStack(Items.WHEAT_SEEDS));
            for (int t = 0; t < 2; t++) {
                jobs.set(t);
                assertFalse(build.carriesTilling(seeds, pack, 10, Map.of(), seen::get));
                assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 10, Map.of(), seen::get, cell -> true));
                jobs.clear(t);
                resting.set(t);
                retry[t] = 20;
                assertEquals(-1, build.surveyTill(here, ways, seeds, pack, 19, Map.of(), seen::get, cell -> true));
                assertFalse(build.carriesTilling(seeds, pack, 19, Map.of(), seen::get));
                assertTrue(build.carriesTilling(seeds, pack, 20, Map.of(), seen::get));
                assertEquals(0, build.surveyTill(here, ways, seeds, pack, 20, Map.of(), seen::get, cell -> true));
            }
        });
    }

    @Test void theApronCarrierCanTakeTheTileAfterItsApproach() {
        var since = new HashMap<Integer, Integer>();
        var walk = new Walk(new BlockPos(144, -39, 41), 4);
        assertTrue(Tilling.available(walk, walk, 24, 1));
        assertEquals(Tilling.WAIT, Tilling.choose(false, true, since, 0, 46));
        assertTrue(Tilling.available(null, null, 0, 1));
        assertEquals(Tilling.WAIT, Tilling.choose(false, true, since, 0, 205));
        assertEquals(Tilling.USE, Tilling.choose(true, true, since, 0, 205));
    }

    @Test void trampledFarmlandNeedsAHoeWithoutReservingAnotherDirt() throws ReflectiveOperationException {
        var build = garden("farmland");
        var soil = new BlockPos(-42, 107, 18);
        var seed = Map.of("wheat_seeds", 1);
        var seen = Map.of(soil, ClickBench.state("dirt"), soil.above(), ClickBench.state("air"));
        // As in SchematicBuildTest, stage a surveyed receipt without attaching a server.
        var scanned = SchematicBuild.class.getDeclaredField("scannedAll");
        scanned.setAccessible(true);
        scanned.setBoolean(build, true);
        var mark = SchematicBuild.class.getDeclaredMethod("markDone", int.class);
        mark.setAccessible(true);
        var scaffold = Arrays.stream(SchematicBuild.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("scaffoldFor") && method.getParameterCount() == 3)
                .findFirst().orElseThrow();
        scaffold.setAccessible(true);
        var one = Map.of("dirt", 1);
        mark.invoke(build, 0);
        assertEquals(seed, build.due());
        assertEquals("dirt", scaffold.invoke(build, null, one, 1));
        assertEquals(soil, build.checkTargets(seen::get));
        assertEquals(0, build.verified());
        assertEquals(0, build.prefilled());
        withHoe(tool -> assertTrue(build.carriesTilling(seed, List.of(tool, new ItemStack(Items.WHEAT_SEEDS)),
                10, Map.of(), seen::get)));

        assertEquals(seed, build.due());
        assertEquals(0, build.need().waitsFor(one));
        assertEquals(1, build.need().placeable());
        assertEquals(0, build.need().waitsFor(seed));
        assertEquals("dirt", scaffold.invoke(build, null, one, 1));
        var access = MaterialAccess.of(new MaterialAccess.Facts(Set.of("dirt"), seed, Set.of("wooden_hoe"), Map.of()),
                new MaterialAccess.Skills(List.of(), Set.of("dirt"), SchematicPlan.SKILLS, Map.of()));
        var estimate = MaterialOrder.of(build.snapshot().materials(), access);
        assertEquals(0, estimate.ticks());
        build.reviewSoil(pos -> ClickBench.state("air"));
        assertEquals(17, build.earthReserve());
        assertEquals(1, build.need().waitsFor(one));
        assertNull(scaffold.invoke(build, null, one, 1));
        var missing = MaterialOrder.of(build.snapshot().materials(), access);
        assertTrue(missing.jobs().contains(new MaterialOrder.Job(0, "gather", "dirt", 1, 40)), missing::toString);
        build.reviewSoil(seen::get);
        assertEquals(16, build.earthReserve());
        build.reviewSoil(pos -> ClickBench.state("farmland"));
        assertEquals(16, build.earthReserve());
        assertEquals(0, build.verified());
        assertEquals(0, build.need().waitsFor(seed));
        mark.invoke(build, 0);
        assertEquals(seed, build.due());
        assertEquals(16, build.earthReserve());
        assertEquals(1, build.verified());
        assertEquals(1, build.need().waitsFor(seed));
        assertEquals(0, build.need().waitsFor(one));
        assertEquals("dirt", scaffold.invoke(build, null, one, 1));
    }

    @Test void existingSoilPaysOnlyItsOwnDirtUntilItChangesOrBecomesUnknown() {
        var build = garden("farmland");
        assertEquals(1, build.due().get("dirt"));
        for (var state : List.of("dirt", "dirt", "grass_block")) {
            build.reviewSoil(pos -> ClickBench.state(state));
            assertFalse(build.due().containsKey("dirt"));
            assertEquals(0, build.verified());
        }
        build.reviewSoil(pos -> null);
        assertEquals(1, build.due().get("dirt"));
        build.reviewSoil(pos -> ClickBench.state("dirt"));
        build.reviewSoil(pos -> ClickBench.state("stone"));
        assertEquals(1, build.due().get("dirt"));
        var ordinary = garden("dirt");
        ordinary.reviewSoil(pos -> fail("ordinary dirt must use normal placement receipts"));
        assertEquals(1, ordinary.due().get("dirt"));
    }

    @Test void fieldReviewsRotateAndCreditOnlyTheReopenedTile() throws ReflectiveOperationException {
        var palette = List.of("minecraft:dirt", "minecraft:dirt_path", "minecraft:farmland", "minecraft:wheat");
        // With no crop or water the planner settles bare farmland back to ordinary dirt.
        var cells = new short[]{0, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, -1, -1, 3, 3, 3, 3, 3, 3, 3, 3, 3};
        var model = new SchematicFile.Model("schem", 11, 2, 1, palette, cells, 20, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("Studio-Site-Field.schem", model, List.of(), Map.of());
        assertEquals(9, plan.targets.stream().filter(t -> t.mode() == SchematicPlan.Mode.TILL).count());
        var build = new SchematicBuild(plan, BlockPos.ZERO, List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
        assertEquals(11, build.due().get("dirt"));
        build.reviewSoil(pos -> ClickBench.state("dirt"));
        assertEquals(3, build.due().get("dirt"), "eight observations per tick");
        build.reviewSoil(pos -> ClickBench.state("grass_block"));
        assertEquals(2, build.due().get("dirt"), "ordinary dirt and path still due");
        var mark = SchematicBuild.class.getDeclaredMethod("markDone", int.class);
        mark.setAccessible(true);
        for (int t = 0; t < 3; t++) mark.invoke(build, t);
        assertFalse(build.due().containsKey("dirt"));
        assertEquals(BlockPos.ZERO.east(2), build.checkTargets(pos -> ClickBench.state(pos.getX() == 1 ? "dirt_path" : "dirt")));
        assertEquals(2, build.verified());
        assertFalse(build.due().containsKey("dirt"), "the third tile reopened on dirt");
        build.reviewSoil(pos -> pos.getX() == 2 ? null : ClickBench.state("dirt"));
        assertEquals(1, build.due().get("dirt"));
    }

    @Test void aBuilderOnTheDirtCanBlockTheHoeLongerThanSevenClicks() {
        var soil = new BlockPos(144, -40, 40);
        var top = Vec3.atBottomCenterOf(soil.above());
        var face = new BlockHitResult(top, Direction.UP, soil, false);
        var eye = top.add(0, 1.62, 2);
        var atlas = new AABB(top.add(-.3, 0, -.3), top.add(.3, 1.8, .3));
        assertTrue(eye.distanceTo(top) < SchematicPlace.REACH);
        assertFalse(atlas.intersects(new AABB(soil)), "the old occupancy test checked the dirt itself");
        assertTrue(atlas.clip(eye, top).isPresent(), "Atlas crosses Apollo's real line of use");
        for (int waited = 0; waited < 18; waited++)
            assertTrue(Tilling.waitForRoom(waited, soil, face, cell -> atlas.intersects(new AABB(cell))));
        var clear = atlas.move(1, 0, 0);
        assertFalse(Tilling.waitForRoom(18, soil, face, cell -> clear.intersects(new AABB(cell))));
    }

    @Test void aPersistentObstructionOrMissingTopFaceCannotKeepTheTiller() {
        var soil = BlockPos.ZERO;
        var top = Vec3.atBottomCenterOf(soil.above());
        var face = new BlockHitResult(top, Direction.UP, soil, false);
        assertTrue(Tilling.waitForRoom(39, soil, face, soil.above()::equals));
        assertFalse(Tilling.waitForRoom(40, soil, face, soil.above()::equals));
        assertFalse(Tilling.waitForRoom(0, soil, null, cell -> fail("unseen tile")));
        assertFalse(Tilling.waitForRoom(0, soil.east(), face, cell -> fail("wrong tile")));
        assertFalse(Tilling.waitForRoom(0, soil, new BlockHitResult(top, Direction.NORTH, soil, false),
                cell -> fail("side hit")));
    }

    @Test void noToolOrLostHolderAllowsProcurementAndRenewedWalksCannotExtendTheHold() {
        var since = new HashMap<Integer, Integer>();
        assertEquals(Tilling.FETCH, Tilling.choose(false, false, since, 0, 5));
        assertTrue(since.isEmpty());
        assertEquals(Tilling.WAIT, Tilling.choose(false, true, since, 0, 46));
        assertEquals(Tilling.FETCH, Tilling.choose(false, false, since, 0, 47));
        assertEquals(Tilling.WAIT, Tilling.choose(false, true, since, 0, 45 + CrewStock.HOLD));
        assertEquals(Tilling.FETCH, Tilling.choose(false, true, since, 0, 46 + CrewStock.HOLD));
        assertEquals(Tilling.WAIT, Tilling.choose(false, true, since, 1, 46 + CrewStock.HOLD));
        assertEquals(Tilling.USE, Tilling.choose(true, false, since, 0, 900));
    }

    @Test void anotherErrandOrAnAbsentWorkerIsNotAnApproach() {
        var walk = new Walk(BlockPos.ZERO, 4);
        assertFalse(Tilling.available(walk, null, 0, 0));
        assertFalse(Tilling.available(new Walk(BlockPos.ZERO, 4), walk, 0, 0));
        assertFalse(Tilling.available(null, null, CrewStock.YARD + 1, 0));
        assertFalse(Tilling.available(walk, walk, CrewStock.NEAR + 1, 0));
        assertFalse(Tilling.available(walk, walk, 0, CrewStock.QUIET + 1));
    }

    @SuppressWarnings("deprecation")
    private static void withHoe(Consumer<ItemStack> test) {
        // ClickBench binds empty component maps. Give this test's stone hoe the durability of a real tool.
        var hoe = Items.STONE_HOE.builtInRegistryHolder();
        hoe.bindComponents(DataComponentMap.builder().set(DataComponents.MAX_DAMAGE, 131)
                .set(DataComponents.MAX_STACK_SIZE, 1).set(DataComponents.DAMAGE, 0).build());
        try {
            test.accept(new ItemStack(Items.STONE_HOE));
        } finally {
            hoe.bindComponents(DataComponentMap.EMPTY);
        }
    }

    @Test void onlyAnOrdinaryHoeWithDurabilityToSpareCounts() {
        withHoe(tool -> {
            var pack = List.of(new ItemStack(Items.DIRT), tool);
            assertFalse(Tilling.equipped(List.of(new ItemStack(Items.DIRT), new ItemStack(Items.WHEAT_SEEDS))));
            assertTrue(Tilling.equipped(pack));
            tool.setDamageValue(129);
            assertTrue(Tilling.equipped(pack));
            tool.setDamageValue(130);
            assertFalse(Tilling.equipped(pack));
            tool.setDamageValue(0);
            tool.set(DataComponents.CUSTOM_NAME, Component.literal("Keepsake"));
            assertFalse(Tilling.equipped(pack));
        });
    }
}
