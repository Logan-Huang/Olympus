package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/**
 * Attack-on-sight cost with a full crew at night on a disposable flat world. Fifteen armed agents
 * stand in a camp. Twenty-four hostiles with their own AI come from every side, and forty still zombies
 * sit sealed in stone boxes that only cost sight rays. The fixture supplies gear and places mobs.
 * Every fight is vanilla. Tick time is the server's own measurement.
 */
final class CombatLoadProbe {
    private static final int SETTLE = 1500;
    private int ticks;
    private int setupAt;
    private int clearedAt;
    private Vec3 start;
    private final List<String> crew = new ArrayList<>();
    private final List<Mob> open = new ArrayList<>();
    private final List<Mob> sealed = new ArrayList<>();
    private final List<BlockPos> shell = new ArrayList<>();
    private int logOffset;
    private int quietAt;
    private int offAt;
    private long[] seen;
    /** Per-tick server time in milliseconds for the fight, the quiet camp with combat on, and with it off. */
    private final double[] sum = new double[3];
    private final double[] worst = new double[3];
    private final int[] samples = new int[3];
    private float lowest = 20;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(atlas != null && atlas.isAlive(), "Atlas died");
        ticks++;
        if (ticks == 1) {
            server.tickRateManager().setTickRate(40);
            start = Vec3.atBottomCenterOf(atlas.blockPosition());
            crew.add("Atlas");
            crew.addAll(ServerScenario.OTHERS);
            for (var name : ServerScenario.OTHERS) command.accept("spawn " + name);
            return false;
        }
        if (setupAt == 0) {
            check(ticks < 1200, "The crew did not join");
            for (var name : crew) {
                var player = server.getPlayerList().getPlayerByName("AI." + name);
                if (player == null || !player.onGround()) return false;
            }
            setup(server, atlas.level(), command);
            setupAt = ticks;
            return false;
        }
        for (var name : crew) {
            var player = server.getPlayerList().getPlayerByName("AI." + name);
            check(player != null && player.isAlive(), name + " died");
            lowest = Math.min(lowest, player.getHealth());
        }
        for (var zombie : sealed)
            check(zombie.isAlive() && zombie.getHealth() == zombie.getMaxHealth(), "A sealed zombie was attacked");
        if (ticks % 20 == 0)
            for (var pos : shell) check(atlas.level().getBlockState(pos).is(Blocks.STONE), "A sealed box was opened at " + pos);
        // Read each completed tick's own time once. The setup tick itself is excluded.
        var times = server.getTickTimesNanos();
        if (seen == null) seen = times.clone();
        int window = clearedAt == 0 ? 0 : offAt == 0 ? (quietAt == 0 ? -1 : 1) : 2;
        for (int i = 0; i < times.length; i++) {
            if (times[i] == seen[i]) continue;
            seen[i] = times[i];
            if (window < 0) continue;
            sum[window] += times[i] / 1e6;
            worst[window] = Math.max(worst[window], times[i] / 1e6);
            samples[window]++;
        }
        int alive = 0;
        for (var mob : open) if (mob.isAlive()) alive++;
        if (clearedAt == 0) {
            check(ticks - setupAt < 2400, "Load fight unresolved, " + alive + " hostiles left");
            if (alive > 0) return false;
            clearedAt = ticks;
            return false;
        }
        // Quiet camp: only the sealed boxes are in view. Every worker files at least one load report,
        // then the same camp is timed again with defense disabled for comparison.
        if (quietAt == 0) {
            if (ticks - clearedAt >= 100) quietAt = ticks;
            return false;
        }
        if (offAt == 0) {
            if (ticks - setupAt < SETTLE || ticks - quietAt < 300) return false;
            for (var name : crew) command.accept("combat " + name + " false");
            offAt = ticks;
            return false;
        }
        if (ticks - offAt < 300) return false;
        var events = Files.readString(Path.of("logs/latest.log")).substring(logOffset);
        var crowding = together(events);
        var fighters = crowding.everyone();
        int engagements = 0;
        for (var set : fighters.values()) engagements += set.size();
        int crowded = 0;
        for (var mob : open) {
            crowding.check(mob.getId(), "mob " + mob.getId());
            if (Crowding.peak(crowding.sent(), mob.getId()) > 1) crowded++;
        }
        int most = Crowding.most(crowding.sent()), plain = Crowding.most(crowding.plain()), mostAny = Crowding.most(crowding.anyone());
        for (var mob : sealed)
            check(!fighters.containsKey(String.valueOf(mob.getId())), "A sealed zombie was engaged");
        var load = Pattern.compile("event=combat_load agent=\\w+ ticks=(\\d+) scans=(\\d+) rays=(\\d+) candidates=(\\d+) peak=(\\d+) micros=(\\d+)")
                .matcher(events);
        int reports = 0, peak = 0;
        long scans = 0, rays = 0, candidates = 0, micros = 0, worstMicros = 0;
        while (load.find()) {
            reports++;
            scans += Long.parseLong(load.group(2));
            rays += Long.parseLong(load.group(3));
            candidates += Long.parseLong(load.group(4));
            peak = Math.max(peak, Integer.parseInt(load.group(5)));
            long mean = Long.parseLong(load.group(6));
            micros += mean * Long.parseLong(load.group(2));
            worstMicros = Math.max(worstMicros, mean);
        }
        check(reports >= crew.size(), "Only " + reports + " load reports");
        check(peak <= 30, "Unbounded candidate list " + peak);
        check(rays <= scans * 6 + scans, "Ray budget exceeded");
        double fight = sum[0] / Math.max(1, samples[0]);
        double quiet = sum[1] / Math.max(1, samples[1]);
        double off = sum[2] / Math.max(1, samples[2]);
        // A generous ceiling for a shared test machine. It catches runaway work, not tuning.
        check(fight < 50 && quiet < 50, "Tick time out of bounds: fight " + fight + " quiet " + quiet);
        var kills = Pattern.compile("event=combat_kill agent=(\\w+)").matcher(events);
        var byAgent = new java.util.TreeMap<String, Integer>();
        while (kills.find()) byAgent.merge(kills.group(1), 1, Integer::sum);
        LoggerFactory.getLogger("olympus-test").info(
                "COMBAT_LOAD agents={} open={} sealed={} clearTicks={} engagements={} mostSent={} mostUncalled={} mostWithSelfDefence={} sharedMobs={} fighters={} lowest={} "
                        + "fightMs={} fightWorstMs={} fightTicks={} quietMs={} quietWorstMs={} quietOffMs={} quietOffWorstMs={} reports={} "
                        + "scans={} raysPerScan={} candidatesPerScan={} peakCandidates={} meanScanMicros={} worstScanMicros={}",
                crew.size(), open.size(), sealed.size(), clearedAt - setupAt, engagements, most, plain, mostAny, crowded, byAgent.size(),
                round(lowest), round(fight), round(worst[0]), samples[0], round(quiet), round(worst[1]), round(off), round(worst[2]),
                reports, scans, round(rays / (double) Math.max(1, scans)), round(candidates / (double) Math.max(1, scans)), peak,
                micros / Math.max(1, scans), worstMicros);
        return true;
    }

    private void setup(MinecraftServer server, ServerLevel level, Consumer<String> command) throws IOException {
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), 18000L);
        for (int i = 0; i < crew.size(); i++) {
            double angle = 2 * Math.PI * i / crew.size();
            var player = server.getPlayerList().getPlayerByName("AI." + crew.get(i));
            player.snapTo(start.add(5 * Math.cos(angle), 0, 5 * Math.sin(angle)));
            player.connection.resetPosition();
            player.removeAllEffects();
            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            player.getFoodData().setSaturation(5);
            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        }
        // Four sealed 4x3x4 stone rooms, ten still zombies each, eighteen blocks out on the axes.
        var origin = BlockPos.containing(start);
        for (var corner : List.of(origin.offset(16, 0, -2), origin.offset(-21, 0, -2), origin.offset(-2, 0, 16),
                origin.offset(-2, 0, -21))) {
            for (int x = 0; x <= 5; x++)
                for (int y = 0; y <= 3; y++)
                    for (int z = 0; z <= 5; z++) {
                        var pos = corner.offset(x, y, z);
                        boolean inside = x > 0 && x < 5 && z > 0 && z < 5 && y < 3;
                        level.setBlockAndUpdate(pos, inside ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState());
                        if (!inside) shell.add(pos);
                    }
            for (int i = 0; i < 10; i++)
                sealed.add(spawn(level, EntityTypes.ZOMBIE, Vec3.atBottomCenterOf(corner.offset(1 + i % 4, 0, 1 + i / 4)), true));
        }
        // Twenty-four open hostiles with their own AI, 14 to 22 blocks out between the boxes.
        for (int i = 0; i < 24; i++) {
            double angle = Math.toRadians(90 * (i / 6) + 20 + 10 * (i % 6));
            double radius = i % 3 == 0 ? 22 : i % 3 == 1 ? 18 : 14;
            var type = i % 6 == 2 ? EntityTypes.SKELETON : i % 6 == 5 ? EntityTypes.SPIDER : EntityTypes.ZOMBIE;
            var mob = spawn(level, type, start.add(radius * Math.cos(angle), 0, radius * Math.sin(angle)), false);
            if (type == EntityTypes.SKELETON) mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            open.add(mob);
        }
        logOffset = Files.readString(Path.of("logs/latest.log")).length();
        for (var name : crew) command.accept("combat " + name + " true");
        command.accept("resume");
    }

    /**
     * Peak numbers of workers on each mob at the same moment, keyed by mob id: everyone, those the
     * crew's board sent (not self-defence or the worker's own hunt) and those sent without a call for
     * help. {@code everyone} names all who ever fought each mob.
     */
    record Crowding(Map<String, Integer> anyone, Map<String, Integer> sent, Map<String, Integer> plain,
                    Map<String, Set<String>> everyone) {
        static int peak(Map<String, Integer> peaks, int id) { return peaks.getOrDefault(String.valueOf(id), 0); }

        static int most(Map<String, Integer> peaks) {
            int most = 0;
            for (int value : peaks.values()) most = Math.max(most, value);
            return most;
        }

        /** One fighter, or two for a dangerous mob, plus two more only when someone called for help. */
        void check(int id, String label) {
            int plainAt = peak(plain, id), sentAt = peak(sent, id);
            ServerScenario.check(plainAt <= 2 && sentAt <= 4, "Too many fighters at once on " + label + ": " + sentAt
                    + " sent, " + plainAt + " uncalled, of " + everyone.get(String.valueOf(id)));
        }
    }

    /** Replays the engage, end and kill lines in log order. Every target change logs an engage line. */
    static Crowding together(String events) {
        var line = Pattern.compile("event=combat_(engage|end|kill) agent=(\\w+)(?: target=[\\w ]+ id=(\\d+) reason=(\\w+) "
                + "distance=\\S+ sighted=\\S+ plan=\\w+ answering=(\\w+))?").matcher(events);
        var current = new HashMap<String, String>();
        var kind = new HashMap<String, Integer>();
        var now = List.of(new HashMap<String, Integer>(), new HashMap<String, Integer>(), new HashMap<String, Integer>());
        var crowding = new Crowding(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>());
        var peaks = List.of(crowding.anyone(), crowding.sent(), crowding.plain());
        while (line.find()) {
            var agent = line.group(2);
            var previous = current.remove(agent);
            if (previous != null) {
                // 0 counts everyone, 1 the board's choices, 2 those made without a call for help.
                int was = kind.remove(agent);
                for (int i = 0; i <= was; i++) now.get(i).merge(previous, -1, Integer::sum);
            }
            if (!line.group(1).equals("engage") || line.group(3) == null) continue;
            var id = line.group(3);
            var reason = line.group(4);
            int is = reason.equals("retaliate") || reason.equals("hunt") ? 0 : Boolean.parseBoolean(line.group(5)) ? 1 : 2;
            current.put(agent, id);
            kind.put(agent, is);
            for (int i = 0; i <= is; i++) peaks.get(i).merge(id, now.get(i).merge(id, 1, Integer::sum), Math::max);
            crowding.everyone().computeIfAbsent(id, key -> new TreeSet<>()).add(agent);
        }
        return crowding;
    }

    private static Mob spawn(ServerLevel level, EntityType<? extends Mob> type, Vec3 at, boolean still) {
        var mob = type.create(level, EntitySpawnReason.EVENT);
        check(mob != null, "Missing fixture " + type);
        mob.setNoAi(still);
        mob.snapTo(at, 0, 0);
        check(level.addFreshEntity(mob), "Fixture rejected " + type);
        return mob;
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
