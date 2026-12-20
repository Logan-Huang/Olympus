package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HomeChestTest {
    @Test void aCarpenterKeepsTheUnfinishedHouseKitButCanStillStoreStone() {
        var timber = java.util.List.of(new CraftPlan.Stack("oak_planks", 64), new CraftPlan.Stack("birch_log", 20));
        assertEquals(new HomeChest.Gift("oak_planks", 8), HomeChest.spare(timber, false));
        assertNull(HomeChest.spare(timber, true));
        var bag = new java.util.ArrayList<>(timber);
        bag.add(new CraftPlan.Stack("cobblestone", 30));
        assertEquals(new HomeChest.Gift("cobblestone", 6), HomeChest.spare(bag, true));
    }

    @Test void minersMakeRoomBeforeTheLastSlotIsSpentOnTools() {
        var bag = new java.util.ArrayList<>(java.util.Collections.nCopies(36, new CraftPlan.Stack("wheat_seeds", 64)));
        bag.set(0, new CraftPlan.Stack("cobblestone", 64));
        bag.set(1, new CraftPlan.Stack("cobblestone", 64));
        for (int free = 1; free <= 5; ++free) {
            bag.set(1 + free, CraftPlan.Stack.EMPTY);
            assertEquals(new HomeChest.Gift("cobblestone", free < 5 ? 64 : 8), HomeChest.spare(bag));
        }
    }

    @Test void aFullPackNeedsSpaceNotAnotherPartialStack() {
        var bag = new java.util.ArrayList<>(java.util.Collections.nCopies(36, new CraftPlan.Stack("wheat_seeds", 64)));
        bag.set(0, new CraftPlan.Stack("cobblestone", 64));
        bag.set(1, new CraftPlan.Stack("reserved:minecraft:cobblestone", 64));
        assertNull(HomeChest.spare(bag));
        bag.set(2, new CraftPlan.Stack("cobblestone", 23));
        assertNull(HomeChest.spare(bag));
        bag.set(2, new CraftPlan.Stack("cobblestone", 24));
        assertEquals(new HomeChest.Gift("cobblestone", 64), HomeChest.spare(bag));
        bag.set(3, CraftPlan.Stack.EMPTY);
        assertEquals(new HomeChest.Gift("cobblestone", 8), HomeChest.spare(bag));
    }
}
