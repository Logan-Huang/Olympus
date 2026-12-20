package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class QuarryShareTest {
    @Test void onlyAFullPlainStackWithAReserve() {
        var stone = new CraftPlan.Stack("cobblestone", 64);
        var reserve = new CraftPlan.Stack("cobblestone", 24);
        assertEquals(0, HomeChest.stoneForCrew(List.of(stone, reserve)));
        assertEquals(-1, HomeChest.stoneForCrew(List.of(stone, new CraftPlan.Stack("cobblestone", 23))));
        assertEquals(-1, HomeChest.stoneForCrew(List.of(reserve, reserve, reserve, reserve)));
        assertEquals(-1, HomeChest.stoneForCrew(List.of(stone, reserve, CraftPlan.Stack.EMPTY)));
        assertEquals(-1, HomeChest.stoneForCrew(List.of(new CraftPlan.Stack("reserved:cobblestone", 64), reserve)));
    }

    @Test void aSecondStackRequiresRealSpaceAndIsTheLast() {
        assertFalse(PackRoom.acceptsStone(0, 5));
        assertTrue(PackRoom.acceptsStone(0, 6));
        assertFalse(PackRoom.acceptsStone(10, 9));
        assertTrue(PackRoom.acceptsStone(64, 10));
        assertFalse(PackRoom.acceptsStone(65, 35));
    }

    private static List<CraftPlan.Stack> pack(String log, int logs, int boards, int sticks) {
        var stock = new ArrayList<CraftPlan.Stack>();
        stock.add(new CraftPlan.Stack("crafting_table", 1));
        stock.add(new CraftPlan.Stack(log, logs));
        stock.add(new CraftPlan.Stack("oak_planks", boards));
        stock.add(new CraftPlan.Stack("stick", sticks));
        while (stock.size() < 36) stock.add(new CraftPlan.Stack("cobblestone", 64));
        return stock;
    }

    @Test void millOnlyIntoExistingMatchingBoardsWithEnoughRoom() {
        assertEquals(new PackRoom("planks", 2, "oak_planks", 8),
                PackRoom.plan(pack("oak_log", 2, 56, 2), false));
        assertNull(PackRoom.plan(pack("oak_log", 2, 57, 2), false));
        assertNull(PackRoom.plan(pack("birch_log", 2, 56, 2), false));
        assertNull(PackRoom.plan(pack("oak_log", 2, 2, 2), true));
    }

    @Test void mergeSpareHandlesWithExistingStackAndPreserveWorkingTimber() {
        var stock = pack("birch_log", 1, 4, 8);
        assertEquals(new PackRoom("sticks", 2, "stick", 8), PackRoom.plan(stock, false));
        assertNull(PackRoom.plan(stock, true));
        stock.set(1, new CraftPlan.Stack("reserved:birch_log", 1));
        assertNull(PackRoom.plan(stock, false));
        assertNull(PackRoom.plan(pack("birch_log", 1, 4, 9), false));
        assertNull(PackRoom.plan(pack("birch_log", 1, 3, 8), false));
    }

    @Test void preserveReservedTimberAndLeaveFuelForSmelting() {
        var stock = pack("oak_log", 2, 2, 2);
        stock.set(4, new CraftPlan.Stack("torch", 3));
        stock.set(5, new CraftPlan.Stack("coal", 4));
        assertEquals(new PackRoom("torch", 2, "torch", 8), PackRoom.plan(stock, true));
        stock.set(5, new CraftPlan.Stack("coal", 3));
        assertNull(PackRoom.plan(stock, true));
        stock.set(0, CraftPlan.Stack.EMPTY);
        assertNull(PackRoom.plan(stock, false));
    }
}
