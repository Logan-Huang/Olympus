package dev.olympus.server;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Benchmark only (phases 225–229). Every resident starts empty at the natural spawn of a disposable world
 * generated from the requested seed, with the production join defaults. The probe only watches: it records
 * the first tick each player holds a milestone item, deaths, the share of ticks without a task and the
 * deepest level reached. Nothing is given, moved or edited.
 */
public final class RealStartProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    /** Milestones in the order a player usually reaches them. */
    private static final List<Item> MILESTONES = List.of(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_INGOT,
            Items.IRON_PICKAXE, Items.DIAMOND);
    private static final List<String> LABELS = List.of("wood", "stone", "ingot", "ironpick", "diamond");

    private final int budget = Integer.getInteger("olympus.test.realTicks", 12000);
    private final int crew = Math.clamp(Integer.getInteger("olympus.test.realCrew", 15), 1, Roster.SLOTS.size());
    private final float rate = Float.parseFloat(System.getProperty("olympus.test.realRate", "100"));
    // Phase 226: each resident is switched to manual and given one counted diamond order instead.
    private final int order = Integer.getInteger("olympus.test.realDiamonds", 0);
    private final Map<String, Track> tracks = new LinkedHashMap<>();
    private Tasks tasks;
    private int ticks;
    private long started;

    private static final class Track {
        final Agent agent;
        final int[] first = {-1, -1, -1, -1, -1};
        int idle, deaths, baseDeaths = -1, minY = Integer.MAX_VALUE, lastDeathTick = -1;
        boolean ordered;
        Track(Agent agent) { this.agent = agent; }
    }

    /** The roster slots this benchmark spawns, in roster order. */
    public static List<String> crew() {
        return Roster.SLOTS.subList(0, Math.clamp(Integer.getInteger("olympus.test.realCrew", 15), 1, Roster.SLOTS.size()));
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (ticks == 0) {
            // Start the clock once everybody has joined and landed.
            if (list.getPlayerCount() < crew) return false;
            for (var slot : crew()) {
                var agent = new Agent(slot, slot);
                var p = list.getPlayer(agent.id());
                if (p == null || !p.onGround()) return false;
                require(p.getInventory().isEmpty(), "Expected no starting items for " + slot);
                tracks.put(slot, new Track(agent));
            }
            tasks = StockProbe.tasks();
            server.tickRateManager().setTickRate(rate);
            started = System.nanoTime();
            var spawn = server.overworld().getRespawnData().pos();
            LOG.info("REALSTART begin crew={} budget={} rate={} seed={} spawn={}", crew, budget, rate,
                    server.overworld().getSeed(), spawn.toShortString());
        }
        ticks++;
        if (order > 0 && ticks == 1) for (var slot : crew()) command.accept("mode " + slot + " manual");
        if (order > 0 && ticks % 20 == 5) {
            for (var track : tracks.values()) {
                var p = list.getPlayer(track.agent.id());
                if (track.ordered || p == null || !p.isAlive() || !p.onGround() || tasks.busy(track.agent)) continue;
                command.accept("diamonds " + track.agent.slot() + " " + order);
                track.ordered = tasks.busy(track.agent);
                if (track.ordered) LOG.info("REALSTART order agent={} tick={} diamonds={}", track.agent.slot(), ticks, order);
            }
        }
        for (var track : tracks.values()) {
            ServerPlayer p = list.getPlayer(track.agent.id());
            require(p != null, "Lost " + track.agent.slot());
            int dead = p.getStats().getValue(Stats.CUSTOM, Stats.DEATHS);
            if (track.baseDeaths < 0) track.baseDeaths = dead;
            if (dead - track.baseDeaths > track.deaths) {
                track.deaths = dead - track.baseDeaths;
                track.lastDeathTick = ticks;
                LOG.info("REALSTART death agent={} tick={} at={} deaths={}", track.agent.slot(), ticks,
                        p.blockPosition().toShortString(), track.deaths);
            }
            if (!p.isAlive()) continue;
            if (!tasks.busy(track.agent)) track.idle++;
            track.minY = Math.min(track.minY, p.getBlockY());
            var inv = p.getInventory();
            for (int i = 0; i < MILESTONES.size(); i++) {
                if (track.first[i] >= 0 || inv.countItem(MILESTONES.get(i)) == 0) continue;
                track.first[i] = ticks;
                LOG.info("REALSTART milestone agent={} item={} tick={} y={}", track.agent.slot(), LABELS.get(i), ticks,
                        p.getBlockY());
            }
        }
        if (ticks % 1000 == 0) {
            double seconds = (System.nanoTime() - started) / 1e9;
            LOG.info("REALSTART progress tick={} tps={}", ticks, String.format(Locale.ROOT, "%.1f", ticks / seconds));
            for (var track : tracks.values()) {
                var p = list.getPlayer(track.agent.id());
                LOG.info("REALSTART status agent={} tick={} y={} idle={} state={}", track.agent.slot(), ticks,
                        p == null ? "?" : p.getBlockY(), percent(track.idle), tasks.state(track.agent));
            }
        }
        // An order run ends once every order has finished.
        boolean finished = order > 0 && tracks.values().stream().allMatch(t -> t.ordered && !tasks.busy(t.agent));
        if (ticks < budget && !finished) return false;
        summary();
        return true;
    }

    private void summary() {
        double seconds = (System.nanoTime() - started) / 1e9;
        LOG.info("REALSTART summary ticks={} wallSeconds={} tps={}", ticks, String.format(Locale.ROOT, "%.0f", seconds),
                String.format(Locale.ROOT, "%.1f", ticks / seconds));
        int deaths = 0;
        long idle = 0;
        int[] reached = new int[MILESTONES.size()];
        var times = new ArrayList<List<Integer>>();
        for (int i = 0; i < MILESTONES.size(); i++) times.add(new ArrayList<>());
        for (var track : tracks.values()) {
            var line = new StringBuilder("REALSTART agent=").append(track.agent.slot());
            for (int i = 0; i < MILESTONES.size(); i++) {
                line.append(' ').append(LABELS.get(i)).append('=').append(track.first[i] < 0 ? "-" : track.first[i]);
                if (track.first[i] >= 0) {
                    reached[i]++;
                    times.get(i).add(track.first[i]);
                }
            }
            line.append(" deaths=").append(track.deaths).append(" idle=").append(percent(track.idle))
                    .append(" minY=").append(track.minY);
            LOG.info(line.toString());
            deaths += track.deaths;
            idle += track.idle;
        }
        var total = new StringBuilder("REALSTART totals crew=").append(tracks.size()).append(" deaths=").append(deaths)
                .append(" idle=").append(String.format(Locale.ROOT, "%.1f%%", 100.0 * idle / Math.max(1, (long) ticks * tracks.size())));
        for (int i = 0; i < MILESTONES.size(); i++) {
            var sorted = times.get(i).stream().sorted().toList();
            total.append(' ').append(LABELS.get(i)).append('=').append(reached[i]).append('/').append(tracks.size());
            if (!sorted.isEmpty()) total.append("(first ").append(sorted.getFirst()).append(", median ")
                    .append(sorted.get(sorted.size() / 2)).append(')');
        }
        LOG.info(total.toString());
    }

    private String percent(int idle) {
        return String.format(Locale.ROOT, "%.0f%%", 100.0 * idle / Math.max(1, ticks));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
