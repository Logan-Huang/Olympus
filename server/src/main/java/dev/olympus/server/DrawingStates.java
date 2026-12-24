package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Every block state of one drawing under a small number, with the few facts the review needs. 0 is an
 * untouched cell, 1 a cleared one. Follows controller/src/drawing-blocks.ts line by line.
 */
final class DrawingStates {
    static final List<String> FACINGS = List.of("north", "east", "south", "west");
    /** Steps for north, east, south, west. */
    static final int[] STEP_X = {0, 1, 0, -1}, STEP_Z = {-1, 0, 1, 0};

    /** A body fits, surface at half height, surface on top, climbable, lower half free, opens by hand. */
    static final int PASS = 1, HALF = 2, TOP = 4, CLIMB = 8, LOW = 16, HATCH = 32;
    /** Carries others, sturdy top, posts on top, lanterns below, sturdy sides, falls, stops light, foliage. */
    static final int HOLD = 64, UP = 128, POST = 256, UNDER = 512, SIDE = 1024, FALL = 2048, OPAQUE = 4096, LEAFY = 8192;
    private static final int CUBE = TOP | HOLD | UP | POST | UNDER | SIDE | OPAQUE;

    /** What a block asks of its neighbours. */
    enum Needs { FREE, DOOR, BED, TALL, TORCH, LADDER, WALL, LANTERN, CARPET, PLANT, FLOOR, FACE, CEILING, FRONT, GATE, HINGED, BRACKET }

    private static final Pattern TALL_PLANTS = Pattern.compile(
            "sunflower|lilac|rose_bush|peony|pitcher_plant|tall_grass|large_fern|small_dripleaf");
    private static final Pattern CLEAR_CUBES = Pattern.compile(".*glass|.*copper_grate|ice|slime_block|honey_block|mangrove_roots");
    private static final Pattern FRONTS = Pattern.compile("(?:.*_)?(?:chest|furnace|barrel|smoker|loom|lectern|stonecutter|"
            + "carved_pumpkin|jack_o_lantern|bookshelf|shelf)");
    private static final Pattern SAND_PLANTS = Pattern.compile("cactus|dead_bush|short_dry_grass|tall_dry_grass|bamboo");
    private static final Pattern NETHER_PLANTS = Pattern.compile("(?:crimson|warped)_(?:fungus|roots)|nether_sprouts");
    private static final Pattern CROPS = Pattern.compile("wheat|carrots|potatoes|beetroots");
    private static final Pattern EARTH = Pattern.compile("grass_block|dirt|coarse_dirt|rooted_dirt|podzol|mycelium|mud|"
            + "muddy_mangrove_roots|moss_block|pale_moss_block|farmland");

    record State(String id, BlockFamilies.Row row, Map<String, String> props, String text, int traits, Needs needs, int light) {
        boolean has(int trait) { return (traits & trait) != 0; }
    }

    private static final BlockFamilies.Row NOTHING = new BlockFamilies.Row("", "", "other", Map.of(), 0, false);
    private final List<State> list = new ArrayList<>();
    private final Map<String, Integer> numbers = new HashMap<>();
    private final List<int[]> turns = new ArrayList<>();

    DrawingStates() {
        for (var text : List.of("structure_void", "air"))
            list.add(new State(text, NOTHING, Map.of(), text, PASS, Needs.FREE, 0));
    }

    int size() { return list.size(); }
    State at(int index) { return list.get(index); }
    String value(int index, String key) { return at(index).props().get(key); }

    int number(String id, Map<String, String> given) {
        var row = BlockFamilies.row(id);
        var props = new TreeMap<>(given);
        // A leaf placed by hand stays. The mark tells it from a wild one.
        if (row.shape().equals("leaves") && props.isEmpty()) props.put("persistent", "true");
        var text = new StringBuilder(id);
        char mark = '[';
        for (var p : props.entrySet()) {
            text.append(mark).append(p.getKey()).append('=').append(p.getValue());
            mark = ',';
        }
        if (mark == ',') text.append(']');
        var known = numbers.get(text.toString());
        if (known != null) return known;
        int light = "false".equals(props.get("lit")) ? 0 : row.light();
        numbers.put(text.toString(), list.size());
        list.add(new State(id, row, props, text.toString(), traits(id, row.shape(), props) | (row.falls() ? FALL : 0),
                needs(id, row.shape(), row.props().containsKey("facing")), light));
        return list.size() - 1;
    }

    int with(int index, String key, String value) {
        var s = at(index);
        if (value.equals(s.props().get(key))) return index;
        var props = new TreeMap<>(s.props());
        props.put(key, value);
        return number(s.id(), props);
    }

    /** The heading of a state, 0..3 clockwise from north, or -1. */
    int heading(int index) {
        var facing = value(index, "facing");
        return facing == null ? -1 : FACINGS.indexOf(facing);
    }

    /** The items one cell of this state costs. The second half of a pair costs nothing. */
    int units(int index) {
        if (index < 2) return 0;
        var p = at(index).props();
        if ("upper".equals(p.get("half")) || "head".equals(p.get("part"))) return 0;
        if ("double".equals(p.get("type"))) return 2;
        for (var key : List.of("layers", "candles", "flower_amount", "segment_amount"))
            if (p.containsKey(key)) return Integer.parseInt(p.get(key));
        return 1;
    }

    /** The same state after {@code code & 3} clockwise quarter turns and, with bit 2, a swap of east and west. */
    int turned(int index, int code) {
        if (index < 2 || code == 0) return index;
        while (turns.size() <= index) turns.add(null);
        var known = turns.get(index);
        if (known == null) turns.set(index, known = new int[8]);
        if (known[code] != 0) return known[code];
        var s = at(index);
        int quarter = code & 3;
        boolean flip = code > 3;
        var props = new TreeMap<String, String>();
        s.props().forEach((key, value) -> props.put(key, switch (key) {
            case "facing" -> {
                int from = FACINGS.indexOf(value);
                if (from < 0) yield value;
                int to = from + quarter & 3;
                yield FACINGS.get(flip && to % 2 == 1 ? 4 - to : to);
            }
            case "axis" -> value.equals("y") || quarter % 2 == 0 ? value : value.equals("x") ? "z" : "x";
            case "rotation" -> {
                int to = Integer.parseInt(value) + 4 * quarter & 15;
                yield String.valueOf(flip ? 16 - to & 15 : to);
            }
            default -> flip && value.equals("left") ? "right" : flip && value.equals("right") ? "left" : value;
        }));
        return known[code] = number(s.id(), props);
    }

    /** Whether a plant grows on a block. */
    static boolean grows(String plant, String below, boolean sturdy) {
        if (plant.equals("red_mushroom") || plant.equals("brown_mushroom") || plant.equals("leaf_litter")) return sturdy;
        if (CROPS.matcher(plant).matches()) return below.equals("farmland");
        if (plant.equals("cactus_flower")) return sturdy || below.equals("cactus");
        if (plant.equals("small_dripleaf"))
            return below.equals("clay") || below.equals("moss_block") || below.equals("pale_moss_block");
        if (NETHER_PLANTS.matcher(plant).matches() && (below.endsWith("_nylium") || below.equals("soul_soil"))) return true;
        if (SAND_PLANTS.matcher(plant).matches() && (below.equals("sand") || below.equals("red_sand"))) return true;
        return !plant.equals("cactus") && EARTH.matcher(below).matches();
    }

    /** What to lay under a plant on open ground. */
    static String soilFor(String plant) {
        return plant.equals("cactus") ? "sand" : plant.equals("small_dripleaf") ? "clay"
                : CROPS.matcher(plant).matches() ? "farmland" : "dirt";
    }

    private static int traits(String id, String shape, Map<String, String> props) {
        boolean iron = id.startsWith("iron_");
        UnaryOperator<String> get = key -> props.getOrDefault(key, "");
        return switch (shape) {
            case "cube", "column" -> CLEAR_CUBES.matcher(id).matches() ? CUBE & ~OPAQUE : CUBE;
            case "leaves" -> TOP | HOLD | LEAFY;
            case "stairs" -> get.apply("half").equals("top") ? TOP | HOLD | UP | POST : HALF | HOLD | UNDER;
            case "slab" -> switch (get.apply("type")) {
                case "double" -> CUBE;
                case "top" -> TOP | LOW | HOLD | UP | POST;
                default -> HALF | HOLD | UNDER;
            };
            case "wall", "fence", "pane", "bars" -> HOLD | POST | UNDER;
            case "chain" -> get.apply("axis").isEmpty() || get.apply("axis").equals("y") ? HOLD | POST | UNDER : HOLD;
            case "gate", "torch", "carpet", "plant" -> PASS;
            case "door" -> iron ? 0 : PASS;
            case "trapdoor" -> get.apply("open").equals("true") ? PASS | HOLD
                    : (get.apply("half").equals("top") ? TOP | LOW : HALF) | HOLD | (iron ? 0 : HATCH);
            case "lantern", "pot" -> 0;
            case "ladder" -> PASS | CLIMB;
            case "bed" -> HALF;
            default -> other(id);
        };
    }

    private static int other(String id) {
        if (id.endsWith("_button") || id.equals("lever") || id.endsWith("_sign") || id.endsWith("_banner")
                || id.endsWith("_pressure_plate") || id.equals("snow") || id.equals("amethyst_cluster")) return PASS;
        if (id.endsWith("candle")) return 0;
        if (id.endsWith("_rod") || List.of("brewing_stand", "hopper", "grindstone", "decorated_pot", "pointed_dripstone").contains(id))
            return HOLD;
        return (id.endsWith("campfire") || id.equals("daylight_detector") ? HALF : TOP) | HOLD;
    }

    private static Needs needs(String id, String shape, boolean front) {
        return switch (shape) {
            case "cube", "column" -> front && FRONTS.matcher(id).matches() ? Needs.FRONT : Needs.FREE;
            case "gate" -> Needs.GATE;
            case "door" -> Needs.DOOR;
            case "trapdoor" -> Needs.HINGED;
            case "lantern" -> Needs.LANTERN;
            case "torch" -> id.contains("wall_") ? Needs.WALL : Needs.TORCH;
            case "ladder" -> Needs.LADDER;
            case "bed" -> Needs.BED;
            case "carpet", "pot" -> Needs.CARPET;
            case "plant" -> TALL_PLANTS.matcher(id).matches() ? Needs.TALL
                    : id.equals("spore_blossom") || id.equals("hanging_roots") ? Needs.CEILING
                    : id.equals("shelf_mushroom") ? Needs.WALL : Needs.PLANT;
            case "other" -> {
                if (id.endsWith("_button") || id.equals("lever")) yield Needs.FACE;
                if (id.endsWith("_wall_hanging_sign")) yield Needs.BRACKET;
                if (id.endsWith("_wall_sign") || id.endsWith("_wall_banner")) yield Needs.WALL;
                if (id.endsWith("_hanging_sign")) yield Needs.CEILING;
                if (id.endsWith("_sign") || id.endsWith("_banner") || id.endsWith("_pressure_plate") || id.equals("snow")
                        || id.equals("amethyst_cluster") || id.endsWith("candle")) yield Needs.FLOOR;
                yield front && FRONTS.matcher(id).matches() ? Needs.FRONT : Needs.FREE;
            }
            default -> Needs.FREE;
        };
    }
}
