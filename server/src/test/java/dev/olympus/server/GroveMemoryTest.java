package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GroveMemoryTest {
    @Test void allScoutsSeparateAndRetryInDifferentSectors() {
        var agents = Roster.SLOTS;
        assertEquals(agents.size(),
                agents.stream().map(a -> GroveMemory.bearing(a, 0)).distinct().count());
        for (var a : agents) assertEquals(agents.size(),
                java.util.stream.IntStream.range(0, agents.size()).map(n -> GroveMemory.bearing(a,n)).distinct().count());
    }

    @Test void failedDirectionsAreNotBroadcastToTheSameWorkerAgain() {
        var grove = new GroveMemory();
        var first = java.util.UUID.randomUUID();
        var second = java.util.UUID.randomUUID();
        var site = new GroveMemory.Visit(-345, 72, -126, 100);
        grove.remember(site);
        assertNull(grove.nearby(-325, 41, -159, 101, first));
        assertEquals(site, grove.nearby(-325, 71, -159, 102, first));
        assertNull(grove.nearby(-325, 71, -159, 103, first));
        assertEquals(site, grove.nearby(-325, 71, -159, 104, second));
        assertNull(grove.nearby(-325, 71, -159, 105, java.util.UUID.randomUUID()));
        var fresh = new GroveMemory.Visit(-344, 72, -126, 200);
        grove.remember(fresh);
        assertEquals(fresh, grove.nearby(-325, 71, -159, 201, first));
        assertNull(grove.nearby(-325, 71, -159, 2001, second));
    }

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

    @Test void aReporterAndOnePartnerFillASiteUntilTheNextSearch() {
        var grove = new GroveMemory();
        var atlas = java.util.UUID.randomUUID();
        var peer = java.util.UUID.randomUUID();
        var third = java.util.UUID.randomUUID();
        var site = new GroveMemory.Visit(35, 80, 12, 50);
        grove.remember(site, atlas);
        assertNull(grove.nearby(0, 80, 0, 51, atlas));
        assertEquals(site, grove.nearby(0, 80, 0, 52, peer));
        grove.remember(new GroveMemory.Visit(37, 80, 11, 65), atlas);
        assertNull(grove.nearby(0, 80, 0, 66, third));
        grove.searched(37, 80, 15);
        assertNull(grove.nearby(0, 80, 0, 67));
        grove.remember(new GroveMemory.Visit(36, 80, 12, 97), atlas);
        assertNotNull(grove.nearby(0, 80, 0, 98, third));
    }

    @Test void onlyScoutsStartWithAnExtendedSearch() {
        assertEquals(56, GroveMemory.radius("Artemis", 0));
        assertEquals(80, GroveMemory.radius("Poseidon", 2));
        assertEquals(16, GroveMemory.radius("Atlas", 0));
        assertEquals(48, GroveMemory.radius("Hermes", 2));
    }
}
