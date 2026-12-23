package dev.olympus.server;

import dev.olympus.server.ArmorPlan.Part;
import dev.olympus.server.GemPlan.Kit;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

class CrewGemsTest {
    private static final Kit TOOLED = new Kit(true, true, true, false, EnumSet.allOf(Part.class));

    @Test void oneLoadAtATimeAndNoMoreThanIsMissing() {
        assertEquals(9, CrewGems.load(27, 0));
        assertEquals(4, CrewGems.load(4, 0));
        assertEquals(3, CrewGems.load(12, 9));
        assertEquals(0, CrewGems.load(9, 9), "Waiting in the chest already");
        assertEquals(0, CrewGems.load(0, 0));
    }

    @Test void nobodyMakesArmorWhileSomebodyHasNoPickaxe() {
        assertEquals("diamond_chestplate", GemPlan.next(TOOLED, true, true, 9, 0).recipe());
        assertNull(GemPlan.next(TOOLED, true, true, 9, 3));
        assertNull(GemPlan.next(TOOLED, true, false, 9, 3), "Nor for want of handles");
    }

    @Test void theFinderStillGetsItsOwnToolsFirst() {
        assertEquals("diamond_pickaxe", GemPlan.next(new Kit(false, false, false, false, TOOLED.open()), true, true, 3, 9).recipe());
        assertEquals("diamond_sword", GemPlan.next(new Kit(true, false, false, false, TOOLED.open()), true, true, 2, 9).recipe());
        assertEquals("diamond_axe", GemPlan.next(new Kit(true, true, false, false, TOOLED.open()), true, true, 3, 9).recipe());
    }
}
