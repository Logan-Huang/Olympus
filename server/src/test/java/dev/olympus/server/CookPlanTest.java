package dev.olympus.server;

import dev.olympus.server.CookPlan.Pack;
import dev.olympus.server.CookPlan.Station;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CookPlanTest {
    private static Pack pack(int raw, int logs, int planks, int sticks, int coal, int cobble,
                             boolean table, boolean furnace, boolean campfire, boolean pickaxe) {
        return new Pack(raw, logs, planks, sticks, coal, cobble, table, furnace, campfire, pickaxe);
    }

    @Test void buildsACampfireFromLogsAndCoal() {
        // Six logs and a coal: two log batches give a table and sticks, three logs go in the fire.
        var choice = CookPlan.choose(pack(3, 6, 0, 0, 1, 0, false, false, false, false), -1, 90, false);
        assertEquals(Station.FIELD_CAMPFIRE, choice.station());
        assertEquals(2, choice.planks());
        assertEquals(1, choice.sticks());
        assertTrue(choice.craft());
        // Four logs are too few without a table; five are enough.
        assertEquals(Station.CARRY, CookPlan.choose(pack(3, 4, 0, 0, 1, 0, false, false, false, false), -1, 90, false).station());
        assertEquals(Station.FIELD_CAMPFIRE, CookPlan.choose(pack(3, 5, 0, 0, 1, 0, false, false, false, false), -1, 90, false).station());
        // With a table and sticks only the three logs are needed.
        var lean = CookPlan.choose(pack(3, 3, 0, 4, 1, 0, true, false, false, false), -1, 90, false);
        assertEquals(0, lean.planks());
        assertEquals(0, lean.sticks());
        // A campfire already in the pack needs nothing.
        var ready = CookPlan.choose(pack(2, 0, 0, 0, 0, 0, false, false, true, false), -1, 90, false);
        assertEquals(Station.FIELD_CAMPFIRE, ready.station());
        assertFalse(ready.craft());
        assertEquals(1, CookPlan.rounds(4));
        assertEquals(2, CookPlan.rounds(5));
    }

    @Test void prefersAFieldFurnaceOnlyWhenItCanBePackedAgain() {
        var withPick = CookPlan.choose(pack(3, 3, 0, 0, 0, 8, false, false, false, true), -1, 90, false);
        assertEquals(Station.FIELD_FURNACE, withPick.station());
        // Two planks cook three items exactly; four more make the table.
        assertEquals(2, withPick.planks());
        assertTrue(withPick.craft());
        assertEquals(Station.CARRY, CookPlan.choose(pack(3, 3, 0, 0, 0, 8, false, false, false, false), -1, 90, false).station());
        // A furnace in the pack and coal: no logs needed at all.
        var carried = CookPlan.choose(pack(4, 0, 0, 0, 1, 0, false, true, false, true), -1, 90, false);
        assertEquals(Station.FIELD_FURNACE, carried.station());
        assertEquals(0, carried.planks());
        assertFalse(carried.craft());
        assertEquals(-1, CookPlan.fuel(pack(9, 0, 0, 0, 1, 0, false, true, false, true), 0), "one coal cooks eight");
    }

    @Test void savesConstructionLogsWhenTheMenuWouldUseSpareCoal() {
        var oven = pack(1, 12, 0, 0, 2, 0, false, true, false, true);
        assertEquals(0, CookPlan.furnace(oven).planks(), "keep the logs and a pickup slot");
        var table = pack(3, 12, 0, 0, 2, 8, false, false, false, true);
        assertEquals(1, CookPlan.furnace(table).planks(), "still pay four planks for the table");
        var lastCoal = pack(1, 12, 0, 0, 1, 0, false, true, false, true);
        assertEquals(1, CookPlan.furnace(lastCoal).planks());
    }

    @Test void choosesKnownStationsOnlyWhenTheyBeatTheWalkHome() {
        var bag = pack(3, 0, 4, 0, 0, 0, false, false, false, false);
        assertEquals(Station.KNOWN, CookPlan.choose(bag, 20, 90, true).station());
        assertEquals(Station.HOME, CookPlan.choose(bag, 85, 90, true).station(), "barely closer than home");
        assertEquals(Station.HOME, CookPlan.choose(bag, 10, 20, true).station(), "already near home");
        assertEquals(Station.CARRY, CookPlan.choose(bag, 85, 90, false).station());
        assertEquals(Station.CARRY, CookPlan.choose(pack(3, 0, 0, 0, 0, 0, false, false, false, false), 20, 90, true).station(),
                "no fuel for any furnace");
        assertEquals(Station.CARRY, CookPlan.choose(pack(0, 6, 0, 0, 1, 0, false, false, false, false), -1, 90, false).station());
    }
}
