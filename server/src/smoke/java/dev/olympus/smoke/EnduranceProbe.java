package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static dev.olympus.smoke.ServerScenario.check;

/** Full roster of autonomous agents, normal generation, no fixtures. Report actual activity even after jobs finish. */
final class EnduranceProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private final int duration = Integer.getInteger("olympus.test.soakSeconds", 180);
    private Set<UUID> roster;
    private long[] samples;
    private int measured;
    private int ticks;
    private long start;
    private long startCpu;
    private int maxHeap;
    private int peak;
    private int total;
    private int frames;

    int limit() { return duration * 20 + 1200; }

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = server.getPlayerList().getPlayers();
        if (roster == null) {
            if (players.size() != ServerScenario.CREW_SIZE) return false;
            check(players.stream().allMatch(p -> p.getInventory().isEmpty()), "Fresh inventory expected");
            roster = players.stream().map(p -> p.getUUID()).collect(Collectors.toUnmodifiableSet());
            check(roster.size() == ServerScenario.CREW_SIZE, "Missing unique identities");
            samples = new long[duration * 20];
            command.accept("group mode autonomous");
            return false;
        }
        check(players.size() == ServerScenario.CREW_SIZE && players.stream().allMatch(p -> roster.contains(p.getUUID())
                && p.gameMode() == GameType.SURVIVAL && !p.getAbilities().instabuild
                && !p.getAbilities().mayfly && !p.getAbilities().invulnerable), "Invalid roster or ability");
        if (++ticks < 100) return false;
        if (ticks == 100) {
            startCpu = cpuTime();
            start = System.nanoTime();
            return false;
        }
        if (ticks % 100 != 0) return false;
        var window = server.getTickTimesNanos();
        check(window.length == 100, "Unexpected tick history length");
        System.arraycopy(window, 0, samples, measured, window.length);
        measured += window.length;
        double seconds = (System.nanoTime() - start) / 1e9;
        var runtime = Runtime.getRuntime();
        int heap = (int) ((runtime.totalMemory() - runtime.freeMemory()) / 1048576);
        maxHeap = Math.max(heap, maxHeap);
        var frame = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject();
        check(!frame.get("stopped").getAsBoolean() && frame.get("online").getAsBoolean()
                && System.currentTimeMillis() - frame.get("timestamp").getAsLong() < 10000, "Stalled server telemetry");
        int active = frame.get("activeTasks").getAsInt();
        peak = Math.max(peak, active);
        total += active;
        frames++;
        LOG.info("SOAK ticks={} tps={} active={} heapMiB={} chunks={} profile={} recentPathMs={}",
                measured, measured / seconds, active, heap, frame.get("loadedChunks"),
                frame.get("effectiveProfile"), frame.get("pathMillis"));
        if (measured < samples.length) return false;
        long endCpu = cpuTime();
        double cores = startCpu >= 0 && endCpu >= startCpu ? (endCpu - startCpu) / 1e9 / seconds : Double.NaN;
        Arrays.sort(samples);
        LOG.info("ENDURANCE agents={} ticks={} seconds={} tps={} meanMs={} p95Ms={} p99Ms={} maxMs={} "
                        + "meanActive={} peakActive={} peakHeapMiB={} meanCpuCores={}",
                roster.size(), measured, seconds, measured / seconds, Arrays.stream(samples).average().orElseThrow() / 1e6,
                samples[measured * 95 / 100 - 1] / 1e6, samples[measured * 99 / 100 - 1] / 1e6,
                samples[measured - 1] / 1e6, total / (double) frames, peak, maxHeap, cores);
        check(peak > 0, "No activity observed");
        command.accept("stop");
        return true;
    }

    private static long cpuTime() {
        return ProcessHandle.current().info().totalCpuDuration().map(java.time.Duration::toNanos).orElse(-1L);
    }
}
