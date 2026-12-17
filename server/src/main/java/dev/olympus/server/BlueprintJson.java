package dev.olympus.server;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** A closed versioned schema. Coordinates are local, never absolute positions, actions or block data. */
final class BlueprintJson {
    static final int MAX_BYTES = 48 * 1024;
    private BlueprintJson() {}

    static Blueprint decode(String json) {
        if (json == null || json.length() > MAX_BYTES || json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw invalid();
        }
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            Set<String> fields = new HashSet<>();
            int width = 0;
            int depth = 0;
            List<Blueprint.Block> blocks = List.of();
            reader.beginObject();
            while (reader.hasNext()) {
                switch (key(reader, fields)) {
                    case "version" -> { if (number(reader) != 1) throw invalid(); }
                    case "width" -> width = number(reader);
                    case "depth" -> depth = number(reader);
                    case "blocks" -> blocks = blocks(reader);
                    default -> throw invalid();
                }
            }
            reader.endObject();
            if (fields.size() != 4 || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            return new Blueprint(width, depth, blocks);
        } catch (IOException | IllegalStateException e) {
            throw invalid();
        }
    }

    private static List<Blueprint.Block> blocks(JsonReader reader) throws IOException {
        var result = new ArrayList<Blueprint.Block>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (result.size() >= Blueprint.MAX_BLOCKS) throw invalid();
            reader.beginObject();
            Set<String> fields = new HashSet<>();
            int x = 0, y = 0, z = 0;
            String item = "";
            Blueprint.Role role = null;
            while (reader.hasNext()) {
                switch (key(reader, fields)) {
                    case "x" -> x = number(reader);
                    case "y" -> y = number(reader);
                    case "z" -> z = number(reader);
                    case "item" -> item = name(reader);
                    case "role" -> role = switch (name(reader)) {
                        case "wall" -> Blueprint.Role.WALL;
                        case "roof" -> Blueprint.Role.ROOF;
                        case "door" -> Blueprint.Role.DOOR;
                        case "light" -> Blueprint.Role.LIGHT;
                        default -> throw invalid();
                    };
                    default -> throw invalid();
                }
            }
            reader.endObject();
            if (fields.size() != 5) throw invalid();
            result.add(new Blueprint.Block(x, y, z, item, role));
        }
        reader.endArray();
        return result;
    }

    private static String key(JsonReader reader, Set<String> seen) throws IOException {
        String key = reader.nextName();
        if (!seen.add(key)) throw invalid();
        return key;
    }

    private static int number(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.NUMBER) throw invalid();
        String literal = reader.nextString();
        if (!literal.matches("0|[1-9][0-9]?")) throw invalid();
        return Integer.parseInt(literal);
    }

    private static String name(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw invalid();
        String name = reader.nextString();
        if (!name.matches("[a-z_]{1,48}")) throw invalid();
        return name;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid shelter blueprint JSON");
    }

    static String encode(Blueprint blueprint) {
        var output = new StringWriter();
        try (var writer = new JsonWriter(output)) {
            writer.beginObject().name("version").value(1).name("width").value(blueprint.width())
                    .name("depth").value(blueprint.depth()).name("blocks").beginArray();
            for (var block : blueprint.blocks()) {
                writer.beginObject().name("x").value(block.x()).name("y").value(block.y()).name("z").value(block.z())
                        .name("item").value(block.item()).name("role").value(block.role().name().toLowerCase(Locale.ROOT))
                        .endObject();
            }
            writer.endArray().endObject();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write blueprint", e);
        }
        return output.toString();
    }
}
