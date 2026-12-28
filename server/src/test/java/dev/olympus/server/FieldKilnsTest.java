package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FieldKilnsTest {
    @Test void everybodyLooksForAForgottenFurnaceHoweverOftenTheyAsk() {
        for (int every : new int[]{1, 20, 40, 60}) for (int first = 0; first < 20; first += 7) {
            Map<UUID, Long> looked = new HashMap<>();
            var who = new UUID(0, first);
            int looks = 0;
            for (long now = first; now < 1600 + first; now += every) if (FieldKilns.looks(looked, who, now)) looks++;
            assertTrue(looks >= 13 && looks <= 20, every + " " + first + " " + looks);
        }
    }

    @Test void eachOneHasATurnOfItsOwn() {
        Map<UUID, Long> looked = new HashMap<>();
        assertTrue(FieldKilns.looks(looked, new UUID(0, 1), 100));
        assertFalse(FieldKilns.looks(looked, new UUID(0, 1), 179));
        assertTrue(FieldKilns.looks(looked, new UUID(0, 2), 101));
        assertTrue(FieldKilns.looks(looked, new UUID(0, 1), 180));
    }

    @Test void aFurnaceThatIsFullEachTimeIsLookedAtLessAndLess() {
        int looks = 0;
        for (long now = 0; now < 24_000; now += FieldKilns.pause(looks++)) {}
        assertTrue(looks >= 5 && looks <= 8, "in one day " + looks);
        assertEquals(FieldKilns.pause(6), FieldKilns.pause(60));
    }
}
