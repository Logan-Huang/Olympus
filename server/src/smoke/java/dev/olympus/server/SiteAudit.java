package dev.olympus.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Judges building sites by what a visitor could check: blocks, containers, packs, leases and the receipts on disk. It never
 * asks a crew, a project status or the dashboard, so it can tell when those call a site finished too early.
 * The snapshot of the ground before play is kept in a file, so the same audit goes on after a restart.
 * Test-only: it reads blocks nobody has seen. Never use it from the shipped builder.
 */
final class SiteAudit {
    enum Flaw {
        /** A planned block is missing or wrong. */
        PLAN,
        /** Something stands where the drawing has explicit air. */
        SPACE,
        /** Two chests drawn side by side do not open as one with 54 slots. */
        CHEST,
        /** Snow lies under the roof of the finished house. */
        SNOW,
        /** The snow on top of the house is not as deep as the weather left it. */
        ROOF,
        /** A block nobody planned stands beside the site and was not there before play. */
        LEFTOVER,
        /** The same, further away than the yard: a lone kiln or bench in the field. */
        STRAY,
        /** Ground that was there before play is gone. */
        GROUND,
        /** A finished site still holds a cell. */
        CLAIM,
        /** A finished site still holds its yard, or one order holds two. */
        YARD,
        /** The receipts on disk do not name each order exactly once, where and as it was given. */
        ORDER,
        /** More material came out than went in, or some is gone. */
        LEDGER
    }

    record Problem(Flaw flaw, BlockPos at, String text) {
        @Override public String toString() { return flaw + (at == null ? "" : " " + at.toShortString().replace(" ", "")) + " " + text; }
    }

    /** One order as it was given. Its identity comes from here after a restart, never from the receipt under test. */
    record Order(String name, String fingerprint, int x, int y, int z, int targets) {
        BlockPos origin() { return new BlockPos(x, y, z); }
        String key() { return fingerprint + "@" + x + "," + y + "," + z; }
    }

    /** Items worth the same material, such as a log and four planks. {@code spare} units may be gone, for fuel. */
    record Material(String name, Map<String, Double> units, double spare) {}

    private record House(Order order, SchematicPlan plan) {}
    private record Saved(int[] low, int[] high, List<String> palette, int[] cells, Map<String, Integer> snow,
                         List<Order> orders, Map<String, Double> stock) {}

    /** A crew works at most this far outside the footprint. What lies beyond belongs to the field. */
    private static final int YARD = 6, FIELD = 16, UNDER = 8, OVER = 12;

    private final ServerLevel level;
    private final List<House> houses = new ArrayList<>();
    private final List<Material> materials;
    private BlockPos low, high;
    private BlockState[] before;
    /** The least snow each roof cell may carry: what lay there before play or was seen on it since. */
    private final Map<BlockPos, Integer> snow = new HashMap<>();
    private final Map<BlockPos, Problem> shovelled = new LinkedHashMap<>();
    private final Map<String, Double> stock = new TreeMap<>();

    SiteAudit(ServerLevel level, List<Material> materials) {
        this.level = level;
        this.materials = List.copyOf(materials);
    }

    void house(SchematicPlan plan, BlockPos origin) {
        houses.add(new House(new Order(plan.name, plan.fingerprint, origin.getX(), origin.getY(), origin.getZ(), plan.targets.size()), plan));
    }

    List<Order> orders() { return houses.stream().map(House::order).toList(); }

    // ---- Before play ----

    /** Remember the ground, the snow and everything of worth, right before the first order. */
    void remember() {
        frame();
        before = new BlockState[volume()];
        for (int i = 0; i < before.length; i++) before[i] = level.getBlockState(cell(i));
        for (var house : houses) for (var top : roof(house)) snow.put(top, layers(level.getBlockState(top)));
        stock.putAll(worth());
    }

    /** Test weather: snow falls on this cell. A roof keeps it, a room must be cleared of it. */
    void fall(BlockPos pos, int layers) {
        level.setBlockAndUpdate(pos, Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, layers));
        if (snow.containsKey(pos)) snow.put(pos.immutable(), layers);
    }

    void save(Path file) {
        var palette = new LinkedHashMap<BlockState, Integer>();
        var cells = new int[before.length];
        for (int i = 0; i < cells.length; i++) cells[i] = palette.computeIfAbsent(before[i], s -> palette.size());
        var tops = new HashMap<String, Integer>();
        snow.forEach((pos, n) -> tops.put(String.valueOf(pos.asLong()), n));
        try {
            Files.writeString(file, new Gson().toJson(new Saved(new int[]{low.getX(), low.getY(), low.getZ()},
                    new int[]{high.getX(), high.getY(), high.getZ()}, palette.keySet().stream().map(BlockStateParser::serialize).toList(),
                    cells, tops, orders(), stock)));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    /** The orders as given before the restart. Load the drawings, add the houses, then {@link #restore}. */
    static List<Order> orders(Path file) { return read(file).orders(); }

    void restore(Path file) {
        var saved = read(file);
        if (!saved.orders().equals(orders())) throw new AssertionError("The drawings changed: " + saved.orders() + " are now " + orders());
        low = new BlockPos(saved.low()[0], saved.low()[1], saved.low()[2]);
        high = new BlockPos(saved.high()[0], saved.high()[1], saved.high()[2]);
        var palette = saved.palette().stream().map(SiteAudit::parse).toList();
        before = new BlockState[saved.cells().length];
        for (int i = 0; i < before.length; i++) before[i] = palette.get(saved.cells()[i]);
        saved.snow().forEach((pos, n) -> snow.put(BlockPos.of(Long.parseLong(pos)), n));
        stock.putAll(saved.stock());
    }

    private static Saved read(Path file) {
        try {
            return new Gson().fromJson(Files.readString(file), Saved.class);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    // ---- During play ----

    /** Roof snow only ever grows by weather. Look at it every second or so, at most one house top at a time. */
    void watch() {
        for (var house : houses) for (var top : roof(house)) {
            int now = layers(level.getBlockState(top)), least = snow.getOrDefault(top, 0);
            // A cell counts from the moment the roof under it is there.
            if (!right(house, top.below())) continue;
            if (now < least) shovelled.putIfAbsent(top, new Problem(Flaw.ROOF, top, "had " + least + " layers of snow, now " + now));
            else snow.put(top, now);
        }
    }

    /** Blocks that stand on or beside the site and are neither planned nor from before play. */
    List<BlockPos> temporary() {
        var found = new ArrayList<BlockPos>();
        for (var problem : ground()) if (problem.flaw() == Flaw.LEFTOVER) found.add(problem.at());
        for (var house : houses) for (var problem : plan(house)) if (problem.flaw() == Flaw.SPACE) found.add(problem.at());
        return found;
    }

    /** Free cells on a planned floor under a planned roof, whether that roof stands yet or not. */
    List<BlockPos> rooms(Order order) {
        var house = house(order);
        var cells = house.plan().model.cells();
        int layer = house.plan().width() * house.plan().length();
        var found = new ArrayList<BlockPos>();
        for (int i = layer; i < cells.length; i++)
            if (!drawn(house.plan(), cells[i]) && drawn(house.plan(), cells[i - layer]) && indoors(house.plan(), i)) found.add(at(house, i));
        return found;
    }

    /** Planned blocks that stand. */
    int standing(Order order) {
        var house = house(order);
        int n = 0;
        for (var t : house.plan().targets) if (right(house, order.origin().offset(t.x(), t.y(), t.z()))) n++;
        return n;
    }

    // ---- Afterwards ----

    /** The house itself: every planned block, every room, paired chests and the snow. */
    List<Problem> plan(Order order) { return plan(house(order)); }

    /**
     * What a site that calls itself finished must pass at that very moment, whoever says so. The furnaces and the table that
     * both crews use may stay while the other house still needs them. Once that one is done too, {@link #all} finds them.
     */
    List<Problem> finished(Order order, boolean shared) {
        var found = new ArrayList<>(plan(order));
        for (var problem : ground()) if (nearest(problem.at()) == house(order) && problem.flaw() == Flaw.LEFTOVER
                && !(shared && workshop(level.getBlockState(problem.at())))) found.add(problem);
        return found;
    }

    List<Problem> finished(Order order) { return finished(order, false); }

    /** These have books of their own, see {@link KilnArchive} and {@link TableBook}. The receipt of a house need not name them. */
    static boolean workshop(BlockState state) { return state.is(Blocks.FURNACE) || state.is(Blocks.CRAFTING_TABLE); }

    /** Ground from before play that is gone. */
    List<Problem> dug() { return ground().stream().filter(p -> p.flaw() == Flaw.GROUND).toList(); }

    /** Everything, once all orders are done and the crews have had a moment to walk off. */
    List<Problem> all(Claims claims, List<ConstructionJob> jobs, Path receipts) {
        var found = new ArrayList<Problem>();
        for (var house : houses) found.addAll(plan(house));
        found.addAll(ground());
        found.addAll(leases(claims, jobs));
        found.addAll(receipts(receipts, true));
        found.addAll(ledger());
        return found;
    }

    private List<Problem> plan(House house) {
        var found = new ArrayList<Problem>();
        var plan = house.plan();
        var origin = house.order().origin();
        for (var t : plan.targets) {
            var pos = origin.offset(t.x(), t.y(), t.z());
            if (!right(house, pos)) found.add(new Problem(Flaw.PLAN, pos, "wants " + text(plan.state(t)) + ", has " + text(level.getBlockState(pos))));
        }
        for (var half : pairs(house)) {
            var state = level.getBlockState(half);
            var box = state.is(Blocks.CHEST) ? ChestBlock.getContainer((ChestBlock) Blocks.CHEST, state, level, half, false) : null;
            if (box == null || box.getContainerSize() != 54)
                found.add(new Problem(Flaw.CHEST, half, box == null ? "does not open" : "opens with " + box.getContainerSize() + " slots"));
        }
        var cells = plan.model.cells();
        for (int i = 0; i < cells.length; i++) {
            var pos = at(house, i);
            var state = level.getBlockState(pos);
            if (state.isAir() || drawn(plan, cells[i])) continue;
            // Between a planned block below and one above is a room, however low. Weather cannot reach it any more.
            if (state.is(Blocks.SNOW)) {
                if (indoors(plan, i)) found.add(new Problem(Flaw.SNOW, pos, layers(state) + " layers under the roof"));
            } else if (cells[i] >= 0 && plan.entries[cells[i]].mode() == SchematicPlan.Mode.AIR || state != old(pos))
                found.add(new Problem(Flaw.SPACE, pos, "should be empty, has " + text(state)));
        }
        for (var top : roof(house)) {
            int now = layers(level.getBlockState(top)), least = snow.getOrDefault(top, 0);
            if (shovelled.containsKey(top)) found.add(shovelled.get(top));
            else if (right(house, top.below()) && now != least)
                found.add(new Problem(Flaw.ROOF, top, "had " + least + " layers of snow, now " + now));
        }
        return found;
    }

    /** The ground and the air round the houses against the snapshot. */
    private List<Problem> ground() {
        var found = new ArrayList<Problem>();
        for (int i = 0; i < before.length; i++) {
            var pos = cell(i);
            var now = level.getBlockState(pos);
            if (now == before[i] || inside(pos)) continue;
            var was = before[i];
            // Grass dies in the shade and spreads into the light. Snow and tufts underfoot are nobody's.
            if (soil(was) && soil(now) || loose(was) && loose(now)) continue;
            // A fire goes out by itself when its coal is spent, and it takes the furnace nowhere.
            if (now.hasProperty(BlockStateProperties.LIT) && was.is(now.getBlock())
                    && was.setValue(BlockStateProperties.LIT, now.getValue(BlockStateProperties.LIT)) == now) continue;
            if (loose(was) && (falling(now) || soil(now) && filled(pos))) continue;
            boolean under = houses.stream().anyMatch(h -> over(h, pos) && pos.getY() < h.order().y());
            if (loose(was)) {
                // Earth in a hole under the floor is its foundation.
                if (!under) found.add(new Problem(distance(nearest(pos), pos) <= YARD ? Flaw.LEFTOVER : Flaw.STRAY, pos, text(now)));
            } else found.add(new Problem(Flaw.GROUND, pos, "was " + text(was) + ", now " + text(now)));
        }
        return found;
    }

    /**
     * Leaves without a log go by themselves, in about a minute each. A resident planted a spruce eight blocks from the cottage, it grew,
     * and somebody had just felled it when the lodge was done. Leaves that hang on a log or that somebody set stay a problem.
     */
    private static boolean falling(BlockState now) {
        return now.getBlock() instanceof LeavesBlock && !now.getValue(LeavesBlock.PERSISTENT) && now.getValue(LeavesBlock.DISTANCE) == LeavesBlock.DECAY_DISTANCE;
    }

    /** More open ground than this is no hole any more, and earth on it is a mound. */
    private static final int HOLE = 16;

    /**
     * Earth in a hole that was there before play, level with the ground on every side of it and below the floor of the house. A crew
     * fills one before its door and leaves the earth there on purpose, see {@code SchematicBuild.buried}. Anything else in such a hole,
     * earth that stands out of it and earth on open ground stay a problem.
     */
    private boolean filled(BlockPos pos) {
        if (pos.getY() >= nearest(pos).order().y() || loose(level.getBlockState(pos.below()))) return false;
        var seen = new HashSet<BlockPos>(List.of(pos));
        var open = new ArrayDeque<BlockPos>(List.of(pos));
        while (!open.isEmpty()) {
            var at = open.poll();
            if (at.getX() <= low.getX() || at.getX() >= high.getX() || at.getZ() <= low.getZ() || at.getZ() >= high.getZ()) return false;
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var next = at.relative(side);
                if (loose(old(next)) && seen.add(next)) open.add(next);
            }
            if (seen.size() > HOLE) return false;
        }
        return true;
    }

    /** Leases and yards of these orders. Every order here is done. */
    List<Problem> leases(Claims claims, List<ConstructionJob> jobs) {
        var found = new ArrayList<Problem>();
        Map<GlobalPos, Skill> holders = peek(claims, "holders");
        holders.forEach((pos, skill) -> {
            if (pos.dimension() == level.dimension() && houses.stream().anyMatch(h -> distance(h, pos.pos()) <= YARD))
                found.add(new Problem(Flaw.CLAIM, pos.pos(), "held by " + skill.skillName() + " · " + skill.detail()));
        });
        Map<ConstructionJob, ?> yards = peek(claims, "yards");
        for (var house : houses) {
            var origin = house.order().origin();
            long kept = yards.keySet().stream().filter(job -> mine(house, job)).count();
            if (kept > 0) found.add(new Problem(Flaw.YARD, origin, kept + " yards kept by " + house.order().name()));
            else if (claims.inYard(origin)) found.add(new Problem(Flaw.YARD, origin, "still in somebody's yard"));
            long open = jobs.stream().filter(job -> mine(house, job) && job.active()).count();
            if (open > 0) found.add(new Problem(Flaw.ORDER, origin, open + " open jobs for " + house.order().name()));
        }
        return found;
    }

    boolean belongs(BlockPos pos, Order order) { return nearest(pos) == house(order); }

    /** Planned blocks that a passer-by could take for loose stone or a tree, since nothing marks them as somebody's house. */
    long unguarded(Claims claims) {
        return houses.stream().flatMap(h -> h.plan().targets.stream().map(t -> h.order().origin().offset(t.x(), t.y(), t.z())))
                .filter(pos -> !claims.building(pos) && !claims.inYard(pos)).count();
    }

    /** One yard and one job for each order that is still running. */
    List<Problem> running(Claims claims, List<ConstructionJob> jobs) {
        var found = new ArrayList<Problem>();
        Map<ConstructionJob, ?> yards = peek(claims, "yards");
        for (var house : houses) {
            long kept = yards.keySet().stream().filter(job -> mine(house, job)).count(), open = jobs.stream().filter(job -> mine(house, job) && job.active()).count();
            if (kept != 1) found.add(new Problem(Flaw.YARD, house.order().origin(), kept + " yards for the running " + house.order().name()));
            if (open != 1) found.add(new Problem(Flaw.ORDER, house.order().origin(), open + " jobs for the running " + house.order().name()));
        }
        return found;
    }

    /** The receipts as the next start of the server would read them. */
    List<Problem> receipts(Path file, boolean done) {
        var found = new ArrayList<Problem>();
        JsonObject root;
        try {
            root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (IOException | RuntimeException error) {
            return List.of(new Problem(Flaw.ORDER, null, "no readable receipts: " + error));
        }
        var seen = new HashMap<String, Integer>();
        for (var e : root.getAsJsonArray("sites")) {
            var site = e.getAsJsonObject();
            String key = site.get("fingerprint").getAsString() + "@" + site.get("x").getAsInt() + "," + site.get("y").getAsInt() + "," + site.get("z").getAsInt();
            seen.merge(key, 1, Integer::sum);
            var house = houses.stream().filter(h -> h.order().key().equals(key)).findFirst().orElse(null);
            if (house == null) {
                found.add(new Problem(Flaw.ORDER, null, "nobody ordered " + site.get("name").getAsString() + " " + key));
                continue;
            }
            var origin = house.order().origin();
            var bits = BitSet.valueOf(java.util.Base64.getDecoder().decode(site.get("verified").getAsString()));
            boolean complete = site.get("complete").getAsBoolean(), run = site.has("running") && site.get("running").getAsBoolean();
            if (site.get("targets").getAsInt() != house.order().targets()) found.add(new Problem(Flaw.ORDER, origin, "receipt has " + site.get("targets") + " targets"));
            if (done != complete || done == run) found.add(new Problem(Flaw.ORDER, origin, "receipt says complete=" + complete + " running=" + run));
            if (complete && bits.cardinality() != house.order().targets()) found.add(new Problem(Flaw.ORDER, origin, "complete with " + bits.cardinality() + " bits"));
            // A bit is a promise that the block stands. The next crew trusts it to know the site.
            for (int t = bits.nextSetBit(0); t >= 0; t = bits.nextSetBit(t + 1)) {
                var target = house.plan().targets.get(t);
                var pos = origin.offset(target.x(), target.y(), target.z());
                if (!right(house, pos)) found.add(new Problem(Flaw.ORDER, pos, "on the receipt, but not in the world"));
            }
            if (complete && !site.getAsJsonArray("temporary").isEmpty()) found.add(new Problem(Flaw.ORDER, origin, "complete with temporary blocks listed"));
        }
        for (var house : houses) if (seen.getOrDefault(house.order().key(), 0) != 1)
            found.add(new Problem(Flaw.ORDER, house.order().origin(), seen.getOrDefault(house.order().key(), 0) + " receipts for " + house.order().name()));
        return found;
    }

    /** Temporary blocks that stand and that no receipt on disk names. After a restart nobody would know about them. */
    List<BlockPos> forgotten(List<SchematicArchive.Site> receipts) {
        var named = receipts.stream().flatMap(site -> site.temporary().stream()).map(p -> new BlockPos(p.get(0), p.get(1), p.get(2)))
                .collect(Collectors.toSet());
        return temporary().stream().filter(pos -> !named.contains(pos)).toList();
    }

    List<Problem> ledger() {
        var found = new ArrayList<Problem>();
        var now = worth();
        for (var material : materials) {
            double had = stock.getOrDefault(material.name(), 0.0), has = now.get(material.name());
            if (has > had + 1e-6) found.add(new Problem(Flaw.LEDGER, null, material.name() + " grew from " + had + " to " + has));
            if (has < had - material.spare() - 1e-6) found.add(new Problem(Flaw.LEDGER, null, material.name() + " shrank from " + had + " to " + has));
        }
        return found;
    }

    /** A box beyond the field that the crew takes raw material from. The ledger counts what is in it, too. */
    private record Source(BlockPos low, BlockPos high) {}
    private Source source;
    void source(BlockPos corner, BlockPos other) { source = new Source(BlockPos.min(corner, other), BlockPos.max(corner, other)); }

    /** Units of every material in packs, containers, on the ground and standing as blocks. */
    Map<String, Double> worth() {
        var items = new HashMap<String, Integer>();
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            var pack = player.getInventory();
            for (int i = 0; i < pack.getContainerSize(); i++) count(items, pack.getItem(i));
            count(items, player.containerMenu.getCarried());
        }
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, AABB.encapsulatingFullBlocks(low, high).inflate(48))) count(items, drop.getItem());
        for (int x = low.getX() >> 4; x <= high.getX() >> 4; x++) for (int z = low.getZ() >> 4; z <= high.getZ() >> 4; z++)
            for (var e : level.getChunk(x, z).getBlockEntities().values()) if (e instanceof Container box)
                for (int i = 0; i < box.getContainerSize(); i++) count(items, box.getItem(i));
        for (var pos : BlockPos.betweenClosed(BlockPos.min(low, source == null ? low : source.low()), BlockPos.max(high, source == null ? high : source.high()))) {
            var state = level.getBlockState(pos);
            if (state.isAir() || state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                    && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) continue;
            boolean two = state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE;
            items.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(), two ? 2 : 1, Integer::sum);
        }
        var worth = new TreeMap<String, Double>();
        for (var material : materials) worth.put(material.name(), material.units().entrySet().stream()
                .mapToDouble(e -> e.getValue() * items.getOrDefault(e.getKey(), 0)).sum());
        return worth;
    }

    /** "PLAN=2 SNOW=1", for one line in the log. */
    static String tally(List<Problem> problems) {
        if (problems.isEmpty()) return "clean";
        return problems.stream().collect(Collectors.groupingBy(Problem::flaw, TreeMap::new, Collectors.counting())).entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(" "));
    }

    // ---- Geometry ----

    private void frame() {
        low = high = houses.getFirst().order().origin();
        for (var h : houses) {
            var o = h.order().origin();
            low = BlockPos.min(low, o);
            high = BlockPos.max(high, o.offset(h.plan().width() - 1, h.plan().height() - 1, h.plan().length() - 1));
        }
        low = low.offset(-FIELD, -UNDER, -FIELD);
        high = high.offset(FIELD, OVER, FIELD);
        for (int x = low.getX() >> 4; x <= high.getX() >> 4; x++) for (int z = low.getZ() >> 4; z <= high.getZ() >> 4; z++) level.getChunk(x, z);
    }

    private int volume() { return (high.getX() - low.getX() + 1) * (high.getY() - low.getY() + 1) * (high.getZ() - low.getZ() + 1); }

    private BlockPos cell(int i) {
        int w = high.getX() - low.getX() + 1, l = high.getZ() - low.getZ() + 1;
        return low.offset(i % w, i / (w * l), i / w % l);
    }

    private BlockState old(BlockPos pos) {
        int w = high.getX() - low.getX() + 1, l = high.getZ() - low.getZ() + 1;
        var d = pos.subtract(low);
        return before[(d.getY() * l + d.getZ()) * w + d.getX()];
    }

    private House house(Order order) { return houses.stream().filter(h -> h.order().equals(order)).findFirst().orElseThrow(); }

    private static BlockPos at(House house, int i) {
        int w = house.plan().width(), l = house.plan().length();
        return house.order().origin().offset(i % w, i / (w * l), i / w % l);
    }

    private static boolean over(House house, BlockPos pos) {
        int x = pos.getX() - house.order().x(), z = pos.getZ() - house.order().z();
        return x >= 0 && z >= 0 && x < house.plan().width() && z < house.plan().length();
    }

    private boolean inside(BlockPos pos) {
        for (var h : houses) if (over(h, pos) && pos.getY() >= h.order().y() && pos.getY() < h.order().y() + h.plan().height()) return true;
        return false;
    }

    private static int distance(House house, BlockPos pos) {
        var o = house.order();
        int dx = Math.max(0, Math.max(o.x() - pos.getX(), pos.getX() - o.x() - house.plan().width() + 1));
        int dz = Math.max(0, Math.max(o.z() - pos.getZ(), pos.getZ() - o.z() - house.plan().length() + 1));
        return Math.max(dx, dz);
    }

    private House nearest(BlockPos pos) {
        return houses.stream().min(java.util.Comparator.comparingInt(h -> distance(h, pos))).orElseThrow();
    }

    /** A cell with a block in the drawing, the second half of a door included. */
    private static boolean drawn(SchematicPlan plan, int cell) {
        return cell >= 0 && plan.entries[cell].mode() != SchematicPlan.Mode.AIR;
    }

    private static boolean indoors(SchematicPlan plan, int i) {
        var cells = plan.model.cells();
        int layer = plan.width() * plan.length();
        boolean below = false, above = false;
        for (int k = i - layer; k >= 0; k -= layer) below |= drawn(plan, cells[k]);
        for (int k = i + layer; k < cells.length; k += layer) above |= drawn(plan, cells[k]);
        return below && above;
    }

    /** The cell on top of the highest planned block of each column. */
    private static List<BlockPos> roof(House house) {
        var plan = house.plan();
        var cells = plan.model.cells();
        int layer = plan.width() * plan.length();
        var tops = new ArrayList<BlockPos>();
        for (int column = 0; column < layer; column++) for (int i = cells.length - layer + column; i >= 0; i -= layer)
            if (drawn(plan, cells[i])) {
                tops.add(at(house, i).above());
                break;
            }
        return tops;
    }

    /** Read the pairs straight from the drawing: a chest with exactly one chest beside it, seen from both. */
    private static List<BlockPos> pairs(House house) {
        var plan = house.plan();
        var chests = plan.targets.stream().filter(t -> "chest".equals(t.item())).map(t -> new BlockPos(t.x(), t.y(), t.z())).collect(Collectors.toSet());
        var found = new ArrayList<BlockPos>();
        for (var c : chests) {
            var mates = beside(c, chests);
            if (mates.size() == 1 && beside(mates.getFirst(), chests).size() == 1) found.add(house.order().origin().offset(c));
        }
        return found;
    }

    private static List<BlockPos> beside(BlockPos at, java.util.Set<BlockPos> chests) {
        return net.minecraft.core.Direction.Plane.HORIZONTAL.stream().map(at::relative).filter(chests::contains).toList();
    }

    /** The planned block stands here. A paired chest may join its mate, which {@link Flaw#CHEST} checks. */
    private boolean right(House house, BlockPos pos) {
        var plan = house.plan();
        var d = pos.subtract(house.order().origin());
        int cell = plan.model.cells()[(d.getY() * plan.length() + d.getZ()) * plan.width() + d.getX()];
        if (!drawn(plan, cell)) return false;
        BlockState want = plan.entries[cell].state(), have = level.getBlockState(pos);
        if (want.is(Blocks.CHEST) && have.is(Blocks.CHEST) && pairs(house).contains(pos)) return true;
        if (want != have && SchematicRules.compare(rules(want), rules(have)) == SchematicRules.Match.WRONG) return false;
        var partner = SchematicPlan.partner(want, pos);
        return partner == null || level.getBlockState(partner).is(want.getBlock());
    }

    private static SchematicRules.State rules(BlockState state) { return SchematicRules.State.parse(BlockStateParser.serialize(state)); }

    private static boolean mine(House house, ConstructionJob job) {
        return job instanceof SchematicBuild b && b.fingerprint().equals(house.order().fingerprint()) && b.corner().equals(house.order().origin());
    }

    private static boolean soil(BlockState state) { return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK); }
    private static boolean loose(BlockState state) {
        return state.isAir() || state.is(Blocks.SNOW) || state.canBeReplaced() && state.getFluidState().isEmpty();
    }
    private static int layers(BlockState state) { return state.is(Blocks.SNOW) ? state.getValue(BlockStateProperties.LAYERS) : 0; }
    private static String text(BlockState state) { return BlockStateParser.serialize(state).replace("minecraft:", ""); }

    private static BlockState parse(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException error) {
            throw new AssertionError(error);
        }
    }

    private static void count(Map<String, Integer> items, ItemStack stack) {
        if (!stack.isEmpty()) items.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(), stack.getCount(), Integer::sum);
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Map<K, V> peek(Claims claims, String name) {
        try {
            var field = Claims.class.getDeclaredField(name);
            field.setAccessible(true);
            return new HashMap<>((Map<K, V>) field.get(claims));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    /** The commissions the server works on, straight from its own list. */
    @SuppressWarnings("unchecked")
    static List<ConstructionJob> jobs() {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var list = AgentManager.class.getDeclaredField("commissions");
            list.setAccessible(true);
            return List.copyOf((List<ConstructionJob>) list.get(manager.get(null)));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
