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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Snapshot of the server's own vanilla recipe data. Captured once on the server thread per preview. */
final class SchematicRecipes {
    private SchematicRecipes() {}

    private static volatile List<Recipe> cached;
    private static volatile Map<String, List<Recipe>> crafting = Map.of(), cutting = Map.of();

    /** Called for many placement candidates each tick. Only examine variants of this particular output. */
    static Recipe stocked(String item, Map<String, Integer> held) {
        for (var recipe : crafting.getOrDefault(item, List.of()))
            if (SchematicMaterials.allocate(recipe, held).affordable() > 0) return recipe;
        return null;
    }

    static List<Recipe> crafts(String item) { return crafting.getOrDefault(item, List.of()); }

    /** The stonecutter's recipe for this item that the most held blocks go into, or null. */
    static Recipe cut(String item, Map<String, Integer> held) {
        Recipe best = null;
        int most = 0;
        for (var recipe : cutting.getOrDefault(item, List.of())) {
            int have = SchematicMaterials.allocate(recipe, held).affordable();
            if (have > most) { most = have; best = recipe; }
        }
        return best;
    }

    /** Whether this pack pays for one piece in any way the crew works: at a bench, at a stonecutter, or with water or a tool in the open. */
    static boolean payable(String item, Map<String, Integer> held, List<Recipe> recipes) {
        return stocked(item, held) != null || cut(item, held) != null || recipes.stream().anyMatch(recipe -> recipe.kind() == Kind.WORLD
                && recipe.output().equals(item) && SchematicMaterials.allocate(recipe, held).affordable() > 0);
    }

    private static Map<String, List<Recipe>> index(List<Recipe> all, Kind kind) {
        var index = new HashMap<String, List<Recipe>>();
        for (var recipe : all) if (recipe.kind() == kind)
            index.computeIfAbsent(recipe.output(), ignored -> new ArrayList<>()).add(recipe);
        index.replaceAll((key, values) -> List.copyOf(values));
        return Map.copyOf(index);
    }

    static List<Recipe> capture(MinecraftServer server) {
        var known = cached;
        if (known != null) return known;
        var out = new ArrayList<Recipe>();
        for (var holder : server.getRecipeManager().getRecipes()) {
            try {
                var recipe = convert(holder.id().identifier().toString(), holder.value());
                if (recipe != null && !undoes(recipe)) out.add(recipe);
            } catch (RuntimeException special) {
                // Dynamic or component recipes do not reduce to plain item inputs.
            }
        }
        out.addAll(world());
        crafting = index(out, Kind.CRAFT);
        cutting = index(out, Kind.STONECUT);
        cached = List.copyOf(out);
        return cached;
    }

    /**
     * The stonecutter also turns stone back into cobblestone, which is what stone is burnt from. Whoever found no rock for a
     * moment wanted a stonecutter for that, and looked for its iron for 2,700 ticks.
     */
    static boolean undoes(Recipe recipe) {
        return recipe.kind() == Kind.STONECUT && (recipe.output().equals("cobblestone") || recipe.output().equals("cobbled_deepslate"));
    }

    /** What no recipe of the game lists, because it happens in the world. */
    static List<Recipe> world() {
        var made = new ArrayList<Recipe>();
        for (var dye : StudioPalette.DYES) made.add(new Recipe("olympus:hardened_" + dye, Kind.WORLD, dye + "_concrete", 1, 0, 0,
                List.of(List.of(dye + "_concrete_powder"))));
        // The axe step of a design happens on the finished block. Shelves and hanging signs take logs that are stripped before.
        for (var wood : List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak", "poplar", "crimson", "warped", "bamboo")) {
            String log = wood + (wood.equals("bamboo") ? "_block" : wood.equals("crimson") || wood.equals("warped") ? "_stem" : "_log");
            made.add(new Recipe("olympus:stripped_" + log, Kind.WORLD, "stripped_" + log, 1, 0, 0, List.of(List.of(log))));
        }
        made.add(new Recipe("olympus:carved_pumpkin", Kind.WORLD, "carved_pumpkin", 1, 0, 0, List.of(List.of("pumpkin"))));
        return made;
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
