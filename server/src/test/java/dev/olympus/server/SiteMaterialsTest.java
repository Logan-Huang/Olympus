package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.Collections;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SiteMaterialsTest {
    @Test void requireEvidenceNotJustSomeSandOrAnUnlockedRecipe() {
        assertNull(SiteMaterials.count(List.of()).masonry());
        assertNull(SiteMaterials.count(Collections.nCopies(5, "sand")).masonry());
        assertNull(SiteMaterials.count(List.of("sand","sand","sand","sand","sand","sand","oak_leaves")).masonry());
        assertNull(SiteMaterials.count(Collections.nCopies(12, "sandstone")).masonry());
        var forest = SiteMaterials.count(List.of("stone","sand","spruce_leaves","spruce_log","oak_log"));
        assertEquals("spruce", forest.timber());
        var plan = forest.commission(TownDesign.founding("rustic", 25, 0), List.of("oak"));
        assertEquals("spruce_door", plan.plan().door().item());
        var locked = new BlueprintLibrary.Selection(plan.name(), plan.plan(), false, null, null, true);
        assertSame(locked, SiteMaterials.count(Collections.nCopies(10, "sand")).commission(locked, List.of()));
    }

    @Test void reviewCanChangeTheRoofButCannotSwitchBackToAPlankHouse() {
        var resources = SiteMaterials.count(Collections.nCopies(20, "sand"));
        var flat = SandHouse.plan("modern", resources.masonry(), "oak", 0);
        var ground = new GroundPlan(flat).best(0, 0, 7, 7);
        var plot = SiteReview.plot(7, 7, 0, 0, 0, 0, ground);
        var brief = new SiteReview.Brief(7, 7, 0, "oak", SandHouse.STYLES, "early", 0, 0, 0, false,
                List.of(plot), null, null, resources, SandHouse.shell(flat));
        assertTrue(brief.accepts(new Protocol.Design("greek", 7, 7, "oak", 0, null, 0)));
        assertFalse(brief.accepts(new Protocol.Design("rustic", 7, 7, "oak", 0, null, 0)));
        var parapet = SandHouse.plan("greek", brief.shell(), brief.wood(), brief.turns());
        assertTrue(parapet.surveyTop() <= flat.surveyTop());
        assertNotNull(ground.fit(parapet));
        var mixed = flat.blocks().stream().map(b -> b.role() == Blueprint.Role.ROOF
                ? new Blueprint.Block(b.x(), b.y(), b.z(), "red_sandstone", b.role()) : b).toList();
        assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(7, 7, mixed));
    }

    @Test void sandShellSurvivesBothVotesRotationsPricingAndRestore() {
        for (var sand : List.of("sand", "red_sand")) {
            var resources = SiteMaterials.count(Collections.nCopies(40, sand));
            String shell = sand + "stone";
            assertEquals(shell, resources.masonry());
            var selected = resources.commission(TownDesign.founding("hearth", 25, 0), List.of("spruce"));
            assertTrue(selected.plan().automatic());
            assertEquals(shell, SandHouse.shell(selected.plan()));
            assertEquals(sand, FieldMaterials.substitute(shell));
            assertTrue(CraftPlan.fits(shell, 2));
            for (String style : SandHouse.STYLES) for (int turn = 0; turn < 4; turn++) {
                var plan = SandHouse.plan(style, shell, "oak", turn);
                int blocks = style.equals("modern") ? 95 : 105;
                assertEquals(blocks, plan.materials().get(shell));
                assertEquals(2, plan.materials().size());
                var restored = Blueprint.receipt(7, 7, plan.blocks());
                assertEquals(shell, SandHouse.shell(restored));
                var layout = new BuildLayout(restored, false);
                assertTrue(layout.supported());
                int priced = 0;
                for (int i = 0; i < 3; i++) {
                    var cost = layout.cost(i);
                    priced += cost.getOrDefault(shell, 0);
                    assertEquals(i == 0 ? 3 : 0, layout.reserve(cost, List.of(), i == 0).logs());
                }
                assertEquals(blocks, priced);
            }
        }
    }
}
