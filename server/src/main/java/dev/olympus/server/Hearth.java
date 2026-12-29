package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.HomeStores.Building;
import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Up to eight furnaces beside a finished house, in which stone and glass for the next one burn while nobody waits for it. A piece takes ten seconds, and at a
 * house of the 26th the crew stood from the 300th to the 900th block for bricks and panes with 22 to 25 furnaces full. In a model of three lodges 200 stones and
 * 96 panes that are done save 1,050 ticks. Whoever brings a load to the house takes stones or sand and something to burn out of its boxes, fills
 * the row in one round and goes, and the next one takes out what is done. Nobody waits, nobody comes for it from afar or after dusk, and the furnaces inside of
 * houses are left alone. A village has one row, however many houses it gets. It stands at the corner farthest from the doors, all of it within the arm's reach
 * of one place.
 */
final class Hearth {
    /**
     * What burns ahead, the most useful first. Of thirteen drawings all have glass, 67 pieces in the middle one, and four have stone, 202 to 1,076 pieces.
     * What a house does not take waits for the next one. A house of deepslate, sandstone or terracotta gets nothing out of it but its panes.
     */
    static final Map<String, Integer> GOALS;
    static {
        var goals = new LinkedHashMap<String, Integer>();
        goals.put("glass", 96);
        goals.put("stone", 200);
        GOALS = java.util.Collections.unmodifiableMap(goals);
    }
    /** Furnaces of one village, and pieces in one of them: all goals fit into one round, and nobody opens one for less than two coals. */
    static final int ROW = 8, MOST = 40, SOME = 2 * SmeltPlan.LEAST;
    /** Blocks to the house for somebody who has no load, and for somebody with a load for another house of the village. */
    static final int CLOSE = 16, PAST = 48;
    private static final String BENCH = "crafting_table";
    /** Coal that stays in the pack for torches, and boards for tools. A log counts as four. */
    private static final int OWN_COAL = 4, OWN_BOARDS = 48;
    /** Blocks from the walls to the row, and from the place in front of it to where somebody goes on without a way of their own. */
    private static final int OFF = 3, BESIDE = 6;
    /** Blocks to a corner without a row from which somebody looks for ground there, and how far round the corner. No place inside of the house is that close to one. */
    private static final double VIEW = 4.5;
    private static final int ROUND = 3;

    record Fill(String product, String raw, int pieces, SmeltPlan.Fuel fuel) {}

    /**
     * One round at the row.
     * @param share pieces in each furnace, @param furnaces new ones to make for it, @param due what it takes out of the boxes
     */
    record Round(int share, int furnaces, Map<String, Integer> due) {}

    private Hearth() {}

    /** The place by which the furnaces of this house are known, see {@link KilnLoads}. A building site has its lowest corner for that. */
    static Cell of(Building house) { return new Cell(house.max().getX(), house.min().getY(), house.max().getZ()); }

    /**
     * The house of the village that has the row beside it: where one stands or somebody goes to set it up, and otherwise where most lies in the boxes. A house
     * that is finished later gets none, even when more lies in there by then, or when nobody gets into the first one for a while.
     * @param all finished houses, @param homes those with boxes that somebody can use now, @param house one of the village, @param lit whether a row is there or on its way
     */
    static Building village(List<Building> all, List<HomeStores.Shelves> homes, Building house, java.util.function.Predicate<Building> lit) {
        var at = new BlockPos((house.min().getX() + house.max().getX()) / 2, house.min().getY(), (house.min().getZ() + house.max().getZ()) / 2);
        return all.stream().filter(one -> one.distance(at) <= HomeStores.LENT && lit.test(one)).findFirst()
                .orElseGet(() -> homes.stream().filter(one -> one.house().distance(at) <= HomeStores.LENT)
                        .max(java.util.Comparator.comparingInt(one -> sum(one.goods()))).map(HomeStores.Shelves::house).orElse(house));
    }

    private static boolean coal(String item) { return item.equals("coal") || item.equals("charcoal"); }
    private static int boards(String item) { return HouseEnvelope.family(item, "_planks") ? 1 : item.endsWith("_log") && HouseEnvelope.log(item) ? 4 : 0; }
    private static String wood(String item) { return item.endsWith("_planks") ? item.substring(0, item.length() - 7) : CraftPlan.logFamily(item); }
    /** Boards that burn as long as one of these, rounded down. */
    private static int burns(String item) { return coal(item) ? 5 : boards(item); }

    /**
     * What stays in a pack. A furnace and a bench are there to be set down. The boards for tools come out of the logs when there are some. Asked before anything comes out of the
     * boxes: somebody without a log took fifteen for the fire, kept twelve of them for tools, and brought those back.
     */
    static Map<String, Integer> own(Map<String, Integer> held) {
        int logs = held.entrySet().stream().filter(e -> boards(e.getKey()) == 4).mapToInt(e -> 4 * e.getValue()).sum();
        var own = new HashMap<String, Integer>();
        held.forEach((item, count) -> own.put(item, Math.min(count, item.equals("furnace") || item.equals(BENCH) ? 0 : coal(item) ? OWN_COAL : boards(item) == 4 ? Math.ceilDiv(OWN_BOARDS, 4)
                : boards(item) == 1 ? Math.max(0, OWN_BOARDS - logs) : Stockpile.own(item))));
        return own;
    }

    /** What is in the pack beyond that. */
    static Map<String, Integer> spare(Map<String, Integer> held, Map<String, Integer> own) {
        var spare = new HashMap<String, Integer>();
        held.forEach((item, count) -> { if (count > own.getOrDefault(item, 0)) spare.put(item, count - own.getOrDefault(item, 0)); });
        return spare;
    }

    /** Pieces of each raw material that still go into the fire out of these heaps. */
    private static Map<String, Integer> open(Map<String, Integer> held, Map<String, Integer> goods, Map<String, Integer> made) {
        var open = new LinkedHashMap<String, Integer>();
        for (var goal : GOALS.entrySet()) {
            var raw = SmeltPlan.product(goal.getKey()).raw().stream()
                    .max(java.util.Comparator.comparingInt(id -> held.getOrDefault(id, 0) + goods.getOrDefault(id, 0))).orElseThrow();
            int count = Math.min(held.getOrDefault(raw, 0) + goods.getOrDefault(raw, 0), goal.getValue() - made.getOrDefault(goal.getKey(), 0));
            if (count >= SmeltPlan.LEAST) open.put(raw, count - count % SmeltPlan.LEAST);
        }
        return open;
    }

    private static int sum(Map<String, Integer> pieces) { return pieces.values().stream().mapToInt(Integer::intValue).sum(); }
    private static int full(Map<String, Integer> pieces, int share) { return pieces.values().stream().mapToInt(count -> Math.ceilDiv(count, share)).sum(); }

    /**
     * What somebody at the house can burn out of the pack and the boxes, or null when it is not enough for one furnace. Coal goes first, then the wood in which the
     * next house is not drawn. The boards of its own wood come last: the site would burn the same ones for the same pieces later on.
     * @param held what the pack can spare, @param goods what lies in the houses, @param made pieces that are done or burn, @param free furnaces with nothing in the fire,
     * @param missing more that the row has room for, @param slots stacks that this one can take out of the boxes, @param main wood of the next house
     */
    static Round round(Map<String, Integer> held, Map<String, Integer> goods, Map<String, Integer> made, int free, int missing, int slots, String main) {
        for (int most = ROW * MOST; most >= MOST; most -= MOST) {
            var round = round(held, goods, made, free, missing, main, most);
            if (round == null || round.due.values().stream().mapToInt(count -> Math.ceilDiv(count, 64)).sum() <= slots) return round;
        }
        return null;
    }

    /** @param limit pieces at the most, so that all of it fits into the pack */
    private static Round round(Map<String, Integer> held, Map<String, Integer> goods, Map<String, Integer> made, int free, int missing, String main, int limit) {
        int rock = held.getOrDefault("cobblestone", 0) + goods.getOrDefault("cobblestone", 0);
        // A new furnace takes its stones first, but no more of them than what one with something in it is worth.
        int carried = Math.min(missing, held.getOrDefault("furnace", 0)), want = Math.min(limit / MOST, full(open(held, goods, made), MOST));
        int furnaces = Math.clamp(Math.min(want - free - carried, rock / SmeltPlan.ROCK), 0, missing - carried), row = free + carried + furnaces;
        var left = new HashMap<>(goods);
        left.merge("cobblestone", -SmeltPlan.ROCK * furnaces, Integer::sum);
        int fuel = 0;
        for (var item : union(held, goods)) fuel += burns(item) * (held.getOrDefault(item, 0) + goods.getOrDefault(item, 0));
        // One board burns a piece and a half, and one more goes into each furnace since it takes one kind.
        int most = Math.min(Math.min(limit, MOST * row), Math.max(0, fuel - Math.min(row, Math.ceilDiv(3 * fuel, 2 * SOME))) * 3 / 2);
        var pieces = open(held, left, made);
        for (var e : pieces.entrySet()) {
            e.setValue(Math.min(e.getValue(), most - most % SmeltPlan.LEAST));
            most -= e.getValue();
        }
        int all = sum(pieces);
        if (all < SmeltPlan.LEAST) return null;
        int share = Math.clamp(Math.ceilDiv(Math.ceilDiv(all, row), SmeltPlan.LEAST) * SmeltPlan.LEAST, SOME, MOST);
        while (share < MOST && full(pieces, share) > row) share += SmeltPlan.LEAST;
        var due = new LinkedHashMap<String, Integer>();
        int open = Math.ceilDiv(2 * all, 3) + full(pieces, share);
        pieces.merge("cobblestone", SmeltPlan.ROCK * furnaces, Integer::sum);
        pieces.forEach((raw, count) -> take(due, raw, count, held, goods));
        // Furnaces are made at a bench, and few carry one: the first with stones in an owner's case had to leave them all, and the fire was lit 3,000 ticks later.
        int bench = furnaces > 0 && !held.containsKey(BENCH) ? 4 : 0;
        for (var item : union(held, goods).stream().filter(item -> burns(item) > 0).sorted(java.util.Comparator.<String>comparingInt(item -> coal(item) ? 0 : wood(item).equals(main) ? 2 : 1)
                .thenComparing(item -> boards(item) == 4).thenComparing(item -> item)).toList()) {
            if (open <= 0 && (bench == 0 || coal(item))) continue;
            if (!coal(item)) {
                open += bench;
                bench = 0;
            }
            int count = Math.min(Math.ceilDiv(open, burns(item)), held.getOrDefault(item, 0) + goods.getOrDefault(item, 0));
            take(due, item, count, held, goods);
            open -= burns(item) * count;
        }
        return new Round(share, furnaces, due);
    }

    private static java.util.TreeSet<String> union(Map<String, Integer> held, Map<String, Integer> goods) {
        var all = new java.util.TreeSet<>(held.keySet());
        all.addAll(goods.keySet());
        return all;
    }

    private static void take(Map<String, Integer> due, String item, int count, Map<String, Integer> held, Map<String, Integer> goods) {
        int open = Math.min(count - held.getOrDefault(item, 0), goods.getOrDefault(item, 0));
        if (open > 0) due.merge(item, open, Integer::sum);
    }

    /**
     * The next load out of what the pack can spare, or null when it has none.
     * @param share pieces in one furnace, @param main wood of the next house, whose boards burn when nothing else does
     */
    static Fill fill(Map<String, Integer> held, Map<String, Integer> made, int share, String main) {
        var fuels = new HashMap<String, Integer>();
        for (var item : held.keySet()) if ((coal(item) || boards(item) == 1) && held.getOrDefault(item, 0) > 0) fuels.put(item, held.getOrDefault(item, 0));
        for (var load : open(held, Map.of(), made).entrySet()) {
            // A coal burns eight. Five sizes at most.
            for (int pieces = Math.min(share, load.getValue()); pieces >= SmeltPlan.LEAST; pieces -= SmeltPlan.LEAST) {
                var fuel = SmeltPlan.fuel(pieces, fuels, board -> board.equals(main + "_planks")).orElse(null);
                if (fuel != null) return new Fill(load.getKey().equals("cobblestone") ? "stone" : "glass", load.getKey(), pieces, fuel);
            }
        }
        return null;
    }

    /** What to saw for the raw pieces in this pack and how often, when coal and boards do not burn all of them. Null when they do, or without logs. */
    static Map.Entry<String, Integer> saw(Map<String, Integer> held, Map<String, Integer> made, int share, String main) {
        var pieces = open(held, Map.of(), made);
        int open = Math.ceilDiv(2 * sum(pieces), 3) + full(pieces, share);
        for (var item : held.keySet()) if (boards(item) != 4) open -= burns(item) * held.getOrDefault(item, 0);
        if (pieces.isEmpty() || open <= 0) return null;
        var log = log(held, main);
        return log == null ? null : Map.entry(wood(log) + "_planks", Math.min(Math.min(64, held.get(log)), Math.ceilDiv(open, 4)));
    }

    /** Four boards of one wood, enough for a bench. What stays in the pack for tools is good for this. */
    static boolean boards(Map<String, Integer> pack) { return pack.entrySet().stream().anyMatch(e -> boards(e.getKey()) == 1 && e.getValue() >= 4); }

    /** The log to saw next, of the wood of the next house only when there is no other. */
    static String log(Map<String, Integer> held, String main) {
        return held.keySet().stream().filter(item -> boards(item) == 4 && held.get(item) > 0)
                .min(java.util.Comparator.<String, Boolean>comparing(item -> wood(item).equals(main)).thenComparing(item -> item)).orElse(null);
    }

    /** What is done in the boxes, in the furnaces and in this pack, by product. */
    static Map<String, Integer> made(Map<String, Integer> goods, Map<String, Integer> burning, Map<String, Integer> held) {
        var made = new HashMap<String, Integer>();
        for (var product : GOALS.keySet())
            made.put(product, goods.getOrDefault(product, 0) + burning.getOrDefault(product, 0) + held.getOrDefault(product, 0));
        return made;
    }

    /** What this one could burn here now, or null. Changes nothing. @param goods what lies in the houses */
    static Round round(EntityPlayerMPFake p, Tasks tasks, Building house, Map<String, Integer> goods, String main) {
        var loads = tasks.claims().loads;
        var home = of(house);
        var row = loads.row(home, p.level().getServer().getTickCount());
        var held = SchematicSupply.held(p);
        var made = made(goods, loads.holding(home), held);
        int slots = (int) p.getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count() - HouseTrip.SPARE;
        return round(spare(held, own(held)), goods, made, row.done() + row.empty(), Math.max(0, ROW - row.standing()), slots, main);
    }

    /** Something to do here for this one. Changes nothing. */
    static boolean wants(EntityPlayerMPFake p, Tasks tasks, Building house, Map<String, Integer> goods, String main) {
        return done(p, tasks.claims().loads, of(house), p.level().getServer().getTickCount()) != null || round(p, tasks, house, goods, main) != null;
    }

    /**
     * The next step at the row out of the pack, or null when nothing is left to do for this one. Looks at the furnaces of the crew, and at the walls of the house for
     * the first one.
     * @param share pieces in one furnace, @param own what stays in the pack
     */
    static Skill next(EntityPlayerMPFake p, Tasks tasks, Building house, Map<String, Integer> goods, String main, int share, Map<String, Integer> own, Corner at) {
        var loads = tasks.claims().loads;
        Cell home = of(house), here = SiteKiln.cell(p.blockPosition());
        int now = p.level().getServer().getTickCount();
        var done = done(p, loads, home, now);
        var pack = SchematicSupply.held(p);
        var made = made(goods, loads.holding(home), pack);
        var held = spare(pack, own);
        var saw = saw(held, made, share, main);
        var fill = fill(held, made, share, main);
        if (done == null && fill == null && saw == null) return null;
        // Round the outside first. From the other side of the house the navigator took the open door for the way through, and three of four never got here.
        var front = loads.front(home, here);
        boolean stands = front != null;
        if (!stands && at.outside == null) at.outside = corner(house, new HouseGround(p.level(), tasks.homes.sight(house)), at.shut);
        var place = stands ? SiteKiln.pos(front) : at.outside;
        if (place == null) return null;
        double away = Math.hypot(place.getX() - here.x(), place.getZ() - here.z());
        if (away > (stands ? BESIDE : VIEW)) return stands ? HouseTrip.to(tasks, p, place, OFF - 0.5) : HouseTrip.round(tasks, p, house, place, VIEW);
        if (done != null) return new KilnVisit(tasks, done, KilnMenu.empty(loads, done));
        if (saw != null) return tasks.craft(new FrameKit.Batch("planks", saw.getKey(), saw.getValue(), Map.of()));
        if (loads.free(home, here, now) instanceof KilnLoads.Kiln kiln) {
            loads.keep(kiln);
            return new KilnVisit(tasks, kiln, KilnMenu.fill(loads, kiln, fill.product(), fill.raw(), fill.pieces(), fill.fuel()));
        }
        int missing = ROW - loads.count(home, now);
        boolean carries = pack.getOrDefault("furnace", 0) > 0;
        if (missing <= 0 || Workshop.waiting(tasks.claims(), p, true) || !loads.install(home, p.getUUID(), ROW, now, carries)) return null;
        if (!carries) {
            int furnaces = Math.min(Math.min(missing, full(open(held, Map.of(), made), share)), held.getOrDefault("cobblestone", 0) / SmeltPlan.ROCK);
            if (furnaces < 1) return null;
            if (!pack.containsKey(BENCH) && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) {
                String log = boards(pack) ? null : log(pack, main);
                if (boards(pack) || log != null) return log == null ? tasks.craft(BENCH, 1) : tasks.craft(new FrameKit.Batch("planks", wood(log) + "_planks", 1, Map.of()));
            }
            return Workshop.craft(tasks, p, p.getDirection(), "furnace", furnaces);
        }
        if (!stands && at.feet == null) at.feet = footing(p, house, place);
        var feet = stands ? place : at.feet;
        var spot = feet == null || Math.hypot(feet.getX() - here.x(), feet.getZ() - here.z()) > 0.9 ? null : spot(tasks, p, house);
        if (spot != null) return tasks.place("furnace", spot).portableKiln();
        if (feet != null && Math.hypot(feet.getX() - here.x(), feet.getZ() - here.z()) > 0.9) return new Walk(feet, 0.6);
        // Nothing fits in there. The next corner has other ground.
        return !stands && at.next() ? next(p, tasks, house, goods, main, share, own, at) : null;
    }

    /** The corner of the house to which one trip goes while there is no row, where the feet go there, and the corners that were no good. */
    static final class Corner {
        private final java.util.Set<BlockPos> shut = new java.util.HashSet<>();
        private BlockPos outside, feet;

        /** This one is no good. Whether there is another one. */
        boolean next() {
            if (outside == null) return false;
            shut.add(outside);
            outside = feet = null;
            return shut.size() < 4;
        }
    }

    /**
     * Where somebody stands for a new row: of the ground in view round the corner the place with the most room beside it, and of those the nearest to the corner. The corner itself
     * is only a point three blocks off the walls. At five of eight houses of the 29th December in world 6 there was a tree on it, two blocks lower than the floor of the
     * house. Everybody walked to a point in the air until the way ran out, and 119 sand lay in the boxes at the order.
     */
    private static BlockPos footing(EntityPlayerMPFake p, Building house, BlockPos corner) {
        var terrain = new NavigationTerrain(p);
        return footing(house.min(), house.max(), corner, (x, z) -> {
            var floor = terrain.at(new NavigationRoute.Cell(x, z));
            if (!floor.usable()) return null;
            // Not on the lowest leaves of a tree or on a trunk that lies there. Somebody with eight furnaces walked round such a leaf until the time was over.
            var on = p.level().getBlockState(BlockPos.containing(x + 0.5, floor.y() - 0.01, z + 0.5));
            return on.is(BlockTags.LEAVES) || on.is(BlockTags.LOGS) ? null : (Integer) (int) Math.floor(floor.y());
        });
    }

    /** @param floors where the feet stand in a column, or null where nobody can stand or nobody sees it */
    static BlockPos footing(BlockPos min, BlockPos max, BlockPos corner, java.util.function.BiFunction<Integer, Integer, Integer> floors) {
        BlockPos best = null;
        int most = 0;
        double least = Double.MAX_VALUE;
        for (int x = corner.getX() - ROUND; x <= corner.getX() + ROUND; x++) for (int z = corner.getZ() - ROUND; z <= corner.getZ() + ROUND; z++) {
            int off = Math.max(Math.max(min.getX() - x, x - max.getX()), Math.max(min.getZ() - z, z - max.getZ()));
            // One lane stays free between the walls and the row.
            if (off < OFF || !(floors.apply(x, z) instanceof Integer y)) continue;
            int room = Math.max(room(floors, x, y, z, 1, 0), room(floors, x, y, z, 0, 1));
            double far = Math.hypot(x - corner.getX(), z - corner.getZ());
            if (room < most || room == most && far >= least) continue;
            best = new BlockPos(x, y, z);
            most = room;
            least = far;
        }
        return best;
    }

    /** Columns to both sides along the row, as many as a row of two high needs. */
    private static int room(java.util.function.BiFunction<Integer, Integer, Integer> floors, int x, int y, int z, int dx, int dz) {
        int room = 0;
        for (int way = -1; way <= 1; way += 2) {
            var side = new Integer[RowReach.SIDE];
            for (int i = 0; i < side.length; i++) side[i] = floors.apply(x + way * (i + 1) * dx, z + way * (i + 1) * dz);
            room += RowReach.open(y, side);
        }
        return Math.min(ROW / 2 - 1, room);
    }

    /** The next place in the row in front of this one, between them and the house. The side that has a furnace in the middle goes on. */
    private static BlockPos spot(Tasks tasks, EntityPlayerMPFake p, Building house) {
        var here = p.blockPosition();
        var sides = List.of(here.getZ() > house.min().getZ() ? Direction.NORTH : Direction.SOUTH, here.getX() > house.min().getX() ? Direction.WEST : Direction.EAST);
        for (var side : sides) if (tasks.claims().loads.known(SiteKiln.cell(here.relative(side)))) return Workshop.along(tasks, p, side, at -> true, at -> true);
        for (var side : sides) if (Workshop.along(tasks, p, side, at -> true, at -> true) instanceof BlockPos spot) return spot;
        return null;
    }

    private static KilnLoads.Kiln done(EntityPlayerMPFake p, KilnLoads loads, Cell home, int now) {
        var here = SiteKiln.cell(p.blockPosition());
        var done = loads.done(home, here, now);
        // What is in one from before a restart nobody knows without a look. Whatever is done there comes along.
        if (done == null) return p.getInventory().getFreeSlot() >= 0 ? loads.unseen(home, here, now) : null;
        return MenuActions.hasRoom(p, new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(done.product())), Math.min(64, done.total()))) ? done : null;
    }

    private static BlockPos corner(Building house, HouseGround ground, java.util.Set<BlockPos> shut) {
        var doors = new java.util.ArrayList<BlockPos>();
        // Only the walls and the first levels, where a door leads out.
        for (var at : BlockPos.betweenClosed(house.min(), house.max().atY(Math.min(house.max().getY(), house.min().getY() + 3))))
            if ((at.getX() == house.min().getX() || at.getX() == house.max().getX() || at.getZ() == house.min().getZ() || at.getZ() == house.max().getZ())
                    && ground.door(HouseGround.cell(at))) doors.add(at.immutable());
        return corner(house.min(), house.max(), doors, shut);
    }

    /** Outside the corner that is farthest from the nearest door, and not one of those that were no good. */
    static BlockPos corner(BlockPos min, BlockPos max, List<BlockPos> doors, java.util.Set<BlockPos> shut) {
        BlockPos best = null;
        double most = -1;
        for (int x : new int[]{max.getX() + OFF, min.getX() - OFF}) for (int z : new int[]{max.getZ() + OFF, min.getZ() - OFF}) {
            double far = doors.stream().mapToDouble(door -> Math.hypot(door.getX() - x, door.getZ() - z)).min().orElse(0);
            var outside = new BlockPos(x, min.getY() + 1, z);
            if (far <= most || shut.contains(outside)) continue;
            most = far;
            best = outside;
        }
        return best;
    }
}
