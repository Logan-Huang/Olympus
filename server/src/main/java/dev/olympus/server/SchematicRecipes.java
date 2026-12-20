package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Snapshot of the server's own vanilla recipe data. Captured once on the server thread per preview. */
final class SchematicRecipes {
    private SchematicRecipes() {}

    private static volatile List<Recipe> cached;

    static List<Recipe> capture(MinecraftServer server) {
        var known = cached;
        if (known != null) return known;
        var out = new ArrayList<Recipe>();
        for (var holder : server.getRecipeManager().getRecipes()) {
            try {
                var recipe = convert(holder.id().identifier().toString(), holder.value());
                if (recipe != null) out.add(recipe);
            } catch (RuntimeException special) {
                // Dynamic or component recipes do not reduce to plain item inputs.
            }
        }
        cached = List.copyOf(out);
        return cached;
    }

    private static String id(Item item) {
        var key = BuiltInRegistries.ITEM.getKey(item);
        return key.getNamespace().equals("minecraft") ? key.getPath() : null;
    }

    // Ingredient.items() is the only plain listing of a tag-backed ingredient in this version.
    @SuppressWarnings("deprecation")
    private static List<String> options(Ingredient ingredient) {
        return ingredient.items().map(Holder::value).map(SchematicRecipes::id).filter(java.util.Objects::nonNull)
                .limit(64).toList();
    }

    @SuppressWarnings("deprecation")
    private static ItemStack first(Ingredient ingredient) {
        return ingredient.items().findFirst().map(h -> new ItemStack(h.value())).orElse(ItemStack.EMPTY);
    }

    private static Recipe convert(String name, Object value) {
        switch (value) {
            case ShapedRecipe shaped -> {
                var slots = new ArrayList<List<String>>();
                var stacks = new ArrayList<ItemStack>();
                for (Optional<Ingredient> cell : shaped.getIngredients()) {
                    slots.add(cell.map(SchematicRecipes::options).orElse(List.of()));
                    stacks.add(cell.map(SchematicRecipes::first).orElse(ItemStack.EMPTY));
                }
                var result = shaped.assemble(CraftingInput.of(shaped.getWidth(), shaped.getHeight(), stacks));
                return plain(name, Kind.CRAFT, result, shaped.getWidth(), shaped.getHeight(), slots);
            }
            case ShapelessRecipe shapeless -> {
                var slots = new ArrayList<List<String>>();
                var stacks = new ArrayList<ItemStack>();
                for (var ingredient : shapeless.placementInfo().ingredients()) {
                    slots.add(options(ingredient));
                    stacks.add(first(ingredient));
                }
                int side = stacks.size() <= 4 ? 2 : 3;
                while (stacks.size() < side * side) stacks.add(ItemStack.EMPTY);
                var result = shapeless.assemble(CraftingInput.of(side, side, stacks));
                return plain(name, Kind.CRAFT, result, 0, 0, slots);
            }
            case SingleItemRecipe single when single instanceof StonecutterRecipe || single instanceof SmeltingRecipe -> {
                var input = single.input();
                var result = single.assemble(new SingleRecipeInput(first(input)));
                return plain(name, single instanceof StonecutterRecipe ? Kind.STONECUT : Kind.SMELT, result, 0, 0,
                        List.of(options(input)));
            }
            default -> { return null; }
        }
    }

    private static Recipe plain(String name, Kind kind, ItemStack result, int w, int h, List<List<String>> slots) {
        if (result.isEmpty() || !result.getComponentsPatch().isEmpty()) return null;
        String output = id(result.getItem());
        if (output == null || slots.stream().anyMatch(s -> !s.isEmpty() && s.stream().anyMatch(o -> o == null))) return null;
        return new Recipe(name, kind, output, result.getCount(), w, h, slots);
    }

}
