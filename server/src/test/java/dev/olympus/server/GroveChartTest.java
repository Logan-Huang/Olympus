package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class GroveChartTest {
    @Test void supplyCrewCanUseDistantExploredGrovesWithoutChangingLocalSearch() {
        var chart = new GroveChart();
        chart.update(25,0,tile(70,48,1));
        assertNull(chart.choose(0,65,0,10,c -> true));
        assertNull(chart.choose(0,65,0,10,c -> false,GroveChart.SUPPLY_RANGE));
        assertNotNull(chart.choose(0,65,0,10,c -> true,GroveChart.SUPPLY_RANGE));
        assertNull(chart.choose(0,65,0,11,c -> true,GroveChart.SUPPLY_RANGE));
        chart.update(-33,0,tile(70,48,1));
        assertNull(chart.choose(0,65,0,11,c -> true,2000));
    }

    private static byte[] tile(int y, int leaves, int logs) {
        byte[] pixels = new byte[512];
        for (int i = 0; i < leaves + logs; ++i) {
            int colour = i < leaves ? 64 : 65;
            int packed = (colour << 9) | (y + 65);
            pixels[i * 2] = (byte) (packed >>> 8);
            pixels[i * 2 + 1] = (byte) packed;
        }
        return pixels;
    }

    @Test void restoresOnlyVerifiedWorldAndKeepsNegativeCoordinates(@TempDir Path dir) throws Exception {
        var tile = new LiveSurface.Tile(-3, -2,
                Base64.getEncoder().withoutPadding().encodeToString(tile(211, 9, 1)));
        var archive = new SurfaceArchive(dir);
        archive.save(List.of(tile), true);
        var restart = new SurfaceArchive(dir);
        var chart = new GroveChart();
        restart.restore().forEach(chart::restore);
        var crown = chart.choose(0, 206, 0, 1, c -> true);
        assertEquals(new GroveChart.Crown(-44, 211, -32, 9, 1), crown);
        restart.save(List.of(tile), true);
        Files.writeString(dir.resolve("olympus-world-id"), UUID.randomUUID().toString());
        assertTrue(new SurfaceArchive(dir).restore().isEmpty());
    }

    @Test void theLeavesOfAChunkAreCountedUntilTheyAreGone() {
        var chart = new GroveChart();
        chart.update(3, -2, tile(70, 40, 2));
        assertEquals(40, chart.leaves(3, -2));
        chart.update(3, -2, tile(70, 0, 1));
        assertEquals(0, chart.leaves(3, -2));
    }

    @Test void askingForDirectionsDoesNotReserveAGroveOrRevealProtectedTrees() {
        var chart = new GroveChart();
        chart.update(-2, -2, tile(70, 10, 0));
        assertTrue(chart.directions(0, 64, 0, 1, c -> false).contains("yet"));
        assertTrue(chart.directions(0, 64, 0, 1, c -> true).contains("northwest"));
        assertNotNull(chart.choose(0, 64, 0, 1, c -> true));
        assertTrue(chart.directions(-50, 64, -56, 2, c -> true).contains("southeast"));
        assertNull(chart.choose(0, 64, 0, 2, c -> true));
    }

    @Test void coordinatesDispatchAndAvoidsStaleOrExhaustedGrove() {
        var chart = new GroveChart();
        chart.update(2, 0, tile(69, 12, 3));
        chart.update(4, 0, tile(68, 22, 0));
        var first = chart.choose(0, 64, 0, 50, c -> true);
        assertEquals(2, first.x() >> 4);
        var second = chart.choose(0, 64, 0, 51, c -> true);
        assertEquals(4, second.x() >> 4);
        assertNull(chart.choose(0, 64, 0, 52, c -> true));
        chart.update(2, 0, tile(67, 2, 0));
        assertFalse(chart.present(first));
        chart.pickedUp(68, 2, 2400);
        assertNull(chart.choose(0, 64, 0, 2700, c -> true));
        assertNotNull(chart.choose(0, 64, 0, 3600, c -> true));
        chart.forget(4, 0);
        assertFalse(chart.present(second));
        assertNull(chart.choose(0, 64, 0, 7000, c -> true));
    }

    @Test void skipsRoofsSparseLeavesProtectedAndUnreachableCrowns() {
        var chart = new GroveChart();
        chart.update(2, 0, tile(67, 0, 32));
        chart.update(3, 0, tile(67, 2, 0));
        chart.update(4, 0, tile(120, 45, 3));
        chart.update(8, 0, tile(68, 21, 3));
        chart.update(5, 0, tile(67, 4, 2));
        assertNull(chart.choose(0, 64, 0, 1, c -> c.x() < 80));
        assertEquals(5, chart.choose(0, 64, 0, 2, c -> true).x() >> 4);
    }

    @Test void steersTalkAndWorkersPastTheCutOverGroveAndCliff() {
        var chart = new GroveChart();
        chart.update(-1, 2, tile(97, 5, 1));  // debris on the near bank
        chart.update(0, 1, tile(97, 86, 4));  // already searched
        chart.update(1, 2, tile(118, 110, 0));
        chart.update(0, 4, tile(98, 95, 0));  // forest farther south
        chart.searched(8, 18, 5);
        assertTrue(chart.searchedRecently(6, 17, 6));
        var answer = chart.directions(1, 92, 32, 6, c -> true);
        assertTrue(answer.contains("south") && answer.contains("Z 66"), answer);
        assertEquals(4, chart.choose(1, 92, 32, 7, c -> true).z() >> 4);
        assertFalse(chart.searchedRecently(6, 17, 1805));
        assertEquals(1, chart.choose(1, 92, 32, 1805, c -> true).z() >> 4);
    }

    @Test void scoutReservationSpansTheChunkEdgeButChatDoesNotReserve() {
        var chart = new GroveChart();
        chart.update(2, 0, tile(69, 32, 0));
        chart.update(3, 0, tile(69, 32, 0));
        chart.update(0, 4, tile(69, 32, 0));
        var first = chart.choose(0, 64, 0, 100, c -> true);
        assertEquals(2, first.x() >> 4);
        assertTrue(chart.unavailable(50, 0, 101));
        assertTrue(chart.directions(0, 64, 0, 101, c -> true).contains("east"));
        assertEquals(4, chart.choose(0, 64, 0, 102, c -> true).z() >> 4);
        assertNull(chart.choose(0, 64, 0, 103, c -> true));
        assertNotNull(chart.choose(0, 64, 0, 2500, c -> true));
        chart.update(2, 0, tile(69, 5, 1));
        assertFalse(chart.present(first), "Old bearing survived near-total loss of leaves");
    }

    @Test void contiguousForestBeatsAnIsolatedStandOnlyOnSimilarSlopes() {
        var chart = new GroveChart();
        chart.update(2, 0, tile(69, 112, 0));
        chart.update(0, 3, tile(69, 112, 0));
        chart.update(-1, 3, tile(76, 112, 0)); // cliff
        chart.update(1, 3, tile(69, 25, 0));  // lone tree
        chart.update(0, 4, tile(69, 112, 0));
        assertTrue(chart.directions(0, 64, 0, 1, c -> true).contains("east"));
        chart.update(-1, 3, tile(75, 112, 0));
        chart.update(1, 3, tile(69, 112, 0));
        assertTrue(chart.directions(0, 64, 0, 2, c -> true).contains("south"));
        assertEquals(3, chart.choose(0, 64, 0, 3, c -> true).z() >> 4);
    }

    @Test void stalledApproachRestsOnlyItsTileAndEventuallyReopens() {
        var chart = new GroveChart();
        chart.update(2, 0, tile(69, 112, 0));
        chart.update(3, 0, tile(69, 112, 0));
        var stalled = chart.choose(0, 64, 0, 100, c -> true);
        chart.stalled(stalled, 600);
        assertTrue(chart.unavailable(stalled.x(), stalled.z(), 2501));
        assertEquals(3, chart.choose(0, 64, 0, 2501, c -> true).x() >> 4);
        assertFalse(chart.searchedRecently(stalled.x(), stalled.z(), 2502));
        assertTrue(chart.unavailable(stalled.x(), stalled.z(), 5399));
        assertEquals(stalled, chart.choose(0, 64, 0, 5400, c -> true));
        chart.forget(2, 0);
        chart.stalled(stalled, 5500);
        assertFalse(chart.unavailable(stalled.x(), stalled.z(), 5501));
    }
}
