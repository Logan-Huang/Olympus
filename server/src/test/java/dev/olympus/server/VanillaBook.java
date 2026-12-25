package dev.olympus.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipFile;

/** The real 26.4 recipe book for unit tests, read from the server file in the shape {@link SchematicRecipes} gives the planner. */
final class VanillaBook {
    private VanillaBook() {}
    private static final String TAGS = "data/minecraft/tags/item/";
    static final List<Recipe> RECIPES = read();

    private static List<Recipe> read() {
        var folder = Path.of("build/libraries/META-INF/versions");
        try (var files = Files.walk(folder)) {
            var jar = files.filter(p -> p.getFileName().toString().matches("server-.*\\.jar")).findFirst().orElseThrow();
            try (var zip = new ZipFile(jar.toFile())) {
                var json = new TreeMap<String, JsonObject>();
                for (var entry : java.util.Collections.list(zip.entries())) {
                    String name = entry.getName();
                    if (!name.endsWith(".json") || !name.startsWith("data/minecraft/recipe/") && !name.startsWith(TAGS)) continue;
                    try (var in = zip.getInputStream(entry)) {
                        json.put(name, JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject());
                    }
                }
                var out = new ArrayList<>(SchematicRecipes.world());
                json.forEach((name, body) -> {
                    var recipe = name.startsWith(TAGS) ? null : convert(name.substring(22, name.length() - 5), body, json);
                    if (recipe != null) out.add(recipe);
                });
                return List.copyOf(out);
            }
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }

    private static Recipe convert(String name, JsonObject body, Map<String, JsonObject> tags) {
        String type = body.get("type").getAsString().substring(10);
        var slots = new ArrayList<List<String>>();
        int width = 0, height = 0;
        switch (type) {
            case "crafting_shaped" -> {
                var rows = body.getAsJsonArray("pattern");
                height = rows.size();
                width = rows.get(0).getAsString().length();
                for (var row : rows) for (char c : row.getAsString().toCharArray())
                    slots.add(c == ' ' ? List.of() : options(body.getAsJsonObject("key").get(String.valueOf(c)), tags));
            }
            case "crafting_shapeless" -> body.getAsJsonArray("ingredients").forEach(e -> slots.add(options(e, tags)));
            case "smelting", "stonecutting" -> slots.add(options(body.get("ingredient"), tags));
            default -> { return null; }
        }
        var result = body.getAsJsonObject("result");
        if (result.has("components")) return null;
        return new Recipe("minecraft:" + name, type.equals("smelting") ? Kind.SMELT : type.equals("stonecutting") ? Kind.STONECUT : Kind.CRAFT,
                result.get("id").getAsString().substring(10), result.has("count") ? result.get("count").getAsInt() : 1, width, height, slots);
    }

    private static List<String> options(JsonElement value, Map<String, JsonObject> tags) {
        var out = new LinkedHashSet<String>();
        if (value instanceof JsonArray list) list.forEach(e -> expand(e.getAsString(), tags, out));
        else expand(value.getAsString(), tags, out);
        return out.stream().limit(64).toList();
    }

    private static void expand(String id, Map<String, JsonObject> tags, Set<String> out) {
        if (!id.startsWith("#")) { out.add(id.substring(10)); return; }
        for (var value : tags.get(TAGS + id.substring(11) + ".json").getAsJsonArray("values")) expand(value.getAsString(), tags, out);
    }

    /** The registries of blocks and items, for tests that touch them. The bootstrap sends both streams to its log, so take them back. */
    static void blocks() {
        var out = System.out;
        var err = System.err;
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.setOut(out);
        System.setErr(err);
    }
}
