package dev.olympus.smoke;

import carpet.patches.EntityPlayerMPFake;
import carpet.patches.FakeClientConnection;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Separate fixture mod. Never installed by runServer or shipped in the production jar. */
public final class ServerScenario implements DedicatedServerModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final UUID ATLAS = UUID.fromString("030a57f3-e588-329f-b735-798aacfb8ff1");
    private static final List<String> OTHERS = List.of("Athena", "Apollo", "Hephaestus", "Hades",
            "Demeter", "Artemis", "Ares", "Hermes", "Poseidon");

    private final int phase = Integer.getInteger("olympus.test.phase", 0);
    private final ObserverConnection packets = new ObserverConnection();
    private MinecraftServer server;
    private ServerPlayer observer;
    private ServerPlayer previous;
    private Vec3 saved;
    private Vec3 lastPosition;
    private double initialDistance;
    private int ticks;
    private enum Stage { SETUP, JOIN, REJOIN, READY, STOP, WALK, SCALE, BENCHMARK, RESPAWN, INTERACT, NAVIGATE, DEFENSE, REFLEX, RECOVERY, SURVIVAL, FARM, BASE, NATURAL, INITIATIVE, WAYPOINT, WILDERNESS, HANDOFF, REPAIR, EQUIPMENT, ENDURANCE, ARCHITECTURE, WORKS, LODGE, PEERS }
    private Stage step = Stage.SETUP;
    private InteractionProbe probe;
    private NavigationProbe navigation;
    private final DefenseProbe defense = new DefenseProbe();
    private final RecoveryProbe recovery = new RecoveryProbe();
    private final ReflexProbe reflex = new ReflexProbe();
    private final FarmProbe farm = new FarmProbe();
    private final InitiativeProbe initiative = new InitiativeProbe();
    private final WaypointProbe waypoint = new WaypointProbe();
    private final ArchitectureProbe architecture = new ArchitectureProbe();
    private final PeerProbe peers = new PeerProbe();
    private final WorksProbe works = new WorksProbe();
    private final LodgeProbe lodge = new LodgeProbe();
    private final EnduranceProbe endurance = new EnduranceProbe();
    private final EquipmentProbe equipment = new EquipmentProbe();
    private final RepairProbe repair = new RepairProbe();
    private final HandoffProbe handoff = new HandoffProbe();
    private final WildernessProbe wilderness = new WildernessProbe();
    private final BaseProbe base = new BaseProbe(phase);
    private final SurvivalProbe survival = new SurvivalProbe();
    private int pickupSeen;
    private int startTick;
    private long startNanos;
    private boolean finished;

    @Override
    public void onInitializeServer() {
        check((phase >= 1 && phase <= 20) || phase == 24, "Missing test phase");
        ServerTickEvents.END_SERVER_TICK.register(current -> {
            if (finished) return;
            server = current;
            try {
                check(++ticks < (phase == 20 ? 56000 : phase == 18 ? 12000 : phase == 17 ? endurance.limit() : phase == 12 ? wilderness.limit() : phase == 6 ? 5400 : 3200), "Timeout at step " + step);
                advance();
            } catch (Exception | AssertionError failure) {
                LOG.error("SMOKE FAILED phase={} step={}", phase, step, failure);
                finished = true;
                server.halt(false);
            }
        });
    }

    private void advance() throws IOException {
        var list = server.getPlayerList();
        var atlas = list.getPlayer(ATLAS);
        switch (step) {
            case SETUP -> {
                check(server.usesAuthentication() && list.getPlayerCount() == 0, "Unexpected server setup");
                if (phase == 17) {
                    command("spawn Atlas");
                    for (var name : OTHERS) command("spawn " + name);
                    step = Stage.ENDURANCE;
                    return;
                }
                if (phase == 6 || phase == 12) {
                    for (var name : List.of("Atlas", "Athena", "Hermes")) command("spawn " + name);
                    step = phase == 6 ? Stage.NATURAL : Stage.WILDERNESS;
                    return;
                }
                server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
                command("list");
                command("status");
                if (phase == 24) {
                    command("spawn Atlas");
                    command("spawn Hermes");
                    step = Stage.PEERS;
                    return;
                }
                if (phase == 19) {
                    command("spawn Apollo");
                    step = Stage.WORKS;
                    return;
                }
                if (phase == 20) {
                    step = Stage.LODGE;
                    return;
                }
                if (phase == 18) {
                    step = Stage.ARCHITECTURE;
                    return;
                }
                if (phase == 7 || phase == 11) {
                    command("spawn Atlas");
                    step = phase == 7 ? Stage.INITIATIVE : Stage.WAYPOINT;
                    return;
                }
                if (phase == 15) {
                    step = Stage.EQUIPMENT;
                    return;
                }
                if (phase == 14) {
                    command("spawn Atlas");
                    step = Stage.REPAIR;
                    return;
                }
                if (phase == 13) {
                    step = Stage.HANDOFF;
                    return;
                }
                if (phase == 10) command("preview starter.schem");
                if (phase >= 4) {
                    step = Stage.BASE;
                    return;
                }
                if (phase == 3) {
                    command("spawn Hermes");
                    step = Stage.SURVIVAL;
                    return;
                }
                if (phase == 1) {
                    int[] forged = {0};
                    var proxy = server.createCommandSourceStack().withSource(net.minecraft.commands.CommandSource.NULL)
                            .withCallback((success, value) -> forged[0] = success ? value : 0);
                    server.getCommands().performPrefixedCommand(proxy, "olympus status");
                    check(forged[0] == 0, "Untrusted console proxy received admin access");
                    run("spawn Atlas", false, LevelBasedPermissionSet.GAMEMASTER);
                    run("spawn Unknown", false, LevelBasedPermissionSet.OWNER);
                    command("spawn Hermes");
                    command("stop");
                    run("spawn Atlas", false, LevelBasedPermissionSet.OWNER);
                    command("resume");
                    command("spawn Athena");
                    command("remove Athena");
                    addObserver(Vec3.atBottomCenterOf(server.overworld().getRespawnData().pos()).add(18, 0, 0));
                }
                command("spawn atlas");
                run("spawn Atlas", false, LevelBasedPermissionSet.OWNER);
                step = Stage.JOIN;
            }
            case JOIN -> {
                if (atlas == null) return;
                validate(atlas);
                check(list.getPlayerByName("AI.Atlas") == atlas, "Profile missing");
                if (phase == 2) {
                    verifyInventory(atlas);
                    check(Files.readString(Path.of("position")).equals(atlas.position().toString()), "Restart position");
                    command("home Atlas");
                    command("stop Atlas");
                    command("resume Atlas");
                    addObserver(Vec3.atBottomCenterOf(atlas.blockPosition().east(8)));
                    probe = new InteractionProbe(atlas);
                    step = Stage.INTERACT;
                    return;
                }
                check(list.getPlayerCount() == 2 && packets.added, "Unexpected join count or TAB entry");
                check(atlas.getInventory().isEmpty(), "Starting inventory");
                check(!atlas.getGameProfile().properties().containsKey("textures"), "Untrusted skin");
                run("spawn Atlas", false, LevelBasedPermissionSet.ADMIN);
                // Isolated fixture only. Use a non-empty slot and non-default vitals to detect resets.
                atlas.getInventory().setItem(4, new ItemStack(Items.OAK_LOG, 7));
                atlas.getFoodData().setFoodLevel(12);
                check(atlas.hurtServer(atlas.level(), atlas.damageSources().generic(), 4), "Damage rejected");
                saved = atlas.position();
                command("remove Atlas");
                check(packets.removed && list.getPlayer(ATLAS) == null, "Missing remove packet");
                command("spawn Atlas");
                step = Stage.REJOIN;
            }
            case REJOIN -> {
                if (atlas == null) return;
                verifyInventory(atlas);
                check(atlas.position().distanceToSqr(saved) < 0.0001, "Rejoin moved player");
                run("follow Atlas AI.Atlas", false, LevelBasedPermissionSet.ADMIN);
                run("follow Atlas Nobody", false, LevelBasedPermissionSet.ADMIN);
                startTick = ticks;
                step = Stage.READY;
            }
            case READY -> {
                if (ticks - startTick < 5) return;
                command("profile eco");
                command("profile maximum");
                run("profile fast", false, LevelBasedPermissionSet.ADMIN);
                command("profile auto");
                command("sethome Atlas");
                command("group home");
                command("cancel Atlas");
                run("cancel Atlas", false, LevelBasedPermissionSet.ADMIN);
                command("group mode manual");
                command("group priority balanced");
                initialDistance = atlas.distanceTo(observer);
                lastPosition = atlas.position();
                command("follow Atlas QA.Observer");
                startTick = ticks;
                step = Stage.STOP;
            }
            case STOP -> {
                check(atlas.position().distanceTo(lastPosition) < 0.35, "Non-walking displacement");
                lastPosition = atlas.position();
                if (ticks - startTick == 10) {
                    check(atlas.distanceTo(observer) < initialDistance - 0.8, "No walking progress");
                    command("stop Atlas");
                }
                if (ticks - startTick == 25) saved = atlas.position();
                if (ticks - startTick == 35) {
                    check(atlas.position().distanceTo(saved) < 0.05, "Stop did not cancel movement");
                    command("follow Atlas QA.Observer");
                    step = Stage.WALK;
                }
            }
            case WALK -> {
                check(atlas.position().distanceTo(lastPosition) < 0.35, "Non-walking displacement");
                lastPosition = atlas.position();
                check(ticks - startTick < 260, "Did not reach follow radius");
                if (atlas.distanceTo(observer) > 2.5) return;
                LOG.info("FOLLOW start={} end={} ticks={}", initialDistance, atlas.distanceTo(observer), ticks - startTick);
                command("stop");
                command("resume");
                observer.connection.onDisconnect(new DisconnectionDetails(Component.literal("Test complete")));
                for (String name : OTHERS) command("spawn " + name);
                step = Stage.SCALE;
            }
            case SCALE -> {
                if (list.getPlayerCount() < 10) return;
                check(list.getPlayerCount() == 10, "Expected ten players");
                for (var player : list.getPlayers()) validate(player);
                for (String name : OTHERS) {
                    check(list.getPlayerByName("AI." + name).getInventory().isEmpty(), "Inventory leak");
                }
                command("stop");
                command("status");
                command("resume");
                startTick = ticks;
                step = Stage.BENCHMARK;
            }
            case BENCHMARK -> {
                check(list.getPlayerCount() == 10, "Roster changed during benchmark");
                if (ticks - startTick == 60) startNanos = System.nanoTime();
                if (ticks - startTick < 260) return;
                var samples = server.getTickTimesNanos().clone();
                Arrays.sort(samples);
                double elapsed = (System.nanoTime() - startNanos) / 1e9;
                LOG.info("BENCH agents=10 ticks=200 seconds={} tps={} samples={} meanMs={} p95Ms={} maxMs={} heapMiB={}",
                        elapsed, 200 / elapsed, samples.length, Arrays.stream(samples).average().orElseThrow() / 1e6,
                        samples[(int) Math.ceil(samples.length * 0.95) - 1] / 1e6, samples[samples.length - 1] / 1e6,
                        (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576);
                previous = list.getPlayerByName("AI.Ares");
                check(previous.hurtServer(previous.level(), previous.damageSources().genericKill(), 1000), "Fatal damage");
                check(previous.isDeadOrDying(), "Death reset in place");
                step = Stage.RESPAWN;
            }
            case RESPAWN -> {
                var ares = list.getPlayerByName("AI.Ares");
                if (ares == previous || ares == null) return;
                validate(ares);
                check(ares.getUUID().equals(previous.getUUID()), "Respawn identity changed");
                for (String name : OTHERS) command("remove " + name);
                verifyInventory(atlas);
                Files.writeString(Path.of("position"), atlas.position().toString());
                check(list.getPlayerCount() == 1, "Wrong count at shutdown");
                pass();
            }
            case INTERACT -> {
                if (!probe.tick(atlas, this::command)) return;
                LOG.info("INTERACTION avoided magma, broke oak log, collected drop");
                navigation = new NavigationProbe(atlas, observer);
                step = Stage.NAVIGATE;
            }
            case NAVIGATE -> {
                if (!navigation.tick(atlas, this::command)) return;
                observer.connection.onDisconnect(new DisconnectionDetails(Component.literal("Test complete")));
                step = Stage.DEFENSE;
            }
            case DEFENSE -> {
                if (!defense.tick(atlas, this::command)) return;
                step = Stage.REFLEX;
            }
            case REFLEX -> {
                if (!reflex.tick(atlas, this::command)) return;
                step = Stage.RECOVERY;
            }
            case RECOVERY -> {
                if (!recovery.tick(atlas)) return;
                command("remove Atlas");
                check(list.getPlayerCount() == 0, "Removal after restart");
                command("spawn Hermes");
                step = Stage.SURVIVAL;
            }
            case EQUIPMENT -> {
                if (equipment.tick(server, this::command)) pass();
            }
            case REPAIR -> {
                if (repair.tick(server, this::command, text -> run(text, false, LevelBasedPermissionSet.ADMIN))) pass();
            }
            case HANDOFF -> {
                if (handoff.tick(server, this::command)) pass();
            }
            case WILDERNESS -> {
                if (wilderness.tick(server, this::command)) pass();
            }
            case WAYPOINT -> {
                if (atlas == null || !waypoint.tick(atlas, this::command)) return;
                command("remove Atlas");
                pass();
            }
            case INITIATIVE -> {
                if (atlas == null || !atlas.onGround()) return;
                if (!initiative.tick(atlas, this::command)) return;
                command("remove Atlas");
                pass();
            }
            case NATURAL -> {
                if (list.getPlayerCount() < 3) return;
                if (startTick == 0) {
                    startTick = ticks;
                    return;
                }
                if (ticks == startTick + 10) {
                    for (var player : list.getPlayers()) {
                        check(player.getInventory().isEmpty(), "Natural start awarded items");
                        command("gather " + player.getGameProfile().name().substring(3) + " 1");
                    }
                }
                if (ticks - startTick < 4800 && list.getPlayers().stream().noneMatch(player ->
                        player.getInventory().getNonEquipmentItems().stream().anyMatch(item ->
                                item.is(net.minecraft.tags.ItemTags.LOGS)))) return;
                if (++pickupSeen < 4) return;
                int harvested = 0;
                for (var player : list.getPlayers()) {
                    validate(player);
                    command("inspect " + player.getGameProfile().name().substring(3));
                    for (var item : player.getInventory().getNonEquipmentItems()) {
                        if (item.is(net.minecraft.tags.ItemTags.LOGS)) harvested += item.getCount();
                    }
                }
                LOG.info("NATURAL players=3 logs={}", harvested);
                check(harvested > 0, "No wood found in a normal generated world");
                pass();
            }
            case ARCHITECTURE -> {
                if (architecture.tick(server, this::command)) pass();
            }
            case LODGE -> {
                if (lodge.tick(server, this::command)) pass();
            }
            case PEERS -> {
                if (peers.tick(server, this::command)) pass();
            }
            case WORKS -> {
                var apollo = list.getPlayerByName("AI.Apollo");
                if (apollo != null && works.tick(apollo, this::command)) pass();
            }
            case ENDURANCE -> {
                if (endurance.tick(server, this::command)) pass();
            }
            case BASE -> {
                if (base.tick(server, this::command)) pass();
            }
            case SURVIVAL -> {
                var hermes = list.getPlayerByName("AI.Hermes");
                if (hermes == null || !hermes.onGround()) return;
                validate(hermes);
                if (!survival.tick(hermes, this::command)) return;
                command("inspect Hermes");
                command("remove Hermes");
                command("spawn Demeter");
                step = Stage.FARM;
            }
            case FARM -> {
                var demeter = list.getPlayerByName("AI.Demeter");
                if (demeter == null || !demeter.onGround()) return;
                if (!farm.tick(demeter, this::command)) return;
                command("remove Demeter");
                pass();
            }
        }
    }

    private void addObserver(Vec3 position) {
        var profile = new GameProfile(UUID.randomUUID(), "QA.Observer");
        var level = server.overworld();
        observer = EntityPlayerMPFake.respawnFake(server, level, profile, ClientInformation.createDefault());
        observer.snapTo(position, 0, 0);
        server.getPlayerList().placeNewPlayer(packets, observer, CommonListenerCookie.createInitial(profile, false));
    }

    private static void validate(ServerPlayer player) {
        check(player instanceof EntityPlayerMPFake && player.isAlive(), "Expected live Carpet player");
        check(player.gameMode() == GameType.SURVIVAL && !player.getAbilities().mayfly
                && !player.getAbilities().invulnerable && !player.getAbilities().instabuild, "Survival abilities");
        check(player.connection.hasClientLoaded(), "Loading protection still enabled");
    }

    private static void verifyInventory(ServerPlayer atlas) {
        var item = atlas.getInventory().getItem(4);
        check(item.is(Items.OAK_LOG) && item.getCount() == 7, "Lost inventory");
        check(atlas.getHealth() == 16 && atlas.getFoodData().getFoodLevel() == 12, "Lost health or food");
    }

    private void command(String input) {
        run(input, true, LevelBasedPermissionSet.ADMIN);
    }

    private void run(String input, boolean expected, LevelBasedPermissionSet permissions) {
        int[] result = {0};
        var source = server.createCommandSourceStack().withPermission(permissions)
                .withCallback((success, value) -> result[0] = success ? value : 0);
        server.getCommands().performPrefixedCommand(source, "olympus " + input);
        check(result[0] == (expected ? 1 : 0), "Unexpected result for " + input + " at " + permissions);
    }

    private void pass() throws IOException {
        Files.writeString(Path.of("passed-" + phase), "OK");
        LOG.info("SMOKE PASSED phase={} ticks={}", phase, ticks);
        finished = true;
        server.halt(false);
    }

    static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    private final class ObserverConnection extends FakeClientConnection {
        private boolean added;
        private boolean removed;

        ObserverConnection() {
            super(PacketFlow.SERVERBOUND);
        }

        @Override
        public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
            if (packet instanceof ClientboundPlayerInfoUpdatePacket update) {
                var bytes = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
                try {
                    var codec = ClientboundPlayerInfoUpdatePacket.STREAM_CODEC;
                    codec.encode(bytes, update);
                    var decoded = codec.decode(bytes);
                    added |= decoded.newEntries().stream().anyMatch(entry -> entry.profileId().equals(ATLAS)
                            && entry.listed() && entry.profile().name().equals("AI.Atlas")
                            && entry.gameMode() == GameType.SURVIVAL);
                } finally {
                    bytes.release();
                }
            } else if (packet instanceof ClientboundPlayerInfoRemovePacket remove) {
                removed |= remove.profileIds().contains(ATLAS);
            }
        }
    }
}
