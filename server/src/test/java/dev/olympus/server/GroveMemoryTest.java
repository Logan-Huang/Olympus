package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GroveMemoryTest {
    @Test void distantForestsRequireDistinctHarvestedTrunksAndRestBetweenTrips() {
        var grove = new GroveMemory();
        var worker = java.util.UUID.randomUUID();
        var first = new GroveMemory.Visit(132, 70, 20, 100);
        var other = new GroveMemory.Visit(136, 70, 22, 1510);
        grove.harvested(first, worker, 133, 20);
        grove.harvested(new GroveMemory.Visit(134, 72, 20, 250), worker, 133, 20);
        assertNull(grove.forest(0, 73, 25, 1500, p -> true));
        grove.harvested(other, worker, 137, 22);
        assertNull(grove.forest(0, 30, 25, 1700, p -> true));
        assertNull(grove.forest(-80, 73, 25, 1700, p -> true));
        assertNull(grove.forest(0, 73, 25, 1700, p -> false));
        assertEquals(other, grove.forest(0, 73, 25, 1700, p -> true));
        assertNull(grove.forest(0, 73, 25, 1701, p -> true));
        assertEquals(other, grove.forest(0, 73, 25, 2900, p -> true));
        grove.searched(137, 70, 22);
        assertNull(grove.forest(0, 73, 25, 5000, p -> true));
    }

    @Test void rememberEmptySurveysUntilThisWorkerGetsTimberOrTheStandChanges() {
        var grove = new GroveMemory();
        var worker = java.util.UUID.randomUUID();
        var other = java.util.UUID.randomUUID();
        grove.missed(worker,100);
        grove.missed(worker,940);
        grove.remember(new GroveMemory.Visit(10,100,-15,1300),other);
        assertEquals(2,grove.failures(worker,1301));
        assertEquals(0,grove.failures(other,1301));
        grove.remember(new GroveMemory.Visit(20,100,11,1500),worker);
        assertEquals(0,grove.failures(worker,1501));
        grove.missed(worker,1800);
        assertEquals(0,grove.failures(worker,8000));
    }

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
