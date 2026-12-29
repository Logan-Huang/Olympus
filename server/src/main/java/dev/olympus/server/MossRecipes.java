package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SchematicMaterials.Step;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Choose between the server's two shapeless masonry recipes. Only a pickup pays for a run. */
final class MossRecipes {
    private MossRecipes() {}

    static boolean supports(String item) {
        return item.equals("mossy_cobblestone") || item.equals("mossy_stone_bricks");
    }

    static String plant(Recipe recipe) {
        if (!supports(recipe.output()) || recipe.kind() != Kind.CRAFT || recipe.shaped()
                || recipe.count() != 1 || recipe.slots().size() != 2) return null;
        var base = List.of(recipe.output().substring("mossy_".length()));
        if (!recipe.slots().contains(base)) return null;
        if (recipe.slots().contains(List.of("moss_block"))) return "moss_block";
        if (recipe.slots().contains(List.of("vine"))) return "vine";
        return null;
    }

    /** The trip starts at the worker. Check the unfiltered bill before trim is set aside for later. */
    static ForageMap.Patch vineLead(Map<String, Integer> remaining, boolean canShear, ForageMap map, int x, int z, int now) {
        if (!canShear || remaining.getOrDefault("mossy_cobblestone", 0) <= 0
                || remaining.getOrDefault("vine", 0) > 0 || remaining.getOrDefault("moss_block", 0) > 0) return null;
        return map.lead("vine", x, z, x, z, MaterialTrip.KNOWN, now);
    }

    /** Reserve iron against the unfiltered bill, including lanterns and chains put off during structural work. */
    static Step shears(Map<String, Integer> remaining, Map<String, Integer> pack, SchematicMaterials.Routes routes) {
        int iron = pack.getOrDefault("iron_ingot", 0);
        if (iron < 2 || pack.getOrDefault("shears", 0) > 0 || !routes.source("iron_ingot")) return null;
        // Credit finished targets and loose nuggets, never gear the recipe book could melt into nuggets.
        var after = new HashMap<String, Integer>();
        pack.forEach((item, count) -> {
            if (remaining.getOrDefault(item, 0) > 0 || item.equals("iron_nugget")) after.put(item, count);
        });
        after.put("iron_ingot", iron - 2);
        var bill = SchematicMaterials.plan(remaining, after, routes);
        if (!bill.missing().isEmpty() || !bill.shut().isEmpty() || bill.gather().containsKey("iron_ingot")
                || bill.steps().stream().anyMatch(s -> s.recipe().kind() == Kind.SMELT
                        && s.recipe().output().equals("iron_nugget"))) return null;
        for (var recipe : routes.ways("shears")) {
            if (recipe.kind() != Kind.CRAFT || recipe.table() || recipe.count() != 1) continue;
            var run = SchematicMaterials.allocate(recipe, pack);
            if (run.affordable() > 0 && run.inputs().stream().filter(id -> !id.isEmpty()).toList()
                    .equals(List.of("iron_ingot", "iron_ingot"))) return new Step(recipe, 1, run.inputs());
        }
        return null;
    }

    /** A moss carpet or azalea is a direction to look. A witnessed vine can be cut with shears. */
    static Recipe choose(List<Recipe> ways, Map<String, Integer> held, boolean shears, ForageMap map, int x, int z, int tick) {
        Recipe moss = null, vine = null;
        for (var way : ways) {
            var plant = plant(way);
            if (plant == null) continue;
            if (held.getOrDefault(plant, 0) > 0) return way;
            if (plant.equals("vine")) vine = way;
            else moss = way;
        }
        if (vine == null) return moss;
        if (moss == null) return vine;
        var patch = map.lead("moss_block", x, z, x, z, MaterialTrip.KNOWN, tick);
        var leaves = map.lead("vine", x, z, x, z, MaterialTrip.KNOWN, tick);
        if (leaves != null && (patch == null || shears && (!patch.item().equals("moss_block")
                || leaves.distance(x, z) < patch.distance(x, z)))) return vine;
        if (patch != null || !shears) return moss;
        // With no lead, use the equipped worker for vines unless that search has already gone farther.
        return map.reach("vine") > map.reach("moss_block") || map.localFirst("moss_block") && !map.localFirst("vine")
                ? moss : vine;
    }
}
