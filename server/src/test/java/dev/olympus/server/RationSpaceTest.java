package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import java.util.ArrayList;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RationSpaceTest {
    @Test void ordinaryHungerDoesNotJustifyAnEmergencyRation() {
        assertEquals(false,MealPolicy.critical(8,18));
        assertEquals(false,MealPolicy.critical(18,4));
        assertEquals(true,MealPolicy.critical(0,10));
        assertEquals(true,MealPolicy.critical(12,4));
    }

    @Test void keepEquipmentCustomStacksAndLastWorkingStack() {
        var pack = new ArrayList<>(Collections.nCopies(36, new Stack("diamond_pickaxe",1)));
        pack.set(0,new Stack("cobblestone",64));
        pack.set(1,new Stack("reserved:cobblestone",64));
        pack.set(2,new Stack("dirt",2));
        pack.set(3,new Stack("cobbled_deepslate",34));
        assertEquals(-1,MealPolicy.surplus(pack));
        pack.set(4,new Stack("cobblestone",7));
        assertEquals(4,MealPolicy.surplus(pack));
        pack.set(5,new Stack("leaf_litter",16));
        assertEquals(5,MealPolicy.surplus(pack));
        pack.set(6,Stack.EMPTY);
        assertEquals(-1,MealPolicy.surplus(pack));
    }
}
