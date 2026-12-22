package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Set;

/** Exact Overworld inputs. A worker must see the species and carry a tool that drops the requested item. */
final class StudioHarvest {
    private StudioHarvest() {}

    static final Set<String> SOURCES = Set.of(
            "grass_block", "moss_block", "azalea", "flowering_azalea", "sugar_cane",
            "oak_leaves", "spruce_leaves", "birch_leaves", "dark_oak_leaves", "acacia_leaves",
            "jungle_leaves", "mangrove_leaves", "cherry_leaves", "pale_oak_leaves",
            "azalea_leaves", "flowering_azalea_leaves", "short_grass", "fern",
            "dandelion", "poppy", "cornflower", "oxeye_daisy", "azure_bluet", "blue_orchid",
            "allium", "red_tulip", "white_tulip", "orange_tulip", "pink_tulip", "lily_of_the_valley",
            "white_wool", "leather");

    static boolean supports(String item) { return SOURCES.contains(item); }

    static boolean sheared(String item) {
        return item.endsWith("_leaves") || item.equals("short_grass") || item.equals("fern") || item.equals("white_wool");
    }

    static boolean wild(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id.getNamespace().equals("minecraft") && supports(id.getPath())
                && !id.getPath().equals("white_wool") && !id.getPath().equals("sugar_cane")
                && state.getFluidState().isEmpty()
                && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(false);
    }

    static int silk(EntityPlayerMPFake p) {
        int other = -1;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!stack.isEnchanted() || !FieldTools.usable(stack)
                    || stack.getEnchantments().keySet().stream().noneMatch(k -> k.is(Enchantments.SILK_TOUCH))) continue;
            if (stack.is(ItemTags.SHOVELS)) return i;
            if (stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.AXES) || stack.is(ItemTags.HOES)) other = i;
        }
        return other;
    }

    static int shears(EntityPlayerMPFake p) {
        for (int i = 0; i < 36; i++) {
            var tool = p.getInventory().getItem(i);
            if (tool.is(Items.SHEARS) && FieldTools.usable(tool)) return i;
        }
        return -1;
    }

    static int slot(EntityPlayerMPFake p, String item) {
        if (item.equals("grass_block")) return silk(p);
        if (sheared(item)) return shears(p);
        return p.getInventory().getFreeSlot();
    }
}
