package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Whole designs on the way a finished drawing takes: review, schematic file, reader and the crew's plan with the real recipes. */
class AstraDesignTest {
    @BeforeAll static void blocks() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        // What a flower or a torch may stand on is a matter of block tags, and those come with the game's own data.
        tags(List.of(ServerPacksSource.createVanillaPackSource().fullResources()));
    }
    /** The other tests run without tags. They must not notice in which order the classes ran. */
    @AfterAll static void noTags() { tags(List.of()); }

    private static void tags(List<PackResources> packs) {
        try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, packs)) {
            TagLoader.loadTagsForExistingRegistries(manager, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
                .forEach(net.minecraft.core.Registry.PendingTags::apply);
        }
    }

    /** The review and the game must agree on what holds a torch, a door or a flower, on drawn blocks and on bare ground. */
    @Test void theGameHoldsWhatTheReviewLetsThrough() throws IOException {
        var wrong = new java.util.ArrayList<String>();
        int checked = 0;
        for (var v : AstraDrawingTest.vectors()) {
            var review = AstraDrawing.review(v.drawing(), v.options().options());
            if (!review.issues().isEmpty()) continue;
            var model = SchematicFile.read(new ByteArrayInputStream(AstraDrawing.encode(review, v.name())), "schem");
            var report = SchematicPlan.analyze(v.name(), model, VanillaBook.RECIPES, Map.of()).report;
            checked++;
            if (report.unsupported() + report.impossible() > 0) wrong.add(v.name() + " " + report.skipped());
            report.notes().stream().filter(n -> n.contains("lack vanilla support") || n.contains("over air")).forEach(n -> wrong.add(v.name() + " " + n));
        }
        assertTrue(checked > 60);
        assertEquals(List.of(), wrong);
    }

    /** Every block of the table, in every form a drawing may name, on a floor, at a wall and under a ceiling. */
    @Test void aDrawingNamesOnlyStatesTheGameKnowsAndTheCrewCanPlace() throws Exception {
        var wrong = new java.util.TreeSet<String>();
        int seen = 0;
        for (var row : BlockFamilies.rows().entrySet()) {
            var forms = new java.util.ArrayList<>(List.of(row.getKey()));
            row.getValue().props().forEach((key, values) -> values.forEach(v -> forms.add(row.getKey() + "[" + key + "=" + v + "]")));
            for (var form : forms) {
                var strokes = List.of("walls stone 0 0 0 8 6 8", "floor stone 0 0 0 8 0 8", "stone 0 6 0 8 6 8", form + " 4 1 4 4 1 4",
                        form + " 1 3 4 1 3 4", form + " 4 5 2 4 5 2", "part p", form + " 0 0 0 0 0 0", "end", "put p 6 1 6 r90", "put p 2 1 6 mx");
                var review = AstraDrawing.review(new Protocol.Drawing(9, 9, strokes), new AstraDrawing.Options(AstraDrawing.STUDIO, null, true, List.of(), 0));
                assertFalse(review.palette().isEmpty(), form);
                for (var text : review.palette()) {
                    seen++;
                    try {
                        var state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, "minecraft:" + text, false).blockState();
                        // The second half of a door, bed or tall flower comes with the first.
                        var reason = state.isAir() || state.is(Blocks.STRUCTURE_VOID) || SchematicPlan.secondary(state) ? null : SchematicPlan.unplaceable(state);
                        if (reason != null) wrong.add(text + ": " + reason);
                    } catch (com.mojang.brigadier.exceptions.CommandSyntaxException unknown) {
                        wrong.add(text + ": " + unknown.getMessage());
                    }
                }
            }
        }
        System.out.println("states of the table looked at: " + seen);
        assertEquals("", String.join("\n", wrong));
    }

    @Test void theCrewCanPlaceEveryBlockOfTheExampleDesigns() throws IOException {
        for (var e : AstraDrawingTest.examples()) {
            var review = AstraDrawing.review(e.drawing(), e.options().options());
            var model = SchematicFile.read(new ByteArrayInputStream(AstraDrawing.encode(review, e.name())), "schem");
            var plan = SchematicPlan.analyze(e.name(), model, VanillaBook.RECIPES, Map.of());
            var report = plan.report;
            System.out.println(e.name() + ": " + report.blocks() + " blocks, " + report.notes());
            assertEquals(review.blocks(), report.blocks(), e.name());
            assertEquals(0, report.unsupported() + report.impossible(), () -> e.name() + " " + report.skipped());
            assertEquals(review.bill(), plan.bill, e.name());
            assertTrue(report.notes().stream().noneMatch(n -> n.contains("lack vanilla support") || n.contains("over air")), () -> e.name() + " " + report.notes());
        }
    }
}
