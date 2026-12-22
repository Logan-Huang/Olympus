package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.Navigator.Steering;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NavigatorTest {
    @Test void coastNeedsMotionIntoTheStanceWithoutSailingPastIt() {
        assertTrue(Steering.coast(.24, 0, .10, 0, .12));
        assertTrue(Steering.coast(-.13, .13, -.06, .06, .12));
        assertFalse(Steering.coast(.14, 0, 0, 0, .12));
        assertFalse(Steering.coast(.14, 0, 0, .09, .12));
        assertFalse(Steering.coast(.14, 0, -.1, 0, .12));
        assertFalse(Steering.coast(.14, 0, .13, 0, .12));
        assertFalse(Steering.coast(.14, 0, Double.NaN, 0, .12));
    }

    @Test void headOnPassIgnoresOtherLanesAndCrossTraffic() {
        assertTrue(Steering.headOn(1, 0, 4, .4, -1, 0));
        assertFalse(Steering.headOn(1, 0, 4, .4, 1, 0));
        assertFalse(Steering.headOn(1, 0, 4, .4, 0, -1));
        assertFalse(Steering.headOn(1, 0, 4, .8, -1, 0));
        assertFalse(Steering.headOn(1, 0, 1, .4, -1, 0));
        assertFalse(Steering.headOn(1, 0, -4, .4, -1, 0));
        assertFalse(Steering.headOn(1, 0, 8, 0, -1, 0));
    }

    @Test void approachingWalkersKeepOppositeSidesOnAllEightBearings() {
        var start = new Cell(-2, 5);
        for (int i = 0; i < 8; i++) {
            double x = Math.cos(i * Math.PI / 4), z = Math.sin(i * Math.PI / 4);
            assertTrue(Steering.headOn(x, z, 4 * x, 4 * z, -x, -z));
            var right = Steering.right(start, x, z);
            int dx = right.x() - start.x(), dz = right.z() - start.z();
            assertEquals(1, Math.max(Math.abs(dx), Math.abs(dz)));
            assertTrue(dx * x + dz * z > 0);
            assertTrue(dz * x - dx * z > 0);
            assertEquals(start, Steering.right(right, -x, -z));
        }
    }
}
