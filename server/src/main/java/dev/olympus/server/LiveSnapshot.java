package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Server-thread observations for the desktop. Only immutable values cross to the file writer. */
final class LiveSnapshot implements AutoCloseable {
    record Block(int x, int y, int z, String item, String role) {
        Block { role = role.toLowerCase(Locale.ROOT); }
    }

    record Project(String name, String status, List<String> workers, int completed, int total,
                   Integer x, Integer y, Integer z, Map<String, Integer> materials, List<Block> blocks,
                   List<Integer> placedIndices, boolean terrainRotation) {
        Project {
            placedIndices = List.copyOf(placedIndices);
            workers = List.copyOf(workers);
            materials = Map.copyOf(materials);
            blocks = List.copyOf(blocks);
        }
    }

    record Stack(String item, int count, int slot) {}
    record Member(String alias, String id, String slot, boolean online, String state, boolean combat,
                  Float health, Integer food, Double x, Double y, Double z, String dimension,
                  List<Stack> inventory, Map<String, String> equipment,
                  String mode, String priority, Initiative.Home home) {
        Member {
            if (inventory != null) inventory = List.copyOf(inventory);
            if (equipment != null) equipment = Map.copyOf(equipment);
        }
    }

    record Event(long timestamp, String agent, String detail, String status) {}
    record Frame(int version, long timestamp, boolean online, boolean stopped, String world, String dimension,
                 long day, int time, double tps, double mspt, long heapMiB, long maxHeapMiB, String controller,
                 List<String> humans, List<Member> agents, List<LiveTerrain.Cell> terrain,
                 List<ProtectedArea> protectedAreas, List<Event> events, Project project,
                 String profile, String effectiveProfile, int activeTasks, int loadedChunks, double pathMillis, String worldId,
                 List<StorageLedger.Chest> storage, List<Settlement.Building> buildings, int expansion) {
        Frame {
            humans = List.copyOf(humans);
            agents = List.copyOf(agents);
            terrain = List.copyOf(terrain);
            protectedAreas = List.copyOf(protectedAreas);
            events = List.copyOf(events);
            storage = List.copyOf(storage);
            buildings = List.copyOf(buildings);
        }
    }

    private static final List<EquipmentSlot> GEAR = List.of(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);
    private final Initiative initiative;
    private final Settlement settlement;
    private final Performance performance;
    private final MinecraftServer server;
    private final List<Agent> roster;
    private final EntityPlayerMPFake[] players;
    private final LiveTerrain terrain;
    private final ArrayDeque<Event> history = new ArrayDeque<>();
    private final LiveSnapshotWriter<Frame> writer;
    private int lastTick;
    private long lastSample;
    private boolean closed;
    private boolean reported;
    private String worldId;
    private List<StorageLedger.Chest> storage = List.of();

    LiveSnapshot(MinecraftServer server, Roster roster, Initiative initiative, Performance performance, Settlement settlement) {
        this.settlement = settlement;
        this.performance = performance;
        this.initiative = initiative;
        this.server = server;
        this.roster = List.copyOf(roster.members());
        players = new EntityPlayerMPFake[this.roster.size()];
        terrain = new LiveTerrain(this.roster.size());
        writer = new LiveSnapshotWriter<>(Path.of("olympus-live.json"));
        lastTick = server.getTickCount();
        lastSample = System.nanoTime();
    }

    /** Internal task and lifecycle descriptions only. Never pass chat, prompts or model replies. */
    void event(Agent agent, String detail, String status) {
        if (closed || detail == null || status == null || detail.length() > 200 || status.length() > 32
                || !Protocol.plain(detail) || !Protocol.plain(status)) return;
        if (history.size() == 60) history.removeFirst();
        history.addLast(new Event(System.currentTimeMillis(), agent == null ? "Olympus" : agent.alias(), detail, status));
    }

    void tick(boolean stopped, int activeTasks, StorageLedger ledger, ControllerLink controller, Function<Agent, EntityPlayerMPFake> online,
              Function<Agent, String> state, Predicate<Agent> combat, Supplier<Project> project) {
        if (closed) return;
        try {
            for (int i = 0; i < roster.size(); ++i) {
                var agent = roster.get(i);
                var player = online.apply(agent);
                if (player != players[i]) {
                    if (player == null) event(agent, "Left the world", "offline");
                    else if (players[i] == null) event(agent, "Joined the world", "online");
                    players[i] = player;
                }
            }
            terrain.sample(server.overworld(), players, performance.active().mapRays());

            long now = System.nanoTime();
            long elapsed = now - lastSample;
            if (elapsed < 1_000_000_000L) return;
            int tick = server.getTickCount();
            double tps = (tick - lastTick) * 1_000_000_000.0 / elapsed;
            lastTick = tick;
            lastSample = now;

            var members = new ArrayList<Member>(roster.size());
            for (int i = 0; i < roster.size(); ++i) {
                var agent = roster.get(i);
                members.add(member(agent, players[i], state.apply(agent), combat.test(agent)));
            }
            var humans = server.getPlayerList().getPlayers().stream()
                    .filter(player -> !(player instanceof EntityPlayerMPFake))
                    .map(player -> player.getGameProfile().name()).toList();
            storage = ledger.snapshot();
            worldId = controller == null ? null : controller.world().toString();
            String link = controller == null ? "off" : controller.ready() ? "ready" : "connecting";
            writer.publish(frame(true, stopped, tps, link, humans, members, project.get(), activeTasks));
            reported = false;
        } catch (RuntimeException failure) {
            if (!reported) Olympus.LOG.warn("event=snapshot_capture_failed type={}", failure.getClass().getSimpleName());
            reported = true;
        }
    }

    private Member member(Agent agent, EntityPlayerMPFake player, String state, boolean combat) {
        String id = agent.id().toString();
        if (player == null) return new Member(agent.alias(), id, agent.slot(), false, state, combat,
                null, null, null, null, null, null, null, null,
                initiative.mode(agent), initiative.priority(agent), initiative.home(agent));
        var inventory = new ArrayList<Stack>();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; ++slot) {
            var stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) inventory.add(new Stack(item(stack), stack.getCount(), slot));
        }
        var gear = new HashMap<String, String>();
        for (var slot : GEAR) {
            var stack = player.getItemBySlot(slot);
            if (!stack.isEmpty()) gear.put(slot.getName(), item(stack));
        }
        return new Member(agent.alias(), id, agent.slot(), true, state, combat,
                player.getHealth(), player.getFoodData().getFoodLevel(), player.getX(), player.getY(), player.getZ(),
                player.level().dimension().identifier().toString(), inventory, gear,
                initiative.mode(agent), initiative.priority(agent), initiative.home(agent));
    }

    private static String item(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
    }

    private Frame frame(boolean online, boolean stopped, double tps, String controller, List<String> humans,
                        List<Member> members, Project project, int activeTasks) {
        var level = server.overworld();
        long clock = level.getOverworldClockTime();
        var runtime = Runtime.getRuntime();
        int chunks = 0;
        for (var dimension : server.getAllLevels()) chunks += dimension.getChunkSource().getLoadedChunksCount();
        return new Frame(1, System.currentTimeMillis(), online, stopped, server.getWorldData().getLevelName(),
                level.dimension().identifier().toString(), Math.floorDiv(clock, 24_000), Math.floorMod(clock, 24_000),
                tps, server.getAverageTickTimeNanos() / 1e6,
                (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576, runtime.maxMemory() / 1_048_576,
                controller, humans, members, terrain.cells(), Protection.areas(), List.copyOf(history), project,
                performance.profile(), performance.active().name(), activeTasks, chunks, performance.consumePathMillis(), worldId, storage,
                settlement.buildings(), online ? settlement.pending() : 0);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        var offline = roster.stream().map(agent -> member(agent, null, "offline", false)).toList();
        writer.finish(frame(false, true, 0, "off", List.of(), offline, null, 0));
    }
}
