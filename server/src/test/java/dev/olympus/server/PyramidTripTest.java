package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class PyramidTripTest {
    @Test void everyBearingHasAReturnableFlightAroundTheTrap() {
        for (var side : new int[][]{{1,0}, {-1,0}, {0,1}, {0,-1}}) {
            var route = PyramidStair.route(side[0], side[1]);
            assertEquals(15, route.size());
            assertEquals(new PyramidStair(3 * side[0], 1, 3 * side[1]), route.getFirst());
            var columns = new HashSet<PyramidStair>();
            for (int i = 1; i < route.size(); i++) {
                var feet = route.get(i);
                var previous = route.get(i - 1);
                int drop = previous.y() - feet.y();
                assertEquals(i <= 12 ? 1 : 0, drop);
                assertEquals(1, Math.abs(previous.x() - feet.x()) + Math.abs(previous.z() - feet.z()));
                int x = Math.abs(feet.x()), z = Math.abs(feet.z());
                assertTrue(columns.add(new PyramidStair(feet.x(), 0, feet.z())));
                if (i <= 12) {
                    assertEquals(i == 1 ? 3 : 2, Math.max(x,z));
                    if (i <= 3) assertTrue(x != 0 && z != 0, "top cuts avoid the mosaic");
                    if (i >= 11) assertTrue(x != 0 && z != 0, "lower cuts avoid the chests");
                } else assertEquals(1, Math.max(x,z), "no crossing the plate");
            }
            var last = route.getLast();
            assertEquals(1, Math.abs(last.x()) + Math.abs(last.z()) + Math.abs(last.y() + 11));
        }
    }
}
