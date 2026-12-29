package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WildSourceTest {
    @Test void onlyDryNaturalFloweringLeavesAreEligible() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var leaves = Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState();
        assertTrue(StudioHarvest.wild(leaves, "flowering_azalea"));
        assertFalse(StudioHarvest.wild(leaves.setValue(BlockStateProperties.PERSISTENT, true), "flowering_azalea"));
        assertFalse(StudioHarvest.wild(leaves.setValue(BlockStateProperties.WATERLOGGED, true), "flowering_azalea"));
        assertFalse(StudioHarvest.wild(Blocks.AZALEA_LEAVES.defaultBlockState(), "flowering_azalea"));
        assertTrue(StudioHarvest.wild(Blocks.FLOWERING_AZALEA.defaultBlockState(), "flowering_azalea"));
    }

    @Test void floweringLeavesAreAChanceWithAnEmptyHandAndShearsGiveOnlyLeaves() {
        var shrub = WildSource.of("flowering_azalea");
        assertTrue(shrub.on("flowering_azalea"));
        assertTrue(shrub.on("flowering_azalea_leaves"));
        assertFalse(shrub.on("azalea_leaves"));
        assertFalse(shrub.on("azalea"));
        assertFalse(shrub.chance());
        var foliage = WildSource.at("flowering_azalea_leaves");
        assertTrue(foliage.stream().anyMatch(s -> s.item().equals(shrub.item()) && s.tool() == WildSource.Tool.HAND && s.chance()));
        assertTrue(foliage.stream().anyMatch(s -> s.item().equals("flowering_azalea_leaves")
                && s.tool() == WildSource.Tool.SHEARS && !s.chance()));
        assertFalse(MaterialGates.near(java.util.Collections.nCopies(3, "flowering_azalea_leaves")).contains(shrub.item()));
    }

    @Test void everySourceNamesWhatDropsWhereItStandsAndTheTool() {
        for (var item : WildSource.items()) {
            var source = WildSource.of(item);
            assertEquals(item, source.item());
            assertTrue(source.animal() == source.blocks().isEmpty(), item);
            for (var block : source.blocks()) assertTrue(WildSource.at(block).contains(source), item);
            assertTrue(source.load() >= 1 && source.load() <= 256, item);
        }
        assertEquals(WildSource.Tool.SILK, WildSource.of("grass_block").tool());
        assertEquals(WildSource.Tool.SHOVEL, WildSource.of("snowball").tool());
        assertTrue(WildSource.of("snowball").on("snow"));
        // One crown gives its leaves to shears and a sapling now and then to a bare hand.
        assertEquals(2, WildSource.at("oak_leaves").size());
        assertTrue(WildSource.of("oak_sapling").chance());
        assertNull(WildSource.of("oak_log"));
        assertTrue(WildSource.at("black_wool").isEmpty(), "wool in a wall is nobody's sheep");
    }

    @Test void rawListKeepsEveryOldSourceAndTheMine() {
        var sources = FieldMaterials.sources("oak_log");
        for (var item : new String[] {"oak_log", "sand", "gravel", "clay_ball", "granite", "iron_ingot", "gold_ingot", "coal", "lapis_lazuli",
                "redstone", "bamboo", "mud", "snowball", "cactus", "cocoa_beans", "pink_petals", "white_wool", "leather", "grass_block",
                "cherry_leaves", "short_grass", "brown_wool"}) assertTrue(sources.contains(item), item);
    }

    @Test void furnaceListHasOneInputForEachPlainSmelt() {
        assertEquals("stone", FieldMaterials.input("smooth_stone"));
        assertEquals("cactus", FieldMaterials.input("green_dye"));
        assertEquals("netherrack", FieldMaterials.input("nether_brick"));
        assertTrue(FieldMaterials.furnace().containsAll(FieldMaterials.FIRED.keySet()));
        // A load is known by what lies in the furnace, so no raw piece may have two outcomes.
        assertEquals(FieldMaterials.FIRED.size(), FieldMaterials.FIRED.values().stream().distinct().count());
        for (var output : FieldMaterials.FIRED.keySet()) {
            assertEquals(output, SmeltPlan.smelted(FieldMaterials.input(output)));
            assertTrue(SmeltPlan.loads(output) && SmeltPlan.RECIPES.contains(output), output);
        }
    }

    @Test void kilnsServeBricksAndColours() {
        assertEquals(24, SmeltPlan.product("brick_stairs").pieces(4));
        assertEquals("brick", SmeltPlan.product("bricks").id());
        assertEquals("terracotta", SmeltPlan.product("blue_terracotta").id());
        assertNull(SmeltPlan.product("orange_terracotta"), "badlands");
        assertEquals("terracotta", SmeltPlan.product("terracotta").id());
        assertEquals(8, SmeltPlan.product("red_stained_glass").pieces(3));
        assertEquals("deepslate", SmeltPlan.product("deepslate").id());
        assertEquals("smooth_sandstone", SmeltPlan.product("smooth_sandstone_stairs").id());
        assertEquals(6, SmeltPlan.product("smooth_sandstone_stairs").pieces(4));
        assertNull(SmeltPlan.product("oak_stairs"));
        assertNull(SmeltPlan.product("granite_stairs"));
    }
}
