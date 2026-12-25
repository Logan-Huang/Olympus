package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.JigsawReplacementProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Phase 260. Real trees from the game's own tree features on a flat disposable world. Each
 * worker gets one tree and one ordinary one-log order at a time, so an order only ends well when
 * the whole tree is down. Reports how many logs each species leaves behind, and whether a
 * remaining log was never recorded or recorded and not reached. The shapes depend only on
 * species, number and seed, so two builds are measured on the same trees.
 */
public final class TreeFellingProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> ROSTER = List.of("Atlas", "Athena", "Apollo", "Hephaestus", "Hades",
            "Demeter", "Artemis", "Ares", "Hermes", "Poseidon");
    private static final int SPAN = 11;
    private static final int LIMIT = 9000;

    private final int count = Integer.getInteger("olympus.test.treeCount", 40);
    private final List<String> species = List.of(System.getProperty("olympus.test.treeSpecies", "acacia").split(","));
    private final int crew = Math.clamp(Integer.getInteger("olympus.test.treeCrew", 8), 1, ROSTER.size());
    private final long seed = Long.getLong("olympus.test.treeSeed", 1L);
    private final String tool = System.getProperty("olympus.test.treeTool", "iron_axe");
    /** Percent of the ground around each tree under short or tall grass. */
    private final int grass = Integer.getInteger("olympus.test.treeGrass", 0);
    /** none, carpentry, neighbour, yard or village: wood near each tree that the order must leave alone. */
    private final String trap = System.getProperty("olympus.test.treeTrap", "none");
    private final boolean trace = Boolean.getBoolean("olympus.test.treeTrace");
    private final boolean strict = Boolean.getBoolean("olympus.test.requireTrees");
    private final ArrayDeque<Order> orders = new ArrayDeque<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final Map<String, Tally> tallies = new LinkedHashMap<>();
    private Claims claims;
    private int ticks, joining;

    private record Order(String species, int number) {}

    private static final class Tally {
        int taken, traps, trees, complete, completeLater, logs, left, leftLater, unseen, loose, steps, failed, hurt;
        long time;
        final List<Integer> partial = new ArrayList<>();
    }

    private static final class Lane {
        final String name;
        final BlockPos plot;
        Order order;
        BlockPos root;
        Block wood;
        Item log;
        final Map<BlockPos, BlockState> logs = new LinkedHashMap<>();
        /** Wood beside the tree that is not part of it. */
        final Map<BlockPos, BlockState> traps = new LinkedHashMap<>();
        final ConstructionJob site = new Site();
        final Set<BlockPos> recorded = new HashSet<>();
        final Set<BlockPos> passed = new LinkedHashSet<>();
        Gather work;
        Treetops.Tree tree;
        int wait, age, resting, laps;
        int left, unseen;
        float health;
        boolean later;
        Skill.Outcome outcome;
        String detail = "";

        Lane(String name, BlockPos plot) { this.name = name; this.plot = plot; }
    }

    /** Only holds a yard. */
    private static final class Site extends ConstructionJob {
        @Override boolean active() { return true; }
        @Override boolean built() { return false; }
        @Override PortalCourt court() { return null; }
        @Override LiveSnapshot.Project snapshot() { return null; }
        @Override String status() { return "test site"; }
        @Override Skill member(Agent agent) { return null; }
        @Override void finished(Tasks.Completion completion) { }
        @Override boolean working(Agent agent) { return false; }
        @Override void transfer(Agent from, Agent to) { }
        @Override BlockPos rally() { return BlockPos.ZERO; }
        @Override int width() { return 1; }
        @Override int depth() { return 1; }
        @Override Skill volunteer(Agent agent, EntityPlayerMPFake player) { return null; }
    }

    public static int limit() { return 400000; }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            for (int i = 1; i < crew; i++) command.accept("spawn " + ROSTER.get(i));
            for (var name : species) {
                tallies.put(name, new Tally());
                for (int i = 0; i < count; i++) orders.add(new Order(name, i));
            }
            claims = new Claims(new ProjectJournal(Path.of("felling", "project.json")));
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.treeRate", 200));
            for (int i = 0; i < crew; i++) lanes.add(new Lane(ROSTER.get(i), new BlockPos(120 + 56 * i, -60, 0)));
            return false;
        }
        // Eight residents joining at once take longer than this on a busy computer. One who never joins still fails the scene.
        if (ticks == 30 && ++joining < 1200 && lanes.stream().anyMatch(lane -> player(server, lane) == null)) {
            ticks--;
            return false;
        }
        if (ticks == 30) {
            for (var lane : lanes) {
                command.accept("mode " + lane.name + " manual");
                var p = player(server, lane);
                check(p != null, "Missing worker " + lane.name);
                p.snapTo(Vec3.atBottomCenterOf(lane.plot.offset(6, 0, 0)));
                p.connection.resetPosition();
            }
        }
        if (ticks < 120) return false;
        boolean busy = false;
        for (var lane : lanes) busy |= advance(level, lane, player(server, lane));
        if (ticks % 4000 == 0) LOG.info("TREE_PROGRESS ticks={} waiting={}", ticks, orders.size());
        if (busy) return false;
        boolean whole = true;
        for (var entry : tallies.entrySet()) {
            var t = entry.getValue();
            whole &= t.completeLater == t.trees && t.trees == count && t.taken == 0;
            LOG.info(String.format(Locale.ROOT, "TREE_FELLING species=%s trees=%d complete=%d (%.0f%%) complete_later=%d logs=%d left=%d "
                            + "never_recorded=%d left_later=%d loose=%d steps_left=%d failed=%d hurt=%d ticks_per_tree=%d traps=%d taken=%d partial=%s",
                    entry.getKey(), t.trees, t.complete, 100.0 * t.complete / Math.max(1, t.trees), t.completeLater, t.logs, t.left,
                    t.unseen, t.leftLater, t.loose, t.steps, t.failed, t.hurt, t.time / Math.max(1, t.trees), t.traps, t.taken, t.partial));
        }
        check(!strict || whole, "Trees were left standing");
        return true;
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Lane lane) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.name);
    }

    /** True while this lane still has a tree to fell. */
    private boolean advance(ServerLevel level, Lane lane, EntityPlayerMPFake p) {
        if (lane.order == null) {
            if (orders.isEmpty()) return false;
            lane.order = orders.removeFirst();
            plant(level, lane, p);
            return true;
        }
        if (++lane.wait < 25 || !p.onGround() && lane.work == null && lane.wait < 80) return true;
        if (p.getHealth() < lane.health) lane.health = p.getHealth();
        // Food is not what this fixture measures.
        p.getFoodData().setFoodLevel(20);
        lane.age++;
        if (lane.work == null) {
            if (!lane.later) lane.work = new Gather(claims, 1, null).forCrew();
            else {
                lane.work = claims.treetops.resume(p, claims);
                if (lane.work == null && ++lane.resting > (lane.left == 0 ? 0 : 1300)) return finish(level, lane, p);
                if (lane.work == null) return true;
                lane.laps++;
            }
        }
        lane.resting = 0;
        var outcome = lane.work.tick(p);
        observe(lane, p);
        if (trace && lane.age % 10 == 0) LOG.info("TREE_TRACE {} t={} at={} {}", lane.name, lane.age,
                offset(lane, p.blockPosition()), lane.work.detail());
        boolean strayed = p.position().distanceTo(Vec3.atBottomCenterOf(lane.root)) > 26;
        if (outcome == Skill.Outcome.RUNNING && lane.age < LIMIT && !strayed) return true;
        lane.work.stop(p);
        if (!lane.later) {
            lane.outcome = outcome;
            lane.detail = strayed ? "strayed" : lane.work.detail();
            lane.work = null;
            lane.later = true;
            first(level, lane, p);
        }
        lane.work = null;
        return true;
    }

    private void plant(ServerLevel level, Lane lane, EntityPlayerMPFake p) {
        clear(level, lane);
        var key = ResourceKey.create(Registries.FEATURE, Identifier.withDefaultNamespace(lane.order.species));
        var feature = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(key).value();
        lane.root = lane.plot;
        lane.logs.clear();
        for (int attempt = 0; attempt < 12 && lane.logs.isEmpty(); attempt++) {
            var random = RandomSource.create(seed * 7919L + lane.order.species.hashCode() * 31L + lane.order.number * 1009L + attempt);
            feature.place(level, level.getChunkSource().getGenerator(), random, lane.root);
            for (var pos : box(lane)) {
                var state = level.getBlockState(pos);
                if (state.is(BlockTags.OVERWORLD_NATURAL_LOGS)) lane.logs.put(pos.immutable(), state);
            }
        }
        check(!lane.logs.isEmpty(), "Could not grow " + lane.order);
        lane.wood = lane.logs.values().iterator().next().getBlock();
        lane.log = lane.wood.asItem();
        lane.traps.clear();
        if (trap.equals("carpentry")) build(level, lane);
        if (trap.equals("neighbour")) neighbour(level, lane, feature);
        if (trap.equals("yard")) site(level, lane);
        if (trap.equals("village")) village(level, lane);
        overgrow(level, lane);
        lane.recorded.clear();
        lane.passed.clear();
        lane.work = null;
        lane.tree = null;
        lane.wait = lane.age = lane.resting = lane.laps = lane.left = lane.unseen = 0;
        lane.later = false;
        lane.outcome = null;
        var pack = p.getInventory();
        pack.clearContent();
        if (!tool.equals("hand")) pack.add(new ItemStack(switch (tool) {
            case "stone_axe" -> Items.STONE_AXE;
            case "iron_axe" -> Items.IRON_AXE;
            default -> throw new AssertionError("Unknown tool " + tool);
        }));
        p.setHealth(p.getMaxHealth());
        lane.health = p.getHealth();
        var random = RandomSource.create(seed + lane.order.number * 77L);
        BlockPos stand = lane.root.offset(7, 0, 0);
        for (int i = 0; i < 40; i++) {
            double angle = random.nextDouble() * Math.PI * 2, distance = 4 + random.nextDouble() * 4;
            var spot = lane.root.offset((int) Math.round(Math.cos(angle) * distance), 0, (int) Math.round(Math.sin(angle) * distance));
            if (!level.getBlockState(spot).isAir() || !level.getBlockState(spot.above()).isAir()) continue;
            if (trap.equals("village") && spot.getX() > lane.root.getX() + 1) continue;
            stand = spot;
            break;
        }
        p.snapTo(Vec3.atBottomCenterOf(stand));
        p.connection.resetPosition();
    }

    /** Somebody's woodwork right beside the tree: a bare post, a low beam against the trunk and a beam end on planks. */
    private static void build(ServerLevel level, Lane lane) {
        var upright = lane.wood.defaultBlockState();
        var beam = upright.setValue(BlockStateProperties.AXIS, net.minecraft.core.Direction.Axis.X);
        for (int y = 0; y < 3; y++) lay(level, lane, lane.root.offset(3, y, 0), upright);
        lay(level, lane, lane.root.offset(-1, 1, 0), beam);
        lay(level, lane, lane.root.offset(-2, 1, 0), beam);
        var end = lane.root.offset(0, 2, -1);
        if (level.getBlockState(end).isAir() && level.getBlockState(end.north()).isAir()) {
            level.setBlock(end.north(), Blocks.OAK_PLANKS.defaultBlockState(), 2);
            lay(level, lane, end, upright);
        }
    }

    private static void lay(ServerLevel level, Lane lane, BlockPos pos, BlockState state) {
        if (!level.getBlockState(pos).isAir()) return;
        level.setBlock(pos, state, 2);
        lane.traps.put(pos.immutable(), state);
    }

    /** A second tree of the same kind three blocks away. Its trunk must outlive the first order. */
    private void neighbour(ServerLevel level, Lane lane, net.minecraft.world.level.levelgen.feature.Feature feature) {
        var foot = lane.root.offset(3, 0, 1);
        var random = RandomSource.create(seed * 104729L + lane.order.number);
        feature.place(level, level.getChunkSource().getGenerator(), random, foot);
        for (int y = 0; level.getBlockState(foot.above(y)).is(lane.wood); y++)
            if (!lane.logs.containsKey(foot.above(y))) lane.traps.put(foot.above(y).immutable(), level.getBlockState(foot.above(y)));
    }

    /** A building site whose working margin ends two blocks from the trunk. Limbs over it are off limits until the
     * first order is over. Then the site is released, and the remembered tree has to come down whole. */
    private void site(ServerLevel level, Lane lane) {
        claims.reserveYard(lane.site, new AABB(lane.root.offset(-12, 0, 6)).expandTowards(24, 30, 8));
        for (var pos : lane.logs.keySet()) if (claims.inYard(pos)) lane.traps.put(pos, level.getBlockState(pos));
    }

    /** A house of a natural village two blocks from the trunk, under the same crown. Its posts are bare logs of the same wood. */
    private static void village(ServerLevel level, Lane lane) {
        String[] styles = switch (lane.order.species) {
            case "acacia" -> new String[] {"savanna/houses/savanna_small_house_1", "savanna/houses/savanna_small_house_3",
                    "savanna/houses/savanna_small_house_5", "savanna/houses/savanna_medium_house_1", "savanna/houses/savanna_mason_1",
                    "savanna/houses/savanna_butchers_shop_1", "savanna/houses/savanna_temple_1", "savanna/houses/savanna_library_1"};
            case "spruce" -> new String[] {"taiga/houses/taiga_small_house_1", "taiga/houses/taiga_small_house_3",
                    "taiga/houses/taiga_medium_house_1", "taiga/houses/taiga_library_1"};
            default -> new String[] {"plains/houses/plains_small_house_1", "plains/houses/plains_small_house_4",
                    "plains/houses/plains_medium_house_1", "plains/houses/plains_library_1", "plains/houses/plains_temple_3",
                    "plains/houses/plains_tool_smith_1"};
        };
        var id = Identifier.withDefaultNamespace("village/" + styles[lane.order.number % styles.length]);
        var house = level.getStructureTemplateManager().get(id).orElseThrow(() -> new AssertionError("No village house " + id));
        var size = house.getSize();
        var corner = lane.root.offset(2, -1, -size.getZ() / 2);
        var before = new LinkedHashMap<BlockPos, BlockState>();
        for (var pos : box(lane)) if (level.getBlockState(pos).is(BlockTags.LEAVES) || lane.logs.containsKey(pos))
            before.put(pos.immutable(), level.getBlockState(pos));
        house.placeInWorld(level, corner, corner, new StructurePlaceSettings().setIgnoreEntities(true)
                .addProcessor(JigsawReplacementProcessor.INSTANCE), RandomSource.create(lane.order.number), 2);
        // The house came first. The crown grew around it.
        before.forEach((pos, state) -> { if (level.getBlockState(pos).isAir() || lane.logs.containsKey(pos)) level.setBlock(pos, state, 2); });
        for (var pos : BlockPos.betweenClosed(corner, corner.offset(size))) {
            var state = level.getBlockState(pos);
            if (state.is(BlockTags.LOGS) && !lane.logs.containsKey(pos)) lane.traps.put(pos.immutable(), state);
        }
    }

    /** Undergrowth like that of a savanna, right up to the trunk. The same tufts for the same tree. */
    private void overgrow(ServerLevel level, Lane lane) {
        var random = RandomSource.create(seed * 31L + lane.order.number);
        for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
            boolean grows = random.nextInt(100) < grass, tall = random.nextInt(3) == 0;
            var pos = lane.root.offset(dx, 0, dz);
            if (!grows || !level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()
                    || !level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) continue;
            if (tall) DoublePlantBlock.placeAt(level, Blocks.TALL_GRASS.defaultBlockState(), pos, 2);
            else level.setBlock(pos, Blocks.SHORT_GRASS.defaultBlockState(), 2);
        }
    }

    private static Iterable<BlockPos> box(Lane lane) {
        return BlockPos.betweenClosed(lane.root.offset(-SPAN, -2, -SPAN), lane.root.offset(SPAN, 40, SPAN));
    }

    private static void clear(ServerLevel level, Lane lane) {
        if (lane.root == null) return;
        for (var pos : box(lane)) {
            int height = pos.getY() - lane.plot.getY();
            var want = height == -1 ? Blocks.GRASS_BLOCK.defaultBlockState() : height < -1 ? Blocks.DIRT.defaultBlockState()
                    : Blocks.AIR.defaultBlockState();
            if (level.getBlockState(pos) != want) level.setBlock(pos.immutable(), want, 2);
        }
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(lane.root).inflate(26, 44, 26))) item.discard();
    }

    @SuppressWarnings("unchecked")
    private void observe(Lane lane, EntityPlayerMPFake p) {
        try {
            var tree = (Treetops.Tree) TREE.get(lane.work);
            if (tree != null) {
                lane.tree = tree;
                lane.recorded.addAll(tree.seen.keySet());
                lane.recorded.addAll(tree.cut);
            }
            for (var pos : (Set<BlockPos>) SKIPPED.get(lane.work)) if (lane.passed.add(pos.immutable()) && trace)
                LOG.info("TREE_PASSED {} log={} from={} t={} {}", lane.name, offset(lane, pos), offset(lane, p.blockPosition()),
                        lane.age, lane.work.detail());
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static final Field TREE = field("tree"), SKIPPED = field("skipped");

    private static Field field(String name) {
        try {
            var field = Gather.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void first(ServerLevel level, Lane lane, EntityPlayerMPFake p) {
        claims.releaseYard(lane.site);
        var tally = tallies.get(lane.order.species);
        var left = standing(level, lane);
        lane.left = left.size();
        lane.unseen = (int) left.stream().filter(pos -> !lane.recorded.contains(pos)).count();
        tally.trees++;
        tally.logs += lane.logs.size();
        tally.left += lane.left;
        tally.unseen += lane.unseen;
        tally.time += lane.age;
        if (lane.left == 0) tally.complete++;
        var taken = lane.traps.entrySet().stream().filter(wood -> level.getBlockState(wood.getKey()) != wood.getValue())
                .map(wood -> offset(lane, wood.getKey())).toList();
        // An order may choose either of two trees. It only goes wrong when it cuts into both trunks.
        if (trap.equals("neighbour") && level.getBlockState(lane.root).is(lane.wood)) taken = List.of();
        tally.traps += lane.traps.size();
        tally.taken += taken.size();
        if (!taken.isEmpty()) LOG.info("TREE_TAKEN species={} number={} logs={}", lane.order.species, lane.order.number, taken);
        if (lane.outcome != Skill.Outcome.SUCCESS) tally.failed++;
        LOG.info("TREE_TRIAL species={} number={} logs={} left={} never_recorded={} outcome={} ticks={} held={} shape={} detail={}",
                lane.order.species, lane.order.number, lane.logs.size(), lane.left, lane.unseen, lane.outcome, lane.age,
                p.getInventory().countItem(lane.log), lane.left == 0 ? "-" : shape(level, lane), lane.detail);
    }

    private boolean finish(ServerLevel level, Lane lane, EntityPlayerMPFake p) {
        var tally = tallies.get(lane.order.species);
        int left = standing(level, lane).size(), steps = 0, loose = 0;
        for (var pos : box(lane)) if (level.getBlockState(pos).is(BlockTags.LOGS) && !lane.logs.containsKey(pos)
                && !lane.traps.containsKey(pos)) steps++;
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(lane.root).inflate(26, 44, 26)))
            if (item.getItem().is(lane.log)) loose += item.getItem().getCount();
        tally.leftLater += left;
        tally.steps += steps;
        tally.loose += loose;
        if (left == 0) tally.completeLater++;
        else tally.partial.add(lane.order.number);
        if (lane.health < p.getMaxHealth()) tally.hurt++;
        if (lane.left > 0 || steps > 0 || loose > 0 || lane.health < p.getMaxHealth())
            LOG.info("TREE_LATER species={} number={} left={} laps={} ticks={} loose={} steps_left={} lowest_health={} shape={}",
                    lane.order.species, lane.order.number, left, lane.laps, lane.age, loose, steps, lane.health, shape(level, lane));
        lane.order = null;
        return true;
    }

    private static List<BlockPos> standing(ServerLevel level, Lane lane) {
        return lane.logs.keySet().stream().filter(pos -> level.getBlockState(pos).is(lane.wood)).toList();
    }

    private static String offset(Lane lane, BlockPos pos) {
        var d = pos.subtract(lane.root);
        return d.getX() + "," + d.getY() + "," + d.getZ();
    }

    /** c: cut. r: recorded but left. n: never recorded. x: passed over. s: sideways log. */
    private static String shape(ServerLevel level, Lane lane) {
        var out = new StringBuilder();
        lane.logs.keySet().stream().sorted(Comparator.comparingInt(BlockPos::getY)).forEach(pos -> {
            if (!out.isEmpty()) out.append(' ');
            if (!level.getBlockState(pos).is(lane.wood)) out.append('c');
            else out.append(lane.recorded.contains(pos) ? 'r' : 'n').append(lane.passed.contains(pos) ? "x" : "");
            var axis = lane.logs.get(pos).getOptionalValue(BlockStateProperties.AXIS).orElse(null);
            if (axis != null && axis.isHorizontal()) out.append('s');
            out.append(offset(lane, pos));
        });
        return out.toString();
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
