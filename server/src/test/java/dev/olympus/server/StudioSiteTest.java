package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StudioSiteTest {
    // Owner's seed hillside: ground falls one block every two blocks south of z = 31.
    private static final DistrictLayout.Chart HILL = (x, z) -> z < 30 ? 94 : 94 - (z - 30) / 2;

    @Test void levelGroundNearTheOwnerWinsOverTheSlopeInFront() {
        // Standing at -10, 94, 27 facing south: the point ahead is 7 blocks south for a 9 x 9 design.
        var origin = StudioSite.pick(HILL, -10, 27, -10, 34, 9, 9, List.of());
        assertNotNull(origin);
        assertEquals(93, origin.y());
        assertTrue(origin.z() + 8 <= 31, "footprint should stay on the level bench: " + origin);
        assertFalse(-10 >= origin.x() - 1 && -10 <= origin.x() + 9 && 27 >= origin.z() - 1 && 27 <= origin.z() + 9,
                "the footprint covers the owner: " + origin);
    }

    @Test void unmappedWetOrSteepGroundGivesNoSite() {
        assertNull(StudioSite.pick((x, z) -> DistrictLayout.UNKNOWN, 0, 0, 0, -6, 7, 7, List.of()));
        assertNull(StudioSite.pick((x, z) -> DistrictLayout.WATER, 0, 0, 0, -6, 7, 7, List.of()));
        // Six blocks of relief across any 7-wide footprint.
        assertNull(StudioSite.pick((x, z) -> 64 + x, 0, 0, 0, -6, 7, 7, List.of()));
    }

    @Test void recordedBuildingsAreAvoided() {
        DistrictLayout.Chart flat = (x, z) -> 65;
        var free = StudioSite.pick(flat, 0, 0, 6, 0, 7, 7, List.of());
        assertNotNull(free);
        assertEquals(new StudioSite.Origin(3, 64, -3), free);
        var home = new StudioSite.Area(free.x(), free.z(), 7, 7);
        var other = StudioSite.pick(flat, 0, 0, 6, 0, 7, 7, List.of(home));
        assertNotNull(other);
        assertTrue(other.x() > home.x() + 8 || other.x() + 7 < home.x() - 2
                || other.z() > home.z() + 8 || other.z() + 7 < home.z() - 2, "overlaps " + other);
    }
}
