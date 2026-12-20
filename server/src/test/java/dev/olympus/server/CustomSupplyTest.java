package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class CustomSupplyTest {
    @Test void everyExactWoodCutPricesItsOwnRecipeEvenWhenOtherBoardsArePlentiful() {
        for (String shape : List.of("stairs", "slab", "fence", "fence_gate", "door", "trapdoor",
                "sign", "pressure_plate", "button")) {
            String item = "dark_oak_" + shape;
            var cut = CustomSupply.Cut.price(item, 5);
            assertNotNull(cut, item);
            var held = List.of(new Stack("oak_planks", 64), new Stack("dark_oak_planks", cut.boards()),
                    cut.sticks() > 0 ? new Stack("stick", cut.sticks()) : Stack.EMPTY);
            var inputs = cut.batch(cut.times()).inputs(held);
            assertEquals(Stack.EMPTY, inputs.getFirst());
            var receipt = CraftPlan.prepare(cut.recipe(), cut.times(), 3, inputs).orElseThrow();
            assertEquals(item, receipt.getFirst().output());
            assertTrue(receipt.stream().mapToInt(CraftPlan::amount).sum() >= 5);
        }
        assertNull(CustomSupply.Cut.price("stone_brick_stairs", 3));
    }

    @Test void glazingDoesNotDoubleCountGlassReservedForSolidWindows() {
        var cost = Map.of("glass_pane", 17, "glass", 2);
        var held = List.of(new Stack("glass", 8), new Stack("glass_pane", 1));
        assertFalse(GalleryRoof.supplied(cost, List.of(new Stack("glass", 8))));
        assertTrue(GalleryRoof.supplied(cost, held));
        var cuts = StudioTimber.reserve(cost, held, false, "birch").exact().cuts();
        assertEquals(List.of(new FrameKit.Batch("glass_pane", "glass_pane", 1, Map.of())), cuts);
    }
}
