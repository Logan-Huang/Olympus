package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class PorchBedsTest {
    private static ProjectJournal.Entry home(Blueprint plan, String state) {
        return new ProjectJournal.Entry(1, "Hearth house", state, -17-plan.door().x(), 71, 29-plan.door().z(),
                plan.width(), plan.depth(), List.of("Atlas","Hermes","Athena"), plan.blocks(),
                IntStream.range(0,plan.blocks().size()).boxed().toList());
    }

    @Test void keepTheWorkstationsAndDoorFreeOnEveryApproach() {
        for (int width : List.of(7,11,15)) for (int turns = 0; turns < 4; turns++) {
            var plan = Blueprint.cottage("hearth",width,width == 15 ? 9 : 7,"oak",turns);
            var entry = home(plan, "built");
            var plot = Townscape.Plot.at(entry.x(), entry.y(), entry.z(), entry.width(), entry.depth(), plan.door());
            var beds = PorchBeds.from(entry);
            assertNotNull(beds);
            assertEquals(new Courtyard.Tile(-17,71,29), beds.door().feet());
            var seen = new HashSet<Courtyard.Tile>();
            int paths=0, flowers=0, hedges=0;
            for (var spot : beds.spots()) {
                var at = spot.target();
                assertTrue(seen.add(at));
                assertFalse(entry.covers(at.x(),at.y(),at.z()));
                int distance = plot.dx()*(at.x()+17) + plot.dz()*(at.z()-29);
                int side = Math.abs(plot.dx()*(at.z()-29)-plot.dz()*(at.x()+17));
                assertTrue(distance >= 1 && distance <= 3);
                if (spot.detail() == PorchBeds.Detail.PATH) {
                    paths++;
                    assertEquals(0,side);
                } else {
                    assertTrue(distance >= 2 && side >= 2 && side <= width/2);
                    assertNotEquals(at,spot.stance());
                    if (spot.detail() == PorchBeds.Detail.HEDGE) hedges++;
                    else flowers++;
                }
            }
            assertEquals(3,paths);
            assertEquals(4,flowers);
            assertEquals(width == 7 ? 2 : 4, hedges);
            assertNull(PorchBeds.from(home(plan,"halted")));
            var legacy = new ProjectJournal.Entry(1,"Rustic house","built",entry.x(),entry.y(),entry.z(),
                    entry.width(),entry.depth(),entry.workers(),entry.cells(),entry.verified());
            assertNull(PorchBeds.from(legacy));
        }
        assertNull(PorchBeds.from(home(Blueprint.starter("oak"),"built")));
    }

    @Test void trimRecipesRespectThePaidTimberFamily() {
        var pack = new java.util.ArrayList<>(java.util.Collections.nCopies(36, CraftPlan.Stack.EMPTY));
        pack.set(0, new CraftPlan.Stack("oak_planks", 40));
        pack.set(1, new CraftPlan.Stack("oak_log", 10));
        assertNull(PorchBeds.trimRecipe("dark_oak_slab", pack));
        assertNull(PorchBeds.trimRecipe("dark_oak_fence", pack));
        pack.set(2, new CraftPlan.Stack("dark_oak_log", 2));
        var mill = PorchBeds.trimRecipe("dark_oak_slab", pack);
        assertEquals("dark_oak_planks", mill.output());
        assertEquals(CraftPlan.Stack.EMPTY, mill.inputs(pack).get(1));
        pack.set(3, new CraftPlan.Stack("dark_oak_planks", 8));
        assertEquals("dark_oak_slab", PorchBeds.trimRecipe("dark_oak_slab", pack).output());
        var sticks = PorchBeds.trimRecipe("dark_oak_fence", pack);
        assertEquals("stick", sticks.output());
        assertEquals(CraftPlan.Stack.EMPTY, sticks.inputs(pack).getFirst());
        pack.set(4, new CraftPlan.Stack("stick", 2));
        var fence = PorchBeds.trimRecipe("dark_oak_fence", pack);
        assertEquals("dark_oak_fence", fence.output());
        assertEquals(CraftPlan.Stack.EMPTY, fence.inputs(pack).getFirst());
    }
}
