package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class DiscoveriesTest {
    private static final Discoveries.Witness ATLAS = new Discoveries.Witness("Atlas", new Discoveries.Spot("minecraft:overworld", 10, 70, -4));

    private static Discoveries fresh() {
        var d = new Discoveries(new StudioPalette(), () -> 1000L);
        d.restore(null, List.of());
        return d;
    }

    @Test void everyMilestoneOfTheOwnerUnlocksItsFamily() {
        var d = fresh();
        assertTrue(d.known().contains("cobblestone"));
        for (var id : List.of("spruce_stairs", "bricks", "iron_bars", "gold_block", "copper_bulb", "quartz_pillar", "nether_brick_fence",
                "mycelium", "sea_lantern", "end_stone_bricks", "purpur_pillar", "red_sandstone_wall", "mud_bricks", "tuff_brick_stairs"))
            assertFalse(d.known().contains(id), id);

        d.seen("spruce_leaves", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("spruce_log", "stripped_spruce_wood", "spruce_stairs", "spruce_slab", "spruce_door",
                "spruce_trapdoor", "spruce_fence", "spruce_fence_gate", "spruce_planks")));
        d.seen("clay", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("bricks", "brick_stairs", "terracotta", "red_terracotta", "white_glazed_terracotta", "flower_pot")));
        d.seen("mud", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("packed_mud", "mud_bricks", "mud_brick_wall")));
        d.seen("tuff", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("polished_tuff", "chiseled_tuff_bricks", "tuff_brick_stairs")));
        d.seen("red_sand", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("red_sandstone", "red_sandstone_wall", "smooth_red_sandstone_stairs")));
        d.held("raw_iron", false, () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("iron_block", "iron_bars", "iron_chain", "lantern")));
        d.held("gold_ingot", false, () -> ATLAS);
        assertTrue(d.known().contains("gold_block"));
        d.seen("copper_ore", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("copper_block", "waxed_oxidized_cut_copper_stairs", "copper_door", "copper_grate", "copper_bulb")));
        d.held("quartz", false, () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("quartz_block", "quartz_pillar", "quartz_stairs", "quartz_slab", "quartz_bricks", "smooth_quartz")));
        d.seen("nether_bricks", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("nether_brick_fence", "red_nether_bricks", "nether_brick_wall")));
        d.seen("mycelium", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("mycelium", "red_mushroom_block", "mushroom_stem")));
        d.seen("prismarine_bricks", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("prismarine", "dark_prismarine_stairs", "sea_lantern")));
        d.stands("minecraft:the_end", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("end_stone", "end_stone_brick_wall")));
        d.seen("purpur_block", () -> ATLAS);
        assertTrue(d.known().containsAll(List.of("purpur_pillar", "purpur_stairs", "end_rod")));
        for (var family : List.of("spruce", "clay", "mud", "tuff", "red_sand", "iron", "gold", "copper", "quartz", "nether_brick",
                "mushroom", "prismarine", "end_stone", "purpur")) assertTrue(d.knows(family), family);
        assertEquals(14, d.takeNews().size());
    }

    @Test void everyLockedFamilyHasEvidenceThatTeachesIt() {
        for (var family : BlockFamilies.all()) {
            if (family.start()) continue;
            boolean reachable = java.util.stream.Stream.concat(BlockFamilies.rows().keySet().stream(),
                            BlockFamilies.rows().values().stream().map(BlockFamilies.Row::item))
                    .anyMatch(id -> family.id().equals(Milestones.seen(id)) || family.id().equals(Milestones.held(id)));
            assertTrue(reachable || List.of("nether", "end_stone").contains(family.id()), family.id());
        }
        assertEquals("nether", Milestones.place("minecraft:the_nether"));
        assertNull(Milestones.place("minecraft:overworld"));
    }

    @Test void aSightingOfOreOrOfAFinishedBlockIsOnlyAClue() {
        var d = fresh();
        d.seen("gold_ore", () -> ATLAS);
        d.seen("lantern", () -> ATLAS);
        assertFalse(d.knows("gold"));
        assertFalse(d.knows("iron"));
        assertTrue(d.known().contains("lantern"));
        assertFalse(d.known().contains("iron_bars"));
        assertEquals(List.of("gold", "iron"), d.view().progress().stream().map(Discoveries.Progress::id).toList());
        d.view().progress().forEach(p -> assertTrue(p.note().length() <= 96));
        d.held("gold_nugget", true, () -> ATLAS);
        assertTrue(d.knows("gold"));
        assertEquals("chest", d.finds().getLast().how());
        assertEquals(List.of("iron"), d.view().progress().stream().map(Discoveries.Progress::id).toList());
    }

    @Test void reachingADimensionBringsItsFamiliesIntoReach() {
        var d = fresh();
        assertTrue(d.view().progress().isEmpty());
        d.stands("minecraft:the_nether", () -> ATLAS);
        d.seen("nether_quartz_ore", () -> ATLAS);
        d.seen("blackstone", () -> ATLAS);
        var steps = d.view().progress().stream().map(Discoveries.Progress::id).toList();
        assertTrue(steps.containsAll(List.of("quartz", "nether_brick", "crimson")));
        assertFalse(steps.contains("blackstone") || steps.contains("purpur"));
        assertEquals(steps.size(), new java.util.HashSet<>(steps).size());
        assertEquals(1, d.clues().size());
        d.stands("minecraft:the_end", () -> ATLAS);
        assertTrue(d.view().progress().stream().anyMatch(p -> p.id().equals("purpur")));
        d.view().progress().forEach(p -> assertTrue(p.note().length() <= 96, p.note()));
    }

    @Test void looseBlocksOutsideTheirHomeTeachNothingElse() {
        var d = fresh();
        // A cave mushroom, a geode's shell, a ruined portal, a village church, a village fence and a house plant.
        for (var id : List.of("brown_mushroom", "smooth_basalt", "netherrack", "crying_obsidian", "brewing_stand", "oak_fence", "potted_poppy"))
            d.seen(id, () -> ATLAS);
        for (var id : List.of("mushroom", "basalt", "nether", "obsidian", "nether_brick", "oak", "flowers")) assertFalse(d.knows(id), id);
        assertTrue(d.known().contains("smooth_basalt"));
        assertFalse(d.known().contains("polished_basalt"));
    }

    @Test void aDiscoveryIsRecordedOnceWithItsFinder() {
        var d = fresh();
        d.day(12);
        int before = d.revision();
        d.seen("cherry_log", () -> ATLAS);
        assertTrue(d.revision() > before);
        int after = d.revision();
        d.seen("cherry_leaves", () -> new Discoveries.Witness("Hermes", null));
        d.seen("cherry_log", () -> { throw new AssertionError("Evidence is weighed once"); });
        assertEquals(after, d.revision());
        assertEquals(new Discoveries.Find("cherry", "seen", "cherry_log", "Atlas", 1000L, 12L, ATLAS.at()), d.finds().getLast());
        assertEquals(new Discoveries.Row("cherry", "Atlas", 1000L, 12L, "cherry_log", "seen"), d.view().families().getLast());
        assertThrows(UnsupportedOperationException.class, () -> d.known().add("tnt"));
        d.seen("tnt", () -> ATLAS);
        d.seen("water", () -> ATLAS);
        assertFalse(d.known().contains("tnt") || d.known().contains("water"));
    }

    @Test void discoveriesSurviveARestart(@TempDir Path root) {
        var first = new DiscoveryArchive(root, new StudioPalette());
        first.discoveries.day(3);
        first.discoveries.seen("cherry_leaves", () -> ATLAS);
        first.discoveries.seen("iron_ore", () -> ATLAS);
        first.discoveries.held("gold_ingot", false, () -> new Discoveries.Witness(null, null));
        first.flush();
        first.close();
        var second = new DiscoveryArchive(root, new StudioPalette());
        assertEquals(first.discoveries.finds(), second.discoveries.finds());
        assertEquals(first.discoveries.clues(), second.discoveries.clues());
        assertTrue(second.discoveries.known().containsAll(List.of("cherry_stairs", "gold_block")));
        assertTrue(second.discoveries.takeNews().isEmpty());
        second.close();
    }

    @Test void anOlderWorldLearnsItsFamiliesFromTheBlocksItKnew(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("olympus-world-id"), UUID.randomUUID().toString());
        var palette = new StudioPalette();
        for (var id : List.of("grass_block", "clay", "cherry_leaves", "mycelium", "gold_ore", "iron_block", "smooth_basalt", "brown_mushroom"))
            palette.observe(id);
        var order = palette.blocks();
        var saved = "{\"version\":1,\"world\":\"" + Files.readString(root.resolve("olympus-world-id")) + "\",\"tiles\":[],\"materials\":[\""
                + String.join("\",\"", order) + "\"]}";
        Files.writeString(root.resolve("olympus-surface.json"), saved);

        var surface = new LiveSurface(root);
        var d = surface.discoveries();
        for (var id : List.of("clay", "cherry", "mushroom", "iron")) assertTrue(d.knows(id), id);
        for (var id : List.of("gold", "basalt", "quartz", "nether")) assertFalse(d.knows(id), id);
        assertTrue(d.known().containsAll(List.of("smooth_basalt", "cherry_trapdoor", "brick_wall")));
        assertTrue(d.takeNews().isEmpty());
        // Old numbers keep their meaning. Everything new is behind them.
        assertEquals(order, surface.palette().blocks().subList(0, order.size()));
        surface.snapshot(0, true);
        var again = new LiveSurface(root);
        assertEquals(surface.palette().blocks(), again.palette().blocks());
        assertEquals(d.finds(), again.discoveries().finds());
        assertEquals("earlier", again.discoveries().finds().stream().filter(f -> f.family().equals("clay")).findFirst().orElseThrow().how());
        again.snapshot(0, true);
    }

    @Test void aFinishedBlockStaysOneBlockAfterARestart(@TempDir Path root) {
        var surface = new LiveSurface(root);
        surface.discoveries().seen("lantern", () -> ATLAS);
        surface.snapshot(0, true);
        var again = new LiveSurface(root);
        assertTrue(again.discoveries().known().contains("lantern"));
        assertFalse(again.discoveries().knows("iron"));
        assertEquals("iron", again.discoveries().view().progress().getFirst().id());
        again.snapshot(0, true);
    }

    @Test void aDamagedForeignOrNewerRecordIsLeftAlone(@TempDir Path root) throws IOException {
        var archive = new DiscoveryArchive(root, new StudioPalette());
        archive.discoveries.seen("cherry_leaves", () -> ATLAS);
        archive.close();
        var file = root.resolve("olympus-discoveries.json");
        var good = Files.readString(file);
        for (var bad : List.of("", "{", good.replace("\"version\":1", "\"version\":2"), good.replace("cherry\"", "unheard\""),
                good.replace("\"seen\"", "\"guessed\""), good.replace("Atlas", "Atlas\\n§c"), good.replace("\"x\":10", "\"x\":99000000"),
                good.replaceFirst("\"world\":\"[0-9a-f-]+\"", "\"world\":\"" + UUID.randomUUID() + "\""))) {
            assertNotEquals(good, bad);
            Files.writeString(file, bad);
            var other = new DiscoveryArchive(root, new StudioPalette());
            assertFalse(other.discoveries.knows("cherry"), bad);
            other.discoveries.seen("clay", () -> ATLAS);
            assertTrue(other.discoveries.knows("clay"));
            other.flush();
            other.close();
            assertEquals(bad, Files.readString(file));
        }
    }

    @Test void theNewsIsShortRareAndTrue() {
        var news = new DiscoveryNews();
        var d = fresh();
        assertNull(news.feed(0));
        d.seen("oak_log", () -> ATLAS);
        news.add(d.takeNews(), 100);
        assertNull(news.feed(101));
        var line = news.feed(300);
        assertEquals("Atlas", line.by());
        assertEquals("Discovered oak log. Future designs can use oak (20 blocks), which still have to be gathered.", line.text());
        assertNull(news.chat(300)); // Not worth a chat line.
        d.held("gold_ingot", false, () -> ATLAS);
        d.held("raw_iron", false, () -> new Discoveries.Witness("Hermes", null));
        news.add(d.takeNews(), 400);
        assertEquals("Learned new building materials: gold, iron. They still have to be gathered.", news.chat(401).text());
        d.stands("minecraft:the_nether", () -> ATLAS);
        news.add(d.takeNews(), 420);
        assertNull(news.chat(500));
        assertTrue(news.chat(1601).text().startsWith("Entered the Nether. Future designs can use Nether ground and glowstone (10 blocks)"));
        assertTrue(news.feed(2000).text().length() <= 200);
        assertNull(news.feed(2001));
    }

    @Test void theOlderWallListGrowsByStoneAndTimberOnly() {
        var palette = new StudioPalette();
        var before = palette.blocks();
        var d = new Discoveries(palette, () -> 0);
        d.restore(null, List.of());
        d.held("iron_ingot", false, () -> ATLAS);
        d.held("white_dye", false, () -> ATLAS);
        d.seen("copper_ore", () -> ATLAS);
        assertEquals(before, palette.blocks());
        assertTrue(d.known().containsAll(List.of("iron_block", "waxed_copper_block", "white_concrete")));
        d.held("quartz", false, () -> ATLAS);
        d.seen("clay", () -> ATLAS);
        assertTrue(palette.blocks().containsAll(List.of("quartz_bricks", "smooth_quartz", "bricks", "brick_stairs", "terracotta")));
        assertFalse(palette.blocks().contains("red_terracotta"));
        assertEquals(before, palette.blocks().subList(0, before.size()));
    }

    @Test void theOlderStudioListsStayInsideTheSharedTable() {
        var d = fresh();
        BlockFamilies.rows().keySet().forEach(id -> d.seen(id, () -> ATLAS));
        BlockFamilies.rows().values().forEach(row -> d.held(row.item(), false, () -> ATLAS));
        var palette = new StudioPalette();
        BlockFamilies.rows().keySet().forEach(palette::observe);
        for (var id : palette.choices().panels()) assertNotNull(BlockFamilies.row(id), id);
        for (var id : palette.choices().tiles()) assertNotNull(BlockFamilies.row(id), id);
        assertEquals(BlockFamilies.rows().size(), d.known().size());
        assertTrue(palette.size() < 4096);
    }
}
