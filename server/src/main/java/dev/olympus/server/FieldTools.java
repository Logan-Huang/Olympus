package dev.olympus.server;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.List;

/** Use ordinary gear, including previously worn items. Preserve the last point of durability. */
final class FieldTools {
    private FieldTools() {}

    private static final List<String> TIERS = List.of("wooden", "stone", "copper", "iron", "diamond", "netherite");
    static int tier(String id) {
        return tool(id.substring(id.indexOf('_') + 1)) ? rank(id) : 0;
    }

    /** The same for any tool, such as a shovel. */
    static int rank(String id) {
        int split = id.indexOf('_');
        return split < 1 ? 0 : 1 + TIERS.indexOf(id.substring(0, split));
    }

    private static boolean tool(String kind) { return kind.equals("pickaxe") || kind.equals("axe"); }

    /**
     * Wear, enchantments and the anvil's repair cost are the only changes allowed. Gear a worker enchanted
     * (ADR 0030) is used like plain gear; renamed, dyed or otherwise customized items are still left alone.
     */
    static boolean ordinary(ItemStack stack) {
        return stack.getComponentsPatch().forget(type -> type == DataComponents.DAMAGE || type == DataComponents.ENCHANTMENTS
                || type == DataComponents.REPAIR_COST).isEmpty();
    }

    static String id(ItemStack stack) {
        if (stack.isEmpty() || !ordinary(stack)) return "";
        var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key.getNamespace().equals("minecraft") ? key.getPath() : "";
    }

    static int best(EntityPlayerMPFake p, String kind) {
        int slot = -1, score = 0;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!usable(stack)) continue;
            String item = id(stack);
            if (!item.endsWith("_" + kind) || rank(item) == 0) continue;
            // An enchanted tool beats a plain one of the same tier.
            int value = rank(item) * 10000 + (stack.isEnchanted() ? 5000 : 0) + stack.getMaxDamage() - stack.getDamageValue();
            if (value > score) {
                slot = i;
                score = value;
            }
        }
        return slot;
    }

    static int level(EntityPlayerMPFake p, String kind) {
        int slot = best(p, kind);
        return slot < 0 ? 0 : tier(id(p.getInventory().getItem(slot)));
    }

    static boolean redundant(EntityPlayerMPFake p, String recipe) {
        // Four cuts can finish an escape but cannot start another vein.
        // A miner with a paid replacement recipe need not make a round
        // trip for iron. Check the whole pack, including the hotbar.
        if (recipe.equals("diamond_pickaxe") || recipe.equals("iron_pickaxe")) {
            for (var tool : p.getInventory().getNonEquipmentItems()) {
                if (tool.getMaxDamage() - tool.getDamageValue() <= MiningReserve.LAST_GEM_CUTS) continue;
                if ((tool.is(Items.DIAMOND_PICKAXE) || tool.is(Items.NETHERITE_PICKAXE)
                        || tool.is(Items.IRON_PICKAXE) && recipe.equals("iron_pickaxe")) && ordinary(tool)) return true;
            }
            return false;
        }
        int rank = tier(recipe);
        return rank > 0 && level(p, recipe.substring(recipe.indexOf('_') + 1)) >= rank;
    }

    /** Never discard gear. Only ordinary tools with a usable replacement qualify for shared storage. */
    static int spare(EntityPlayerMPFake p) {
        for (String kind : List.of("pickaxe", "axe")) {
            int keep = best(p, kind);
            if (keep < 0) continue;
            for (int i = 0; i < 36; i++) {
                var id = id(p.getInventory().getItem(i));
                if (i != keep && tier(id) > 0 && id.endsWith("_" + kind) && !p.getInventory().getItem(i).isEnchanted()) return i;
            }
        }
        return -1;
    }

    static boolean usable(ItemStack stack) {
        var weapon = stack.get(DataComponents.WEAPON);
        int cost = weapon == null ? 1 : Math.max(1, weapon.itemDamagePerAttack());
        return stack.isDamageableItem() && stack.getMaxDamage() - stack.getDamageValue() > cost && ordinary(stack);
    }
}
