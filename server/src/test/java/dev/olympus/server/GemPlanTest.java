package dev.olympus.server;

import dev.olympus.server.ArmorPlan.Part;
import dev.olympus.server.GemPlan.Kit;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GemPlanTest {
    private static final Set<Part> ALL = EnumSet.allOf(Part.class), NONE = EnumSet.noneOf(Part.class);

    private static String next(Kit kit, boolean combat, boolean handles, int gems) {
        var order = GemPlan.next(kit, combat, handles, gems);
        return order == null ? null : order.recipe();
    }

    /** Hand out one gem at a time and see what they become. */
    private static List<String> spend(boolean combat, int gems) {
        boolean pick = false, sword = false, axe = false, shovel = false;
        var open = EnumSet.allOf(Part.class);
        var made = new ArrayList<String>();
        int held = 0;
        for (int i = 0; i < gems; i++) {
            held++;
            var order = GemPlan.next(new Kit(pick, sword, axe, shovel, Set.copyOf(open)), combat, true, held);
            if (order == null) continue;
            held -= GemPlan.price(order);
            assertTrue(held >= 0, "Spent gems nobody had on " + order.recipe());
            made.add(order.recipe().substring("diamond_".length()));
            switch (order.recipe()) {
                case "diamond_pickaxe" -> pick = true;
                case "diamond_sword" -> sword = true;
                case "diamond_axe" -> axe = true;
                case "diamond_shovel" -> shovel = true;
                default -> assertTrue(open.removeIf(part -> order.recipe().endsWith(part.suffix)));
            }
        }
        return made;
    }

    @Test void toolsComeBeforeArmor() {
        assertEquals(List.of("pickaxe", "sword", "axe"), spend(true, 8));
        assertEquals(List.of("pickaxe", "axe"), spend(false, 6));
    }

    @Test void everythingIsMadeOnceAndNothingIsWasted() {
        var made = spend(true, 33);
        assertEquals(8, made.size(), made.toString());
        assertEquals(8, Set.copyOf(made).size());
        assertEquals("shovel", made.getLast());
        assertEquals(made, spend(true, 64));
    }

    @Test void nothingCheaperIsMadeWhileAToolIsShort() {
        assertNull(next(new Kit(false, false, false, false, ALL), true, true, 2));
        assertNull(next(new Kit(true, true, false, false, ALL), true, true, 2));
        assertEquals("diamond_pickaxe", next(new Kit(false, true, true, true, ALL), true, true, 9));
    }

    @Test void armorGoesAheadWithoutWoodForHandles() {
        assertEquals("diamond_pickaxe", next(new Kit(false, false, false, false, ALL), true, false, 9));
        assertEquals("diamond_chestplate", next(new Kit(true, false, false, false, ALL), true, false, 9));
        assertNull(next(new Kit(true, false, false, false, NONE), true, false, 9));
    }

    @Test void storageGivesExactlyWhatOnePieceIsShortOf() {
        var fresh = new Kit(false, false, false, false, ALL);
        assertEquals(0, GemPlan.topUp(fresh, true, 0, 2));
        assertEquals(3, GemPlan.topUp(fresh, true, 0, 20));
        assertEquals(1, GemPlan.topUp(fresh, true, 2, 20));
        assertEquals(0, GemPlan.topUp(fresh, true, 3, 20), "Can already make one");
        assertEquals(0, GemPlan.topUp(fresh, true, 0, 0));
        assertEquals(1, GemPlan.topUp(new Kit(true, false, true, false, ALL), true, 1, 1));
        assertEquals(0, GemPlan.topUp(new Kit(true, true, true, true, NONE), true, 0, 9));
    }

    @Test void theFundCoversWhatIsMissing() {
        assertEquals(5, GemPlan.toolFund(new Kit(true, false, false, false, ALL)));
        assertEquals(3, GemPlan.toolFund(new Kit(true, true, false, false, ALL)));
        assertEquals(0, GemPlan.toolFund(new Kit(true, true, true, false, ALL)));
    }
}
