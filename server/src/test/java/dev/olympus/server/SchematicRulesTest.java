package dev.olympus.server;

import dev.olympus.server.SchematicRules.Match;
import dev.olympus.server.SchematicRules.Policy;
import dev.olympus.server.SchematicRules.Progress;
import dev.olympus.server.SchematicRules.State;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchematicRulesTest {
    private static State s(String text) { return State.parse(text); }

    @Test void strippingRequiresTheSameWoodAndExactResult() {
        for (String id : new String[]{"oak_wood", "spruce_log", "dark_oak_wood", "mangrove_log",
                "bamboo_block", "crimson_stem", "warped_hyphae"})
            assertEquals(id, SchematicRules.unstripped("stripped_" + id));
        for (String id : new String[]{"oak_wood", "stripped_stripped_oak_wood", "stripped_birch_planks", "stripped_unknown_log"})
            assertNull(SchematicRules.unstripped(id));
        var wanted = s("minecraft:stripped_oak_wood[axis=z]");
        for (String actual : new String[]{"oak_wood[axis=z]", "stripped_oak_log[axis=z]",
                "stripped_oak_wood[axis=x]", "stripped_spruce_wood[axis=z]"})
            assertEquals(Match.WRONG, SchematicRules.compare(wanted, s("minecraft:" + actual)));
    }

    @Test void classifiesImpossibleAndDerivedBlocks() {
        for (String id : new String[]{"bedrock", "barrier", "light", "structure_block", "jigsaw", "command_block",
                "spawner", "trial_spawner", "vault", "budding_amethyst", "reinforced_deepslate", "petrified_oak_slab",
                "infested_stone_bricks", "end_portal_frame", "end_portal", "nether_portal", "end_gateway", "moving_piston",
                "frosted_ice"})
            assertNotNull(SchematicRules.impossible(id), id);
        for (String id : new String[]{"stone", "oak_door", "lantern", "water", "redstone_wire", "dragon_head"})
            assertNull(SchematicRules.impossible(id), id);
        assertNotNull(SchematicRules.derived("piston_head"));
        assertNotNull(SchematicRules.derived("bubble_column"));
        assertEquals("kelp", SchematicRules.placedAs("kelp_plant"));
        assertEquals("cauldron", SchematicRules.placedAs("water_cauldron"));
        assertEquals("oak_stairs", SchematicRules.placedAs("oak_stairs"));
    }

    @Test void separatesPlacementClickAndNeighborProperties() {
        assertEquals(Policy.PLACE, SchematicRules.policy("oak_stairs", "facing"));
        assertEquals(Policy.PLACE, SchematicRules.policy("oak_stairs", "half"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("oak_stairs", "shape"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("oak_fence", "north"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("glass_pane", "east"));
        assertEquals(Policy.PLACE, SchematicRules.policy("vine", "north"));
        assertEquals(Policy.CLICK, SchematicRules.policy("oak_door", "open"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("iron_door", "open"));
        assertEquals(Policy.CLICK, SchematicRules.policy("copper_trapdoor", "open"));
        assertEquals(Policy.PLACE, SchematicRules.policy("oak_door", "hinge"));
        assertEquals(Policy.CLICK, SchematicRules.policy("repeater", "delay"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("repeater", "powered"));
        assertEquals(Policy.CLICK, SchematicRules.policy("lever", "powered"));
        assertEquals(Policy.STACK, SchematicRules.policy("oak_slab", "type"));
        assertEquals(Policy.STACK, SchematicRules.policy("candle", "candles"));
        assertEquals(Policy.WATER, SchematicRules.policy("oak_slab", "waterlogged"));
        assertEquals(Policy.GROWTH, SchematicRules.policy("wheat", "age"));
        assertEquals(Policy.CONTENTS, SchematicRules.policy("chiseled_bookshelf", "slot_0_occupied"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("oak_leaves", "distance"));
        assertEquals(Policy.DERIVED, SchematicRules.policy("redstone_lamp", "lit"));
        assertEquals(Policy.PLACE, SchematicRules.policy("oak_log", "axis"));
        assertEquals(Policy.PLACE, SchematicRules.policy("oak_sign", "rotation"));
    }

    @Test void toleratesNeighborDerivedStatesButNotWrongPlacement() {
        var stair = s("minecraft:oak_stairs[facing=east,half=bottom,shape=inner_left,waterlogged=false]");
        assertEquals(Match.EXACT, SchematicRules.compare(stair, stair));
        assertEquals(Match.TOLERATED, SchematicRules.compare(stair,
                s("minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]")));
        assertEquals(Match.WRONG, SchematicRules.compare(stair,
                s("minecraft:oak_stairs[facing=west,half=bottom,shape=inner_left,waterlogged=false]")));
        assertEquals(Match.WRONG, SchematicRules.compare(stair,
                s("minecraft:oak_stairs[facing=east,half=top,shape=inner_left,waterlogged=false]")));
        assertEquals(Match.WRONG, SchematicRules.compare(stair, s("minecraft:spruce_stairs[facing=east,half=bottom,shape=inner_left,waterlogged=false]")));
        var pane = s("minecraft:glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]");
        assertEquals(Match.TOLERATED, SchematicRules.compare(pane, s("minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]")));
        // A dry block where the file was waterlogged is still wrong. The reverse is tolerated.
        assertEquals(Match.WRONG, SchematicRules.compare(s("minecraft:oak_slab[type=bottom,waterlogged=true]"),
                s("minecraft:oak_slab[type=bottom,waterlogged=false]")));
        assertEquals(Match.TOLERATED, SchematicRules.compare(s("minecraft:oak_slab[type=bottom,waterlogged=false]"),
                s("minecraft:oak_slab[type=bottom,waterlogged=true]")));
        // Plant bodies come from the tip item and are verified by block family.
        assertNotEquals(Match.WRONG, SchematicRules.compare(s("minecraft:kelp_plant"), s("minecraft:kelp[age=3]")));
        assertEquals(Match.WRONG, SchematicRules.compare(s("minecraft:oak_door[facing=north,half=lower,hinge=left,open=true,powered=false]"),
                s("minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]")));
    }

    @Test void measuresPartialProgressForStackedAndMultifaceBlocks() {
        assertEquals(Progress.PARTIAL, SchematicRules.progress(s("minecraft:oak_slab[type=double,waterlogged=false]"),
                s("minecraft:oak_slab[type=bottom,waterlogged=false]")));
        assertEquals(Progress.NONE, SchematicRules.progress(s("minecraft:oak_slab[type=top,waterlogged=false]"),
                s("minecraft:oak_slab[type=bottom,waterlogged=false]")));
        assertEquals(Progress.PARTIAL, SchematicRules.progress(s("minecraft:candle[candles=3,lit=false,waterlogged=false]"),
                s("minecraft:candle[candles=1,lit=false,waterlogged=false]")));
        assertEquals(Progress.NONE, SchematicRules.progress(s("minecraft:candle[candles=2,lit=false,waterlogged=false]"),
                s("minecraft:candle[candles=3,lit=false,waterlogged=false]")));
        assertEquals(Progress.PARTIAL, SchematicRules.progress(s("minecraft:vine[east=true,north=true,south=false,up=false,west=false]"),
                s("minecraft:vine[east=false,north=true,south=false,up=false,west=false]")));
        assertEquals(Progress.NONE, SchematicRules.progress(s("minecraft:vine[east=false,north=true,south=false,up=false,west=false]"),
                s("minecraft:vine[east=true,north=false,south=false,up=false,west=false]")));
        // Clickable properties do not block a placement; they are cycled afterwards.
        assertEquals(Progress.COMPLETE, SchematicRules.progress(s("minecraft:repeater[delay=3,facing=north,locked=false,powered=false]"),
                s("minecraft:repeater[delay=1,facing=north,locked=false,powered=false]")));
        assertEquals(Progress.NONE, SchematicRules.progress(s("minecraft:repeater[delay=1,facing=north,locked=false,powered=false]"),
                s("minecraft:repeater[delay=1,facing=south,locked=false,powered=false]")));
        assertEquals(Progress.NONE, SchematicRules.progress(s("minecraft:grass_block[snowy=false]"), s("minecraft:dirt")));
    }

    @Test void countsClicksAndUnits() {
        assertEquals(2, SchematicRules.clicks("repeater", "delay", "1", "3"));
        assertEquals(3, SchematicRules.clicks("repeater", "delay", "2", "1"));
        assertEquals(24, SchematicRules.clicks("note_block", "note", "1", "0"));
        assertEquals(1, SchematicRules.clicks("oak_door", "open", "false", "true"));
        assertEquals(0, SchematicRules.clicks("lever", "powered", "true", "true"));
        assertEquals(2, SchematicRules.units(s("minecraft:oak_slab[type=double,waterlogged=false]")));
        assertEquals(1, SchematicRules.units(s("minecraft:oak_slab[type=top,waterlogged=false]")));
        assertEquals(4, SchematicRules.units(s("minecraft:sea_pickle[pickles=4,waterlogged=true]")));
        assertEquals(7, SchematicRules.units(s("minecraft:snow[layers=7]")));
        assertEquals(1, SchematicRules.units(s("minecraft:stone")));
    }
}
