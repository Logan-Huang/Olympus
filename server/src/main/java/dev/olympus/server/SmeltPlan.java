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
    /** Pieces that one slot takes. */
    static final int STACK = 64;
    /** Furnaces one site keeps going at the same time, and the most of them for a long order. Each costs eight stones. */
    static final int KILNS = 8, ROW = 32;
    /** Pieces for one furnace over the whole building. Another furnace costs a worker some 200 ticks at the rock and the bench. The 298 pieces
     * of a lodge burn for 3,100 ticks in nineteen and for 2,400 in twenty-five, and its walls stood for bricks from 2,400 to 5,800. */
    private static final int SHARE = 12;
    /** Stones for one furnace. */
    static final int ROCK = 8;
    /** So many are worth a few stones each. */
    private static final int ENOUGH = 20;
    /** Furnaces that one worker sets up at most, beside what it has to carry for the wall. */
    private static final int EACH = 3;

    /** A small house is done with eight. For thousands of bricks the furnaces and not the hands would set the pace. */
    static int kilns(int pieces, int crew) { return Math.clamp(Math.min(Math.ceilDiv(pieces, SHARE), EACH * crew + 2), KILNS, ROW); }

    /**
     * With the furnaces that come out of stones too many, while the wall waits for the fire. They cost no walk to the rock: at three lodges
     * of the 25th some hundred stones were left over in the end, and people with fifteen to forty-seven of them found no furnace. No more
     * than eight pieces each are left for.
     * @param pieces that still have to burn, @param surplus stones in the packs at the site beyond those that burn for the house
     * @param made furnaces that stand or are in a pack. The others of {@code kilns} are made of these stones first: at a lodge of the 25th somebody
     *             went for twenty stones beside 152, since the same ones had paid for ten furnaces twice
     */
    static int spare(int kilns, int pieces, int surplus, int made) {
        return Math.max(kilns, Math.min(ROW, Math.min(Math.ceilDiv(pieces, LEAST), kilns + Math.max(0, surplus - ROCK * Math.max(0, kilns - made)) / ROCK)));
    }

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

    /** As many as the game has kinds of blocks and items, and some more. */
    private static final int KINDS = 4_096;
    private static final java.util.Map<String, Optional<Product>> PRODUCTS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Null for anything that a site gets in another way. Worked out once for each item: one search for a place to stand asks some ten thousand times. */
    static Product product(String item) {
        var known = PRODUCTS.get(item);
        if (known == null) {
            known = Optional.ofNullable(workedOut(item));
            if (PRODUCTS.size() < KINDS) PRODUCTS.put(item, known);
        }
        return known.orElse(null);
    }

    private static Product workedOut(String item) {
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
    /**
     * How many pieces somebody makes in the hand out of what the fire has given: all that the pack pays for, as long as the house takes more of them than
     * lie in the packs.
     * @param runs crafts that the pack pays for, @param each pieces that come out of one, @param left that the house still takes, @param packs those that somebody has
     */
    static int byHand(int runs, int each, int left, int packs) { return Math.max(0, Math.min(runs, Math.ceilDiv(left - packs, each))) * each; }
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
        int unit = brick(product), load = Math.min(batch, have);
        if (free > 1 || more) load = Math.min(load, Math.clamp(have / Math.max(1, free), unit, Math.ceilDiv(LEAST, unit) * unit));
        return load < unit ? batch : load / unit * unit;
    }

    /**
     * The most that goes into one furnace when only a few pieces are left for the row. In a scene of the 25th the last eight stones of a house
     * went into one of eleven furnaces, and the crew stood 1,600 ticks for them.
     * @param open pieces that still have to burn, @param row furnaces that the site has
     */
    static int last(int open, Product product, int row) {
        int unit = brick(product);
        return Math.ceilDiv(Math.max(1, open), unit * Math.max(1, row)) * unit;
    }

    private static int brick(Product product) { return whole(product.id()) ? Math.max(4, product.unit()) : product.unit(); }

    /**
     * The load when more lies at the site than all its furnaces take in full coals: at least eight and up to sixteen into each. At a lodge of
     * the 25th half of all loads were four stones, and between two of them the furnace stood empty while others had a hundred in their packs.
     * Whoever comes by still takes the first ones out while the rest burns. No furnace gets more than its share of what is left: at another
     * lodge the last stones lay in a few loads of sixteen for 3,400 ticks while ten furnaces stood empty.
     * @param open pieces that still have to burn, @param row furnaces that the site has
     */
    static int full(int open, Product product, int have, int free, int row) {
        int unit = brick(product), most = Math.clamp(Math.ceilDiv(open, Math.max(1, row)), LEAST, MOST);
        int load = Math.min(Math.min(open, have), Math.clamp(have / Math.max(1, free), Math.ceilDiv(LEAST, unit) * unit, Math.ceilDiv(most, unit) * unit));
        return load < unit ? Math.min(open, Math.max(have, 1)) : load / unit * unit;
    }

    /**
     * Stones in one pack that pay for one more furnace: its own eight and a coal's worth. While the wall waits four are enough, which is one stack
     * of bricks. Whoever came with twelve put them on top of others before, and calculated on the stones of five lodges of the 25th the first
     * 112 bricks were out some 200 ticks later for it. From twenty on one more saved nothing there.
     * @param standing furnaces that the site has
     */
    static int price(boolean hurried, int standing) { return ROCK + (hurried && standing < ENOUGH ? 4 : LEAST); }

    /** Whether so many raw pieces at the site fill all of its free furnaces, and those that it still sets up. */
    static boolean crowded(int lying, int free, int coming) { return lying > 0 && lying >= LEAST * (Math.max(0, free) + Math.max(0, coming)); }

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

    /**
     * Pieces that a furnace still gets through with what is in it. One board is a stone and a half, and lit one by one sixteen stones had wood
     * for twenty-four. The books of the crew said that eight of them lay there in the cold.
     * @param count in the slot, @param flame what is left of the one that burns, @param arrow how far the piece on top is, both from 0 to 1 and as the menu shows them
     */
    static int burns(String fuel, int count, float flame, float arrow) {
        boolean coal = "coal".equals(fuel) || "charcoal".equals(fuel);
        return (int) ((count + flame) * (coal ? COAL_TICKS : PLANK_TICKS) / COOK_TICKS + arrow + 0.01f);
    }

    /** Ticks until the last of so much fuel leaves the slot, which takes any other kind from then on. Same measures as above. */
    static int slot(String fuel, int count, float flame) {
        return count == 0 ? 0 : Math.round((count - 1 + flame) * ("coal".equals(fuel) || "charcoal".equals(fuel) ? COAL_TICKS : PLANK_TICKS)) + 1;
    }

    /**
     * Raw pieces that go into a furnace without any wood, which somebody else brings: all that the pack has, up to {@code most} in the
     * furnace. Stones go in by fours, whatever lies there half burnt, so that no odd one stays behind in the pack: at the end of a scene of the
     * 25th the last four lay in three packs, and nobody could burn them. Nobody bends down four times for four of them either.
     * @param have in the pack, @param open pieces that still have to burn, @param inside what lies in that furnace already
     */
    static int unlit(Product product, int have, int open, int inside, int most) {
        int unit = brick(product), all = Math.min(Math.min(have, Math.ceilDiv(Math.max(0, open), unit) * unit), most - inside);
        return Math.max(0, all < unit && all < have ? 0 : fours(product, all));
    }

    /** So many pieces of a load that none is left over at the bench. The few that make no whole one stay together. */
    static int fours(Product product, int pieces) { return pieces < brick(product) ? pieces : pieces / brick(product) * brick(product); }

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
