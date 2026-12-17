package dev.olympus.server;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.olympus.server.StructureNbt.Compound;

import static dev.olympus.server.StructureNbt.require;

/** Local coordinates only. Both packed formats store X fastest, then Z, then Y. */
final class StructureGrid {
    private record State(String item, String half, String facing, String hinge) {
        static State parse(String name, Map<String, ?> properties) throws IOException {
            require(name.startsWith("minecraft:"), "Expected a vanilla block");
            String item = name.substring("minecraft:".length());
            boolean door = item.endsWith("_door");
            if (!item.equals("air") && !item.equals("torch")) {
                String suffix = door ? "_door" : "_planks";
                require(item.endsWith(suffix) && CraftPlan.woods().contains(
                        item.substring(0, item.length() - suffix.length())), "Unsupported shelter block");
            }
            if (!door) {
                require(properties.isEmpty(), "Unexpected block properties");
                return new State(item, null, null, null);
            }
            var allowed = Set.of("half", "facing", "hinge", "open", "powered");
            require(allowed.containsAll(properties.keySet()), "Unsupported door property");
            var props = new Compound(new HashMap<>(properties));
            String half = props.get("half", String.class);
            String facing = props.has("facing") ? props.get("facing", String.class) : "";
            String hinge = props.has("hinge") ? props.get("hinge", String.class) : "";
            require((half.equals("upper") || half.equals("lower"))
                    && (!props.has("facing") || Set.of("north", "south", "east", "west").contains(facing))
                    && (!props.has("hinge") || Set.of("left", "right").contains(hinge))
                    && (!props.has("open") || props.get("open", String.class).equals("false"))
                    && (!props.has("powered") || props.get("powered", String.class).equals("false")),
                    "Expected a closed, unpowered wooden door");
            return new State(item, half, facing, hinge);
        }

        static State sponge(String encoded) throws IOException {
            int start = encoded.indexOf('[');
            if (start < 0) return parse(encoded, Map.of());
            require(encoded.endsWith("]"), "Invalid block state");
            var properties = new HashMap<String, String>();
            for (String pair : encoded.substring(start + 1, encoded.length() - 1).split(",", -1)) {
                String[] parts = pair.split("=", -1);
                require(parts.length == 2 && properties.put(parts[0], parts[1]) == null, "Invalid block property");
            }
            return parse(encoded.substring(0, start), properties);
        }
    }

    private final int width;
    private final int depth;
    private final State[] cells;
    private final State[] palette;

    StructureGrid(int width, int height, int depth, int paletteSize) throws IOException {
        require(width >= 3 && width <= Blueprint.MAX_SIDE && depth >= 3 && depth <= Blueprint.MAX_SIDE
                && height == 3 && width * depth > 9, "Unsupported shelter dimensions");
        require(paletteSize >= 1 && paletteSize <= 256, "Invalid palette size");
        this.width = width;
        this.depth = depth;
        cells = new State[width * height * depth];
        palette = new State[paletteSize];
    }

    void readPalette(List<Object> entries) throws IOException {
        // Current vanilla writes id/properties. Older templates and Litematica use Name/Properties.
        boolean modern = ((Compound) entries.getFirst()).has("id");
        String name = modern ? "id" : "Name";
        String properties = modern ? "properties" : "Properties";
        for (int i = 0; i < entries.size(); i++) {
            var entry = (Compound) entries.get(i);
            entry.only(name, properties);
            palette[i] = State.parse(entry.get(name, String.class),
                    entry.has(properties) ? entry.child(properties).fields() : Map.of());
        }
    }

    void readPalette(Compound entries) throws IOException {
        for (String state : entries.fields().keySet()) {
            int id = entries.integer(state);
            require(id >= 0 && id < palette.length && palette[id] == null, "Invalid palette mapping");
            palette[id] = State.sponge(state);
        }
    }

    int volume() { return cells.length; }

    void put(int x, int y, int z, int id) throws IOException {
        require(x >= 0 && x < width && y >= 0 && y < 3 && z >= 0 && z < depth, "Position outside structure");
        put((y * depth + z) * width + x, id);
    }

    void put(int index, int id) throws IOException {
        require(id >= 0 && id < palette.length && palette[id] != null, "Invalid block index");
        require(cells[index] == null, "Duplicate structure cell");
        cells[index] = palette[id];
    }

    Blueprint blueprint() throws IOException {
        var placements = new ArrayList<Blueprint.Block>();
        for (int i = 0; i < cells.length; i++) {
            State state = cells[i];
            if (state == null || state.item.equals("air")) continue;
            int x = i % width;
            int z = i / width % depth;
            int y = i / (width * depth);
            Blueprint.Role role;
            if (state.half != null) {
                boolean upper = state.half.equals("upper");
                require(y == (upper ? 1 : 0), "Misplaced door half");
                var other = new State(state.item, upper ? "lower" : "upper", state.facing, state.hinge);
                require(other.equals(cells[i + (upper ? -1 : 1) * width * depth]), "Mismatched door halves");
                if (upper) continue;
                role = Blueprint.Role.DOOR;
            } else if (state.item.equals("torch")) {
                role = Blueprint.Role.LIGHT;
            } else {
                role = y == 2 ? Blueprint.Role.ROOF : Blueprint.Role.WALL;
            }
            placements.add(new Blueprint.Block(x, y, z, state.item, role));
        }
        try {
            return new Blueprint(width, depth, placements);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Structure does not match a supported shelter");
        }
    }
}
