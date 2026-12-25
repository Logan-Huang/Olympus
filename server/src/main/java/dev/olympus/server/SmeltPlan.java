package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Plan only for the ordinary furnace. The menu still has to consume each ingredient and produce each result. */
record SmeltPlan(List<Integer> inputs, List<Integer> fuels) {
    private record Recipe(String name, Material input, Material result) {}
    private static final List<Recipe> OPTIONS = java.util.stream.Stream.concat(java.util.stream.Stream.of(
            new Recipe("charcoal", Material.LOG, Material.CHARCOAL),
            new Recipe("iron_ingot", Material.RAW_IRON, Material.IRON_INGOT),
            new Recipe("gold_ingot", Material.RAW_GOLD, Material.GOLD_INGOT),
            new Recipe("netherite_scrap", Material.ANCIENT_DEBRIS, Material.NETHERITE_SCRAP),
            new Recipe("copper_ingot", Material.RAW_COPPER, Material.COPPER_INGOT),
            new Recipe("stone", Material.COBBLESTONE, Material.STONE),
            new Recipe("cooked_cod", Material.COD, Material.COOKED_COD),
            new Recipe("cooked_salmon", Material.SALMON, Material.COOKED_SALMON),
            new Recipe("cooked_beef", Material.BEEF, Material.COOKED_BEEF),
            new Recipe("cooked_mutton", Material.MUTTON, Material.COOKED_MUTTON),
            new Recipe("cooked_porkchop", Material.PORKCHOP, Material.COOKED_PORKCHOP),
            new Recipe("cooked_chicken", Material.CHICKEN, Material.COOKED_CHICKEN),
            new Recipe("cooked_rabbit", Material.RABBIT, Material.COOKED_RABBIT),
            new Recipe("glass", Material.SAND, Material.GLASS),
            new Recipe("brick", Material.CLAY_BALL, Material.BRICK),
            new Recipe("smooth_quartz", Material.QUARTZ_BLOCK, Material.SMOOTH_QUARTZ),
            new Recipe("terracotta", Material.CLAY, Material.TERRACOTTA)),
            FieldMaterials.FIRED.keySet().stream().filter(SmeltPlan::plain)
                    .map(id -> new Recipe(id, Material.BLOCK, Material.FIRED))).toList();

    /** Outputs that {@link FieldMaterials#FIRED} alone describes: one kind in, one kind out. */
    static boolean plain(String output) {
        return FieldMaterials.FIRED.containsKey(output) && !output.equals("brick") && !output.equals("smooth_quartz")
                && !output.equals("terracotta");
    }

    static final List<String> RECIPES = OPTIONS.stream().map(Recipe::name).toList();
    static final int COOK_TICKS = 200;
    private static final int COAL_TICKS = 1600;
    private static final int PLANK_TICKS = 300;

    /** With this many in the pack one of them pays for a batch while wood is short. */
    static final int SPARE_COAL = 2;
    private static final java.util.Set<Material> MEAT = java.util.EnumSet.of(Material.BEEF, Material.MUTTON, Material.PORKCHOP,
            Material.CHICKEN, Material.RABBIT, Material.COD, Material.SALMON);

    private static int count(List<Stock> stock, Material material) {
        return stock.stream().filter(s -> s.material() == material).mapToInt(Stock::count).sum();
    }

    enum Material {
        LOG, RAW_IRON, IRON_INGOT, RAW_COPPER, COPPER_INGOT, COBBLESTONE, STONE, SAND, GLASS,
        COD, COOKED_COD, SALMON, COOKED_SALMON, BEEF, COOKED_BEEF, MUTTON, COOKED_MUTTON, PORKCHOP, COOKED_PORKCHOP,
        CHICKEN, COOKED_CHICKEN, RABBIT, COOKED_RABBIT,
        CLAY, CLAY_BALL, BRICK, TERRACOTTA, BLOCK, FIRED, QUARTZ_BLOCK, SMOOTH_QUARTZ,
        RAW_GOLD, GOLD_INGOT, ANCIENT_DEBRIS, NETHERITE_SCRAP, COAL, CHARCOAL, PLANK, OTHER
    }
    record Stock(Material material, int count) {}

    // ---- Loads that a building crew leaves to burn ----

    /** Pieces one worker puts into one furnace. Eight are one coal and worth the way there, sixteen are the most. */
    static final int LEAST = 8, MOST = 16;
    /** Furnaces one site keeps going at the same time, and the most of them for a long order. Each costs eight stones. */
    static final int KILNS = 8, ROW = 32;
    /** Pieces for one furnace over the whole building: one full load of 3,200 ticks. Another furnace costs a worker some 200
     * ticks at the rock and the bench, and every one of them saves the whole crew a wait. */
    private static final int SHARE = 16;
    /** Stones for one furnace. */
    static final int ROCK = 8;
    /** Furnaces that one worker sets up at most, beside what it has to carry for the wall. */
    private static final int EACH = 3;

    /** A small house is done with eight. For thousands of bricks the furnaces and not the hands would set the pace. */
    static int kilns(int pieces, int crew) { return Math.clamp(Math.min(Math.ceilDiv(pieces, SHARE), EACH * crew + 2), KILNS, ROW); }

    /**
     * How many furnaces are worth their eight stones. Each further one takes a share off the time in the fire, and the
     * stones for it keep the diggers for a while. Sixty-four stones burn for 6,400 ticks in two furnaces and for 1,600 in eight.
     * No furnace is made that eight pieces do not fill.
     * @param due pieces still to burn, @param diggers who have a pickaxe and are not out for anything else. An
     *                order for stone without a pickaxe brings none. Somebody gets the eight stones in any case
     * @param drawn furnaces that the house itself has. They cost nothing, since the crew takes its own along and sets them up inside
     */
    static int row(int due, int diggers, int drawn, int most) {
        int row = Math.clamp(drawn, 1, most);
        long saved = (long) due * COOK_TICKS * Math.max(1, diggers), cost = ROCK * SchematicMaterials.gatherTicks("cobblestone");
        while (row < most && (row + 1) * LEAST <= due && saved > cost * row * (row + 1)) row++;
        return row;
    }

    /** All the pieces that this bill takes through a furnace. */
    static int pieces(java.util.Map<String, Integer> bill) {
        int pieces = 0;
        for (var e : bill.entrySet()) {
            var product = product(e.getKey());
            if (product != null) pieces += product.pieces(e.getValue());
        }
        return pieces;
    }

    /**
     * How a building item comes out of a furnace: {@code in} smelted pieces make {@code out} of the item.
     * Pieces leave the furnace in multiples of {@code unit}, so that no odd stone stays behind in a pack.
     */
    record Product(String id, List<String> raw, int in, int out, int unit) {
        /** Smelted pieces for this many of the item. */
        int pieces(int items) { return Math.ceilDiv(Math.ceilDiv(Math.max(0, items), out) * in, unit) * unit; }
        /** The item count that so many smelted pieces are good for. */
        int items(int pieces) { return pieces / in * out; }
    }

    private static final List<String> SANDS = List.of("sand", "red_sand"), COBBLE = List.of("cobblestone");

    /** Null for anything that a site gets in another way. */
    static Product product(String item) {
        if (item.equals("glass")) return new Product("glass", SANDS, 1, 1, 1);
        if (item.equals("glass_pane")) return new Product("glass", SANDS, 6, 16, 6);
        // Eight at a time take one dye.
        if (item.endsWith("_stained_glass")) return new Product("glass", SANDS, 8, 8, 8);
        if (item.endsWith("_stained_glass_pane")) return new Product("glass", SANDS, 8, 16, 8);
        if (item.equals("stone")) return new Product("stone", COBBLE, 1, 1, 1);
        // The coloured clays of the badlands come as they are.
        if (FieldMaterials.CLAYS.contains(item) && !item.equals("terracotta")) return null;
        if (LOOSE.containsKey(item)) return fired(LOOSE.get(item).id(), LOOSE.get(item).each(), 1, LOOSE.get(item).each());
        if (item.equals("nether_brick_fence")) return fired("nether_brick", 18, 6, 2);
        if (item.equals("flower_pot")) return fired("brick", 3, 1, 1);
        if (StudioPalette.DYES.stream().anyMatch(dye -> item.equals(dye + "_terracotta"))) return fired("terracotta", 8, 8, 8);
        if (FieldMaterials.FIRED.containsKey(item)) return fired(item, 1, 1, 1);
        // Shapes, as the bench makes them. Bricks of clay and of stone are one craft further on.
        for (var shape : SHAPES) if (item.endsWith(shape.suffix())) {
            String block = item.substring(0, item.length() - shape.suffix().length());
            var loose = LOOSE.get(block + "s");
            if (loose != null) return fired(loose.id(), loose.each() * shape.in(), shape.out(), loose.each());
            if (block.equals("stone") || block.equals("stone_brick")) return new Product("stone", COBBLE, shape.in(), shape.out(), block.equals("stone") ? 1 : 4);
            if (FieldMaterials.FIRED.containsKey(block)) return fired(block, shape.in(), shape.out(), 1);
            return null;
        }
        return item.equals("stone_bricks") ? new Product("stone", COBBLE, 4, 4, 4) : null;
    }

    /** Blocks laid up from loose bricks: which brick, and how many of them for one block. Red ones take nether wart as well. */
    private record Loose(String id, int each) {}
    private static final java.util.Map<String, Loose> LOOSE = java.util.Map.of("bricks", new Loose("brick", 4),
            "nether_bricks", new Loose("nether_brick", 4), "resin_bricks", new Loose("resin_brick", 4), "red_nether_bricks", new Loose("nether_brick", 2));

    private record Shape(String suffix, int in, int out) {}
    private static final List<Shape> SHAPES = List.of(new Shape("_stairs", 6, 4), new Shape("_slab", 3, 6), new Shape("_wall", 6, 6));

    private static Product fired(String output, int in, int out, int unit) {
        return new Product(output, List.of(FieldMaterials.FIRED.get(output)), in, out, unit);
    }

    static boolean loads(String product) { return product.equals("glass") || product.equals("stone") || FieldMaterials.FIRED.containsKey(product); }
    /** Four of these go into the next craft, so that a load comes out as a whole. */
    static boolean whole(String product) { return product.equals("stone") || product.endsWith("brick"); }
    /** What a raw piece in a furnace of the site turns into, or null. */
    static String smelted(String raw) {
        if (SANDS.contains(raw)) return "glass";
        if (COBBLE.contains(raw)) return "stone";
        for (var e : FieldMaterials.FIRED.entrySet()) if (e.getValue().equals(raw)) return e.getKey();
        return null;
    }

    /**
     * Pieces that still have to go into a furnace. Those that burn count one by one. Three stones are no brick yet, but with the one
     * in a pack they are, and a lodge got six stones for its last brick.
     */
    static int open(Product product, int outstanding, int held, int burning) { return Math.max(0, product.pieces(outstanding - held) - burning); }

    /**
     * The pieces for the next load. The crew's order says how many of the item are still to be built, how many of them
     * somebody already has at hand and how many lie in a furnace. Only the rest is open, and it is shared among the
     * furnaces of the site: a long order in full loads and the last few pieces side by side.
     */
    static int batch(Product product, int outstanding, int held, int burning, int kilns) {
        int open = open(product, outstanding, held, burning);
        // Full coals. Fourteen pieces burn as much as sixteen.
        int share = Math.ceilDiv(open, kilns) > LEAST ? MOST : LEAST;
        return Math.min(open, Math.ceilDiv(share, product.unit()) * product.unit());
    }

    /**
     * The same when the wall waits for it: a coal's worth into each furnace, since eight are done in half the time of sixteen, and less when
     * the pack has not that much for all of them. What does not fit into this one goes into the next. Stones come in fours, since an odd
     * one makes no brick. With a single furnace all of it goes in, and somebody takes the first eight out.
     * @param free furnaces that this pack can fill now, this one included, @param more one more comes out of the same pack
     */
    static int split(int batch, Product product, int have, int free, boolean more) {
        int unit = whole(product.id()) ? Math.max(4, product.unit()) : product.unit(), load = Math.min(batch, have);
        if (free > 1 || more) load = Math.min(load, Math.clamp(have / Math.max(1, free), unit, Math.ceilDiv(LEAST, unit) * unit));
        return load < unit ? batch : load / unit * unit;
    }

    /** One kind of fuel, since the slot takes only one. */
    record Fuel(String id, int count) {}

    /**
     * The fuel for one load out of what a worker carries. Boards the plan still needs burn only when nothing else is
     * there. Otherwise the kind that wastes the least heat, and of two equal ones the smaller stack.
     */
    static Optional<Fuel> fuel(int pieces, java.util.Map<String, Integer> held, java.util.function.Predicate<String> needed) {
        Fuel best = null;
        int score = Integer.MAX_VALUE;
        for (var id : held.keySet().stream().sorted().toList()) {
            int ticks = id.equals("coal") || id.equals("charcoal") ? COAL_TICKS : id.endsWith("_planks") ? PLANK_TICKS : 0;
            if (ticks == 0 || pieces < 1) continue;
            int count = Math.ceilDiv(pieces * COOK_TICKS, ticks);
            if (count > held.get(id) || count > 64) continue;
            int s = (needed.test(id) ? 1_000_000 : 0) + 64 * (count * ticks - pieces * COOK_TICKS) + count;
            if (s < score) { score = s; best = new Fuel(id, count); }
        }
        return Optional.ofNullable(best);
    }

    /**
     * The most pieces of this load that one kind of fuel in the pack is good for. Eight boards light twelve stones, and a worker
     * with twenty-six of them went to the grove for more instead: the first fire of that house came 2,100 ticks later.
     * Nothing less than one coal's worth, unless the load itself is smaller. Tries at most {@link #MOST} sizes.
     */
    static int lit(int batch, int unit, java.util.Map<String, Integer> held, java.util.function.Predicate<String> needed) {
        int least = Math.min(batch, LEAST / unit * unit);
        for (int pieces = batch; pieces >= Math.max(1, least); pieces = pieces % unit == 0 ? pieces - unit : pieces / unit * unit)
            if (fuel(pieces, held, needed).isPresent()) return pieces;
        return 0;
    }

    static int boards(int pieces) { return Math.ceilDiv(pieces * COOK_TICKS, PLANK_TICKS); }

    // ---- One load with a worker beside it ----

    /** Each entry in the plan represents a single transfer from an ordinary player inventory slot. */
    static Optional<SmeltPlan> prepare(String recipe, int times, List<Stock> stock) {
        if (!RECIPES.contains(recipe) || times < 1 || times > 64) return Optional.empty();
        var ingredient = OPTIONS.get(RECIPES.indexOf(recipe)).input();
        var inputs = new ArrayList<Integer>();
        var coals = new ArrayList<Integer>();
        var planks = new ArrayList<Integer>();
        for (int slot = 0; slot < stock.size(); slot++) {
            var stack = stock.get(slot);
            var slots = switch (stack.material()) {
                case COAL -> coals;
                case CHARCOAL -> ingredient == Material.LOG ? null : coals;
                case PLANK -> planks;
                default -> stack.material() == ingredient ? inputs : null;
            };
            if (slots != null) {
                for (int i = 0; i < stack.count() && slots.size() < times; i++) slots.add(slot);
            }
        }
        if (inputs.size() < times) return Optional.empty();

        // A stranded miner can replace handles and workbenches only with timber. Spend one of
        // multiple coals on an ore batch before burning the last few planks in the pack. A single ingot or steak counts too:
        // one plank was all a miner with eleven iron was short of for the handle of its pickaxe.
        if ((ingredient == Material.RAW_COPPER || ingredient == Material.RAW_IRON || MEAT.contains(ingredient)) && times <= 8
                && count(stock, Material.COAL) + count(stock, Material.CHARCOAL) >= SPARE_COAL
                && count(stock, Material.PLANK) - Math.ceilDiv(2 * times, 3) < 8)
            return Optional.of(new SmeltPlan(List.copyOf(inputs), List.of(coals.getFirst())));

        // Minimize the unused burn time. Break ties in favor of fewer fuel items.
        int required = COOK_TICKS * times;
        int best = Integer.MAX_VALUE;
        List<Integer> fuel = null;
        for (int coal = 0; coal <= Math.min(coals.size(), Math.ceilDiv(required, COAL_TICKS)); coal++) {
            int plank = Math.max(0, Math.ceilDiv(required - coal * COAL_TICKS, PLANK_TICKS));
            int heat = coal * COAL_TICKS + plank * PLANK_TICKS;
            if (plank > planks.size() || heat > best) continue;
            best = heat;
            fuel = new ArrayList<>(coals.subList(0, coal));
            fuel.addAll(planks.subList(0, plank));
        }
        return fuel == null ? Optional.empty() : Optional.of(new SmeltPlan(List.copyOf(inputs), List.copyOf(fuel)));
    }

    /** Check free space after our planned transfers, before committing any fuel. */
    boolean fits(String recipe, List<Stock> stock) {
        var product = OPTIONS.get(RECIPES.indexOf(recipe)).result();
        int[] remaining = stock.stream().mapToInt(Stock::count).toArray();
        for (int slot : inputs) remaining[slot]--;
        for (int slot : fuels) remaining[slot]--;
        int room = 0;
        for (int i = 0; i < remaining.length; i++) {
            if (remaining[i] == 0) return true;
            if (stock.get(i).material() == product) room += 64 - remaining[i];
        }
        return room >= inputs.size();
    }
}
