package dev.olympus.smoke;

import carpet.patches.EntityPlayerMPFake;
import carpet.patches.FakeClientConnection;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/**
 * Disposable flat world only. Four agents who choose their own work spend a late afternoon idling,
 * walking and answering chat near a stand-in person, then the evening comes.
 * (a) The person is away and Athena is quarrying, so the night can't pass: nobody may sleep and
 * the others must take night jobs. The person then returns awake, which still rules out sleep.
 * (b) The person lies down and everyone else is free: all agents go to bed and vanilla skips the night.
 * Measures what a watching person notices: large single-tick turns, long frozen poses, attention,
 * stacking, repeated chat lines, night jobs, bed use and server time per agent. The fixture arranges
 * positions, clock, beds, a stone field, a pickaxe and the stand-in. Every agent movement and look
 * is the agents' own input. With {@code olympus.test.humanBaseline} the probe only records numbers.
 */
final class HumanProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CREW = List.of("Atlas", "Athena", "Hermes", "Ares");
    private static final List<String> MESSAGES = List.of("hello", "how are you", "thanks", "what's up",
            "hello", "thanks");
    private static final int FEET = -60;
    private static final int CLOCK = 9600;
    private static final int AWAY = 1750, QUARRY = 2000, NIGHT_A = 2550, RETURN = 3400, BED = 3700, LIMIT = 5600;
    private static final BlockPos[] HOMES = {new BlockPos(-8, FEET, 8), new BlockPos(-4, FEET, 8),
            new BlockPos(0, FEET, 8), new BlockPos(4, FEET, 8)};
    private static final BlockPos[] DAY = {new BlockPos(14, FEET, -10), new BlockPos(16, FEET, -9),
            new BlockPos(4, FEET, -2), new BlockPos(6, FEET, -1)};
    private static final BlockPos GUEST_BED = new BlockPos(9, FEET, 11);
    private static final Vec3[] PATH = {
            new Vec3(-19.5, FEET, -19.5), new Vec3(2.5, FEET, -2.5), new Vec3(12.5, FEET, -12.5),
            new Vec3(-19.5, FEET, 20.5), new Vec3(-5.5, FEET, 4.5)};
    private static final int[] DEPART = {200, 650, 1050, 1500, Integer.MAX_VALUE};

    private static final class Track {
        Vec3 position;
        float yaw, pitch;
        int still, counted, snaps45, snaps20, workSnaps, frozen, frozenTicks, longest, nearby, attended, quietUntil;
        float maxTurn;
        boolean slept, wasAsleep;
        final List<Integer> turns = new ArrayList<>();
    }

    private final boolean baseline = Boolean.getBoolean("olympus.test.humanBaseline");
    private final Map<String, Track> tracks = new LinkedHashMap<>();
    private boolean invited;
    private int ticks = -1, leg, stacked, stackWindow, samples, sleptA, sleptAwake, skipTick = -1;
    private long bedClock;
    private ServerPlayer observer;
    private Vec3 walker;
    private double meanMs, peakP95;
    private final List<String> events = new ArrayList<>();

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var list = server.getPlayerList();
        if (!invited) {
            invited = true;
            server.tickRateManager().setTickRate(100);
            for (var alias : CREW.subList(1, CREW.size())) command.accept("spawn " + alias);
        }
        var crew = CREW.stream().map(a -> list.getPlayerByName("AI." + a)).toList();
        if (crew.stream().anyMatch(p -> p == null || ticks < 0 && !p.onGround())) {
            check(ticks < 0, "Lost an agent during the probe");
            return false;
        }
        var level = server.overworld();
        ticks++;
        if (ticks == 0) {
            setClock(level, CLOCK);
            for (int i = 0; i < CREW.size(); i++) {
                place(crew.get(i), HOMES[i]);
                bed(level, HOMES[i].south(3));
                var pack = crew.get(i).getInventory();
                pack.setItem(0, new ItemStack(Items.OAK_PLANKS, 16));
                pack.setItem(1, new ItemStack(Items.OAK_LOG, 2));
                var track = new Track();
                track.quietUntil = 120;
                tracks.put(crew.get(i).getGameProfile().name(), track);
            }
            bed(level, GUEST_BED);
            observer = stand(server, PATH[0]);
            walker = PATH[0];
            return false;
        }
        if (ticks == 10) {
            for (var alias : CREW) command.accept("sethome " + alias);
            for (int i = 0; i < CREW.size(); i++) place(crew.get(i), DAY[i]);
        }
        if (ticks == 12) for (var alias : CREW) command.accept("mode " + alias + " autonomous");
        script(level, crew, command);
        walk();
        for (var p : crew) observe(p);
        if (ticks >= 900 && ticks < 1500) {
            stackWindow++;
            if (crew.get(0).position().subtract(crew.get(1).position()).horizontalDistance() < 0.6) stacked++;
        }
        boolean anyAsleep = crew.stream().anyMatch(ServerPlayer::isSleeping);
        if (ticks >= NIGHT_A && ticks < RETURN && anyAsleep) sleptA++;
        if (ticks >= RETURN + 40 && ticks < BED && anyAsleep) sleptAwake++;
        if (ticks >= BED) {
            for (var p : crew) if (p.isSleeping()) tracks.get(p.getGameProfile().name()).slept = true;
            long dayTime = Math.floorMod(level.getOverworldClockTime(), 24000L);
            if (skipTick < 0 && level.getOverworldClockTime() > bedClock + 4000 && dayTime < 3000) skipTick = ticks;
        }
        if (ticks % 100 == 0) {
            var times = server.getTickTimesNanos().clone();
            Arrays.sort(times);
            meanMs += Arrays.stream(times).average().orElse(0) / 1e6;
            peakP95 = Math.max(peakP95, times[(int) Math.ceil(times.length * 0.95) - 1] / 1e6);
            samples++;
        }
        for (var p : crew) check(p.isAlive() && p.getHealth() >= p.getMaxHealth() - 4, p.getGameProfile().name() + " was hurt");
        if (ticks < LIMIT && (skipTick < 0 || ticks < skipTick + 300)) return false;
        return report(crew);
    }

    private void script(ServerLevel level, List<ServerPlayer> crew, Consumer<String> command) {
        if (ticks >= 300 && (ticks - 300) % 60 == 0 && (ticks - 300) / 60 < CREW.size() * MESSAGES.size()) {
            int k = (ticks - 300) / 60;
            command.accept("talk " + CREW.get(k % CREW.size()) + " " + MESSAGES.get(k / CREW.size()));
        }
        if (ticks == 660) command.accept("follow Hermes QA.Observer");
        if (ticks == 1300) {
            try {
                command.accept("cancel Hermes");
            } catch (AssertionError ignored) {
                events.add("followEndedEarly");
            }
        }
        if (ticks == 900) {
            // Two players overlapping on one spot. Nothing pushes them apart except their own steps.
            place(crew.get(1), crew.get(0).position().add(0.25, 0, 0.1));
            quiet(crew.get(1), 20);
        }
        if (ticks == 1600) {
            var log = DAY[3].west(3);
            level.setBlockAndUpdate(log, Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(log.above(), Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
        }
        if (ticks == 1601) command.accept("gather Ares 1");
        // (a) The visitor leaves. Spectators don't count toward sleep, so only the agents matter.
        if (ticks == AWAY) observer.setGameMode(GameType.SPECTATOR);
        if (ticks == QUARRY - 10) {
            for (int x = 18; x <= 34; x += 2) for (int z = -18; z <= -2; z += 2)
                level.setBlockAndUpdate(new BlockPos(x, FEET, z), Blocks.STONE.defaultBlockState());
            crew.get(1).getInventory().setItem(2, new ItemStack(Items.STONE_PICKAXE));
            place(crew.get(1), new BlockPos(25, FEET, -11));
            quiet(crew.get(1), 40);
        }
        if (ticks == QUARRY) command.accept("quarry Athena 64");
        // The visitor returns and stays awake. A person who is awake is needed too.
        if (ticks == RETURN) {
            observer.setGameMode(GameType.SURVIVAL);
            observer.snapTo(Vec3.atBottomCenterOf(GUEST_BED.east()), 90, 0);
            try {
                command.accept("cancel Athena");
            } catch (AssertionError ignored) {
                events.add("quarryEndedEarly");
            }
        }
        // (b) The visitor goes to bed. Everyone is free, so the agents should follow and the night pass.
        if (ticks == BED) {
            bedClock = level.getOverworldClockTime();
            var head = GUEST_BED.south();
            var state = level.getBlockState(head);
            var slept = observer.startSleepInBed((AbstractBedBlock) state.getBlock(), state, BedRule.CAN_SLEEP_WHEN_DARK, head);
            if (slept.left().isPresent()) {
                events.add("guestBedRefused:" + slept.left().get());
                observer.startSleeping(head);
                level.updateSleepingPlayerList();
            }
            check(observer.isSleeping(), "The stand-in could not lie down");
        }
    }

    /** A stand-in for a person. The fixture moves it at walking speed along a fixed route. */
    private void walk() {
        if (leg + 1 >= PATH.length || ticks < DEPART[leg] || ticks >= AWAY) return;
        var target = PATH[leg + 1];
        var delta = target.subtract(walker);
        if (delta.horizontalDistance() <= 0.2) {
            walker = target;
            leg++;
        } else {
            walker = walker.add(delta.normalize().scale(0.2));
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        observer.snapTo(walker, yaw, 0);
        observer.setYHeadRot(yaw);
    }

    private void observe(ServerPlayer p) {
        var name = p.getGameProfile().name();
        var track = tracks.get(name);
        var position = p.position();
        float yaw = p.getYRot(), pitch = p.getXRot();
        // Getting into or out of bed moves and turns the player in vanilla. That is not the agent's look.
        boolean measured = ticks >= track.quietUntil && !p.isSleeping() && !track.wasAsleep && track.position != null
                && position.distanceTo(track.position) < 1.5;
        track.wasAsleep = p.isSleeping();
        if (measured) {
            track.counted++;
            float turn = Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw - track.yaw));
            // Athena's quarry aims at each stone exactly, as any work does. Count that apart.
            boolean work = name.equals("AI.Athena") && ticks >= QUARRY && ticks < RETURN;
            if (turn > 45 && work) track.workSnaps++;
            else {
                track.maxTurn = Math.max(track.maxTurn, turn);
                if (turn > 45) {
                    track.snaps45++;
                    if (track.turns.size() < 12) track.turns.add(ticks);
                }
                if (turn > 20) track.snaps20++;
            }
            boolean frozen = position.distanceToSqr(track.position) < 1e-6 && turn < 1e-3
                    && Math.abs(pitch - track.pitch) < 1e-3;
            if (frozen) track.still++;
            else close(track);
            double distance = observer.position().subtract(position).horizontalDistance();
            if (!observer.isSpectator() && !observer.isSleeping() && distance <= 8
                    && Math.abs(observer.getY() - p.getY()) < 2 && p.hasLineOfSight(observer)) {
                track.nearby++;
                var look = p.getViewVector(1);
                var toward = observer.getEyePosition().subtract(p.getEyePosition()).normalize();
                if (Math.toDegrees(Math.acos(Math.clamp(look.dot(toward), -1.0, 1.0))) < 25) track.attended++;
            }
        } else close(track);
        track.position = position;
        track.yaw = yaw;
        track.pitch = pitch;
    }

    private static void close(Track track) {
        if (track.still >= 100) {
            track.frozen++;
            track.frozenTicks += track.still;
            track.longest = Math.max(track.longest, track.still);
        }
        track.still = 0;
    }

    private boolean report(List<ServerPlayer> crew) throws IOException {
        int counted = 0, snaps45 = 0, snaps20 = 0, workSnaps = 0, frozen = 0, frozenTicks = 0, longest = 0, nearby = 0,
                attended = 0, slept = 0;
        float maxTurn = 0;
        var turns = new StringBuilder();
        for (var entry : tracks.entrySet()) {
            var t = entry.getValue();
            close(t);
            counted += t.counted;
            snaps45 += t.snaps45;
            snaps20 += t.snaps20;
            workSnaps += t.workSnaps;
            frozen += t.frozen;
            frozenTicks += t.frozenTicks;
            longest = Math.max(longest, t.longest);
            nearby += t.nearby;
            attended += t.attended;
            maxTurn = Math.max(maxTurn, t.maxTurn);
            if (t.slept) slept++;
            if (!t.turns.isEmpty()) turns.append(' ').append(entry.getKey()).append(t.turns);
            LOG.info("HUMAN_AGENT name={} ticks={} snaps45={} snaps20={} workSnaps={} maxTurn={} frozen5s={} frozenTicks={}"
                            + " longest={} nearby={} attended={} slept={}",
                    entry.getKey(), t.counted, t.snaps45, t.snaps20, t.workSnaps, round(t.maxTurn), t.frozen, t.frozenTicks,
                    t.longest, t.nearby, t.attended, t.slept);
        }
        var log = Files.readString(Path.of("logs/latest.log"));
        var chat = chat(log);
        var nightJobs = matches(log, "event=routine agent=(\\w+) phase=night job=(\\w+)");
        var shifted = new HashSet<String>();
        for (var job : nightJobs) shifted.add(job.split(" ")[0]);
        Object[] cost = idleCost();
        LOG.info("HUMAN baseline={} ticks={} agentTicks={} yawOver45={} share45={} yawOver20={} workSnaps={} maxTurn={} frozen5s={}"
                        + " frozenShare={} longestFrozen={} attention={}/{} stackedTicks={}/{} sleptWhileMining={} sleptWhilePersonAwake={}"
                        + " nightJobs={} agentsWithNightJob={} slept={}/4 skipAfter={} replies={} uniqueReplies={} agentRepeats={}"
                        + " peerLines={} uniquePeer={} greetings={} meanMs={} peakP95Ms={} idleNanosPerAgentTick={} idleCalls={} events={}{}",
                baseline, ticks, counted, snaps45, round(snaps45 / (double) Math.max(1, counted)), snaps20, workSnaps, round(maxTurn),
                frozen, round(frozenTicks / (double) Math.max(1, counted)), longest, attended, nearby, stacked, stackWindow,
                sleptA, sleptAwake, nightJobs, shifted, slept, skipTick < 0 ? "none" : skipTick - BED,
                chat[0], chat[1], chat[2], chat[3], chat[4], chat[5],
                round(meanMs / Math.max(1, samples)), round(peakP95), cost[0], cost[1], events, turns);
        if (baseline) return true;
        check(snaps45 == 0, "Large single-tick turns outside work:" + turns);
        check(longest < 400, "An awake agent froze for " + longest + " ticks");
        check(attended * 2 >= nearby, "Agents ignored a nearby person: " + attended + "/" + nearby);
        check(stacked < stackWindow / 3, "Two agents stayed stacked on one spot");
        check(chat[2] <= 2, "Agents repeated chat lines verbatim: " + chat[2]);
        check(sleptA == 0, "Someone slept while Athena was mining and the night couldn't pass");
        check(sleptAwake == 0, "Someone slept while the person was awake");
        check(shifted.containsAll(Set.of("Atlas", "Hermes", "Ares")), "Free agents stood around at night: " + shifted);
        check(slept == 4 && skipTick > 0, "The crew didn't follow the person to bed: slept " + slept + " skip " + skipTick);
        return true;
    }

    private static List<String> matches(String log, String pattern) {
        var found = new ArrayList<String>();
        var m = Pattern.compile(pattern).matcher(log);
        while (m.find()) found.add(m.group(1) + " " + m.group(2));
        return found;
    }

    /** Count the answers the agents logged during this run. Each line comes from the production reply path. */
    private static int[] chat(String log) {
        var reply = Pattern.compile("agent=(\\w+) report=(.+)").matcher(log);
        var all = new HashSet<String>();
        var perAgent = new HashMap<String, HashSet<String>>();
        int replies = 0, repeats = 0;
        while (reply.find()) {
            replies++;
            String line = reply.group(2).strip();
            all.add(line);
            if (!perAgent.computeIfAbsent(reply.group(1), k -> new HashSet<>()).add(line)) repeats++;
        }
        var peer = Pattern.compile("event=peer agent=(\\w+) text=(.+)").matcher(log);
        var peerLines = new HashSet<String>();
        int peers = 0;
        while (peer.find()) {
            peers++;
            peerLines.add(peer.group(2).strip());
        }
        int greetings = 0;
        var greet = Pattern.compile("event=greet ").matcher(log);
        while (greet.find()) greetings++;
        return new int[]{replies, all.size(), repeats, peers, peerLines.size(), greetings};
    }

    /** The production gaze layer reports its own cumulative cost. Older builds have none. */
    private static Object[] idleCost() {
        try {
            var type = Class.forName("dev.olympus.server.Idle", false, HumanProbe.class.getClassLoader());
            var method = type.getDeclaredMethod("cost");
            method.setAccessible(true);
            long[] cost = (long[]) method.invoke(null);
            return new Object[]{cost[1] == 0 ? 0 : cost[0] / cost[1], cost[1]};
        } catch (ReflectiveOperationException | RuntimeException absent) {
            return new Object[]{"n/a", 0};
        }
    }

    private void quiet(ServerPlayer p, int ticksAhead) {
        var track = tracks.get(p.getGameProfile().name());
        track.quietUntil = Math.max(track.quietUntil, ticks + ticksAhead);
    }

    private static void place(ServerPlayer p, BlockPos at) {
        place(p, Vec3.atBottomCenterOf(at));
    }

    private static void place(ServerPlayer p, Vec3 at) {
        p.snapTo(at, 0, 0);
        p.connection.resetPosition();
        p.setDeltaMovement(Vec3.ZERO);
    }

    private static void setClock(ServerLevel level, long time) {
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), time);
    }

    private static void bed(ServerLevel level, BlockPos foot) {
        var state = Blocks.BED.white().defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(foot, state.setValue(BedBlock.PART, BedPart.FOOT), flags);
        level.setBlock(foot.south(), state.setValue(BedBlock.PART, BedPart.HEAD), flags);
    }

    private static ServerPlayer stand(MinecraftServer server, Vec3 at) {
        var profile = new GameProfile(UUID.randomUUID(), "QA.Observer");
        var stand = EntityPlayerMPFake.respawnFake(server, server.overworld(), profile, ClientInformation.createDefault());
        stand.snapTo(at, 0, 0);
        server.getPlayerList().placeNewPlayer(new FakeClientConnection(PacketFlow.SERVERBOUND), stand,
                CommonListenerCookie.createInitial(profile, false));
        return stand;
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
