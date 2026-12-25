package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClickSpotsTest {
    private static final BlockPos AT = new BlockPos(-3, 64, 7);

    private static Vec3 spot(String state, Direction side, double u, double v) {
        var bench = new ClickBench();
        return ClickSpots.spot(ClickSpots.outline(bench.level, AT, ClickBench.state(state)), AT, side, u, v);
    }

    @Test void theTopOfALowBlockIsWhereItEnds() {
        assertEquals(65, spot("stone", Direction.UP, 0.5, 0.5).y, 0.01);
        assertEquals(64.5, spot("oak_slab[type=bottom]", Direction.UP, 0.5, 0.5).y, 0.01);
        assertEquals(64.5, spot("oak_slab[type=top]", Direction.DOWN, 0.5, 0.5).y, 0.01);
        assertTrue(spot("pink_petals[flower_amount=1]", Direction.UP, 0.5, 0.5).y < 64.3);
        assertTrue(spot("snow[layers=2]", Direction.UP, 0.5, 0.5).y < 64.3);
    }

    /** A builder clicks a stair on a temporary block and takes that away again. A torch would come down with it. */
    @Test void onlyWhatStaysUpAloneIsPutOnATemporaryBlock() {
        for (String state : List.of("oak_stairs[half=top]", "oak_slab[type=top]", "oak_slab[type=bottom]", "oak_trapdoor[half=top]", "iron_chain[axis=x]", "end_rod[facing=west]", "stone", "glass_pane"))
            assertTrue(SchematicPlan.standsAlone(ClickBench.state(state)), state);
        for (String state : List.of("torch", "wall_torch[facing=west]", "lantern[hanging=true]", "ladder[facing=west]", "oak_wall_sign[facing=west]", "red_carpet", "sand", "gravel", "poppy"))
            assertFalse(SchematicPlan.standsAlone(ClickBench.state(state)), state);
    }

    @Test void anUpsideDownStairHangsAndAWallDoesNot() {
        for (String state : List.of("oak_stairs[half=top]", "oak_slab[type=top]", "lantern[hanging=true]")) assertTrue(ClickSpots.hangs(ClickBench.state(state)), state);
        for (String state : List.of("stone", "oak_stairs[half=bottom]", "oak_slab[type=double]", "oak_log[axis=y]", "torch")) assertFalse(ClickSpots.hangs(ClickBench.state(state)), state);
    }

    @Test void aThinBlockIsHitInItsMiddle() {
        for (double u : ClickSpots.GRID) for (double v : ClickSpots.GRID) {
            var end = spot("iron_chain[axis=y]", Direction.UP, u, v);
            assertEquals(-2.5, end.x, 0.12);
            assertEquals(7.5, end.z, 0.12);
        }
    }

    @Test void everySpotLiesJustOffItsOwnSide() {
        for (String state : new String[]{"stone", "oak_slab[type=top]", "oak_fence", "lantern", "iron_chain[axis=x]"})
            for (var side : Direction.values()) {
                var bench = new ClickBench();
                var box = ClickSpots.outline(bench.level, AT, ClickBench.state(state)).move(AT);
                var spot = spot(state, side, 0.2, 0.8);
                assertFalse(box.contains(spot), state + " " + side);
                assertTrue(box.inflate(0.001).contains(spot), state + " " + side);
            }
    }

    @Test void theFirstHalfOfADoubleSlabLeavesTheSecondInSight() {
        var both = ClickBench.state("oak_slab[type=double]");
        var lower = ClickBench.state("oak_slab[type=bottom]");
        var upper = ClickBench.state("oak_slab[type=top]");
        var standing = new Vec3(0, 65.62, 0);
        var below = new Vec3(0, 63.5, 0);
        assertTrue(ClickSpots.follows(both, lower, standing, AT));
        assertFalse(ClickSpots.follows(both, upper, standing, AT));
        assertTrue(ClickSpots.follows(both, upper, below, AT));
        assertFalse(ClickSpots.follows(both, lower, below, AT));
        // A single slab has no second click.
        assertTrue(ClickSpots.follows(upper, upper, standing, AT));
        assertTrue(ClickSpots.follows(ClickBench.state("stone"), ClickBench.state("stone"), below, AT));
    }

    @Test void aGateIsNotOpenedFromItsBack() {
        var gate = ClickBench.state("oak_fence_gate[facing=north,open=false]");
        for (var look : Direction.Plane.HORIZONTAL) assertEquals(look == Direction.SOUTH, ClickSpots.turnsGate(gate, look));
        // Closing it from there turns nothing.
        assertFalse(ClickSpots.turnsGate(gate.setValue(net.minecraft.world.level.block.FenceGateBlock.OPEN, true), Direction.SOUTH));
        assertFalse(ClickSpots.turnsGate(ClickBench.state("oak_door[facing=north]"), Direction.SOUTH));
    }
}
