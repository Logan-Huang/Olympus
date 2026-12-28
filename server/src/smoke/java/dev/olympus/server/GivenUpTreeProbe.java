package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Five of the trees that the crew of the lodge gave up most often, on the generated ground where they stand
 * ({@code -PsiteLab=GivenUpTreeProbe -PlabWild=true}, seed 7028296076307901882). Two residents with an axe each stand where the
 * logs of the 25th saw others give up, and are asked for wood the way a trip for the house asks. Whoever comes back with
 * nothing is asked again until 1,200 ticks are over, as long as a trip looks. The scene puts them there, counts, and puts the trees
 * back before the next case. {@code -PlabCase=a,a,b} names some of the trees. It fails when a tree that can be reached with one
 * step up is not carried away whole. The two on steep banks are only measured: others stand nearer by.
 */
public final class GivenUpTreeProbe implements SiteLab {
    private record Spot(String name, BlockPos root, List<BlockPos> stances) {
        static Spot of(String name, int x, int y, int z, int... feet) {
            var root = new BlockPos(x, y, z);
            var at = new ArrayList<BlockPos>();
            for (int i = 0; i < feet.length; i += 3) at.add(root.offset(feet[i], feet[i + 1], feet[i + 2]));
            return new Spot(name, root, at);
        }
    }

    /** Where most of them stood when they gave up, from three runs of the lodge. */
    private static final List<Spot> SPOTS = List.of(
            Spot.of("a", 6, 94, 71, -2, -1, -1, -1, -1, -2),
            Spot.of("b", -1, 94, 75, 0, -1, -2, 2, 0, 0),
            Spot.of("c", 32, 107, 42, -2, -10, 5, 0, -4, 2),
            Spot.of("d", 29, 97, 63, -2, -1, -1, -1, -1, -2),
            Spot.of("e", 9, 99, 83, -2, -3, -3, -3, -3, -2),
            // Tree a again, for one resident at the very place where three of its logs stayed on the next step in sight.
            Spot.of("s", 6, 94, 71, -2, -1, -1),
            // The same, and in the middle of the jump another log lands: nearer than the one it goes for, or within reach of the hands.
            // Left to themselves they fall like that once in twenty times.
            Spot.of("n", 6, 94, 71, -2, -1, -1),
            Spot.of("r", 6, 94, 71, -2, -1, -1));
    private static final Vec3 EDGE = new Vec3(4.60, 93, 70.46);
    // Flush with the two blocks behind them, as they fall by themselves. A hair further and the game pushes them out on the other side.
    private static final List<Vec3> LAY = List.of(new Vec3(6.875, 94, 71.13), new Vec3(6.875, 94, 71.875));
    private static final Vec3 NEARER = new Vec3(5.80, 94, 71.93), WITHIN = new Vec3(5.90, 94, 70.90);
    private static final List<String> ONE_STEP = List.of("a", "b", "d", "s", "n", "r"), JUMPS = List.of("n", "r");
    private static final int TIME = Integer.getInteger("olympus.test.labTicks", 1200), LOAD = 18;

    private final List<String> cases = List.of(System.getProperty("olympus.test.labCase", "a,b,c,d,e").split(","));
    private final List<Agent> crew = Roster.SLOTS.subList(0, 2).stream().map(slot -> new Agent(slot, slot)).toList();
    private final Map<Agent, String> ends = new HashMap<>();
    private final List<String> standing = new ArrayList<>();
    /** The five trees and the ground around them as they grew. */
    private final Map<BlockPos, BlockState> grown = new HashMap<>();
    private Tasks tasks;
    private Set<BlockPos> logs;
    private boolean called, manual, laid;
    private int next, waited, ticks, first, felled, asked, met;

    @Override public int limit() { return cases.size() * (TIME + 600) + 4000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (!manual) {
            // A join can time out on a busy machine. The clock runs faster only once they are here.
            TwinStage.check(++waited < 3000, "The two did not join");
            if (waited % 700 == 0) for (var agent : crew) if (SiteStage.player(server, agent) == null) command.accept("spawn " + agent.alias());
            if (!SiteStage.here(server, crew)) return false;
            server.tickRateManager().setTickRate(100);
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            tasks = StockProbe.tasks();
            manual = true;
            waited = 0;
            return false;
        }
        if (next == cases.size()) return done();
        var spot = SPOTS.stream().filter(s -> s.name.equals(cases.get(next))).findFirst().orElseThrow();
        if (logs == null) {
            stage(server, level, spot);
            return false;
        }
        // The snow and the grass around them have to be there before anybody looks.
        if (waited < 40) {
            waited++;
            return false;
        }
        long left = logs.stream().filter(at -> level.getBlockState(at).is(BlockTags.LOGS)).count();
        if (left < logs.size() && first == 0) first = ticks;
        if (left == 0 && felled == 0) felled = ticks;
        // A tree is worth what somebody carries away.
        int lying = level.getEntitiesOfClass(ItemEntity.class, new AABB(spot.root).inflate(8), item -> item.getItem().is(ItemTags.LOGS))
                .stream().mapToInt(item -> item.getItem().getCount()).sum();
        if (left == 0 && !laid && JUMPS.contains(spot.name)) lay(level, spot);
        if ((left > 0 || lying > 0) && ++ticks <= TIME) {
            for (var agent : at(spot)) if (!tasks.busy(agent)) {
                asked++;
                tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(),
                        new Gather(tasks.claims(), LOAD, null, 24).ofWood("oak").forCrew(), result -> ends.put(agent, result.status() + " " + result.detail()));
            }
            trace(level, spot);
            return false;
        }
        int packs = 0;
        for (var agent : at(spot)) {
            var p = SiteStage.player(server, agent);
            packs += SchematicSupply.held(p).entrySet().stream().filter(e -> e.getKey().endsWith("_log")).mapToInt(Map.Entry::getValue).sum();
            Olympus.LOG.info("LAB_END case={} agent={} from={} at={} last={}", spot.name, agent.alias(), spot.stances.get(crew.indexOf(agent)).subtract(spot.root).toShortString(),
                    p.blockPosition().subtract(spot.root).toShortString(), ends.get(agent));
            tasks.cancel(agent, p);
        }
        Olympus.LOG.info("LAB_RESULT case={} root={} logs={} left={} lying={} ticks={} firstCut={} felled={} asked={} packs={}", spot.name, spot.root.toShortString(), logs.size(), left, lying,
                Math.min(ticks, TIME), first == 0 ? "never" : first, felled == 0 ? "never" : felled, asked, packs);
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(spot.root).inflate(12), e -> e.getItem().is(ItemTags.LOGS)))
            Olympus.LOG.info("LAB_LYING case={} count={} at={} on={}", spot.name, item.getItem().getCount(), item.position().subtract(Vec3.atLowerCornerOf(spot.root)),
                    level.getBlockState(item.getOnPos()).getBlock());
        if (left + lying > 0 && ONE_STEP.contains(spot.name)) standing.add(spot.name);
        logs = null;
        return ++next == cases.size() && done();
    }

    private List<Agent> at(Spot spot) { return crew.subList(0, spot.stances.size()); }

    private boolean done() {
        TwinStage.check(standing.isEmpty(), "Not carried away whole: " + standing);
        return true;
    }

    private void stage(MinecraftServer server, ServerLevel level, Spot spot) {
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) level.getChunk((spot.root.getX() >> 4) + x, (spot.root.getZ() >> 4) + z);
        if (grown.isEmpty()) for (var s : SPOTS) remember(level, s.root);
        grown.forEach((at, state) -> { if (level.getBlockState(at) != state) level.setBlock(at, state, 2 | 16); });
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(spot.root).inflate(64))) item.discard();
        // Their book of half cut trees would send somebody after logs that are back in place.
        try {
            var field = Treetops.class.getDeclaredField("pending");
            field.setAccessible(true);
            ((List<?>) field.get(tasks.claims().treetops)).clear();
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        // Their waiting between the cases adds up until somebody leads them away, and a tree given up in one is left alone in the next.
        HoleWatch.clear();
        tasks.claims().vision.givenUp.cut(spot.root);
        tasks.claims().vision.unreached.cut(spot.root, 32);
        logs = trunk(level, spot.root);
        if (logs.isEmpty()) {
            // A few trees at the edge of a chunk only grow when the chunks are made in a certain order.
            Olympus.LOG.info("LAB_MISSING case={} root={}", spot.name, spot.root.toShortString());
            logs = null;
            TwinStage.check(++next < cases.size() || met > 0, "None of the trees, is this the seed of the lodge?");
            return;
        }
        met++;
        for (int i = 0; i < at(spot).size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of("stone_axe", 1, "bread", 16));
            SiteStage.put(p, spot.stances.get(i));
            // Whoever comes on foot seldom stops in the middle of a cell. Each further time they stand towards another corner of it.
            int before = java.util.Collections.frequency(cases.subList(0, next), spot.name);
            var corner = p.position().add(before == 0 ? 0 : (before & 1) == 0 ? .28 : -.28, 0, before == 0 ? 0 : (before & 2) == 0 ? .28 : -.28);
            if (spot.name.equals("s") || JUMPS.contains(spot.name)) corner = EDGE;
            if (level.noCollision(p, p.getBoundingBox().move(corner.subtract(p.position())))) p.snapTo(corner);
        }
        ends.clear();
        waited = ticks = first = felled = asked = traced = 0;
        laid = false;
        Olympus.LOG.info("LAB_START case={} root={} logs={}", spot.name, spot.root.toShortString(), logs.size());
        slice(level, spot, "west to east", 1, 0);
        slice(level, spot, "north to south", 0, 1);
    }

    /** All logs lie on the far side of the step until the jump has begun. They stay the same drops of the same tree. */
    private void lay(ServerLevel level, Spot spot) {
        var p = SiteStage.player(level.getServer(), crew.getFirst());
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(spot.root).inflate(8), item -> item.getItem().is(ItemTags.LOGS));
        for (int i = 0; i < drops.size(); i++) put(drops.get(i), LAY.get(i % LAY.size()));
        if (p.onGround() || p.getY() < EDGE.y + .3) return;
        laid = true;
        drops.stream().filter(item -> item.position().equals(LAY.getLast())).findFirst().ifPresent(item -> put(item, spot.name.equals("n") ? NEARER : WITHIN));
        Olympus.LOG.info("LAB_LAY case={} t={} logs={}", spot.name, ticks, drops.size());
    }

    private static void put(ItemEntity item, Vec3 at) {
        item.setPos(at);
        item.setDeltaMovement(Vec3.ZERO);
    }

    /** 13 by 19 by 13 blocks. */
    private void remember(ServerLevel level, BlockPos root) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) level.getChunk((root.getX() >> 4) + x, (root.getZ() >> 4) + z);
        for (var at : BlockPos.betweenClosed(root.offset(-6, -4, -6), root.offset(6, 14, 6))) grown.put(at.immutable(), level.getBlockState(at));
    }

    /** Every other tick of those who stand close to a log on the ground, 150 lines for each case, and the ground there at the first one. */
    private void trace(ServerLevel level, Spot spot) {
        if (traced > 150) return;
        for (var agent : at(spot)) {
            var p = SiteStage.player(level.getServer(), agent);
            if (p == null) continue;
            var drop = level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(3.5, 3, 3.5),
                    item -> item.getItem().is(ItemTags.LOGS) && item.onGround()).stream().min(java.util.Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
            if (drop == null) continue;
            if (traced++ == 0 || p.tickCount % 40 < 2) for (int y = 3; y >= -1; y--) {
                var row = new StringBuilder();
                for (int z = -3; z <= 3; z++) {
                    for (int x = -3; x <= 3; x++) {
                        var at = p.blockPosition().offset(x, y, z);
                        var state = level.getBlockState(at);
                        row.append(state.getCollisionShape(level, at).isEmpty() ? '.' : state.is(BlockTags.LEAVES) ? '+' : state.isCollisionShapeFullBlock(level, at) ? '#' : '~');
                    }
                    row.append(' ');
                }
                Olympus.LOG.info("LAB_GROUND case={} agent={} feet={} y={} north to south, each west to east: {}", spot.name, agent.alias(), p.blockPosition().toShortString(), y, row);
            }
            Olympus.LOG.info("LAB_TRACE case={} t={} agent={} at={} move={} ground={} drop={} yaw={} keys={} touches={} {}", spot.name, ticks, agent.alias(),
                    at(p.position()), at(p.getDeltaMovement()), p.onGround(), at(drop.position()), Math.round(p.getYRot()),
                    String.format("%.1f,%.1f", p.zza, p.xxa), p.getBoundingBox().inflate(1, .5, 1).intersects(drop.getBoundingBox()), way(tasks.job(agent)));
        }
    }

    /** Where the navigator of a cutter is going, and how many steps it has planned. */
    private static String way(Skill job) {
        if (!(job instanceof Gather)) return "way=none";
        try {
            var navigator = field(job, "navigator");
            var goal = (Vec3) field(navigator, "previousGoal");
            return "goal=" + (goal == null ? "none" : at(goal)) + " path=" + ((java.util.Collection<?>) field(navigator, "path")).size() + " stage=" + field(job, "stageTicks");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static Object field(Object of, String name) throws ReflectiveOperationException {
        var field = of.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(of);
    }

    private int traced;
    private static String at(Vec3 v) { return String.format("%.2f,%.2f,%.2f", v.x, v.y, v.z); }

    /** All logs that hang together with this one, 200 at most. */
    private static Set<BlockPos> trunk(ServerLevel level, BlockPos root) {
        var found = new LinkedHashSet<BlockPos>();
        var open = new ArrayDeque<BlockPos>(List.of(root));
        while (!open.isEmpty() && found.size() < 200) {
            var at = open.poll();
            if (!level.getBlockState(at).is(BlockTags.LOGS) || !found.add(at)) continue;
            for (var near : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) if (!found.contains(near)) open.add(near.immutable());
        }
        return found;
    }

    /** The ground and the crown in a cut through the trunk: O log, + leaves, # full block, . open, ~ anything else. */
    private static void slice(ServerLevel level, Spot spot, String way, int dx, int dz) {
        for (int y = 5; y >= -4; y--) {
            var row = new StringBuilder();
            for (int i = -6; i <= 6; i++) {
                var at = spot.root.offset(i * dx, y, i * dz);
                var state = level.getBlockState(at);
                row.append(state.is(BlockTags.LOGS) ? 'O' : state.is(BlockTags.LEAVES) ? '+' : state.isCollisionShapeFullBlock(level, at) ? '#'
                        : state.getCollisionShape(level, at).isEmpty() ? '.' : '~');
            }
            Olympus.LOG.info("LAB_CUT case={} {} y={} {}", spot.name, way, String.format("%2d", y), row);
        }
    }
}
