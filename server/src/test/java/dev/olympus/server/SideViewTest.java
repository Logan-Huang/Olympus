package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SideViewTest {
    /** Where a body with these keys and this view goes, as vanilla turns them. */
    private static double[] way(float yaw, SideView.Keys keys) {
        double a = Math.toRadians(yaw), sin = Math.sin(a), cos = Math.cos(a);
        return new double[]{keys.strafe() * cos - keys.forward() * sin, keys.forward() * cos + keys.strafe() * sin};
    }

    @Test void theFeetGoTheSameWayWhereverTheEyesLook() {
        for (var keys : new SideView.Keys[]{new SideView.Keys(1, 0), new SideView.Keys(0.6f, -0.8f), new SideView.Keys(0, 1)})
            for (float course = -170; course <= 180; course += 35) for (float view = -180; view < 180; view += 25) {
                var before = way(course, keys);
                var after = way(view, keys.seen(Heading.difference(course, view)));
                assertEquals(before[0], after[0], 1e-5);
                assertEquals(before[1], after[1], 1e-5);
            }
    }

    @Test void nobodyRunsSidewaysOrBackwards() {
        var ahead = new SideView.Keys(1, 0);
        assertTrue(ahead.runs());
        assertTrue(ahead.seen(40).runs(), "forward and sideways at once is still a run");
        assertFalse(ahead.seen(60).runs());
        assertFalse(ahead.seen(180).runs());
        assertFalse(new SideView.Keys(0, 0).runs());
    }
}
