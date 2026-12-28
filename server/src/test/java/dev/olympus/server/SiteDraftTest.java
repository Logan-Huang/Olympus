package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class SiteDraftTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    /** A post of three logs with a lantern under a board beside it. */
    private static SchematicPlan plan() {
        var palette = List.of("minecraft:air", "minecraft:oak_log", "minecraft:oak_planks", "minecraft:lantern[hanging=true]");
        var cells = new short[]{1, 0, 1, 3, 1, 2};
        return SchematicPlan.analyze("draft", new SchematicFile.Model("schem", 2, 3, 1, palette, cells, 5, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1), List.of(), Map.of());
    }

    @Test void saysWhatTheDrawingSays() {
        var plan = plan();
        var draft = plan.draft();
        assertEquals(6, draft.cellTarget().length);
        assertEquals(-1, draft.cellTarget()[1]);
        for (int t = 0; t < plan.targets.size(); t++) assertEquals(t, draft.cellTarget()[plan.targets.get(t).cell()]);
        assertEquals(-1, draft.beneath()[draft.cellTarget()[0]]);
        assertEquals(draft.cellTarget()[0], draft.beneath()[draft.cellTarget()[2]]);
        assertEquals(draft.cellTarget()[2], draft.beneath()[draft.cellTarget()[4]]);
        // The board does not wait for what hangs from it.
        assertEquals(-1, draft.beneath()[draft.cellTarget()[5]]);
        assertArrayEquals(CellWeight.Rows.of(plan, draft.beneath()).longest(), draft.rows().longest());
        assertEquals(DoorSteps.exits(DoorSteps.of(plan)), draft.doors());
    }

    @Test void isWorkedOutOnce() {
        var plan = plan();
        assertSame(plan.draft(), plan.draft());
        assertTrue(plan().draft() != plan.draft());
    }
}
