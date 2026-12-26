package dev.olympus.server;

import dev.olympus.server.CaveAscent.SupportPickup;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.olympus.server.Skill.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class CaveAscentTest {
    private static final BlockPos FEET = new BlockPos(-62, 103, -23);

    @BeforeAll static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void onlyDirtAboveClearAirAndNaturalFootingCanSupplyTheFirstLift() {
        var dirt = Blocks.DIRT.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        assertTrue(SupportPickup.suitable(dirt, air, dirt));
        assertTrue(SupportPickup.suitable(Blocks.STONE.defaultBlockState(), Blocks.CAVE_AIR.defaultBlockState(), dirt));
        for (var block : List.of(Blocks.WATER, Blocks.LAVA, Blocks.GRAVEL, Blocks.SAND, Blocks.COBBLESTONE,
                Blocks.FARMLAND, Blocks.OAK_PLANKS, Blocks.IRON_ORE)) {
            assertFalse(SupportPickup.suitable(block.defaultBlockState(), air, dirt));
            assertFalse(SupportPickup.suitable(dirt, block.defaultBlockState(), dirt));
            assertFalse(SupportPickup.suitable(dirt, air, block.defaultBlockState()));
        }
        assertFalse(SupportPickup.suitable(dirt, dirt, dirt));
        assertFalse(SupportPickup.suitable(dirt, air, Blocks.GRASS_BLOCK.defaultBlockState()));
    }

    @Test void aSuccessfulCutMustStillWaitForDirtInThePack() {
        var pickup = new SupportPickup(FEET);
        for (int i = 0; i < 15; i++) assertEquals(RUNNING, pickup.observe(FEET, true, false));
        assertEquals(SUCCESS, pickup.observe(FEET, true, true));
    }

    @Test void aLostDropEndsTheWaitEvenIfDirtArrivesLater() {
        var pickup = new SupportPickup(FEET);
        for (int i = 0; i < 29; i++) assertEquals(RUNNING, pickup.observe(FEET, true, false));
        assertEquals(FAILED, pickup.observe(FEET, true, false));
        assertEquals(FAILED, pickup.observe(FEET, true, true));
    }

    @Test void dirtCannotAuthorizeAnUnsafeOrDisplacedLift() {
        assertEquals(FAILED, new SupportPickup(FEET).observe(FEET, false, true));
        assertEquals(FAILED, new SupportPickup(FEET).observe(FEET.east(), true, true));
        assertEquals(FAILED, new SupportPickup(FEET).observe(FEET.below(), true, false));
    }
}
