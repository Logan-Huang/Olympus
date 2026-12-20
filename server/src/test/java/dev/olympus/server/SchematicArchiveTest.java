package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class SchematicArchiveTest {
    private static SchematicArchive.Site site(List<List<Integer>> temporary) {
        return new SchematicArchive.Site("0123456789abcdef", "hut.schem", 0, -60, 0, 5, 4, 5, 83, "", temporary, false);
    }

    @Test
    void keepsTheCrewsOwnCraftingTableAmongTemporaryBlocks() {
        var receipt = site(List.of(List.of(1, -60, -2), List.of(7, -60, 2, 1)));
        assertEquals(2, receipt.temporary().size());
        assertEquals(List.of(7, -60, 2, 1), receipt.temporary().get(1));
    }

    @Test
    void rejectsMalformedTemporaryEntries() {
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60))));
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60, 2, 2))));
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60, 2, 1, 1))));
    }
}
