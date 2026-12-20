package dev.olympus.server;

import dev.olympus.server.VoidSafety.Cell;
import dev.olympus.server.VoidSafety.Step;
import dev.olympus.server.EndTrail.Point;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class EndCityLogicTest {
    /** A sparse grid: listed cells are solid or air, everything else unseen. */
    private static final class Grid implements VoidSafety.Known {
        final Map<List<Integer>, Cell> cells = new HashMap<>();
        final Set<List<Integer>> own = new HashSet<>();

        Grid solid(int x, int y, int z) { cells.put(List.of(x, y, z), Cell.SOLID); return this; }
        Grid air(int x, int y, int z) { cells.put(List.of(x, y, z), Cell.AIR); return this; }
        Grid mine(int x, int y, int z) { own.add(List.of(x, y, z)); return solid(x, y, z); }

        /** A floor at y-1 from x0..x1 along z=0, with two air cells above, and air below the floor gaps. */
        Grid strip(int x0, int x1, int y) {
            for (int x = x0; x <= x1; x++) solid(x, y - 1, 0).air(x, y, 0).air(x, y + 1, 0).air(x, y + 2, 0);
            return this;
        }

        Grid gap(int x0, int x1, int y) {
            for (int x = x0; x <= x1; x++)
                for (int d = -1; d <= 2; d++) air(x, y + d, 0);
            for (int x = x0; x <= x1; x++) for (int d = 2; d <= 5; d++) air(x, y - d, 0);
            return this;
        }

        @Override public Cell at(int x, int y, int z) { return cells.getOrDefault(List.of(x, y, z), Cell.UNKNOWN); }
        @Override public boolean own(int x, int y, int z) { return own.contains(List.of(x, y, z)); }
    }

    private static VoidSafety.Move next(Grid grid, int x, int y, int gx, int gy) {
        return VoidSafety.next(x, y, 0, gx, gy, 0, grid, false);
    }

    @Test void walksOnSeenFloorAndBridgesOnlyAcrossSeenAir() {
        var grid = new Grid().strip(0, 3, 64).gap(4, 8, 64).strip(9, 12, 64);
        assertEquals(Step.WALK, next(grid, 0, 64, 12, 64).step());
        var edge = next(grid, 3, 64, 12, 64);
        assertEquals(Step.BRIDGE, edge.step());
        assertEquals(1, edge.dx());
        assertEquals(0, edge.dz());
        // Once the agent's own block is in place, it is walked like any floor.
        grid.mine(4, 63, 0);
        assertEquals(Step.WALK, next(grid, 3, 64, 12, 64).step());
        // An unseen floor is never a floor and never assumed empty.
        var blind = new Grid().strip(0, 3, 64).air(4, 64, 0).air(4, 65, 0);
        assertEquals(Step.LOOK, next(blind, 3, 64, 12, 64).step());
        // An unseen support underfoot refuses every move, even toward a seen floor.
        var floating = new Grid().air(0, 64, 0).air(0, 65, 0).strip(1, 3, 64);
        assertEquals(Step.REFUSE, next(floating, 0, 64, 3, 64).step());
    }

    @Test void neverDropsTowardTheVoidAndNeverBelowTheGoal() {
        // A floor two lower, but nothing beyond it: a drifting fall could overshoot. Bridge instead.
        var grid = new Grid().strip(0, 2, 64).air(3, 64, 0).air(3, 65, 0).air(3, 63, 0).solid(3, 62, 0)
                .air(4, 63, 0).air(4, 62, 0);
        assertEquals(Step.BRIDGE, next(grid, 2, 64, 6, 70).step());
        grid.solid(4, 62, 0);
        // With a floor beyond, the step down is safe; but not if the goal is level and the drop is below it.
        assertEquals(Step.BRIDGE, next(grid, 2, 64, 6, 64).step());
        assertEquals(Step.DOWN, next(grid, 2, 64, 6, 63).step());
        assertEquals(1, next(grid, 2, 64, 6, 63).drop());
        assertEquals(Step.DOWN, next(grid, 2, 64, 6, 70).step(), "a higher goal may still step down first");
        assertTrue(VoidSafety.lethal(0));
        assertFalse(VoidSafety.lethal(1));
        var deep = new Grid().strip(0, 0, 1).air(1, 1, 0).air(1, 2, 0).air(1, 0, 0);
        assertEquals(Step.REFUSE, next(deep, 0, 1, 1, 0).step(), "goal at void height");
    }

    @Test void pillarsOnlyInTheGoalColumnAndDescendsOnlyItsOwnBlocks() {
        var grid = new Grid().strip(0, 4, 64);
        for (int y = 66; y <= 70; y++) grid.air(4, y, 0);
        assertEquals(Step.WALK, next(grid, 0, 64, 4, 68).step(), "walk to the column first");
        var up = next(grid, 4, 64, 4, 68);
        assertEquals(Step.PILLAR, up.step());
        grid.solid(4, 66, 0);
        assertEquals(Step.REFUSE, next(grid, 4, 64, 4, 68).step(), "ceiling without permission to cut");
        assertEquals(Step.CUT, VoidSafety.next(4, 64, 0, 4, 68, 0, grid, true).step());
        assertEquals(2, VoidSafety.next(4, 64, 0, 4, 68, 0, grid, true).cutY());
        // Down: only an own block with a known block under it.
        var pillar = new Grid().solid(0, 62, 0).mine(0, 63, 0).mine(0, 64, 0).air(0, 65, 0).air(0, 66, 0);
        assertEquals(Step.DESCEND, next(pillar, 0, 65, 0, 64).step());
        var natural = new Grid().solid(0, 62, 0).solid(0, 63, 0).solid(0, 64, 0).air(0, 65, 0).air(0, 66, 0);
        assertEquals(Step.REFUSE, next(natural, 0, 65, 0, 64).step(), "never dig down through unknown terrain");
    }

    @Test void stepsUpOneAndCutsOnlyWhenAllowed() {
        var grid = new Grid().strip(0, 1, 64).solid(2, 64, 0).air(2, 65, 0).air(2, 66, 0).air(1, 66, 0);
        assertEquals(Step.UP, next(grid, 1, 64, 5, 65).step());
        var wall = new Grid().strip(0, 1, 64).solid(2, 64, 0).solid(2, 65, 0);
        assertEquals(Step.REFUSE, next(wall, 1, 64, 5, 64).step());
        var cut = VoidSafety.next(1, 64, 0, 5, 64, 0, wall, true);
        assertEquals(Step.CUT, cut.step());
        assertEquals(1, cut.cutY(), "clear the head cell first");
        // Allowed to cut toward a level goal, a one-high stub is cut through, not climbed.
        var stub = new Grid().strip(0, 5, 64).solid(2, 64, 0).air(2, 65, 0).air(2, 66, 0).air(1, 66, 0);
        var through = VoidSafety.next(1, 64, 0, 5, 64, 0, stub, true);
        assertEquals(Step.CUT, through.step());
        assertEquals(0, through.cutY());
        assertEquals(Step.UP, VoidSafety.next(1, 64, 0, 5, 65, 0, stub, true).step(), "a higher goal still climbs");
    }

    @Test void climbsDownItsOwnPillarBeforeWalkingTowardALowerGoal() {
        var grid = new Grid().strip(0, 6, 64).mine(0, 64, 0).mine(0, 65, 0).air(0, 66, 0).air(0, 67, 0);
        assertEquals(Step.DESCEND, next(grid, 0, 66, 6, 64).step());
        var natural = new Grid().strip(0, 6, 64).solid(0, 64, 0).solid(0, 65, 0).air(0, 66, 0).air(0, 67, 0);
        assertNotEquals(Step.DESCEND, next(natural, 0, 66, 6, 64).step(), "only its own blocks");
    }

    @Test void aStoppedAgentIsSupportedWhileAnyPartOfItsFeetIsOverTheBlock() {
        var grid = new Grid().solid(0, 63, 0);
        assertTrue(VoidSafety.supported(0.5, 0.5, 64, grid));
        assertTrue(VoidSafety.supported(1.15, 0.5, 64, grid), "leaning 0.65 past the center still overlaps");
        assertFalse(VoidSafety.supported(1.31, 0.5, 64, grid));
        assertTrue(VoidSafety.leanReady(0.62));
        assertFalse(VoidSafety.leanReady(0.85));
        assertTrue(VoidSafety.LEAN + 0.1 < 0.8, "coasting from the lean point stays on the block");
    }

    @Test void recognizesShipsAndCitiesFromSightedBlocks() {
        assertEquals(EndRules.Find.SHIP, EndRules.classify(Map.of("dragon_wall_head", 1, "purpur_block", 6)));
        assertEquals(EndRules.Find.SHIP, EndRules.classify(Map.of("obsidian", 5, "purpur_block", 20)));
        assertEquals(EndRules.Find.CITY, EndRules.classify(Map.of("purpur_block", 12, "end_rod", 2)));
        assertEquals(EndRules.Find.CITY, EndRules.classify(Map.of("purpur_pillar", 4, "purpur_stairs", 5,
                "magenta_stained_glass", 1)));
        assertEquals(EndRules.Find.PURPUR, EndRules.classify(Map.of("purpur_block", 30)), "a far hull: look closer");
        assertEquals(EndRules.Find.NONE, EndRules.classify(Map.of("purpur_block", 5, "ladder", 1)), "a few stray blocks");
        assertEquals(EndRules.Find.NONE, EndRules.classify(Map.of("obsidian", 40)), "the main island's pillars");
        assertEquals(EndRules.Find.NONE, EndRules.classify(Map.of("dragon_wall_head", 1)), "a trophy on a wall");
        assertTrue(EndRules.palette("end_rod"));
        assertFalse(EndRules.palette("end_stone"));
    }

    @Test void derivesTheHoldFromTheDragonHeadInEveryRotation() {
        // Vanilla ship template: head (6,8,0) facing north; frame (6,5,7); chests (5,4,7) and (7,4,7);
        // hull wall x=4 at z=8 with the hold floor at y=3.
        var head = new Point(106, 68, 200);
        var plan = EndRules.ship(head, 0, -1, false);
        assertEquals(new Point(106, 65, 207), plan.frame());
        assertEquals(new Point(105, 64, 207), plan.leftChest());
        assertEquals(new Point(107, 64, 207), plan.rightChest());
        assertEquals(new Point(103, 64, 208), plan.stance());
        assertEquals(new Point(103, 63, 208), plan.support());
        assertEquals(new Point(104, 64, 208), plan.breachFeet());
        assertEquals(new Point(104, 65, 208), plan.breachHead());
        assertEquals(1, plan.intoX());
        assertEquals(0, plan.intoZ());
        var starboard = EndRules.ship(head, 0, -1, true);
        assertEquals(new Point(109, 64, 208), starboard.stance());
        assertEquals(-1, starboard.intoX());
        // Rotated a quarter turn clockwise, the bow faces east and the hold lies to the west.
        var east = EndRules.ship(head, 1, 0, false);
        assertEquals(new Point(99, 65, 200), east.frame());
        assertEquals(new Point(98, 64, 197), east.stance());
        assertEquals(1, east.intoZ());
        assertEquals(1, Math.abs(east.leftChest().z() - east.frame().z()));
        assertThrows(IllegalArgumentException.class, () -> EndRules.ship(head, 1, 1, false));
    }

    @Test void lootTheElytraFirstAndJunkOnlyWithRoom() {
        var offers = List.of(new EndLoot.Offer(0, "beetroot_seeds", 4, false), new EndLoot.Offer(1, "diamond", 3, false),
                new EndLoot.Offer(2, "iron_sword", 1, true), new EndLoot.Offer(3, "elytra", 1, false),
                new EndLoot.Offer(4, "diamond_chestplate", 1, true), new EndLoot.Offer(5, "iron_ingot", 6, false));
        var ordered = EndLoot.order(offers).stream().map(EndLoot.Offer::item).toList();
        assertEquals(List.of("elytra", "diamond_chestplate", "iron_sword", "diamond", "iron_ingot", "beetroot_seeds"), ordered);
        assertTrue(EndLoot.worth(offers.get(0), 10));
        assertFalse(EndLoot.worth(offers.get(0), 2), "seeds wait for room");
        assertTrue(EndLoot.worth(offers.get(1), 1));
    }

    @Test void theTrailIsTheWayBackAndForgetsLoops() {
        var trail = new EndTrail();
        var a = new EndTrail.Point(0, 64, 0);
        trail.arrive(a);
        for (int x = 1; x <= 3; x++) trail.stand(new EndTrail.Point(x, 64, 0));
        trail.stand(new EndTrail.Point(3, 64, 1));
        trail.stand(new EndTrail.Point(3, 64, 0));
        assertEquals(4, trail.size(), "the detour to z=1 is dropped");
        assertEquals(List.of(new EndTrail.Point(2, 64, 0), new EndTrail.Point(1, 64, 0), a),
                trail.back(new EndTrail.Point(3, 64, 0)));
        trail.placed(new EndTrail.Point(4, 63, 0));
        assertTrue(trail.own(new EndTrail.Point(4, 63, 0)));
        assertTrue(trail.stoodOn(new EndTrail.Point(2, 63, 0)));
        trail.stand(new EndTrail.Point(4, 64, 0));
        trail.removed(new EndTrail.Point(4, 63, 0));
        assertFalse(trail.own(new EndTrail.Point(4, 63, 0)));
        assertFalse(trail.stoodOn(new EndTrail.Point(4, 63, 0)), "a removed block is no longer a floor");
        assertEquals(1, trail.placedCount());
        assertEquals(1, trail.recoveredCount());
        // A straight level run on the way back is walked as one leg; a climb is its own leg.
        var way = List.of(new EndTrail.Point(2, 64, 0), new EndTrail.Point(1, 64, 0), new EndTrail.Point(0, 64, 0),
                new EndTrail.Point(0, 64, -1), new EndTrail.Point(0, 63, -1));
        assertEquals(2, EndRules.straight(way, 0, new EndTrail.Point(3, 64, 0)));
        assertEquals(3, EndRules.straight(way, 3, new EndTrail.Point(0, 64, 0)));
        var pillar = List.of(new EndTrail.Point(3, 63, 0));
        assertEquals(0, EndRules.straight(pillar, 0, new EndTrail.Point(3, 64, 0)));
    }

    @Test void eyesStayOffAnEnderman() {
        // Enderman eyes 20 blocks ahead and a little higher.
        double dy = 0.93, dz = 20, length = Math.hypot(dy, dz);
        assertTrue(EndRules.staring(0, dy / length, dz / length, 0, dy, dz));
        double r = Math.sqrt(0.5);
        assertFalse(EndRules.staring(0, -r, r, 0, dy, dz), "looking at the ground ahead");
        assertFalse(EndRules.staring(1, 0, 0, 0, dy, dz));
        assertFalse(EndRules.staring(0, dy / length, dz / length, 0, dy * 4, dz * 4), "beyond range");
        // Inside vanilla's cone is always inside ours.
        double off = 0.02 / dz;
        assertTrue(EndRules.staring(off, dy / length, Math.sqrt(1 - off * off - dy * dy / (length * length)), 0, dy, dz));
    }

    @Test void eyesOfEnderAreCraftedFromOwnedPowderAndPearls() {
        assertTrue(CraftPlan.kitRecipe("ender_eye"));
        assertTrue(CraftPlan.kitRecipe("blaze_powder"));
        assertTrue(CraftPlan.fits("ender_eye", 2), "no crafting table needed");
        assertTrue(CraftPlan.fits("blaze_powder", 2));
        assertFalse(CraftPlan.recipes().contains("ender_eye"), "outside the model vocabulary");
    }

    @Test void elytraRequestsBecomeTheEndCityJob() {
        assertEquals(WorkOrder.END_CITY, WorkOrder.parse("can you get me an elytra from an end city"));
        assertEquals(WorkOrder.END_CITY, WorkOrder.parse("raid the end ship"));
        assertNull(WorkOrder.parse("I found an elytra"));
        assertEquals(WorkOrder.END_GATEWAY, WorkOrder.named("end_gateway"));
        assertEquals(WorkOrder.END_EXIT, WorkOrder.named("end_exit"));
    }
}
