package dev.olympus.server;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Exact visible Nether blocks a schematic survey may harvest, paired with their ordinary drops. */
enum NetherMaterial {
    QUARTZ("quartz", Blocks.NETHER_QUARTZ_ORE, Items.QUARTZ, true),
    BLACKSTONE("blackstone", Blocks.BLACKSTONE, Items.BLACKSTONE, true),
    STEM("crimson_stem", Blocks.CRIMSON_STEM, Items.CRIMSON_STEM, false),
    FUNGUS("crimson_fungus", Blocks.CRIMSON_FUNGUS, Items.CRIMSON_FUNGUS, false);

    final String id;
    final Block block;
    final Item drop;
    final boolean needsPick;

    NetherMaterial(String id, Block block, Item drop, boolean needsPick) {
        this.id = id;
        this.block = block;
        this.drop = drop;
        this.needsPick = needsPick;
    }

    static NetherMaterial source(String item) {
        for (var material : values()) if (material.id.equals(item)) return material;
        return null;
    }
}
