package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WrenstepSealTest {
    private record Wall(SchematicBuild build, int gap, int rim, int base, int beam) {
        BitSet bits(String name) throws Exception {
            var field = SchematicBuild.class.getDeclaredField(name);
            field.setAccessible(true);
            return (BitSet) field.get(build);
        }

        void verify(int t) throws Exception {
            var mark = SchematicBuild.class.getDeclaredMethod("markDone", int.class);
            mark.setAccessible(true);
            mark.invoke(build, t);
        }

        void remove(int t) throws Exception {
            var reopen = SchematicBuild.class.getDeclaredMethod("reopen", int.class);
            reopen.setAccessible(true);
            reopen.invoke(build, t);
        }
    }

    private static Wall wall(String tile, String base, String over, String log) throws Exception {
        return wall(tile, base, over, log, null);
    }

    private static Wall wall(String tile, String base, String over, String log, BitSet saved) throws Exception {
        ClickBench.start();
        boolean west = tile.equals("oak_planks");
        int x = west ? 3 : 1;
        var cells = new short[5 * 17 * 3];
        var model = new SchematicFile.Model("schem", 5, 17, 3, List.of("minecraft:air", "minecraft:cobblestone",
                "minecraft:mossy_cobblestone", "minecraft:" + log, "minecraft:" + tile, "minecraft:" + base,
                "minecraft:" + over, "minecraft:glass_pane", "minecraft:oak_planks"), cells, 34, 0, 0, 0, 1).withSections(null, 13);
        Arrays.fill(cells, 0, 13 * 15, (short) -1);
        Arrays.fill(cells, 13 * 15, 15 * 15, (short) 1);
        cells[model.index(x, 14, 1)] = 2;
        // Both Wrenstep rims have oak on their north and south sides, even the stone-brick pair.
        cells[model.index(2, 14, 0)] = cells[model.index(2, 14, 2)] = 8;
        cells[model.index(2, 14, 1)] = 4;
        cells[model.index(west ? 1 : 3, 14, 1)] = 4;
        cells[model.index(2, 13, 1)] = 5;
        cells[model.index(2, 15, 1)] = 6;
        cells[model.index(x, 15, 1)] = 3;
        cells[model.index(x, 16, 1)] = 7;
        var plan = SchematicPlan.analyze("Studio-Site-Seal.schem", model, List.of(), Map.of());
        var receipt = saved == null ? null : new SchematicArchive.Site(plan.fingerprint, plan.name, 0, 0, 0, 5, 17, 3,
                plan.targets.size(), SchematicArchive.encode(saved), List.of(), false, true);
        var build = new SchematicBuild(plan, BlockPos.ZERO, List.of(new Agent("Atlas", "Atlas")), null, null, List.of(), receipt);
        int[] indices = new int[cells.length];
        for (int t = 0; t < plan.targets.size(); t++) indices[plan.targets.get(t).cell()] = t;
        var wall = new Wall(build, indices[model.index(x, 14, 1)], indices[model.index(2, 14, 1)],
                indices[model.index(2, 13, 1)], indices[model.index(x, 15, 1)]);
        var confirmed = receipt == null ? null : receipt.done();
        for (int t = 0; t < plan.targets.size(); t++) if (confirmed == null ? t != wall.gap : confirmed.get(t)) wall.verify(t);
        return wall;
    }

    @Test void singleOwnedInsideTileReopensAndStaysDueUntilMasonryIsVerified() throws Exception {
        for (var tile : List.of("oak_planks", "stone_bricks")) {
            var w = wall(tile, "cobblestone", "air", "spruce_log[axis=z]");
            var b = w.build;
            assertEquals(-1, b.liftTile(w.gap)); // Seen matching is insufficient.
            assertNull(b.afterLift(w.gap, null));
            w.bits("restoredCovers").set(w.rim);
            assertEquals(w.rim, b.liftTile(w.gap));
            w.bits("busy").set(w.rim);
            assertEquals(-1, b.liftTile(w.gap));
            assertNull(b.afterLift(w.gap, null));
            w.bits("busy").clear(w.rim);
            w.remove(w.rim);
            assertFalse(w.bits("restoredCovers").get(w.rim));
            assertEquals(b.total() - 2, b.verified());
            assertTrue(b.coversGap(w.rim));
            w = wall(tile, "cobblestone", "air", "spruce_log[axis=z]", w.bits("done"));
            b = w.build;
            assertTrue(b.coversGap(w.rim));
            assertEquals(-1, b.liftTile(w.gap));
            assertNotNull(b.afterLift(w.gap, null));
            w.verify(w.gap);
            assertFalse(b.coversGap(w.rim));
            assertNotNull(b.restoreWall(w.gap, 1));
            assertEquals(List.of("2,14,1=" + tile), b.open(2));
        }
    }

    @Test void verifiedMasonryHandsOffTheOpenRimBeforeAStoneOrTimberTrip() throws Exception {
        for (var tile : List.of("stone_bricks", "oak_planks")) {
            var w = wall(tile, "cobblestone", "air", "spruce_log[axis=z]");
            w.remove(w.rim);
            assertNull(w.build.restoreWall(w.gap, 1));
            w.verify(w.gap);
            w.remove(w.base);
            assertNull(w.build.restoreWall(w.gap, 2));
            w.verify(w.base);
            w.bits("busy").set(w.rim);
            assertNull(w.build.restoreWall(w.gap, 3));
            w.bits("busy").clear(w.rim);
            assertNotNull(w.build.restoreWall(w.gap, 4));
            assertTrue(w.bits("busy").get(w.rim));
            assertNull(w.build.restoreWall(w.gap, 4));
            assertEquals(List.of("2,14,1=" + tile), w.build.open(2));
            assertFalse(w.bits("paidHere").get(w.rim));
            w.verify(w.rim);
            assertNull(w.build.restoreWall(w.gap, 5));
        }
    }

    @Test void noCutForMissingSupportOrBeamOrUnsafeFloor() throws Exception {
        for (var w : List.of(wall("barrel", "cobblestone", "air", "spruce_log[axis=z]"),
                wall("oak_planks", "magma_block", "air", "spruce_log[axis=z]"),
                wall("oak_planks", "cobblestone", "chest", "spruce_log[axis=z]"),
                wall("stone_bricks", "cobblestone", "air", "spruce_log[axis=y]"))) {
            w.bits("paidHere").set(w.rim);
            assertEquals(-1, w.build.liftTile(w.gap));
        }
        var w = wall("stone_bricks", "cobblestone", "air", "spruce_log[axis=z]");
        w.bits("paidHere").set(w.rim);
        assertEquals(w.rim, w.build.liftTile(w.gap));
        w.remove(w.base);
        assertEquals(-1, w.build.liftTile(w.gap));
        assertNull(w.build.afterLift(w.gap, null));
        w.verify(w.base);
        w.remove(w.beam);
        assertEquals(-1, w.build.liftTile(w.gap));
    }

    @Test void horizontalBeamSealsTheMasonryUntilOneInsideTileIsOpen() {
        for (var inside : List.of(Direction.WEST, Direction.EAST)) {
            var bench = new ClickBench();
            var gap = ClickBench.CELL;
            var rim = gap.relative(inside);
            var feet = gap.relative(inside, 2).above();
            var tile = ClickBench.state(inside == Direction.WEST ? "oak_planks" : "stone_bricks");
            var stone = ClickBench.state("cobblestone");
            var beam = ClickBench.state("spruce_log[axis=z]");
            var mossy = ClickBench.state("mossy_cobblestone");
            var stack = new ItemStack(Items.MOSSY_COBBLESTONE);
            for (var side : Direction.values()) bench.set(gap.relative(side), side == Direction.UP ? beam : stone);
            bench.set(gap.above().north(), beam);
            bench.set(gap.above().south(), beam);
            bench.set(rim, tile);
            bench.set(rim.below(), stone);
            bench.set(feet.below(), tile);
            bench.set(gap.above(2), ClickBench.state("glass_pane"));
            bench.shots(stack, gap, mossy, shot -> fail("Shot through sealed wall: " + shot));

            // Geometry control only. The SiteLab builder must pay to open and restore the rim.
            bench.set(rim, ClickBench.state("air"));
            var eye = SchematicPlace.eye(bench.level, feet);
            var shot = bench.shot(stack, gap, eye, Direction.DOWN, inside == Direction.WEST ? 0.2 : 0.8, 0.5);
            assertNotNull(shot, inside.toString());
            assertSame(mossy, shot.state());
            bench.set(gap, mossy);
            var restore = bench.shot(new ItemStack(tile.getBlock()), rim, eye, Direction.DOWN, 0.5, 0.5);
            assertNotNull(restore);
            assertSame(tile, restore.state());
            assertSame(beam, bench.get(gap.above()));
        }
    }
}
