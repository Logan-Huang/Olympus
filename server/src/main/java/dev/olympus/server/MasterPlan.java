package dev.olympus.server;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What stands where in a megabase. The server only passes it on to the owner's desktop, which draws the sections one by
 * one and hands in a single blueprint. masterplan.ts holds the same schema and checks overlap, plot and access.
 */
record MasterPlan(String name, String style, int width, int depth, String entrance, List<String> palette,
                  List<Section> sections) implements Protocol.Action {
    static final int SECTIONS = 24, FIELDS = 11;
    private static final Set<String> KINDS = Set.of("keep", "hall", "tower", "house", "storage", "workshop", "nether_hub",
            "gate", "wall", "road", "bridge", "garden", "farm", "plaza");

    record Section(String id, String kind, int x, int y, int z, int width, int depth, int height, int phase,
                   String purpose, List<String> connects) {}

    static MasterPlan decode(JsonObject data) throws IOException {
        Protocol.fields(data, "type", "name", "style", "width", "depth", "entrance", "palette", "sections");
        int width = Protocol.number(data, "width", 32, 256), depth = Protocol.number(data, "depth", 32, 256);
        var palette = names(data, "palette", 3, 12);
        Protocol.require(data.get("sections").isJsonArray());
        var sections = new ArrayList<Section>();
        var ids = new HashSet<String>();
        for (var element : data.getAsJsonArray("sections")) {
            var s = element.getAsJsonObject();
            Protocol.fields(s, "id", "kind", "x", "y", "z", "width", "depth", "height", "phase", "purpose", "connects");
            var section = new Section(id(s, "id"), Protocol.string(s, "kind"), Protocol.number(s, "x", 0, 253),
                    Protocol.number(s, "y", -16, 32), Protocol.number(s, "z", 0, 253), Protocol.number(s, "width", 3, 48),
                    Protocol.number(s, "depth", 3, 48), Protocol.number(s, "height", 1, 96), Protocol.number(s, "phase", 1, 7),
                    words(s, "purpose", 160), names(s, "connects", 0, 8));
            Protocol.require(KINDS.contains(section.kind()) && ids.add(section.id())
                    && section.x() + section.width() <= width && section.z() + section.depth() <= depth);
            sections.add(section);
        }
        var entrance = id(data, "entrance");
        Protocol.require(sections.size() >= 2 && ids.contains(entrance)
                && sections.stream().allMatch(s -> ids.containsAll(s.connects())));
        return new MasterPlan(words(data, "name", 40), words(data, "style", 200), width, depth, entrance, palette, List.copyOf(sections));
    }

    String receipt() {
        var json = (JsonObject) new Gson().toJsonTree(this);
        json.addProperty("type", "masterplan");
        return "Astra " + json;
    }

    private static String id(JsonObject value, String key) throws IOException {
        var id = Protocol.item(value, key);
        Protocol.require(id.length() <= 24);
        return id;
    }

    /** Plain words for people. No markup, slash, quote or control character can pass. */
    private static String words(JsonObject value, String key, int most) throws IOException {
        var text = Protocol.string(value, key);
        Protocol.require(text.length() <= most && text.matches("[\\p{L}\\p{N}](?:[\\p{L}\\p{N} ,.;:'()&-]*[\\p{L}\\p{N}.)])?"));
        return text;
    }

    private static List<String> names(JsonObject value, String key, int least, int most) throws IOException {
        Protocol.require(value.get(key) instanceof JsonArray list && list.size() >= least && list.size() <= most);
        var names = new ArrayList<String>();
        for (var element : value.getAsJsonArray(key)) names.add(element.getAsString());
        Protocol.require(new HashSet<>(names).size() == names.size());
        return List.copyOf(names);
    }
}
