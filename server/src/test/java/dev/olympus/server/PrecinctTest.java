package dev.olympus.server;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PrecinctTest {
    private static final AABB HOUSE = new AABB(0, 64, 0, 10, 70, 8);

    @Test void outwardLeadsStraightOffTheNearestWall() {
        assertEquals(new Vec3(-1, 0, 0), Precinct.outward(HOUSE, new Vec3(-3, 64, 4)));
        assertEquals(new Vec3(0, 0, 1), Precinct.outward(HOUSE, new Vec3(5, 64, 12)));
        var corner = Precinct.outward(HOUSE, new Vec3(13, 64, -3));
        assertTrue(corner.x > .7 && corner.z < -.7);
        assertEquals(new Vec3(1, 0, 0), Precinct.outward(HOUSE, new Vec3(9, 64, 4)), "from inside through the nearest wall");
    }

    @Test void theRoundGoesAroundAllOfThemAndNotThroughOne() {
        var houses = List.of(HOUSE, new AABB(30, 64, 4, 37, 70, 11), new AABB(400, 64, 0, 410, 70, 8));
        var ring = Precinct.ring(houses, new Vec3(5, 64, 4));
        assertTrue(ring.size() >= 8);
        for (var at : ring) {
            double nearest = houses.stream().mapToDouble(h -> Math.sqrt(h.distanceToSqr(new Vec3(at.x, h.minY, at.z)))).min().orElseThrow();
            assertTrue(nearest >= Precinct.ROUND - 1e-6, at + " is only " + nearest + " off");
            assertTrue(at.x < 60, "the house four hundred blocks away has its own watch");
        }
        for (int i = 0; i < ring.size(); i++) assertTrue(ring.get(i).distanceTo(ring.get((i + 1) % ring.size())) <= 28, "a stop in sight of the last");
        assertTrue(Precinct.ring(List.of(), Vec3.ZERO).isEmpty());
    }

    @Test void theWatchGrowsWithTheCrew() {
        assertEquals(0, NightPlan.watch(7));
        assertEquals(1, NightPlan.watch(14));
        assertEquals(3, NightPlan.watch(25));
        assertEquals(3, NightPlan.watch(200));
    }
}
