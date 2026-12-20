package dev.olympus.server;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.List;

/** Use ordinary gear, including previously worn items. Preserve the last point of durability. */
final class FieldTools {
    private FieldTools() {}

    private static final List<String> TIERS = List.of("wooden", "stone", "copper", "iron", "diamond", "netherite");
    static int tier(String id) {
        int split = id.indexOf('_');
        if (split < 1 || !tool(id.substring(split + 1))) return 0;
        return 1 + TIERS.indexOf(id.substring(0, split));
    }

    private static boolean tool(String kind) { return kind.equals("pickaxe") || kind.equals("axe"); }

    static String id(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getComponentsPatch().isEmpty()
                || stack.isDamaged() && stack.getComponentsPatch().size() == 1)) return "";
        var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key.getNamespace().equals("minecraft") ? key.getPath() : "";
    }

    static int best(EntityPlayerMPFake p, String kind) {
        int slot = -1, score = 0;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!usable(stack)) continue;
            String item = id(stack);
            if (!item.endsWith("_" + kind) || tier(item) == 0) continue;
            int value = tier(item) * 10000 + stack.getMaxDamage() - stack.getDamageValue();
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
                if (i != keep && tier(id) > 0 && id.endsWith("_" + kind)) return i;
            }
        }
        return -1;
    }

    static boolean usable(ItemStack stack) {
        var weapon = stack.get(DataComponents.WEAPON);
        int cost = weapon == null ? 1 : Math.max(1, weapon.itemDamagePerAttack());
        return stack.isDamageableItem() && stack.getMaxDamage() - stack.getDamageValue() > cost
                && (stack.getComponentsPatch().isEmpty()
                || stack.isDamaged() && stack.getComponentsPatch().size() == 1);
    }
}
