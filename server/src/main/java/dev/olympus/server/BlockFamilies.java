package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The shared table of blocks a design may name (controller/src/blocks.json) and the families a discovery unlocks. */
final class BlockFamilies {
    /** @param props what a design may choose, each with the vanilla default first
     *  @param light light given off by the default state
     *  @param falls whether the block drops when nothing is below it */
    record Row(String item, String family, String shape, Map<String, List<String>> props, int light, boolean falls) {}

    /** @param start known to every crew on its first day */
    record Family(String id, String name, String milestone, int era, boolean start) {}

    private static final Map<String, Family> FAMILIES = families();
    private static final Map<String, Row> ROWS = Collections.unmodifiableMap(
            read("olympus-blocks.json", new TypeToken<LinkedHashMap<String, Row>>() {}));
    private static final Map<String, List<String>> MEMBERS = members();
    private static final Map<String, String> ITEMS = items();

    private BlockFamilies() {}

    static Map<String, Row> rows() { return ROWS; }
    static Row row(String block) { return ROWS.get(block); }
    static List<Family> all() { return List.copyOf(FAMILIES.values()); }
    static Family family(String id) { return FAMILIES.get(id); }

    /** The family of a block, or null when no design may name it. */
    static String of(String block) {
        var row = ROWS.get(block);
        return row == null ? null : row.family();
    }

    /** The family of the block an item places, or null. */
    static String ofItem(String item) {
        var direct = of(item);
        return direct == null ? ITEMS.get(item) : direct;
    }

    static List<String> blocks(String family) { return MEMBERS.getOrDefault(family, List.of()); }

    private static Map<String, Family> families() {
        var result = new LinkedHashMap<String, Family>();
        for (var family : read("olympus-families.json", new TypeToken<List<Family>>() {})) result.put(family.id(), family);
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, List<String>> members() {
        var result = new LinkedHashMap<String, List<String>>();
        ROWS.forEach((block, row) -> result.computeIfAbsent(row.family(), ignored -> new ArrayList<>()).add(block));
        result.replaceAll((family, blocks) -> List.copyOf(blocks));
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, String> items() {
        var result = new LinkedHashMap<String, String>();
        ROWS.forEach((block, row) -> { if (!ROWS.containsKey(row.item())) result.putIfAbsent(row.item(), row.family()); });
        return Collections.unmodifiableMap(result);
    }

    private static <T> T read(String resource, TypeToken<T> type) {
        try (var in = BlockFamilies.class.getResourceAsStream("/" + resource)) {
            if (in == null) throw new IOException("missing");
            return new GsonBuilder().setStrictness(Strictness.STRICT).create()
                    .fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), type);
        } catch (IOException broken) {
            throw new IllegalStateException("The packaged " + resource + " cannot be read", broken);
        }
    }
}
