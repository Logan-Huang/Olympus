package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class StudioHousesTest {
    @Test void fifteenResidentsStartWithAnAffordableStudioCottage() {
        var selection = Settlement.foundingHome(15, 0);
        assertEquals("Hearth house",selection.name());
        assertEquals(7,selection.plan().width());
        assertNull(Settlement.foundingHome(3, 0));
    }
    @Test void eachStudioKitHasARotatablePayableShellAndReconstructsFromItsReceipt() {
        for (String style : StudioHouses.STYLES) for (int width : List.of(7, 11, 15)) {
            int depth = width == 15 ? 9 : 7;
            for (int turns = 0; turns < 4; turns++) {
                var plan = Blueprint.cottage(style,width,depth,"oak",turns);
                var layout = new BuildLayout(plan,false);
                assertTrue(layout.supported() && plan.raised());
                assertEquals(width,layout.local().width());
                assertEquals(plan.blocks(),Blueprint.receipt(plan.width(),plan.depth(),plan.blocks()).blocks());
                assertEquals(width/2,layout.center());
                assertEquals(1,plan.blocks().stream().filter(b->b.role()==Blueprint.Role.DOOR).count());
                assertTrue(plan.blocks().stream().anyMatch(b->b.y()==(width==15?7:6)));
                assertEquals(plan.blocks().size(),java.util.stream.IntStream.range(0,3)
                        .map(i->layout.cost(i).values().stream().mapToInt(Integer::intValue).sum()).sum());
            }
        }
    }

    @Test void variantsAndBounds() {
        assertNotEquals(StudioHouses.generate("tide",11,"spruce"), StudioHouses.generate("tidewest",11,"spruce"));
        assertFalse(HouseStyle.accepts("tide",9,9,"oak",0));
        assertFalse(HouseStyle.accepts("tide",15,7,"oak",-1));
        assertFalse(HouseStyle.accepts("tide",15,9,"invalid",2));
        var plan=Blueprint.cottage("briar",15,9,"oak",-1);
        assertThrows(IllegalArgumentException.class,()->Blueprint.receipt(15,9,plan.blocks().subList(0,plan.blocks().size()-1)));
    }
}
