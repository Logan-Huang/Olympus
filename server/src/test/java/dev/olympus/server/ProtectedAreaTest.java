package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ProtectedAreaTest {
    @TempDir Path dir;

    @Test void inclusiveBoundsAndDimensions() throws IOException {
        var file = dir.resolve("regions");
        assertTrue(ProtectedArea.read(file).isEmpty());
        Files.writeString(file, "# Spawn\nminecraft:overworld -7 -64 1 0 319 12\n");
        var region = ProtectedArea.read(file).getFirst();
        assertTrue(region.contains("minecraft:overworld", -7, -64, 1));
        assertTrue(region.contains("minecraft:overworld", 0, 319, 12));
        assertFalse(region.contains("minecraft:the_nether", 0, 319, 12));
        assertFalse(region.contains("minecraft:overworld", 0, 319, 13));
    }

    @Test void volumeIncludesInteriorAndEdgesEvenWhenOppositeCornersAreClear() {
        var area = new ProtectedArea("minecraft:overworld", 464, -64, 656, 496, 319, 688);
        assertTrue(area.intersects(area.dimension(), 486, 71, 651, 511, 84, 663));
        assertTrue(area.intersects(area.dimension(), 496, 319, 688, 498, 320, 690));
        assertFalse(area.intersects(area.dimension(), 497, 71, 651, 511, 84, 663));
        assertFalse(area.intersects(area.dimension(), 486, 320, 651, 511, 321, 663));
        assertFalse(area.intersects("minecraft:the_nether", 486, 71, 651, 511, 84, 663));
    }

    @Test void neverIgnoreInvalidRegions() throws IOException {
        var file = dir.resolve("regions");
        for (String bad : new String[]{"1 2 3", "bad:x 1 0 0 -1 5 5", "no_ns 0 0 0 1 1 1",
                "minecraft:overworld 0 0 0 1 1 oops", "minecraft:overworld 0 0 0 1 1 1\n".repeat(257)}) {
            Files.writeString(file, bad);
            assertThrows(IOException.class, () -> ProtectedArea.read(file));
        }
    }

    @Test void theSamePlaceInAnotherWorldIsHeldButNotProtected() {
        var area = new ProtectedArea("minecraft:overworld", 0, 60, 0, 9, 70, 9);
        assertTrue(area.holds(9, 70, 0));
        assertTrue(area.contains("minecraft:overworld", 9, 70, 0));
        assertFalse(area.contains("minecraft:the_nether", 9, 70, 0));
        assertFalse(area.holds(10, 70, 0));
    }
}
