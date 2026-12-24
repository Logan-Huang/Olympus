package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Exact Overworld inputs. A worker must see the species and carry a tool that drops the requested item. */
final class StudioHarvest {
    private StudioHarvest() {}

    static boolean supports(String item) { return WildSource.of(item) != null; }

    static boolean sheared(String item) {
        var source = WildSource.of(item);
        return source != null && source.tool() == WildSource.Tool.SHEARS;
    }

    /** The block as it stands gives this item and nobody planted it as a hedge. Cane has rules of its own. */
    static boolean wild(BlockState state, String item) {
        var source = WildSource.of(item);
        return source != null && source.on(id(state)) && !item.equals("sugar_cane") && ripe(state)
                && state.getFluidState().isEmpty() && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(false);
    }

    /** Cocoa has to be brown and a bee nest dripping with honey. */
    private static boolean ripe(BlockState state) {
        return state.getOptionalValue(BlockStateProperties.AGE_2).orElse(2) == 2
                && state.getOptionalValue(BlockStateProperties.LEVEL_HONEY).orElse(5) == 5;
    }

    static String id(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id.getNamespace().equals("minecraft") ? id.getPath() : "";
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

    /** Any but a silken one, which would lift the snow as it is. */
    private static int shovel(EntityPlayerMPFake p) {
        int best = -1;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!stack.is(ItemTags.SHOVELS) || !FieldTools.usable(stack) || i == silk(p)
                    || best >= 0 && stack.getMaxDamage() <= p.getInventory().getItem(best).getMaxDamage()) continue;
            best = i;
        }
        return best;
    }

    /** The tool that this item takes, or any free hand. Below zero without one. */
    static int slot(EntityPlayerMPFake p, String item) {
        return switch (WildSource.of(item).tool()) {
            case SILK -> silk(p);
            case SHEARS -> shears(p);
            case SHOVEL -> shovel(p);
            case PICK -> FieldTools.best(p, "pickaxe");
            case HAND -> p.getInventory().getFreeSlot();
        };
    }
}
