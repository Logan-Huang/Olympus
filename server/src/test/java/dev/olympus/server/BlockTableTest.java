package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class BlockTableTest {
    @Test void theCheckedInTableMatchesTheVanillaRegistry() throws Exception {
        assertEquals(Files.readString(Path.of("..", "controller", "src", "blocks.json")).replace("\r", ""), BlockTableWriter.table(),
                "Run ./gradlew :server:writeBlockTable");
    }

    @Test void everyFamilyHasBlocksAndEveryBlockAFamily() {
        for (var family : BlockFamilies.all()) assertFalse(BlockFamilies.blocks(family.id()).isEmpty(), family.id());
        BlockFamilies.rows().forEach((id, row) -> assertNotNull(BlockFamilies.family(row.family()), id));
        assertEquals("spruce", BlockFamilies.of("stripped_spruce_log"));
        assertEquals("cherry", BlockFamilies.of("cherry_leaves"));
        assertEquals("quartz", BlockFamilies.of("quartz_bricks"));
        assertEquals("iron", BlockFamilies.of("lantern"));
        assertEquals("copper", BlockFamilies.of("copper_lantern"));
        assertEquals("purpur", BlockFamilies.of("end_rod"));
        assertEquals("prismarine", BlockFamilies.of("sea_lantern"));
        assertEquals("mushroom", BlockFamilies.of("mycelium"));
        assertEquals("mushroom", BlockFamilies.of("mushroom_stem"));
        assertEquals("clay", BlockFamilies.of("brick_stairs"));
        assertEquals("stone", BlockFamilies.of("stone_brick_wall"));
        assertEquals("wool", BlockFamilies.of("red_bed"));
        assertEquals("wool", BlockFamilies.ofItem("red_bed"));
        assertEquals("farm", BlockFamilies.ofItem("wheat_seeds"));
    }

    @Test void aDesignChoosesOnlyWhatAClickDecides() {
        var stairs = BlockFamilies.row("spruce_stairs");
        assertEquals("stairs", stairs.shape());
        assertEquals(List.of("north", "south", "west", "east"), stairs.props().get("facing"));
        assertEquals(List.of("bottom", "top"), stairs.props().get("half"));
        assertEquals(2, stairs.props().size());
        assertEquals(java.util.Set.of("facing", "hinge", "open"), BlockFamilies.row("oak_door").props().keySet());
        assertEquals(java.util.Set.of("facing", "hinge"), BlockFamilies.row("iron_door").props().keySet());
        assertEquals(java.util.Set.of("facing"), BlockFamilies.row("white_bed").props().keySet());
        assertTrue(BlockFamilies.row("cobblestone_wall").props().isEmpty());
        assertTrue(BlockFamilies.row("oak_leaves").props().isEmpty());
        // What no click of a crew can bring about: a lit candle, a barrel upside down, a hopper to the side.
        assertEquals(java.util.Set.of("candles"), BlockFamilies.row("red_candle").props().keySet());
        assertEquals(List.of("north", "east", "south", "west", "up"), BlockFamilies.row("barrel").props().get("facing"));
        assertTrue(BlockFamilies.row("hopper").props().isEmpty());
        assertEquals("poppy", BlockFamilies.row("potted_poppy").item());
        assertEquals("torch", BlockFamilies.row("wall_torch").item());
        assertTrue(BlockFamilies.row("sand").falls());
        assertEquals(15, BlockFamilies.row("lantern").light());
    }

    @Test void nothingRecklessOrUnobtainableIsOffered() {
        for (var id : List.of("bedrock", "tnt", "spawner", "water", "lava", "fire", "barrier", "command_block", "budding_amethyst",
                "infested_stone", "petrified_oak_slab", "netherite_block", "dragon_egg", "end_portal_frame", "air",
                "player_head", "iron_ore", "bell", "straw_bed", "open_eyeblossom"))
            assertNull(BlockFamilies.row(id), id);
        BlockFamilies.rows().keySet().forEach(id -> assertNull(SchematicRules.impossible(id), id));
    }
}
