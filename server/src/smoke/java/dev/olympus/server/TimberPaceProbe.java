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
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * How long one resident takes to bring a load of logs home to a building site, and what it does meanwhile. Everybody works
 * alone in front of a wood of its own, thirty blocks from the mark. {@code -PlabCase} names the woods: {@code grove} is the
 * regular one of the building scenes, any other name is a tree of the game, scattered as it grows, with the distance between
 * the trees behind a colon ({@code spruce:6}), and behind another one how many stand there at most ({@code spruce:6:1}, {@code fancy_oak:12:2}). {@code -PlabTool}, {@code -PlabLogs}, {@code -PlabRuns} loads for each and
 * {@code -PlabCrew} residents. Counts the trees that were left half cut. {@code -PlabFrom} is the first wood: of {@code fancy_oak:14:2} the
 * one with number 15 has a tree whose last fallen log stays in the crown, and four loads of four went on with two of its logs still up.
 *
 * <p>{@code -PlabErrand=true} sends them out the way a builder goes, with {@code -PlabTool=hand} for empty hands. Then
 * {@code -PlabLogs} takes several loads ({@code 6,10,16}), and each runs once without the rule for an axe on the way and once with it.
 */
public final class TimberPaceProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FEET = SiteStage.FLOOR, WIDE = 32, AWAY = 30, APART = 144, LIMIT = Integer.getInteger("olympus.test.labTicks", 8_000);
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 4), RUNS = Integer.getInteger("olympus.test.labRuns", 2), FROM = Integer.getInteger("olympus.test.labFrom", 0),
            BREAD = 16;
    private static final List<Integer> LOGS = java.util.Arrays.stream(System.getProperty("olympus.test.labLogs", "48").split(",")).map(Integer::valueOf).toList();
    private static final boolean ERRAND = Boolean.getBoolean("olympus.test.labErrand");
    private static final String TOOL = System.getProperty("olympus.test.labTool", "stone_axe");
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.labTrace");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "grove,spruce:6").split(","));

    private record Load(String wood, int run, int logs, boolean rule) {
        /** The logs of that wood. An oak of the game gives those of oak, everything else here is spruce. */
        String log() { return wood.contains("oak") ? "oak_log" : "spruce_log"; }
        net.minecraft.world.item.Item item() { return wood.contains("oak") ? Items.OAK_LOG : Items.SPRUCE_LOG; }
        String name() { return ERRAND ? wood + "/" + logs + (rule ? "/axe" : "/plain") : wood; }
    }

    /** What a builder is asked for on the way, with nobody else on the site. */
    private record Alone(boolean rule) implements SiteErrand.Needs {
        @Override public boolean needs(String item) { return false; }
        @Override public int smelting(String product) { return 0; }
        @Override public SiteKiln.Row kilns() { return null; }
        @Override public Skill approve(EntityPlayerMPFake p, Skill step, int count) { return step; }
        @Override public void begun(EntityPlayerMPFake p, Skill step) {}
        @Override public void report(EntityPlayerMPFake p, Skill step, Skill.Outcome outcome) {}
        @Override public boolean axe(EntityPlayerMPFake p, int logs) { return rule && LoadTools.axe(p, logs); }
    }

    private static final class Lane {
        final Agent agent;
        final BlockPos mark;
        /** Every tree with its logs. */
        final List<List<BlockPos>> trees = new ArrayList<>();
        /** The half cut trees that the crew knew of when this load began. */
        Set<Treetops.Tree> book = Set.of();
        final Map<String, Integer> time = new TreeMap<>();
        Load load;
        Skill trip;
        Tasks.Completion end;
        int settle, ticks, felling;
        Lane(Agent agent, BlockPos mark) { this.agent = agent; this.mark = mark; }
        BlockPos corner() { return mark.offset(-AWAY - WIDE, 0, -WIDE / 2); }
    }

    /** All loads of one kind of wood. */
    private static final class Tally {
        int loads, logs, ticks, felling, cut, half, left, booked;
        final Map<String, Integer> time = new TreeMap<>();
        final List<String> each = new ArrayList<>();
    }

    private final List<Load> loads = new ArrayList<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final Map<String, Tally> tallies = new TreeMap<>();
    private boolean called;
    private int waited, next, over;

    @Override public int limit() { return 3_000 + CASES.size() * LOGS.size() * (ERRAND ? 2 : 1) * RUNS * CREW * LIMIT; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!called) {
            called = true;
            for (int run = FROM; run < FROM + RUNS * CREW; run++) for (var wood : CASES) for (int logs : LOGS) for (boolean rule : ERRAND ? new boolean[] {false, true} : new boolean[] {false})
                loads.add(new Load(wood, run, logs, rule));
            for (int i = 0; i < CREW; i++) {
                var agent = new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i));
                lanes.add(new Lane(agent, new BlockPos(0, FEET, (i - CREW / 2) * APART)));
                command.accept("spawn " + agent.alias());
            }
            return false;
        }
        if (waited >= 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            waited = -1;
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var lane : lanes) step(server, lane);
        if (over < loads.size()) return false;
        tallies.forEach((wood, t) -> {
            LOG.info("LAB_RESULT scene=timber wood={} tool={} loads={} logs={} ticks={} perThousand={} felling={} perThousandThere={} cut={} half={} left={} booked={} each={}", wood, TOOL, t.loads,
                    t.logs, t.ticks, t.logs * 1000 / Math.max(1, t.ticks), t.felling, t.logs * 1000 / Math.max(1, t.felling), t.cut, t.half, t.left, t.booked, t.each);
            t.time.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(30)
                    .forEach(e -> LOG.info("LAB_TIME wood={} ticks={} {}", wood, e.getValue(), e.getKey()));
        });
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = SiteStage.player(server, lane.agent);
        TwinStage.check(p != null, lane.agent.alias() + " has left");
        var tasks = StockProbe.tasks();
        if (lane.load == null) {
            if (next == loads.size()) return;
            lane.load = loads.get(next++);
            stage(p, lane);
            lane.settle = 40;
            return;
        }
        if (lane.settle > 0 && --lane.settle > 0) return;
        if (lane.trip == null) {
            BlockPos site = lane.mark.offset(3, 0, -5), to = lane.mark.offset(12, 8, 5);
            lane.trip = ERRAND ? new SiteErrand(tasks, lane.agent, new SupplyPlan.Load(SupplyPlan.Work.GATHER, lane.load.log(), lane.load.logs), List.of(), site, to, new Alone(lane.load.rule))
                    : new MaterialTrip(tasks.claims(), p, lane.load.log(), lane.load.logs, site, to);
            lane.ticks = lane.felling = 0;
            lane.time.clear();
            lane.book = book(tasks);
            lane.end = null;
            // As a job of the resident, the way an order runs. Ticked from here, the server took everybody for idle, and whoever stood
            // in the gap of a trunk was dug out of a hole in the middle of the work.
            var trip = lane.trip;
            tasks.start(lane.agent, p, java.util.UUID.randomUUID(), trip, done -> { if (lane.trip == trip) lane.end = done; });
            return;
        }
        var outcome = lane.end == null ? Skill.Outcome.RUNNING : lane.end.status().equals("succeeded") ? Skill.Outcome.SUCCESS : Skill.Outcome.FAILED;
        lane.ticks++;
        String doing = doing(lane.trip, p);
        if (doing.contains("TIMBER")) lane.felling++;
        lane.time.merge(doing, 1, Integer::sum);
        if (TRACE && lane == lanes.getFirst()) LOG.info("LAB_TRACE t={} at={} pack={} {} {}", lane.ticks, p.position().subtract(net.minecraft.world.phys.Vec3.atLowerCornerOf(lane.mark)),
                p.getInventory().countItem(lane.load.item()), doing, lane.trip.detail() + loose(lane.trip, p));
        if (outcome == Skill.Outcome.RUNNING && lane.ticks < LIMIT) return;
        if (lane.end == null) tasks.cancel(lane.agent, p);
        int got = p.getInventory().countItem(lane.load.item()), cut = 0, half = 0, left = 0, going = 0, booked = 0;
        // The next wood grows on the same cells, so what earlier loads have left in the book says nothing about these trees.
        var book = book(tasks);
        book.removeAll(lane.book);
        for (var tree : lane.trees) {
            int standing = (int) tree.stream().filter(at -> p.level().getBlockState(at).is(BlockTags.LOGS)).count();
            if (standing == tree.size()) continue;
            cut++;
            if (standing == 0) continue;
            // A neighbour whose own wood is bare comes here to fell. A tree in somebody's hands is not left, and one in the book gets its second visit.
            boolean held = tree.stream().anyMatch(at -> tasks.claims().inUse(p, at)), known = book.stream()
                    .anyMatch(entry -> tree.stream().anyMatch(at -> entry.cut.contains(at) || entry.seen.containsKey(at)));
            if (held) going++;
            else if (known) booked++;
            else {
                half++;
                left += standing;
            }
            // Two large oaks can touch. The logs show whether this one was left half, or whether somebody only took the end of a limb that hung in the way.
            var foot = tree.getFirst();
            LOG.info("LAB_HALF wood={} run={} agent={} now={} foot={} shape=\"{}\" beside=\"{}\"", lane.load.name(), lane.load.run, lane.agent.alias(), held ? "going" : known ? "booked" : "left", foot.toShortString(),
                    tree.stream().map(at -> (p.level().getBlockState(at).is(BlockTags.LOGS) ? "r" : "c") + at.subtract(foot).toShortString().replace(" ", "")).collect(Collectors.joining(" ")),
                    lane.trees.stream().map(List::getFirst).filter(at -> at != foot && at.distSqr(foot) < 16 * 16).map(at -> at.subtract(foot).toShortString().replace(" ", "")).collect(Collectors.joining(" ")));
        }
        LOG.info("LAB_LOAD wood={} run={} agent={} end={} logs={} ticks={} felling={} cut={} half={} left={} going={} booked={} home={} saplings={} detail={}", lane.load.name(), lane.load.run, lane.agent.alias(), outcome, got,
                lane.ticks, lane.felling, cut, half, left, going, booked, Math.sqrt(p.blockPosition().distSqr(lane.mark)) < 6, p.getInventory().countItem(Items.SPRUCE_SAPLING), lane.trip.detail());
        var tally = tallies.computeIfAbsent(lane.load.name(), w -> new Tally());
        tally.loads++;
        tally.logs += got;
        tally.ticks += lane.ticks;
        tally.felling += lane.felling;
        tally.cut += cut;
        tally.half += half;
        tally.booked += booked;
        tally.left += left;
        tally.each.add(got + "@" + lane.ticks);
        lane.time.forEach((what, n) -> tally.time.merge(what, n, Integer::sum));
        lane.trip = null;
        lane.load = null;
        over++;
    }

    /** The step of the trip, the stage at the tree and whether the resident walks meanwhile. */
    private static String doing(Skill job, EntityPlayerMPFake p) {
        if (job instanceof SiteErrand errand) {
            var step = peek(errand, "child");
            if (step instanceof MaterialTrip trip) return "trip " + doing(trip, p);
            return step instanceof Gather ? "near TIMBER" : step == null ? "between" : "making " + ((Skill) step).skillName();
        }
        var trip = (MaterialTrip) job;
        var text = new StringBuilder(String.valueOf(peek(trip, "step")));
        var child = peek(trip, "child");
        if (child instanceof Gather gather) {
            text.append('.').append(peek(gather, "stage"));
            if (peek(gather, "step") instanceof Skill step) text.append('.').append(step.getClass().getSimpleName());
            if (peek(gather, "tunnel") instanceof LeafShake shake && shake.active()) text.append(" leaf");
            if (peek(gather, "tree") instanceof Treetops.Tree tree) text.append(tree.steps.isEmpty() ? " tree" : " raised");
        } else if (child == null) text.append(" between");
        return text.append(!p.onGround() ? " air" : p.getDeltaMovement().horizontalDistance() > 0.04 ? " walking" : " standing").toString();
    }

    /** For the trace only: the logs a job at the trees still waits for, and where they lie. */
    private static String loose(Skill trip, EntityPlayerMPFake p) {
        if (trip instanceof SiteErrand) return "";
        if (!(peek(trip, "child") instanceof Gather gather) || !(peek(gather, "outstanding") instanceof Integer open) || open == 0) return "";
        var text = new StringBuilder(" loose=" + open);
        for (var item : p.level().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(8, 9, 8), item -> item.getItem().is(net.minecraft.tags.ItemTags.LOGS)))
            text.append(String.format(" [%.1f %.1f %.1f %s on %s seen=%s]", item.getX() - p.getX(), item.getY() - p.getY(), item.getZ() - p.getZ(), item.onGround() ? "lies" : "falls",
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(BlockPos.containing(item.getX(), item.getY() - 0.05, item.getZ())).getBlock()).getPath(),
                    p.hasLineOfSight(item)));
        return text.toString();
    }

    /** The trees that somebody means to come back to, each by itself: two entries at the same place are two trees. */
    private static Set<Treetops.Tree> book(Tasks tasks) {
        Set<Treetops.Tree> trees = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (var tree : (java.util.Collection<?>) peek(tasks.claims().treetops, "pending")) trees.add((Treetops.Tree) tree);
        return trees;
    }

    private static Object peek(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException none) {
            throw new AssertionError(none);
        }
    }

    /** Test staging only: a fresh wood, and the resident on its mark with an axe and bread. */
    private static void stage(EntityPlayerMPFake p, Lane lane) {
        var level = p.level();
        var corner = lane.corner();
        for (var at : BlockPos.betweenClosed(corner.offset(-10, 0, -10), corner.offset(WIDE + 10, 30, WIDE + 10)))
            if (!level.getBlockState(at).isAir()) level.setBlock(at.immutable(), Blocks.AIR.defaultBlockState(), 2 | 16);
        for (var at : BlockPos.betweenClosed(corner.offset(-10, -1, -10), corner.offset(WIDE + 10, -1, WIDE + 10)))
            level.setBlock(at.immutable(), Blocks.GRASS_BLOCK.defaultBlockState(), 2 | 16);
        level.getEntitiesOfClass(ItemEntity.class, new AABB(corner).inflate(90)).forEach(ItemEntity::discard);
        // A bench that somebody has left stands there for nobody after this.
        for (var at : BlockPos.betweenClosed(lane.mark.offset(-AWAY, 0, -20), lane.mark.offset(12, 3, 20)))
            if (level.getBlockState(at).is(Blocks.CRAFTING_TABLE)) level.setBlock(at.immutable(), Blocks.AIR.defaultBlockState(), 2 | 16);
        lane.trees.clear();
        var taken = new HashSet<BlockPos>();
        String[] wood = lane.load.wood.split(":");
        var random = RandomSource.create(lane.load.run * 7919L + wood[0].hashCode());
        if (wood[0].equals("grove")) for (int i = 0; i < WIDE / 5; i++) for (int j = 0; j < WIDE / 5; j++) {
            var foot = corner.offset(i * 5, 0, j * 5 + i % 2 * 2);
            TwinStage.tree(level, foot);
            witness(level, lane, foot, taken);
        } else {
            int gap = wood.length > 1 ? Integer.parseInt(wood[1]) : 6, most = wood.length > 2 ? Integer.parseInt(wood[2]) : Integer.MAX_VALUE;
            var feature = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(ResourceKey.create(Registries.FEATURE, Identifier.withDefaultNamespace(wood[0]))).value();
            // A few of them stand in the row closest to the mark.
            for (int x = wood.length > 2 ? WIDE - gap : 0; x < WIDE; x += gap) for (int z = 0; z < WIDE && lane.trees.size() < most; z += gap) {
                var foot = corner.offset(x + random.nextInt(gap), 0, z + random.nextInt(gap));
                feature.place(level, level.getChunkSource().getGenerator(), random, foot);
                witness(level, lane, foot, taken);
            }
        }
        SiteStage.kit(p, TOOL.equals("hand") ? Map.of("bread", BREAD) : Map.of(TOOL, 1, "bread", BREAD));
        SiteStage.put(p, lane.mark);
    }

    /** The logs that came up with the tree on this foot. */
    private static void witness(ServerLevel level, Lane lane, BlockPos foot, HashSet<BlockPos> taken) {
        var logs = new ArrayList<BlockPos>();
        for (var at : BlockPos.betweenClosed(foot.offset(-4, 0, -4), foot.offset(4, 26, 4))) {
            BlockState state = level.getBlockState(at);
            if (state.is(BlockTags.LOGS) && taken.add(at.immutable())) logs.add(at.immutable());
        }
        if (!logs.isEmpty()) lane.trees.add(logs);
    }
}
