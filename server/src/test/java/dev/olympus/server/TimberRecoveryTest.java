package dev.olympus.server;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TimberRecoveryTest {
    @BeforeAll static void setup() { ClickBench.start(); }

    @Test void bothObservedPassesAreLocalButDistantSightingsAreNot() {
        var logs = new ItemStack(Items.SPRUCE_LOG, 7);
        for (double gap : new double[]{5.77, 13.16, 16})
            assertTrue(Salvage.matchesTimber("spruce_log", logs, gap * gap));
        assertFalse(Salvage.matchesTimber("spruce_log", logs, 16 * 16 + .01));
    }

    @Test void onlyThePlainSpeciesRequestedMayInterruptTheWalk() {
        var logs = new ItemStack(Items.MANGROVE_LOG);
        assertTrue(Salvage.matchesTimber("mangrove_log", logs, 1));
        assertFalse(Salvage.matchesTimber("spruce_log", logs, 1));
        assertFalse(Salvage.matchesTimber("timber", logs, 1));
        assertFalse(Salvage.matchesTimber("stripped_spruce_log", new ItemStack(Items.STRIPPED_SPRUCE_LOG), 1));
        assertFalse(Salvage.matchesTimber("iron_axe", new ItemStack(Items.IRON_AXE), 1));
        logs.set(DataComponents.CUSTOM_NAME, Component.literal("Private"));
        assertFalse(Salvage.matchesTimber("mangrove_log", logs, 1));
    }

    @Test void respectTheApproachingOwnerEvenBeforeCollectionStarts() {
        var owner = new UUID(1, 2);
        var scout = new UUID(3, 4);
        assertTrue(Salvage.mayAssist(scout, owner, false, false, false));
        assertFalse(Salvage.mayAssist(owner, owner, false, false, false));
        assertFalse(Salvage.mayAssist(scout, owner, true, false, false));
        assertFalse(Salvage.mayAssist(scout, owner, false, true, false));
        assertFalse(Salvage.mayAssist(scout, owner, false, false, true));
    }

    @Test void neitherArrivalNorPartialOrUnrelatedInventoryGainsConfirmThePile() {
        assertTrue(Salvage.timberReceipt(7, 7, 7));
        assertFalse(Salvage.timberReceipt(0, 0, 0));
        assertFalse(Salvage.timberReceipt(7, 0, 0));
        assertFalse(Salvage.timberReceipt(0, 7, 7));
        assertFalse(Salvage.timberReceipt(7, 7, 0));
        assertFalse(Salvage.timberReceipt(7, 0, 7));
        assertFalse(Salvage.timberReceipt(7, 4, 4));
    }
}
