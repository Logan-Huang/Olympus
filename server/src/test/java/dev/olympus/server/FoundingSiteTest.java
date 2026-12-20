package dev.olympus.server;

import java.util.UUID;
import java.nio.file.Path;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class FoundingSiteTest {
    @Test void requiresTheSameWorldAndCompleteBoundedNumbers(@TempDir Path world) throws Exception {
        var id = WorldIdentity.open(world);
        var file = world.resolve("olympus-site.txt");
        assertNull(FoundingSite.read(file, world));
        Files.writeString(file, id + " -8 94 28\n");
        var site = FoundingSite.read(file, world);
        assertEquals(new FoundingSite(-8, 94, 28), site);
        assertEquals(0, site.score(-8,94,28));
        assertTrue(site.score(-4,94,28) < site.score(7,94,28));
        assertEquals(Townscape.REJECT, site.score(9,94,28));
        assertEquals(Townscape.REJECT, site.score(-8,101,28));
        assertNull(FoundingSite.parse(id + " -8 94 28", UUID.randomUUID()));
        for (String suffix : new String[]{" 0 0 0 /op", " -8 94", " 0 321 0", " 0 94\n28", " 92233720368547758080 0 0"})
            assertNull(FoundingSite.parse(id + suffix, id));
    }
}
