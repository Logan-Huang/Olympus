package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GroveMemoryTest {
    @Test void sightingsExpireAndStayBounded() {
        var groves = new GroveMemory();
        groves.remember(new GroveMemory.Visit(16, 64, 0, 100));
        groves.remember(new GroveMemory.Visit(18, 64, 0, 120));
        assertEquals(18, groves.nearby(0, 64, 0, 200).x());
        assertNull(groves.nearby(15, 64, 0, 200));
        assertNull(groves.nearby(150, 64, 0, 200));
        assertNull(groves.nearby(0, 64, 0, 6121));
        for (int i = 0; i < 17; ++i) groves.remember(new GroveMemory.Visit(100 * i, 64, 0, 6200));
        assertNull(groves.nearby(-18, 64, 0, 6300));
    }

    @Test void onlyScoutsStartWithAnExtendedSearch() {
        assertEquals(56, GroveMemory.radius("Artemis", 0));
        assertEquals(80, GroveMemory.radius("Poseidon", 2));
        assertEquals(16, GroveMemory.radius("Atlas", 0));
        assertEquals(48, GroveMemory.radius("Hermes", 2));
    }
}
