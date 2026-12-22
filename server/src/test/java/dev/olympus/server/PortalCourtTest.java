package dev.olympus.server;

import dev.olympus.server.PortalFrame.Site;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PortalCourtTest {
    /** Eleven by seven with its door in the middle of each side in turn. */
    private static List<PortalCourt> houses() {
        return List.of(new PortalCourt(100, 64, 200, 11, 7, 105, 200), new PortalCourt(100, 64, 200, 11, 7, 105, 206),
                new PortalCourt(100, 64, 200, 11, 7, 100, 203), new PortalCourt(100, 64, 200, 11, 7, 110, 203),
                new PortalCourt(100, 64, 200, 11, 7, null, null));
    }

    private static List<int[]> cells(Site site) {
        var cells = new ArrayList<int[]>();
        for (int u = 0; u <= 3; u++) for (int n = 0; n <= 2; n++) cells.add(site.at(u, 0, n));
        return cells;
    }

    @Test void theFrontIsTheSideWithTheDoor() {
        var houses = houses();
        assertArrayEquals(new int[]{0, -1}, houses.get(0).front());
        assertArrayEquals(new int[]{0, 1}, houses.get(1).front());
        assertArrayEquals(new int[]{-1, 0}, houses.get(2).front());
        assertArrayEquals(new int[]{1, 0}, houses.get(3).front());
        assertNull(houses.get(4).front());
    }

    @Test void onLevelGroundEveryHouseHasRoomAtTheFirstStand() {
        for (var house : houses()) {
            var stand = house.stands().getFirst();
            var sites = house.arrange(PortalFrame.around((int) Math.floor(stand.x()), 64, (int) Math.floor(stand.z()), 5));
            assertFalse(sites.isEmpty(), house.toString());
            var front = house.front();
            if (front != null) {
                assertEquals(front[0], sites.getFirst().nx(), house.toString());
                assertEquals(front[1], sites.getFirst().nz(), house.toString());
            }
        }
    }

    @Test void thePortalNeverTouchesTheHouseOrItsFrontPath() {
        for (var house : houses()) for (var stand : house.stands()) {
            for (var site : house.arrange(PortalFrame.around((int) Math.floor(stand.x()), 64, (int) Math.floor(stand.z()), 5))) {
                for (var at : cells(site)) {
                    int gap = Math.max(Math.max(100 - at[0], at[0] - 110), Math.max(200 - at[2], at[2] - 206));
                    assertTrue(gap > PortalCourt.GAP && gap <= PortalCourt.REACH, house + " " + site);
                    var front = house.front();
                    if (front == null) continue;
                    int ahead = (at[0] - house.doorX()) * front[0] + (at[2] - house.doorZ()) * front[1];
                    int aside = Math.abs((at[0] - house.doorX()) * front[1]) + Math.abs((at[2] - house.doorZ()) * front[0]);
                    assertFalse(ahead >= 0 && ahead <= 14 && aside <= 2, "blocks the way in: " + house + " " + site);
                }
            }
        }
    }

    @Test void everyStandIsOutsideTheWallsAndOnlyNearGroundComesFirst() {
        for (var house : houses()) {
            var stands = house.stands();
            assertEquals(21, stands.size());
            for (var stand : stands) assertTrue(stand.x() < 100 || stand.x() > 111 || stand.z() < 200 || stand.z() > 207);
            double first = Math.hypot(stands.getFirst().x() - house.centerX(), stands.getFirst().z() - house.centerZ());
            double last = Math.hypot(stands.getLast().x() - house.centerX(), stands.getLast().z() - house.centerZ());
            assertTrue(first < last);
        }
    }

    @Test void nonsenseIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PortalCourt(0, 64, 0, 0, 7, null, null));
        assertThrows(IllegalArgumentException.class, () -> new PortalCourt(0, 64, 0, 7, 7, 3, null));
        assertThrows(IllegalArgumentException.class, () -> new PortalCourt(0, 64, 0, 7, 7, 5000, 0));
        assertThrows(IllegalArgumentException.class, () -> new PortalCourt(0, 9999, 0, 7, 7, null, null));
    }
}
