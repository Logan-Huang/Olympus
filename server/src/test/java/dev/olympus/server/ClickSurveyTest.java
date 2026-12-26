package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ClickSurveyTest {
    /** The last strip of the cottage: seven wide, seven long, roof at five. */
    private static final Cell BACK = new Cell(3, 5, 6), FRONT = new Cell(3, 5, 0);

    @Test void looksFromTheSideTheCellIsOn() {
        assertEquals(new Cell(4, 0, 9), new ClickSurvey(7, 7).view(BACK, new Cell(3, 0, -4), 0));
        assertEquals(new Cell(4, 0, -3), new ClickSurvey(7, 7).view(FRONT, new Cell(3, 0, 12), 0));
    }

    @Test void gradedEavesNeedAnObservedViewInsideTheSiteBoundary() {
        var survey = new ClickSurvey(37, 29);
        for (var roof : Set.of(new Cell(24, 18, 18), new Cell(16, 18, 8), new Cell(20, 18, 8))) {
            var facing = roof.z() == 8 ? Direction.SOUTH : Direction.NORTH;
            assertNull(survey.view(roof, new Cell(18, 13, 14), 30));
            var ground = new Cell(roof.x(), 14, roof.z() - 2 * facing.getStepZ());
            assertNull(survey.inset(roof, facing, 13, 30, c -> false));
            assertEquals(ground, survey.inset(roof, facing, 13, 30, ground::equals));
            assertNull(survey.inset(roof, facing, 13, 31, ground::equals));
            assertEquals(ground, survey.inset(roof, facing, 13, 30 + ClickSurvey.AGAIN, ground::equals));
        }
    }

    @Test void aRecessedBedCanBeTheOnlyObservedViewFacingTheRoof() {
        var survey = new ClickSurvey(37, 29);
        var roof = new Cell(24, 18, 18);
        var bed = new Cell(23, 13, 21);
        assertEquals(bed, survey.inset(roof, Direction.NORTH, 13, 30, bed::equals));
        assertNull(survey.inset(roof, Direction.NORTH, 13, 31, bed::equals));
    }

    @Test void aPostHidesTheLowerPathFromThePorch() {
        var here = new Cell(19, 15, 20);
        var stair = new Cell(19, 15, 21);
        var path = new Cell(19, 13, 22);
        var stance = new Cell(24, 13, 20);
        var air = new Cell(21, 15, 21);
        var hidden = new HashSet<>(Set.of(new Cell(20, 12, 21), new Cell(20, 12, 22), air));
        var ground = new SchematicRoute.Ground() {
            @Override public boolean known(Cell c) { return !hidden.contains(c); }
            @Override public boolean clear(Cell c) { return known(c) && c.y() > 13; }
            @Override public double stand(Cell c) {
                if (c.equals(here) || c.equals(stair)) return clear(c.offset(0, 1, 0)) ? 15 : Double.NaN;
                if (c.y() != 13 || !clear(c.offset(0, 2, 0))) return Double.NaN;
                if (c.equals(path) || c.x() >= 21 && c.z() <= 21) return 13 + 15.0 / 16;
                return c.x() == 20 && c.z() >= 21 && known(c.offset(0, -1, 0)) ? 13 : Double.NaN;
            }
        };
        var min = new Cell(19, 13, 20);
        var max = new Cell(24, 16, 22);
        assertTrue(SchematicRoute.find(ground, here, stance, min, max, 50).isEmpty());
        var turn = ClickSurvey.turn(here, 15, stance, Direction.NORTH, ground);
        assertNotNull(turn);
        assertEquals(java.util.List.of(here, stair, path), turn.walk().stream().map(SchematicRoute.Step::feet).toList());
        assertTrue(turn.columns().containsAll(Set.of(new Cell(20, 14, 21), new Cell(20, 14, 22), air)));
        assertNull(ClickSurvey.turn(here, 15, stance, Direction.SOUTH, ground));
        var porch = here.offset(0, 0, -1);
        var bed = new Cell(23, 13, 20);
        var planted = bed.offset(0, 0, 1);
        var edge = ClickSurvey.bedEdge(porch, bed, planted::equals);
        assertEquals(new ClickSurvey.BedEdge(Direction.NORTH, 1), edge);
        var farm = ClickSurvey.turn(porch, 15, bed, edge.look(), ground, edge.lead());
        assertNotNull(farm);
        assertEquals(java.util.List.of(porch, here, stair, path), farm.walk().stream().map(SchematicRoute.Step::feet).toList());
        assertTrue(farm.columns().contains(air));
        assertEquals(new ClickSurvey.BedEdge(Direction.NORTH, 0), ClickSurvey.bedEdge(here, bed, planted::equals));
        assertNull(ClickSurvey.bedEdge(here, bed, c -> false));
        assertNull(ClickSurvey.bedEdge(here.offset(-5, 0, 0), bed, planted::equals));
        hidden.add(stair.offset(0, 1, 0));
        assertNull(ClickSurvey.turn(here, 15, stance, Direction.NORTH, ground));
        assertNull(ClickSurvey.turn(porch, 15, bed, edge.look(), ground, edge.lead()));
        hidden.clear();
        assertNull(ClickSurvey.turn(here, 15, stance, Direction.NORTH, ground));
        var route = SchematicRoute.find(ground, path, stance, min, max, 50);
        assertFalse(route.isEmpty());
        assertTrue(SchematicRoute.safeDescent(route));
        assertEquals(new Cell(20, 13, 22), route.get(1).feet());
    }

    @Test void aHoeWalkDoesNotStandInForMissingSoilOrAConstructionJob() {
        var till = new SchematicPlan.Target(0, 23, 13, 20, (short) 0, SchematicPlan.Mode.TILL, "dirt", 1);
        var path = new SchematicPlan.Target(0, 23, 13, 20, (short) 0, SchematicPlan.Mode.PATH, "dirt", 1);
        var dirt = ClickBench.state("dirt");
        assertTrue(SchematicBuild.tillSurvey(till, 13, dirt, true));
        assertTrue(SchematicBuild.tillSurvey(till, 13, ClickBench.state("grass_block"), true));
        assertFalse(SchematicBuild.tillSurvey(till, 13, null, true));
        assertFalse(SchematicBuild.tillSurvey(till, 13, ClickBench.state("air"), true));
        assertFalse(SchematicBuild.tillSurvey(till, 13, ClickBench.state("farmland"), true));
        assertFalse(SchematicBuild.tillSurvey(till, 13, dirt, false));
        assertFalse(SchematicBuild.tillSurvey(till, 12, dirt, true));
        assertFalse(SchematicBuild.tillSurvey(path, 13, dirt, true));
        assertFalse(SchematicBuild.tillSurvey(null, 13, dirt, true));
    }

    @Test void northFacingEaveIsWithinReachFromTheFarmlandSurface() {
        var bench = new ClickBench();
        var roof = ClickBench.CELL;
        var feet = roof.offset(-1, -5, 3);
        bench.set(feet, ClickBench.state("farmland"));
        bench.set(feet.above(), ClickBench.state("wheat"));
        bench.set(roof.below(), ClickBench.state("spruce_log"));
        bench.set(roof.north(), ClickBench.state("spruce_log"));
        bench.set(roof.east(), ClickBench.state("spruce_stairs[facing=north]"));
        bench.set(roof.offset(0, -4, 1), ClickBench.state("composter"));
        bench.set(roof.offset(-1, -3, 1), ClickBench.state("spruce_trapdoor[facing=south,open=true]"));
        var stack = new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS);
        var actual = Vec3.atBottomCenterOf(feet).add(0, 15.0 / 16 + 1.62, 0);
        var shot = bench.shot(stack, roof, actual, Direction.EAST, 0.8, 0.4);
        assertNotNull(shot);
        assertEquals(Direction.NORTH, shot.look());
        assertSame(ClickBench.state("cobbled_deepslate_stairs[facing=north,half=bottom]"), shot.state());
        assertNull(bench.shot(stack, roof, actual.add(0, 0.55 - 15.0 / 16, 0), Direction.EAST, 0.8, 0.4));
        assertEquals(actual, SchematicPlace.eye(bench.level, feet));
        assertTrue(SchematicBuild.candidateStance(-1, -5, 3));
        assertFalse(SchematicBuild.candidateStance(-2, -5, 3));
        bench.set(roof.east(), ClickBench.state("air"));
        assertNull(bench.shot(stack, roof, actual, Direction.EAST, 0.8, 0.4));
    }

    @Test void oppositeEavesUseTheRaisedGrassAndFaceSouth() {
        var bench = new ClickBench();
        var roof = ClickBench.CELL;
        var feet = roof.offset(0, -3, -3);
        bench.set(feet.below(), ClickBench.state("grass_block"));
        bench.set(roof.below(), ClickBench.state("spruce_log"));
        bench.set(roof.south(), ClickBench.state("spruce_log[axis=x]"));
        var want = ClickBench.state("cobbled_deepslate_stairs[facing=south,half=bottom]");
        bench.set(roof.west(), want);
        var shot = bench.shot(new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS), roof,
                SchematicPlace.eye(bench.level, feet), Direction.WEST, 0.2, 0.4);
        assertNotNull(shot);
        assertEquals(Direction.SOUTH, shot.look());
        assertSame(want, shot.state());
    }

    @Test void nobodyGoesToTheSamePlaceTwiceInHalfAMinute() {
        var survey = new ClickSurvey(30, 30);
        var cell = new Cell(15, 5, 0);
        var here = new Cell(15, 0, 20);
        assertEquals(new Cell(16, 0, -3), survey.view(cell, here, 100));
        assertNull(survey.view(cell, here, 100 + ClickSurvey.AGAIN - 1));
        // The neighbour shares the place, a cell farther along the wall has its own.
        assertNull(survey.view(new Cell(16, 5, 0), here, 200));
        assertNotNull(survey.view(new Cell(23, 5, 0), here, 200));
        assertEquals(new Cell(16, 0, -3), survey.view(cell, here, 100 + ClickSurvey.AGAIN));
    }

    @Test void aPlaceNobodyWentToIsFreeAgain() {
        var survey = new ClickSurvey(30, 30);
        var cell = new Cell(15, 5, 0);
        var here = new Cell(15, 0, 20);
        var view = survey.view(cell, here, 100);
        assertNull(survey.view(cell, here, 101));
        survey.free(view);
        assertEquals(view, survey.view(cell, here, 102));
    }

    @Test void aCornerOffersBothItsSidesAndThenStops() {
        var survey = new ClickSurvey(30, 30);
        var corner = new Cell(0, 5, 0);
        var here = new Cell(-3, 0, 5);
        var seen = new HashSet<Cell>();
        for (Cell view; (view = survey.view(corner, here, 0)) != null; ) assertTrue(seen.add(view));
        assertEquals(Set.of(new Cell(0, 0, -3), new Cell(-3, 0, 0)), seen);
    }

    @Test void theMiddleOfALargePlanHasNoViewFromOutside() {
        assertNull(new ClickSurvey(30, 30).view(new Cell(15, 5, 15), new Cell(0, 0, 0), 0));
    }

    @Test void nothingSeenLeavesEveryColumnDark() {
        var dark = ClickSurvey.dark(BACK, -1, at -> false, at -> true);
        assertEquals(60, dark.size());
        assertTrue(dark.stream().allMatch(at -> at.y() == 6));
    }

    @Test void aColumnSeenDownToItsFootingIsNotDark() {
        // Known everywhere, with the ground at minus one.
        assertTrue(ClickSurvey.dark(BACK, -1, at -> true, at -> at.y() >= 0).isEmpty());
        // Behind the house only the air above the roof is known.
        var dark = ClickSurvey.dark(BACK, -1, at -> at.z() < 7 || at.y() >= 5, at -> at.y() >= 0);
        assertFalse(dark.isEmpty());
        assertTrue(dark.stream().allMatch(at -> at.z() >= 7 && at.y() == 4));
        // What lies under a known footing does not matter.
        assertTrue(ClickSurvey.dark(BACK, -1, at -> at.y() >= 3, at -> at.y() >= 4).isEmpty());
    }
}
