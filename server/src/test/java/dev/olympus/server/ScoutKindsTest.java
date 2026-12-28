package dev.olympus.server;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** What the example designs are made of, and how the crew comes to it when nobody has seen any of it. */
class ScoutKindsTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    static final List<String> DESIGNS = List.of("default", "small", "tiny", "hamlet", "aurelia", "baths", "cottage", "keep", "lighthouse", "lodge", "mossmere", "teahouse", "villa");

    /** Each raw kind that the designs take, or what nobody can make. A crew with a portal, so that whatever a trip over there brings counts as found. */
    private static Map<String, Set<String>> raws() throws IOException {
        var shut = MaterialGates.shut(Set.of(), false, true, item -> true);
        var searched = MaterialGates.searched(shut, Set.of());
        var closed = new HashSet<>(shut.keySet());
        closed.removeAll(searched);
        var routes = SchematicMaterials.routes(SchematicPlan.executable(VanillaBook.RECIPES), SchematicPlan.SOURCES, closed, searched, SchematicPlan.SKILLS);
        var raws = new TreeMap<String, Set<String>>();
        for (var name : DESIGNS) {
            var bill = new HashMap<String, Integer>();
            for (var target : RareKindTest.plan(name).targets) bill.merge(target.item(), target.units(), Integer::sum);
            var plan = SchematicMaterials.plan(bill, Map.of(), routes);
            for (var kinds : List.of(plan.gather().keySet(), plan.missing().keySet(), plan.shut().keySet()))
                for (var raw : kinds) raws.computeIfAbsent(raw, key -> new TreeSet<>()).add(name);
        }
        return raws;
    }

    /** Beyond a portal or in a monument under the sea, and what is made of it. The list of materials names these when the house is ordered. */
    private static final java.util.regex.Pattern ELSEWHERE = java.util.regex.Pattern.compile(".*(nether|crimson|warped|blackstone|basalt|soul_|purpur|end_|prismarine|sea_lantern|glowstone|shroomlight|froglight"
            + "|quartz|crying_obsidian|brewing_stand).*");

    /** How somebody comes to a kind without having seen it anywhere, or null. */
    private static String found(String raw) {
        var wild = WildSource.of(raw);
        if (Scouts.kind(raw)) return "scouts";
        if (raw.equals("dirt") || raw.equals("grass_block")) return "the ground at the site";
        if (raw.equals("cobblestone") || raw.equals("cobbled_deepslate") || FieldMaterials.ORES.contains(raw) || FieldMaterials.CAST.contains(raw)) return "a pit";
        if (wild != null && wild.animal()) return "herds";
        if (FieldMaterials.GAME.contains(raw)) return "a hunt by night";
        if (FieldMaterials.GROWN.contains(raw)) return "a field or a yard";
        if (HaulPlan.fetched(raw)) return "a trip to the Nether";
        if (raw.equals("water_bucket")) return "the kit";
        return null;
    }

    /** On the 26th 35 flower pots could have been laid all day, and nobody ever looked for clay since pots hold nothing up. */
    @Test void somebodyLooksForEachKindThatTheDesignsAreMadeOf() throws IOException {
        var nobody = new TreeMap<String, Set<String>>();
        raws().forEach((raw, designs) -> { if (found(raw) == null && !ELSEWHERE.matcher(raw).matches()) nobody.put(raw, designs); });
        // Bees are too rare to walk about for, and nobody has learned to pick up a lily pad. The list of materials names both when the house is ordered.
        assertEquals("{honeycomb=[aurelia, baths, lighthouse, villa], lily_pad=[default]}", nobody.toString());
    }

    /** All of these showed as open in the pits and gardens of the houses, and scouts passed them by. */
    @Test void whatHoldsNothingUpIsLookedForAsWell() {
        for (var raw : List.of("clay_ball", "poppy", "vine", "sugar_cane", "azalea")) assertTrue(Scouts.kind(raw), raw);
    }
}
