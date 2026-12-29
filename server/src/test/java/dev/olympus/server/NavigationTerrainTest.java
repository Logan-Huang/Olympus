package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NavigationTerrainTest {
    private static final BlockPos FEET = new BlockPos(538, 75, -1423);

    @Test void onlyAnEmptyDryBodySpaceWithAnActualVineQualifies() {
        var bench = new ClickBench();
        var vine = ClickBench.state("vine[north=true]");
        assertFalse(NavigationTerrain.vineColumn(bench.level, FEET));
        assertFalse(NavigationTerrain.cover(vine));
        for (var pos : List.of(FEET, FEET.above())) {
            bench.clear();
            bench.set(pos, vine);
            assertTrue(NavigationTerrain.vineColumn(bench.level, FEET));
            var other = pos.equals(FEET) ? FEET.above() : FEET;
            for (var block : List.of(Blocks.WATER, Blocks.LAVA, Blocks.JUNGLE_LOG,
                    Blocks.SWEET_BERRY_BUSH, Blocks.CAVE_VINES, Blocks.POWDER_SNOW)) {
                bench.set(other, block.defaultBlockState());
                assertFalse(NavigationTerrain.vineColumn(bench.level, FEET));
            }
        }
    }

    @Test void aTrailingVineCannotAuthorizeReentryOrASidewaysSweep() {
        var vine = new Cell(FEET.getX(), FEET.getZ());
        assertTrue(NavigationTerrain.movingAway(FEET.south(), vine, new Vec3(1, 0, 1)));
        assertTrue(NavigationTerrain.movingAway(FEET.west(), vine, new Vec3(-1, 0, 0)));
        assertFalse(NavigationTerrain.movingAway(FEET.south(), vine, new Vec3(0, 0, -1)));
        assertFalse(NavigationTerrain.movingAway(FEET.south(), vine, new Vec3(1, 0, 0)));
        assertFalse(NavigationTerrain.movingAway(FEET.south().east(), vine, new Vec3(-1, 0, 2)));
        assertFalse(NavigationTerrain.movingAway(FEET, vine, Vec3.ZERO));
    }
}
