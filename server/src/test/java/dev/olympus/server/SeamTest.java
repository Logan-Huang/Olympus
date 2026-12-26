package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeamTest {
    @Test void silkTouchWouldLiftTheWholeClayBlock() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var owner = new HolderOwner<Enchantment>() {};
        var effects = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        assertTrue(Excavate.yieldsClayBalls(ItemEnchantments.EMPTY));
        effects.set(Holder.Reference.createStandAlone(owner, Enchantments.EFFICIENCY), 1);
        assertTrue(Excavate.yieldsClayBalls(effects.toImmutable()));
        effects.set(Holder.Reference.createStandAlone(owner, Enchantments.SILK_TOUCH), 1);
        assertFalse(Excavate.yieldsClayBalls(effects.toImmutable()));
    }

    @Test void waitForClayToRiseAndRequireAnActualPickupEvenWhenInterrupted() {
        assertEquals(Skill.Outcome.RUNNING, Seam.clayPickup(0, 1, 63, true, false));
        assertEquals(Skill.Outcome.RUNNING, Seam.clayPickup(1, 1, 24, true, false));
        assertEquals(Skill.Outcome.SUCCESS, Seam.clayPickup(4, 1, 12, true, false));
        assertEquals(Skill.Outcome.SUCCESS, Seam.clayPickup(2, 1, 64, true, false));
        assertEquals(Skill.Outcome.FAILED, Seam.clayPickup(0, 1, 64, true, false));
        assertEquals(Skill.Outcome.FAILED, Seam.clayPickup(0, 1, 12, false, false));
        assertEquals(Skill.Outcome.FAILED, Seam.clayPickup(-1, 1, 2, true, true));
        assertEquals(Skill.Outcome.SUCCESS, Seam.clayPickup(1, 2, 2, false, true));
    }

    @Test void reconsiderTheStackStillRisingWhenTheFirstPursuitExpires() {
        var bank = new BlockPos(100, -51, 100);
        var bed = bank.south().below(2);
        // Twenty ticks at the lip and fifty tracking the drop can expire before it reaches the player.
        assertTrue(Seam.waitAtBank(bank, bed, bank, bed, 72));
        assertTrue(Seam.waitAtBank(bank, bed, bank, bed.above(), 72));
        assertFalse(Seam.waitAtBank(bank, bed, bank, bed.above(), 200));
        assertFalse(Seam.waitAtBank(bank, bed, bank, bed.east(), 72));
        assertFalse(Seam.waitAtBank(bank, bed, bank.west(), bed, 72));
        assertFalse(Seam.waitAtBank(bank, bed.east(), bank, bed.east(), 72));
        assertFalse(Seam.waitAtBank(bank, bed.below(), bank, bed, 72));
        // With no eligible stack remaining only a real gain can succeed.
        assertEquals(Skill.Outcome.FAILED, Seam.clayPickup(0, 1, 72, true, false));
        assertEquals(Skill.Outcome.SUCCESS, Seam.clayPickup(4, 1, 100, true, false));
    }

    @Test void looksAtTheNearestCellsFirstAndNeverBelowTheFloor() {
        var last = new BlockPos(3, 10, -2);
        var cells = Seam.round(last, 9);
        assertEquals(26, cells.size());
        assertEquals(26, new HashSet<>(cells).size());
        assertFalse(cells.contains(last));
        assertEquals(1, cells.getFirst().distManhattan(last));
        assertTrue(cells.subList(17, 26).stream().allMatch(at -> at.getY() == 9), "the own floor comes last");
        assertEquals(17, Seam.round(last, 10).size());
    }

    @Test void aBedOnTheFloorIsDugSidewaysOnly() {
        var cells = Seam.round(new BlockPos(0, 9, 0), 9);
        assertTrue(cells.stream().allMatch(at -> at.getY() >= 9));
        assertEquals(17, cells.size());
    }
}
