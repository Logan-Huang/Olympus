package dev.olympus.server;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The example designs as the desktop saves them (desktop/test/exampleExport.test.ts), read and planned the way the server does before play. */
class StudioFileTest {
    @BeforeAll static void registries() { VanillaBook.blocks(); }

    private static SchematicPlan plan(String name) throws IOException {
        try (var in = StudioFileTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
            return SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), VanillaBook.RECIPES, Map.of());
        }
    }

    @Test void theServerKnowsEveryBlockAndStateThatTheStudioWrites() throws IOException {
        var blocks = Map.of("cottage", 622, "lodge", 3531, "lighthouse", 3874, "villa", 3070, "keep", 11052, "baths", 5641,
                "teahouse", 3841, "aurelia", 56375);
        for (var name : blocks.keySet()) {
            var plan = plan(name);
            var report = plan.report;
            assertEquals(List.of(), report.skipped(), name + " has blocks that nobody can place");
            assertEquals(blocks.get(name), report.blocks(), name);
            assertEquals(report.targets(), report.buildable() + report.supplied(), name);
            assertTrue(report.notes().stream().noneMatch(note -> note.contains("support path") || note.contains("rest on air")), name + " " + report.notes());
        }
    }

    @Test void aCityKeepsItsSectionsAndACottageNeedsNothingRare() throws IOException {
        var city = plan("aurelia");
        assertNotNull(city.master, "The city is built section by section");
        assertEquals(14, city.master.sections.size());
        assertNull(plan("cottage").master);
        for (var name : List.of("cottage", "lodge")) assertEquals(0, plan(name).report.supplied(), name + " is all common work");
        // Its dark edges are polished blackstone. Nobody fetches that while it is turned off, and the report says so.
        var tea = plan("teahouse").report;
        assertEquals(28, tea.supplied());
        assertTrue(tea.materials().stream().filter(l -> l.tier().equals("supplied")).allMatch(l -> l.item().startsWith("polished_blackstone")),
                () -> tea.materials().stream().filter(l -> l.tier().equals("supplied")).toList().toString());
    }
}
