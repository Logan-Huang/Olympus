package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class SnowApproachTest {
    private static final BlockPos ROOT = new BlockPos(-416, 95, -466);
    private static final BlockPos SNOW = ROOT.offset(5, 1, 1);
    private static final Vec3 TOP = Vec3.atBottomCenterOf(SNOW).add(0, .125, 0);
    private static final BlockHitResult HIT = new BlockHitResult(TOP, Direction.UP, SNOW, false);

    @BeforeAll static void setup() { ClickBench.start(); }

    @Test void onlyTheFirstColumnBeyondTheNormalWalkRoundAndWithinTheExistingBudget() {
        for (var feet : List.of(ROOT.offset(15, 1, 3), ROOT.offset(18, 2, 1), ROOT.offset(15, 1, 1),
                ROOT.offset(17, 1, 4), ROOT.offset(15, 1, 2)))
            assertTrue(SnowApproach.inRange(Vec3.atBottomCenterOf(feet), ROOT, ROOT, 119));
        var at = Vec3.atBottomCenterOf(ROOT);
        assertFalse(SnowApproach.inRange(at.add(8, 0, 0), ROOT, ROOT, 1));
        assertTrue(SnowApproach.inRange(at.add(Sight.RANGE, 0, 0), ROOT, ROOT, 1));
        assertFalse(SnowApproach.inRange(at.add(Sight.RANGE, 0, 1), ROOT, ROOT, 1));
        var feet = at.add(15, 1, 3);
        assertFalse(SnowApproach.inRange(feet, ROOT, ROOT, 120));
        assertFalse(SnowApproach.inRange(feet, null, ROOT, 1));
        assertFalse(SnowApproach.inRange(feet, ROOT, ROOT.above(), 1));
        assertFalse(SnowApproach.inRange(at.add(15, -1, 0), ROOT, ROOT, 1));
    }

    @Test void onlyTheFirstObservedLayerCanAuthorizeMovement() {
        int[] calls = new int[2];
        assertTrue(SnowApproach.screened(ROOT, true, pos -> true, () -> {
            calls[0]++;
            return HIT;
        }, pos -> {
            calls[1]++;
            assertEquals(SNOW, pos);
            return Blocks.SNOW.defaultBlockState();
        }));
        assertArrayEquals(new int[]{1, 1}, calls);
        for (var block : List.of(Blocks.POWDER_SNOW, Blocks.SNOW_BLOCK, Blocks.STONE, Blocks.WATER, Blocks.SPRUCE_LEAVES))
            assertFalse(SnowApproach.screened(ROOT, true, pos -> true, () -> HIT, pos -> block.defaultBlockState()));
    }

    @Test void staleClaimsDeniedCellsAndIncompleteRaysCannotReadTerrain() {
        assertFalse(SnowApproach.screened(ROOT, false, pos -> true, () -> fail("lost claim"), pos -> fail()));
        assertFalse(SnowApproach.screened(ROOT, true, pos -> false, () -> fail("protected column"), pos -> fail()));
        assertFalse(SnowApproach.screened(ROOT, true, ROOT::equals, () -> HIT, pos -> fail("protected snow")));
        assertFalse(SnowApproach.screened(ROOT, true, pos -> true, () -> null, pos -> fail("unloaded")));
        for (var hit : List.of(BlockHitResult.miss(TOP, Direction.UP, SNOW),
                new BlockHitResult(TOP, Direction.UP, SNOW, true),
                new BlockHitResult(Vec3.atCenterOf(ROOT), Direction.UP, ROOT, false)))
            assertFalse(SnowApproach.screened(ROOT, true, pos -> true, () -> hit, pos -> fail("no intervening snow")));
    }
}
