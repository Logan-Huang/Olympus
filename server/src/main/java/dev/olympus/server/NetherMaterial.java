package dev.olympus.server;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What a crew brings home from the Nether as a raw material: the block to look for, what it drops, the tool that makes it drop
 * and how many a block gives. Everything else of the Nether is crafted or smelted from these at home.
 */
enum NetherMaterial {
    QUARTZ("quartz", Blocks.NETHER_QUARTZ_ORE, Items.QUARTZ, Tool.PICK, 1),
    // Two to six nuggets an ore, four on average. Nine make an ingot, and nine ingots a block.
    GOLD("gold_nugget", Blocks.NETHER_GOLD_ORE, Items.GOLD_NUGGET, Tool.PICK, 4),
    // The ground itself, burnt to nether brick.
    NETHERRACK("netherrack", Blocks.NETHERRACK, Items.NETHERRACK, Tool.PICK, 1),
    BLACKSTONE("blackstone", Blocks.BLACKSTONE, Items.BLACKSTONE, Tool.PICK, 1),
    BASALT("basalt", Blocks.BASALT, Items.BASALT, Tool.PICK, 1),
    MAGMA("magma_block", Blocks.MAGMA_BLOCK, Items.MAGMA_BLOCK, Tool.PICK, 1),
    SOUL_SAND("soul_sand", Blocks.SOUL_SAND, Items.SOUL_SAND, Tool.SHOVEL, 1),
    SOUL_SOIL("soul_soil", Blocks.SOUL_SOIL, Items.SOUL_SOIL, Tool.SHOVEL, 1),
    // Two to four dust a block, and four dust make one again.
    GLOWSTONE("glowstone_dust", Blocks.GLOWSTONE, Items.GLOWSTONE_DUST, Tool.HAND, 3),
    SHROOMLIGHT("shroomlight", Blocks.SHROOMLIGHT, Items.SHROOMLIGHT, Tool.HAND, 1),
    STEM("crimson_stem", Blocks.CRIMSON_STEM, Items.CRIMSON_STEM, Tool.AXE, 1),
    WARPED_STEM("warped_stem", Blocks.WARPED_STEM, Items.WARPED_STEM, Tool.AXE, 1),
    CRIMSON_WART("nether_wart_block", Blocks.NETHER_WART_BLOCK, Items.NETHER_WART_BLOCK, Tool.HAND, 1),
    WARPED_WART("warped_wart_block", Blocks.WARPED_WART_BLOCK, Items.WARPED_WART_BLOCK, Tool.HAND, 1),
    FUNGUS("crimson_fungus", Blocks.CRIMSON_FUNGUS, Items.CRIMSON_FUNGUS, Tool.HAND, 1),
    WARPED_FUNGUS("warped_fungus", Blocks.WARPED_FUNGUS, Items.WARPED_FUNGUS, Tool.HAND, 1),
    // Grows on soul sand beside the stairs of a fortress. Red nether brick needs it.
    WART("nether_wart", Blocks.NETHER_WART, Items.NETHER_WART, Tool.HAND, 3);

    /** PICK is required for any drop. AXE and SHOVEL only make the work faster. */
    enum Tool { HAND, PICK, AXE, SHOVEL }

    private static final Set<String> IDS = Arrays.stream(values()).map(m -> m.id).collect(Collectors.toUnmodifiableSet());

    final String id;
    final Block block;
    final Item drop;
    final Tool tool;
    /** Average items a block gives without an enchantment. */
    final int yield;
    final boolean needsPick;

    NetherMaterial(String id, Block block, Item drop, Tool tool, int yield) {
        this.id = id;
        this.block = block;
        this.drop = drop;
        this.tool = tool;
        this.yield = yield;
        needsPick = tool == Tool.PICK;
        HaulPlan.pace(id); // every source has a price, or no trip can be planned for it
    }

    /** The fewest items a block gives. */
    int least() { return this == GOLD || this == GLOWSTONE || this == WART ? 2 : 1; }

    static NetherMaterial source(String item) {
        for (var material : values()) if (material.id.equals(item)) return material;
        return null;
    }

    static Set<String> ids() { return IDS; }

    /** The material this block gives, or null. An unripe wart gives one back and is left to grow. */
    static NetherMaterial of(BlockState state) {
        for (var material : values()) if (state.is(material.block))
            return material == WART && state.getValue(NetherWartBlock.AGE) < NetherWartBlock.MAX_AGE ? null : material;
        return null;
    }

    /** Makes up whole hillsides, so any face in reach will do and nobody walks far for one block of it. */
    boolean ground() {
        return this == NETHERRACK || this == BLACKSTONE || this == BASALT || this == SOUL_SAND || this == SOUL_SOIL;
    }
}
