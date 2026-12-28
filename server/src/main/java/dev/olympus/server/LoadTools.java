package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import java.util.Map;

/** Before a load is dug or felled: is what is left of the tool enough for it? A new one from the pack costs a moment at the bench, a broken one the rest of the load. */
final class LoadTools {
    private LoadTools() {}

    /** The tool that a material is dug or felled with, or null for what comes out by hand as well. */
    static String kind(String item) {
        if (item.endsWith("_log")) return "axe";
        if (item.equals("dirt") || FieldMaterials.BANK.contains(item)) return "shovel";
        return item.equals("cobblestone") || item.equals("cobbled_deepslate") || FieldMaterials.ROCK.contains(item)
                || FieldMaterials.CLAYS.contains(item) ? "pickaxe" : null;
    }

    /**
     * What to make first out of {@code held}: the stone tool, the sticks for it, or null when the old ones last for
     * {@code uses} more blocks or the pack has nothing to make one of.
     */
    static String due(String kind, int left, int uses, Map<String, Integer> held) {
        if (kind == null || left >= uses || held.getOrDefault("cobblestone", 0) < (kind.equals("shovel") ? 1 : 3)) return null;
        if (held.getOrDefault("stick", 0) >= 2) return "stone_" + kind;
        return held.entrySet().stream().anyMatch(e -> HouseEnvelope.family(e.getKey(), "_planks") && e.getValue() >= 2) ? "sticks" : null;
    }

    /** Whether an axe out of this pack, made where the resident stands, saves time on so many logs. */
    static boolean axe(EntityPlayerMPFake p, int logs) {
        var held = SchematicSupply.held(p);
        // A full look for a bench only when it can matter.
        if (FieldTools.level(p, "axe") >= 1 || ToolWood.boards(held, true) > 0 || !ToolWood.axePays(logs, held, true, false)) return false;
        boolean bench = Workshop.visible(p, net.minecraft.world.level.block.Blocks.CRAFTING_TABLE) != null;
        return ToolWood.boards(held, bench) == 0 && ToolWood.axePays(logs, held, bench, false);
    }

    static Skill renew(Tasks tasks, EntityPlayerMPFake p, String item, int uses) {
        String kind = kind(item);
        if (kind == null) return null;
        int left = 0;
        for (var tool : p.getInventory().getNonEquipmentItems())
            if (FieldTools.usable(tool) && FieldTools.id(tool).endsWith("_" + kind)) left += FieldKit.usesLeft(tool);
        var held = SchematicSupply.held(p);
        // What is left of an axe of wood does not count when one of stone pays on this load alone.
        if (kind.equals("axe") && FieldTools.level(p, kind) == 1 && ToolWood.stoneAxe(uses, held, Workshop.visible(p, net.minecraft.world.level.block.Blocks.CRAFTING_TABLE) != null)) left = 0;
        String recipe = due(kind, left, uses, held);
        return recipe == null ? null : recipe.equals("sticks") ? tasks.craft(recipe, 1) : Workshop.craft(tasks, p, p.getDirection(), recipe, 1);
    }
}
