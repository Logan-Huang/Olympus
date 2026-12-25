package dev.olympus.server;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Drawings of one column each, read by the planner as a crew gets them. */
final class SchematicGroundTest {
    @BeforeAll static void registry() { ClickBench.start(); }

    /** One column, the lowest block first. */
    private static SchematicPlan column(String... states) {
        var palette = new ArrayList<String>();
        short[] cells = new short[states.length];
        for (int y = 0; y < states.length; y++) {
            var full = "minecraft:" + states[y];
            if (!palette.contains(full)) palette.add(full);
            cells[y] = (short) palette.indexOf(full);
        }
        return SchematicPlan.analyze("column", new SchematicFile.Model("schem", 1, states.length, 1, List.copyOf(palette), cells, cells.length, 0, 0, 0, 1), List.of(), Map.of());
    }

    private static String ground(String... states) {
        var plan = column(states);
        return SchematicPlan.path(plan.state(plan.targets.getFirst()).getBlock());
    }

    @Test void coveredGroundIsDrawnAsWhatItTurnsInto() {
        var expected = new LinkedHashMap<String, String>();
        for (String soil : new String[]{"grass_block", "mycelium", "dirt_path", "farmland"}) expected.put(soil, "dirt");
        for (String soil : new String[]{"crimson_nylium", "warped_nylium"}) expected.put(soil, "netherrack");
        expected.forEach((soil, earth) -> {
            assertEquals(earth, ground(soil, "stone_bricks"), soil);
            if (soil.equals("farmland")) return;
            assertEquals(soil, ground(soil), soil);
            assertEquals(soil, ground(soil, "air", "stone_bricks"), soil);
        });
        // Tilled soil stays where something grows or water is near.
        assertEquals("dirt", ground("farmland"));
        assertEquals("farmland", ground("farmland", "water[level=0]"));
        // Glass, flowers and fences let the grass live. A path does not even bear a fence, but it does bear a gate.
        for (String open : new String[]{"glass", "poppy", "oak_fence", "snow[layers=2]", "oak_slab[type=top]", "oak_leaves[persistent=true]"})
            assertEquals("grass_block", ground("grass_block", open), open);
        assertEquals("dirt", ground("grass_block", "oak_slab[type=bottom]"));
        assertEquals("dirt", ground("dirt_path", "oak_fence"));
        assertEquals("dirt_path", ground("dirt_path", "oak_fence_gate"));
        assertEquals("farmland", ground("farmland", "wheat[age=0]"));
        assertEquals("podzol", ground("podzol", "stone_bricks"));
    }

    @Test void theBillAndTheReportFollowTheGroundButTheIdentityDoesNot() {
        var plan = column("grass_block", "stone_bricks");
        assertEquals(Map.of("dirt", 1, "stone_bricks", 1), plan.bill);
        assertTrue(plan.report.notes().stream().anyMatch(n -> n.startsWith("1 cells of covered ground")), plan.report.notes().toString());
        // A site that was begun with the drawing as it is still finds its receipt.
        assertNotEquals(column("dirt", "stone_bricks").fingerprint, plan.fingerprint);
        assertTrue(column("stone_bricks").report.notes().stream().noneMatch(n -> n.contains("covered ground")));
    }

    @Test void bothKindsOfBedAreOneTarget() {
        for (String bed : new String[]{"red_bed", "straw_bed"}) {
            var plan = SchematicPlan.analyze("bed", new SchematicFile.Model("schem", 2, 1, 1, List.of("minecraft:" + bed + "[facing=east,part=foot]", "minecraft:" + bed + "[facing=east,part=head]"),
                    new short[]{0, 1}, 2, 0, 0, 0, 1), List.of(), Map.of());
            assertEquals(1, plan.targets.size(), bed);
            assertEquals(Map.of(bed, 1), plan.bill, bed);
        }
    }
}
