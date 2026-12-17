package dev.olympus.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Proposed inputs only. The server's live result slot is the authority on whether they craft. */
record CraftPlan(String output, int amount, List<Transfer> transfers) {
    record Stack(String id, int count) {
        static final Stack EMPTY = new Stack("", 0);
        Stack minusOne() { return count == 1 ? EMPTY : new Stack(id, count - 1); }
    }

    record Transfer(int inventorySlot, int cell) {}

    /** Between ticks an item on the ground can enter inventory. No planned ingredient can move or shrink. */
    static boolean unchangedOrAdded(List<Stack> expected, List<Stack> observed) {
        if (expected.size() != observed.size()) return false;
        for (int i = 0; i < expected.size(); ++i) {
            var before = expected.get(i);
            var now = observed.get(i);
            if (before.equals(now)) continue;
            if (now.count() <= before.count() || now.count() > 64 || now.id().isEmpty() || now.id().contains(":")
                    || !before.equals(Stack.EMPTY) && !before.id().equals(now.id())) return false;
        }
        return true;
    }

    private static final List<String> WOODS = List.of("oak", "spruce", "birch", "jungle", "acacia",
            "dark_oak", "mangrove", "cherry", "pale_oak", "poplar", "crimson", "warped", "bamboo");
    private static final List<String> COLORS = List.of("white", "orange", "magenta", "light_blue", "yellow",
            "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final Set<String> STONE = Set.of("cobblestone", "cobbled_deepslate", "blackstone");
    private static final Map<String, List<Shape>> RECIPES = new LinkedHashMap<>();
    private static final Map<String, String> LOG_FAMILY = new LinkedHashMap<>();

    static {
        var planks = new ArrayList<Shape>();
        var boats = new ArrayList<Shape>();
        for (String wood : WOODS) {
            var forms = switch (wood) {
                case "crimson", "warped" -> List.of("_stem", "_hyphae");
                case "bamboo" -> List.of("_block");
                default -> List.of("_log", "_wood");
            };
            for (String form : forms) {
                LOG_FAMILY.put(wood + form, wood);
                LOG_FAMILY.put("stripped_" + wood + form, wood);
            }
            planks.add(new Shape(wood + "_planks", wood.equals("bamboo") ? 2 : 4, wood, "", new String[]{"L"}));
            if (!wood.equals("crimson") && !wood.equals("warped")) {
                var boat = new Shape(wood.equals("bamboo") ? "bamboo_raft" : wood + "_boat", 1,
                        wood + "_planks", "", new String[]{"X X", "XXX"});
                boats.add(boat);
                RECIPES.put(boat.output(), List.of(boat));
            }
        }
        RECIPES.put("planks", List.copyOf(planks));
        RECIPES.put("boat", List.copyOf(boats));
        wooden("door", 3, "XX", "XX", "XX");
        wooden("stairs", 4, "X  ", "XX ", "XXX");
        wooden("slab", 6, "XXX");
        wooden("fence", 3, "XSX", "XSX");
        wooden("fence_gate", 1, "SXS", "SXS");
        wooden("trapdoor", 2, "XXX", "XXX");
        wooden("sign", 3, "XXX", "XXX", " S ");
        wooden("pressure_plate", 1, "XX");
        wooden("button", 1, "X");
        for (var door : RECIPES.get("door")) RECIPES.put(door.output(), List.of(door));
        var beds = new ArrayList<Shape>();
        for (String color : COLORS) {
            var bed = new Shape(color + "_bed", 1, color + "_wool", "#planks", new String[]{"XXX", "YYY"});
            beds.add(bed);
            RECIPES.put(bed.output(), List.of(bed));
        }
        RECIPES.put("bed", List.copyOf(beds));
        RECIPES.put("sticks", List.of(new Shape("stick", 4, "#planks", "", new String[]{"X", "X"})));
        add("crafting_table", 1, "#planks", "XX", "XX");
        add("torch", 4, "#coal", "X", "S");
        add("chest", 1, "#planks", "XXX", "X X", "XXX");
        add("furnace", 1, "#stone", "XXX", "X X", "XXX");
        add("ladder", 3, "stick", "X X", "XXX", "X X");
        add("bread", 1, "wheat", "XXX");
        add("bowl", 4, "#planks", "X X", " X ");
        add("white_wool", 1, "string", "XX", "XX");
        add("glass_pane", 16, "glass", "XXX", "XXX");
        add("stone_bricks", 4, "stone", "XX", "XX");
        for (var block : List.of("cobblestone", "stone_brick")) {
            String input = block.equals("stone_brick") ? "stone_bricks" : block;
            add(block + "_slab", 6, input, "XXX");
            add(block + "_stairs", 4, input, "X  ", "XX ", "XXX");
            add(block + "_wall", 6, input, "XXX", "XXX");
        }
        for (String tier : List.of("wooden", "stone", "copper", "iron")) {
            String input = switch (tier) {
                case "wooden" -> "#planks";
                case "stone" -> "#stone";
                default -> tier + "_ingot";
            };
            add(tier + "_pickaxe", 1, input, "XXX", " S ", " S ");
            add(tier + "_axe", 1, input, "XX", "XS", " S");
            add(tier + "_shovel", 1, input, "X", "S", "S");
            add(tier + "_hoe", 1, input, "XX", " S", " S");
            add(tier + "_sword", 1, input, "X", "X", "S");
            add(tier + "_spear", 1, input, "  X", " S ", "S  ");
        }
        for (String tier : List.of("leather", "copper", "iron")) {
            String input = tier.equals("leather") ? tier : tier + "_ingot";
            add(tier + "_helmet", 1, input, "XXX", "X X");
            add(tier + "_chestplate", 1, input, "X X", "XXX", "XXX");
            add(tier + "_leggings", 1, input, "XXX", "X X", "X X");
            add(tier + "_boots", 1, input, "X X", "X X");
        }
        add("bow", 1, "string", " SX", "S X", " SX");
        add("fishing_rod", 1, "string", "  S", " SX", "S X");
        add("bucket", 1, "iron_ingot", "X X", " X ");
        add("shears", 1, "iron_ingot", " X", "X ");
        add("iron_door", 3, "iron_ingot", "XX", "XX", "XX");
        add("iron_trapdoor", 1, "iron_ingot", "XX", "XX");
        add("iron_nugget", 9, "iron_ingot", "X");
        add("paper", 3, "sugar_cane", "XXX");
        pair("shield", 1, "#planks", "iron_ingot", "XYX", "XXX", " X ");
        pair("arrow", 4, "flint", "feather", "X", "S", "Y");
        pair("lantern", 1, "iron_nugget", "torch", "XXX", "XYX", "XXX");
        pair("flint_and_steel", 1, "iron_ingot", "flint", "XY");
        pair("compass", 1, "iron_ingot", "redstone", " X ", "XYX", " X ");
        pair("barrel", 1, "#planks", "#slabs", "XYX", "X X", "XYX");
        pair("campfire", 1, "#logs", "#coal", " S ", "SYS", "XXX");
        pair("stonecutter", 1, "stone", "iron_ingot", " Y ", "XXX");
        pair("book", 1, "paper", "leather", "XX", "XY");
    }

    private static void wooden(String recipe, int count, String... rows) {
        RECIPES.put(recipe, WOODS.stream().map(wood ->
                new Shape(wood + "_" + recipe, count, wood + "_planks", "", rows)).toList());
    }

    private static void add(String output, int count, String material, String... rows) {
        pair(output, count, material, "", rows);
    }

    private static void pair(String output, int count, String primary, String secondary, String... rows) {
        RECIPES.put(output, List.of(new Shape(output, count, primary, secondary, rows)));
    }

    static List<String> recipes() {
        return List.copyOf(RECIPES.keySet());
    }

    static List<String> woods() { return WOODS; }

    static String logFamily(String id) { return LOG_FAMILY.get(id); }

    /** Concrete inventory item IDs, excluding aliases such as "planks" and "sticks". */
    static List<String> materials() {
        var items = new TreeSet<>(LOG_FAMILY.keySet());
        items.addAll(STONE);
        items.addAll(List.of("coal", "charcoal"));
        for (var recipe : RECIPES.values()) {
            for (var shape : recipe) {
                items.add(shape.output());
                for (String material : List.of(shape.primary(), shape.secondary())) {
                    if (!material.isEmpty() && !material.startsWith("#") && !WOODS.contains(material)) items.add(material);
                }
            }
        }
        return List.copyOf(items);
    }

    static boolean fits(String recipe, int size) {
        return RECIPES.get(recipe).getFirst().fits(size);
    }

    /** Reserve inputs across the entire requested batch before touching the menu. */
    static Optional<List<CraftPlan>> prepare(String recipe, int times, int size, List<Stack> inventory) {
        if (!RECIPES.containsKey(recipe) || times < 1 || times > 64 || (size != 2 && size != 3)
                || !fits(recipe, size)) return Optional.empty();
        var stock = new ArrayList<>(inventory);
        var batches = new ArrayList<CraftPlan>();
        for (int i = 0; i < times; i++) {
            var candidate = RECIPES.get(recipe).stream().map(shape -> shape.plan(stock, size))
                    .flatMap(Optional::stream).findFirst();
            if (candidate.isEmpty()) return Optional.empty();
            var plan = candidate.get();
            batches.add(plan);
            for (var transfer : plan.transfers()) {
                int slot = transfer.inventorySlot();
                stock.set(slot, stock.get(slot).minusOne());
            }
        }
        return Optional.of(List.copyOf(batches));
    }

    /** X and Y refer to the two materials. S denotes a stick, L an allowed source for that plank family. */
    private record Shape(String output, int count, String primary, String secondary, String[] rows) {
        boolean fits(int size) {
            return rows.length <= size && rows[0].length() <= size;
        }

        Optional<CraftPlan> plan(List<Stack> stock, int size) {
            int[] reserved = new int[stock.size()];
            var transfers = new ArrayList<Transfer>();
            for (int row = 0; row < rows.length; row++) {
                for (int col = 0; col < rows[row].length(); col++) {
                    char symbol = rows[row].charAt(col);
                    if (symbol == ' ') continue;
                    int slot = 0;
                    while (slot < stock.size() && (stock.get(slot).count() <= reserved[slot]
                            || !matches(symbol, stock.get(slot).id()))) slot++;
                    if (slot == stock.size()) return Optional.empty();
                    reserved[slot]++;
                    transfers.add(new Transfer(slot, row * size + col));
                }
            }
            return Optional.of(new CraftPlan(output, count, List.copyOf(transfers)));
        }

        private boolean matches(char symbol, String id) {
            if (symbol == 'S') return id.equals("stick");
            if (symbol == 'L') return primary.equals(LOG_FAMILY.get(id));
            String material = symbol == 'Y' ? secondary : primary;
            return switch (material) {
                case "#planks" -> id.endsWith("_planks") && WOODS.contains(id.substring(0, id.length() - 7));
                case "#slabs" -> id.endsWith("_slab") && WOODS.contains(id.substring(0, id.length() - 5));
                case "#logs" -> LOG_FAMILY.containsKey(id) && !LOG_FAMILY.get(id).equals("bamboo");
                case "#stone" -> STONE.contains(id);
                case "#coal" -> id.equals("coal") || id.equals("charcoal");
                default -> id.equals(material);
            };
        }
    }
}
