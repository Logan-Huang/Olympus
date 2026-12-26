package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimberRecheckTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyTheDistantSpeciesOrderCanShortenItsSurvey() {
        var claims = new Claims(null);
        var supply = new Gather(claims, 45, null, 24).ofWood("spruce").forCrew();
        assertFalse(supply.distantTimber());
        assertFalse(supply.bringSapling(false).distantTimber());
        assertTrue(supply.bringSapling(true).distantTimber());
        assertFalse(new Gather(claims, 45, null, 24).bringSapling(true).forCrew().distantTimber());
        assertFalse(new Gather(claims, 45, null).ofWood("spruce").bringSapling(true).distantTimber());
        assertFalse(Gather.localTree(claims, BlockPos.ZERO, "spruce").bringSapling(true).forCrew().distantTimber());
    }

    @Test void countOnlyWalkStartsAfterTheReceipt() {
        var check = new Scout.Recheck(Items.SPRUCE_LOG, 11);
        for (int tick = 0; tick < 95; tick++) assertFalse(check.done(11, false, item -> 4));
        assertFalse(check.done(12, false, item -> 4));
        assertTrue(check.done(13, false, item -> 4));
        assertTrue(check.done(14, false, item -> 4));
    }

    @Test void aNewLeadCanStillPayForAnotherTreeOnTheLastLook() {
        var first = new Scout.Recheck(Items.SPRUCE_LOG, 0);
        assertFalse(first.done(2, true, item -> 4));
        assertFalse(first.done(3, true, item -> 4));
        assertTrue(first.done(3, false, item -> 4));
        var second = new Scout.Recheck(Items.SPRUCE_LOG, 3);
        assertFalse(second.done(4, false, item -> 8));
        assertTrue(second.done(5, false, item -> 8));
        assertTrue(Groves.another(45, 8, 0, 1));
    }

    @Test void theMatchingLogMustStillBeInThePack() {
        var check = new Scout.Recheck(Items.SPRUCE_LOG, 0);
        assertFalse(check.done(2, false, item -> 0));
        assertFalse(check.done(8, false, item -> item == Items.OAK_LOG ? 16 : 0));
        assertTrue(check.done(8, false, item -> item == Items.SPRUCE_LOG ? 1 : 0));
    }

    private static OutcropSight.Find hit(BlockPos pos, BlockState state) {
        return new OutcropSight.Find(pos, state, Vec3.atCenterOf(pos));
    }

    @Test void theLastPaidTreeCanBeOutsideTheOriginalGrove() {
        // Guided SiteLab. The gather started nine blocks short of the first tree.
        var start = new BlockPos(200, -51, 279);
        var first = start.south(9);
        var second = first.offset(4, 0, 28);
        var leaf = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 7);
        var skirt = hit(new BlockPos(205, -49, 317), leaf);
        assertTrue(Groves.another(45, 8, 0, 1));
        assertTrue(Groves.next(skirt.pos().getX() - start.getX(), skirt.pos().getZ() - start.getZ()));
        assertTrue(new OutcropSight(new Claims(null), "spruce_log", null, null).wants(leaf));
        assertTrue(MaterialTrip.spentLeaf(second, 8, 0, skirt));
        assertFalse(MaterialTrip.spentLeaf(first, 4, 0, hit(second.offset(0, 2, -1), leaf)));
        assertFalse(MaterialTrip.spentLeaf(second, 8, 1, hit(skirt.pos(), Blocks.SPRUCE_LOG.defaultBlockState())));
        assertFalse(MaterialTrip.spentLeaf(second, 8, 1, hit(skirt.pos(), leaf.setValue(BlockStateProperties.DISTANCE, 6))));
    }

    @Test void onlyBoundedRetriesBesideACreditedSpruceWithWoodStillHeld() {
        var column = BlockPos.ZERO;
        var leaf = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 7);
        var corner = hit(column.offset(2, 6, -2), leaf);
        assertFalse(MaterialTrip.spentLeaf(null, 8, 0, corner));
        assertFalse(MaterialTrip.spentLeaf(column, 0, 0, corner));
        assertTrue(MaterialTrip.spentLeaf(column, 8, 15, corner));
        assertFalse(MaterialTrip.spentLeaf(column, 8, 16, corner));
        for (var pos : new BlockPos[]{column, corner.pos().above(), corner.pos().east(), corner.pos().north()})
            assertFalse(MaterialTrip.spentLeaf(column, 8, 0, hit(pos, leaf)));
        assertFalse(MaterialTrip.spentLeaf(column, 8, 0, hit(corner.pos(), Blocks.OAK_LEAVES.defaultBlockState())));
    }
}
