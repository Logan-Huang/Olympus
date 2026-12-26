package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** One empty spruce expedition. Small spruce tips and the four general chart marks
 * occupy different tiles. Only the normal surface sampler can create a mark. */
public final class EmptyGroveRetryProbe implements SiteLab {
    private static final BlockPos HOME = new BlockPos(200, SiteStage.FLOOR, 200);
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private GroveChart chart;
    private MaterialTrip trip;
    private Gather gather;
    private int staged, randomSpeed, started, entries, bare, choices, nextCheck;
    private boolean skipped;
    private record Visit(int child, int selected, int searched) {}
    private final Map<GroveChart.Crown, Visit> local = new HashMap<>(), exhausted = new HashMap<>();
    private GroveChart.Crown active;
    private double range;
    private int selected;

    @Override public int limit() { return 18_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        int now = server.getTickCount();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, agent);
        if (staged == 0 && (p == null || !p.onGround())) return false;
        check(p != null && p.isAlive() && Survival.allowed(agent, p), "Lost survival scout");
        if (staged == 0) {
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected fresh flat SiteLab");
            server.tickRateManager().setTickRate(180);
            chart = field(Claims.class, tasks.claims(), "chart");
            stage(p, server);
            staged = now;
            return false;
        }
        if (trip == null) {
            Map<Long, GroveChart.Crown> marks = field(GroveChart.class, chart, "crowns");
            check(now - staged < 600, "Missing natural chart marks " + marks);
            if (now - staged < 120 || !p.onGround() || marks.size() < 4) return false;
            check(marks.size() == 4 && marks.values().stream().allMatch(EmptyGroveRetryProbe::birch)
                    && p.blockPosition().equals(HOME) && p.getInventory().isEmpty(), "Unexpected setup " + marks);
            p.level().getGameRules().set(GameRules.RANDOM_TICK_SPEED, randomSpeed, server);
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 45,
                    HOME.offset(-2, 0, -2), HOME.offset(2, 3, 2), 0);
            started = now;
            tasks.start(agent, p, id, trip, result -> Olympus.LOG.info("GROVE_RETRY_END {}", result));
            return false;
        }
        for (var block : List.of(Blocks.SPRUCE_LOG, Blocks.BIRCH_LOG))
            check(p.getStats().getValue(Stats.BLOCK_MINED, block) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, block.asItem()) == 0
                    && p.getInventory().countItem(block.asItem()) == 0, "Unexpected timber " + block);
        Skill child = field(MaterialTrip.class, trip, "child");
        if (gather != child && gather != null) {
            check(gather.collected() == 0, "Unexpected Gather credit");
            if (gather.bare()) {
                bare++;
                exhausted.putAll(local);
            }
            Olympus.LOG.info("GROVE_RETRY_EXIT age={} child={} bare={} reached={} feet={} detail={}",
                    now - started, entries, gather.bare(), local, p.blockPosition(), gather.detail());
            if (skipped && gather.bare() && tasks.current(agent, id) && tasks.assigned(agent, trip)) {
                Olympus.LOG.info("GROVE_RETRY_RESULT age={} children={} bare={} choices={} credited=0",
                        now - started, entries, bare, choices);
                return true;
            }
            gather = null;
            active = null;
            local.clear();
        }
        if (now - started >= 16_000 || trip.homebound() || !tasks.current(agent, id) || !tasks.assigned(agent, trip))
            throw new AssertionError("Inconclusive retry window children=" + entries + " bare=" + bare
                    + " choices=" + choices + " exhausted=" + exhausted + " task=" + trip.detail());
        if (child instanceof Gather current) observe(p, current, now);
        return false;
    }

    // Like EmptyCrownProbe, every stem is birch. Let vanilla propagate leaf distance
    // from the logs before enabling random decay. Never write sightings or rest times.
    private void stage(EntityPlayerMPFake p, MinecraftServer server) {
        SiteStage.put(p, HOME);
        var level = p.level();
        randomSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (x == 0 && z == 0) continue;
            var root = HOME.offset(16 * x, 0, 16 * z);
            boolean mapped = Math.abs(x) == 1 && Math.abs(z) == 1;
            int height = mapped ? 4 : 3;
            var leaf = (mapped ? Blocks.BIRCH_LEAVES : Blocks.SPRUCE_LEAVES).defaultBlockState();
            // Four exposed leaf pixels over a hidden stem are below GroveChart's six-pixel threshold.
            for (int dx = mapped ? -2 : 0; dx <= (mapped ? 2 : 1); dx++)
                for (int dz = mapped ? -2 : -1; dz <= (mapped ? 2 : 0); dz++)
                    level.setBlockAndUpdate(root.offset(dx, height, dz), leaf);
            if (!mapped) for (int y = 1; y <= 2; y++) level.setBlockAndUpdate(root.north().above(y), leaf);
            for (int y = 0; y < height; y++) level.setBlockAndUpdate(root.above(y), Blocks.BIRCH_LOG.defaultBlockState());
        }
    }

    private static boolean birch(GroveChart.Crown c) {
        return Math.abs(c.x() - HOME.getX()) == 16 && Math.abs(c.z() - HOME.getZ()) == 16
                && c.leaves() == 25 && c.logs() == 0;
    }

    private void observe(EntityPlayerMPFake p, Gather current, int now) {
        int age = now - started;
        if (current != gather) {
            OutcropSight.Find hit = field(MaterialTrip.class, trip, "target");
            check(hit != null && hit.state().is(Blocks.SPRUCE_LEAVES) && CanopyStep.natural(hit.state())
                    && "spruce".equals(field(Gather.class, current, "species")), "Missing real leaf handoff " + hit);
            gather = current;
            skipped = false;
            nextCheck = 0;
            ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
            Olympus.LOG.info("GROVE_RETRY_ENTER age={} child={} feet={} hit={} lead={}",
                    age, ++entries, p.blockPosition(), hit.pos(), lead);
        }
        check(current.collected() == 0, "Credited an empty search");
        Scout scout = field(Gather.class, current, "scout");
        GroveChart.Crown mark = field(Scout.class, scout, "mapped");
        if (active != null && p.onGround() && range - distance(p, active) >= 2) {
            var prior = exhausted.get(active);
            if (prior != null)
                throw new AssertionError("Reapproached unchanged empty chart " + active + " prior=" + prior
                        + " child=" + entries + " selected=" + selected + " advanced=" + age
                        + " range=" + range + " now=" + distance(p, active) + " feet=" + p.blockPosition());
            if (distance(p, active) <= 12 && chart.searchedRecently(active.x(), active.z(), now))
                local.putIfAbsent(active, new Visit(entries, selected, age));
        }
        int checkAt = field(Scout.class, scout, "nextMapCheck");
        if (mark != null && !mark.equals(active)) {
            check(birch(mark), "Unexpected general chart " + mark);
            selected = age;
            range = distance(p, mark);
            Olympus.LOG.info("GROVE_RETRY_MAP age={} child={} choice={} feet={} mark={} prior={}",
                    age, entries, ++choices, p.blockPosition(), mark, exhausted.get(mark));
        } else if (mark == null && checkAt > nextCheck) {
            // An actual empty lookup with a formerly searched mark back in range. Never call choose here.
            List<Vec3> visited = field(Scout.class, scout, "visited");
            var origin = BlockPos.containing(visited.getFirst());
            for (var c : exhausted.keySet()) {
                int dx = c.x() - p.getBlockX(), dz = c.z() - p.getBlockZ();
                if (dx * dx + dz * dz < 12 * 12 || dx * dx + dz * dz > 24 * 24
                        || Math.hypot(c.x() - origin.getX(), c.z() - origin.getZ()) > 24
                        || chart.unavailable(c.x(), c.z(), now) || !tasks.claims().permitted(p, c)) continue;
                Olympus.LOG.info("GROVE_RETRY_SKIPPED age={} child={} prior={} mark={}", age, entries, exhausted.get(c), c);
                skipped = true;
            }
        }
        active = mark;
        nextCheck = checkAt;
    }

    private static double distance(EntityPlayerMPFake p, GroveChart.Crown mark) {
        return Math.hypot(mark.x() + .5 - p.getX(), mark.z() + .5 - p.getZ());
    }
}
