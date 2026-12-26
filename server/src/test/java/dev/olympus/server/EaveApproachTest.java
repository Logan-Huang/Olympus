package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EaveApproachTest {
    @BeforeAll static void registry() { ClickBench.start(); }

    @Test void aNewlySeenInsetCanUseTheRemainingLookAfterTheGardenRouteFailed() {
        var survey = new ClickSurvey(37, 29);
        var roof = new Cell(24, 18, 18);
        var landing = new Cell(24, 13, 20);
        assertTrue(SchematicBuild.maySurveyInset(0, false));
        assertNull(survey.inset(roof, Direction.NORTH, 13, 100, at -> false));
        assertFalse(SchematicBuild.maySurveyInset(1, false));
        assertTrue(SchematicBuild.maySurveyInset(1, true));
        assertEquals(landing, survey.inset(roof, Direction.NORTH, 13, 200, landing::equals));
        assertNull(survey.inset(roof, Direction.NORTH, 13, 201, landing::equals));
        assertFalse(SchematicBuild.maySurveyInset(2, true));
    }

    @Test void firstClaimNeedsANewWrongFacingPredictionAfterTheWalkFailed() {
        var state = ClickStats.Miss.STATE;
        int misses = SchematicBuild.lookoutMisses(0, state, true, true);
        assertTrue(SchematicOrder.needsLookout(18, 3, misses, -1, 144));
        assertFalse(SchematicOrder.needsLookout(18, 3, misses, 144, 144));
        assertFalse(SchematicOrder.needsLookout(18, 0, misses, -1, 144));
        assertEquals(0, SchematicBuild.lookoutMisses(0, state, false, true));
        for (var miss : ClickStats.Miss.values()) {
            assertEquals(0, SchematicBuild.lookoutMisses(0, miss, true, false), miss.name());
            if (miss != state) assertEquals(0, SchematicBuild.lookoutMisses(0, miss, true, true), miss.name());
        }
        assertEquals(3, SchematicBuild.lookoutMisses(3, state, true, true));
    }

    @Test void aFailedGardenWalkCanJustifyOneLookoutOnTheSecondSearch() {
        var state = ClickStats.Miss.STATE;
        int misses = SchematicBuild.lookoutMisses(1, state, true, false);
        assertTrue(SchematicOrder.needsLookout(18, 3, misses, -1, 147));
        assertFalse(SchematicOrder.needsLookout(18, 3, misses, 147, 147));
        assertFalse(SchematicOrder.needsLookout(18, 0, misses, -1, 147));
        assertFalse(SchematicOrder.needsLookout(1, 1, misses, -1, 147));
        assertEquals(0, SchematicBuild.lookoutMisses(0, state, true, false));
        assertEquals(1, SchematicBuild.lookoutMisses(1, state, false, false));
        for (var miss : ClickStats.Miss.values()) {
            if (miss != state) assertEquals(1, SchematicBuild.lookoutMisses(1, miss, true, false), miss.name());
            assertEquals(2, SchematicBuild.lookoutMisses(2, miss, false, false));
        }
    }

    @Test void onlyALevelStepAlongTheOpenShutterCanLeaveAnUnclassifiedStart() {
        var here = new BlockPos(25, 15, 14);
        var body = new AABB(25.2, 15, 14.2, 25.8, 16.8, 14.8);
        var clear = new java.util.HashSet<Cell>();
        var floor = new java.util.HashSet<Cell>();
        var ground = new SchematicRoute.Ground() {
            @Override public boolean floor(Cell c) { return floor.contains(c); }
            @Override public boolean clear(Cell c) { return clear.contains(c); }
            @Override public double stand(Cell c) {
                return floor(c) && clear(c) && clear(c.offset(0, 1, 0)) ? c.y() : Double.NaN;
            }
        };
        var from = new Cell(25, 15, 14);
        for (var side : Direction.Plane.HORIZONTAL) {
            var along = side.getClockWise();
            var to = from.offset(along.getStepX(), 0, along.getStepZ());
            var head = to.offset(0, 1, 0);
            clear.clear();
            clear.addAll(java.util.List.of(from, to, head));
            floor.clear();
            floor.addAll(java.util.List.of(from, to));
            var shutter = ClickBench.state("spruce_trapdoor[facing=" + side + ",open=true]");
            assertTrue(Double.isNaN(ground.stand(from)));
            var route = SchematicBuild.shutterStep(here, body, shutter, along, ground);
            assertEquals(2, route.size());
            assertEquals(from, route.getFirst().feet());
            assertEquals(to, route.getLast().feet());
            assertTrue(SchematicRoute.intact(ground, route.getFirst(), route.getLast()));
            assertTrue(SchematicBuild.shutterStep(here, body, shutter, side, ground).isEmpty());
            assertTrue(SchematicBuild.shutterStep(here, body.inflate(0.02, 0, 0.02), shutter, along, ground).isEmpty());
            assertTrue(SchematicBuild.shutterStep(here, body, ClickBench.state("spruce_trapdoor[facing=" + side + "]"), along, ground).isEmpty());
            assertTrue(SchematicBuild.shutterStep(here, body, ClickBench.state("spruce_trapdoor[facing=" + side
                    + ",open=true,waterlogged=true]"), along, ground).isEmpty());
            assertTrue(SchematicBuild.shutterStep(here, body, null, along, ground).isEmpty());
            floor.remove(from);
            assertTrue(SchematicBuild.shutterStep(here, body, shutter, along, ground).isEmpty());
            floor.add(from);
            clear.remove(head);
            assertFalse(SchematicRoute.intact(ground, route.getFirst(), route.getLast()));
            assertTrue(SchematicBuild.shutterStep(here, body, shutter, along, ground).isEmpty());
            clear.add(head);
            floor.remove(to);
            assertTrue(SchematicBuild.shutterStep(here, body, shutter, along, ground).isEmpty());
        }
    }

    @Test void aWrongFacingStairCanBeSurveyedFromTheObservedEndOfTheFence() {
        var roof = new BlockPos(24, 18, 18);
        for (var look : Direction.Plane.HORIZONTAL) for (var side : new Direction[]{look.getClockWise(), look.getCounterClockWise()}) {
            var here = roof.below(3).relative(look, 4).relative(side.getOpposite());
            var want = ClickBench.state("cobbled_deepslate_stairs[facing=" + look + "]");
            var edge = roof.below(5).relative(look.getOpposite(), 4).relative(side);
            var path = edge.relative(side, 4);
            var step = path.relative(look).above();
            var seen = Map.of(edge.relative(look), ClickBench.state("farmland"),
                    edge.above(), ClickBench.state("spruce_fence"), path, ClickBench.state("dirt_path"),
                    step, ClickBench.state("cobblestone_stairs[facing=" + look + "]"));
            var entry = SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE, seen::get);
            assertNotNull(entry);
            assertEquals(path, entry.path());
            assertEquals(path.relative(side.getOpposite()), entry.landing());
            assertEquals(entry.landing().relative(look), entry.corner());
            assertEquals(entry.corner().relative(side.getOpposite()).above(2), entry.head());
            for (var missing : seen.keySet())
                assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE,
                        at -> at.equals(missing) ? null : seen.get(at)));
            assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE,
                    at -> at.equals(step) ? ClickBench.state("cobblestone_stairs[facing=" + side + "]") : seen.get(at)));
        }
    }

    @Test void aSecondPlantedColumnCanPointToTheSameStepsWithoutTheNearPost() {
        var roof = new BlockPos(24, 18, 18);
        for (var look : Direction.Plane.HORIZONTAL) for (var side : List.of(look.getClockWise(), look.getCounterClockWise())) {
            var here = roof.below(3).relative(look, 3).relative(side.getOpposite());
            var want = ClickBench.state("cobbled_deepslate_stairs[facing=" + look + "]");
            var edge = roof.below(5).relative(look.getOpposite(), 4);
            var near = edge.relative(side);
            var next = edge.relative(side, 2);
            var path = near.relative(side, 4);
            var step = path.relative(look).above();
            var observed = Map.of(near.relative(look), ClickBench.state("farmland"),
                    next.relative(look), ClickBench.state("farmland"),
                    edge.above(), ClickBench.state("spruce_fence"),
                    next.above(), ClickBench.state("spruce_fence"),
                    path, ClickBench.state("dirt_path"),
                    step, ClickBench.state("cobblestone_stairs[facing=" + look + "]"));
            assertFalse(observed.containsKey(near.above()));
            var entry = SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE, observed::get);
            assertNotNull(entry);
            assertEquals(path, entry.path());
            assertEquals(look, entry.inward());
            assertEquals(path.relative(side.getOpposite()), entry.landing());
            for (var withheld : observed.keySet())
                assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE,
                        pos -> pos.equals(withheld) ? null : observed.get(pos)), withheld.toString());
            for (var post : List.of(edge.above(), next.above()))
                assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE,
                        pos -> pos.equals(post) ? ClickBench.state("spruce_fence[waterlogged=true]") : observed.get(pos)));
            for (var state : List.of("facing=" + side, "facing=" + look + ",half=top", "facing=" + look + ",waterlogged=true"))
                assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE,
                        pos -> pos.equals(step) ? ClickBench.state("cobblestone_stairs[" + state + "]") : observed.get(pos)));
            var farther = new java.util.HashMap<>(observed);
            farther.put(path.relative(side), farther.remove(path));
            farther.put(step.relative(side), farther.remove(step));
            assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.STATE, farther::get));
        }
    }

    @Test void theWrongSideAndFailedOrientationAreRequiredBeforeLookingForSteps() {
        var roof = new BlockPos(24, 18, 18);
        var here = new BlockPos(25, 15, 14);
        var want = ClickBench.state("cobbled_deepslate_stairs[facing=north]");
        java.util.function.Function<BlockPos, BlockState> unseen = pos -> fail("Unnecessary lookup at " + pos);
        assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.COVERED, unseen));
        assertNull(SchematicBuild.eaveEntrance(here, roof, want, 13, ClickStats.Miss.FORBIDDEN, unseen));
        assertNull(SchematicBuild.eaveEntrance(new BlockPos(19, 15, 19), roof, want, 13, ClickStats.Miss.STATE, unseen));
        assertNull(SchematicBuild.eaveEntrance(here, roof, ClickBench.state("dirt"), 13, ClickStats.Miss.STATE, unseen));
        assertNull(SchematicBuild.eaveEntrance(here, roof, ClickBench.state("cobbled_deepslate_stairs[half=top,facing=north]"),
                13, ClickStats.Miss.STATE, unseen));
        assertNull(SchematicBuild.eaveEntrance(here.north(8), roof, want, 13, ClickStats.Miss.STATE, unseen));
    }

    @Test void theWestStairCanPayTheNorthFacingGapWithTheEastSpruceStairMissing() {
        var bench = new ClickBench();
        var roof = ClickBench.CELL;
        var want = ClickBench.state("cobbled_deepslate_stairs[facing=north]");
        bench.set(roof.west(), want);
        bench.set(roof.north(), ClickBench.state("spruce_log"));
        bench.set(roof.below(), ClickBench.state("spruce_log"));
        bench.set(roof.offset(0, -4, 1), ClickBench.state("composter"));
        bench.set(roof.offset(-1, -3, 1), ClickBench.state("spruce_trapdoor[facing=south,open=true]"));
        var feet = roof.offset(0, -5, 3);
        bench.set(feet, ClickBench.state("farmland"));
        bench.set(feet.above(), ClickBench.state("wheat"));
        var stack = new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS);
        assertNull(bench.shot(stack, roof, SchematicPlace.eye(bench.level, roof.offset(1, -3, -4)), Direction.WEST, 0.8, 0.4));
        var shot = bench.shot(stack, roof, SchematicPlace.eye(bench.level, feet), Direction.WEST, 0.8, 0.4);
        assertNotNull(shot);
        assertEquals(Direction.NORTH, shot.look());
        assertSame(want, shot.state());
    }
}
