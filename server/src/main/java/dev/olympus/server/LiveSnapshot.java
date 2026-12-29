package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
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
    record Block(int x, int y, int z, String item, String role, String state) {
        Block(int x, int y, int z, String item, String role) { this(x,y,z,item,role,null); }
        Block { role = role.toLowerCase(Locale.ROOT); }
    }

    record Finish(int x, int y, int z, String item, String role, String facing) {}
    record Room(int planned, int installed) {}
    record Project(String name, String status, List<String> workers, int completed, int total,
                   Integer x, Integer y, Integer z, Map<String, Integer> materials, List<Block> blocks,
                   List<Integer> placedIndices, boolean terrainRotation, GroundPlan.Decision site,
                   List<Map<String, Integer>> crewMaterials, List<Finish> finishes,
                   StudioFittings.Targets targets, Protocol.StudioDecor decor, Boolean custom, Room room, Integer paidSide,
                   SchematicPlan.Report schematic) {
        Project(String name, String status, List<String> workers, int completed, int total,
                Integer x, Integer y, Integer z, Map<String, Integer> materials, List<Block> blocks,
                List<Integer> placedIndices, boolean terrainRotation, GroundPlan.Decision site,
                List<Map<String, Integer>> crewMaterials, List<Finish> finishes,
                StudioFittings.Targets targets, Protocol.StudioDecor decor, Boolean custom, Room room, Integer paidSide) {
            this(name,status,workers,completed,total,x,y,z,materials,blocks,placedIndices,terrainRotation,
                    site,crewMaterials,finishes,targets,decor,custom,room,paidSide,null);
        }
        Project(String name, String status, List<String> workers, int completed, int total,
                Integer x, Integer y, Integer z, Map<String, Integer> materials, List<Block> blocks,
                List<Integer> placedIndices, boolean terrainRotation, GroundPlan.Decision site,
                List<Map<String, Integer>> crewMaterials, List<Finish> finishes,
                StudioFittings.Targets targets, Protocol.StudioDecor decor) {
            this(name,status,workers,completed,total,x,y,z,materials,blocks,placedIndices,terrainRotation,
                    site,crewMaterials,finishes,targets,decor,null,null,null);
        }
        Project withStatus(String now) {
            return new Project(name,now,workers,completed,total,x,y,z,materials,blocks,placedIndices,terrainRotation,
                    site,crewMaterials,finishes,targets,decor,custom,room,paidSide,schematic);
        }
        Project withRoom(Room progress) {
            return new Project(name,status,workers,completed,total,x,y,z,materials,blocks,placedIndices,terrainRotation,
                    site,crewMaterials,finishes,targets,decor,custom,progress,paidSide,schematic);
        }
        Project withPaidSide(int side) {
            return side == 0 ? this : new Project(name,status,workers,completed,total,x,y,z,materials,blocks,
                    placedIndices,terrainRotation,site,crewMaterials,finishes,targets,decor,custom,room,side,schematic);
        }
        Project(String name, String status, List<String> workers, int completed, int total,
                Integer x, Integer y, Integer z, Map<String, Integer> materials, List<Block> blocks,
                List<Integer> placedIndices, boolean terrainRotation, GroundPlan.Decision site,
                List<Map<String, Integer>> crewMaterials) {
            this(name, status, workers, completed, total, x, y, z, materials, blocks, placedIndices,
                    terrainRotation, site, crewMaterials, null, StudioFittings.targets(name,blocks), null);
        }
        Project withFinishes(List<FinishReceipt> items) {
            return new Project(name, status, workers, completed, total, x, y, z, materials, blocks, placedIndices,
                    terrainRotation, site, crewMaterials, items.stream().map(r ->
                            new Finish(r.x(),r.y(),r.z(),r.item(),r.role(),r.facing())).toList(), targets, decor,custom,room,paidSide,schematic);
        }
        Project styled(Protocol.StudioDecor decoration) {
            return new Project(name, status, workers, completed, total, x, y, z, materials, blocks, placedIndices,
                    terrainRotation, site, crewMaterials, finishes, targets, decoration,custom,room,paidSide,schematic);
        }
        Project(String name, String status, List<String> workers, int completed, int total,
                Integer x, Integer y, Integer z, Map<String, Integer> materials, List<Block> blocks,
                List<Integer> placedIndices, boolean terrainRotation) {
            this(name, status, workers, completed, total, x, y, z, materials, blocks, placedIndices, terrainRotation, null, null);
        }
        Project {
            placedIndices = List.copyOf(placedIndices);
            workers = List.copyOf(workers);
            materials = Map.copyOf(materials);
            blocks = List.copyOf(blocks);
        }
    }

    record Stack(String item, int count, int slot) {}
    record Member(String alias, String id, String slot, boolean online, String state, boolean combat, boolean canRegroup,
                  Float health, Integer food, Double x, Double y, Double z, String dimension,
                  List<Stack> inventory, Map<String, String> equipment,
                  String mode, String priority, Initiative.Home home, Civilization.Goal goal) {
        Member {
            if (inventory != null) inventory = List.copyOf(inventory);
            if (equipment != null) equipment = Map.copyOf(equipment);
        }
    }

    record Event(long timestamp, String agent, String detail, String status) {}
    /** Active sites carry the same immutable view used for review. Archived sites stay compact. */
    record Site(String name, String status, List<String> workers, int completed, int total,
                Integer x, Integer y, Integer z, int width, int depth, String fingerprint, Integer prefilled, Project preview,
                String kind, Integer phase, List<Megabase.SectionView> sections, List<Megabase.Need> materials, String note) {
        Site(String name, String status, List<String> workers, int completed, int total, Integer x, Integer y, Integer z,
             int width, int depth, String fingerprint, Integer prefilled, Project preview) {
            this(name, status, workers, completed, total, x, y, z, width, depth, fingerprint, prefilled, preview, null, null, null, null, null);
        }
        /** One row for a whole base. Its open sections do not appear a second time. */
        static Site of(Megabase.View v) {
            var b = v.base();
            return new Site(StudioDesigns.title(b.file()), v.status(), v.workers(), v.completed(), v.total(), b.x(), b.y(), b.z(),
                    b.width(), b.length(), b.fingerprint(), null, null, "megabase", v.phase(), v.sections(), v.materials(), null);
        }
        Site(SchematicArchive.Site saved) {
            this(StudioDesigns.title(saved.name()), saved.running() ? "waiting" : "stopped", List.of(),
                    saved.done().cardinality(), saved.targets(), saved.x(), saved.y(), saved.z(),
                    saved.width(), saved.length(), saved.fingerprint(), null, null, null, null, null, null, saved.leftover());
        }
        Site(ConstructionJob assignment, Project view, List<String> crew) {
            this(view.name(), view.status(), List.copyOf(crew), view.completed(), view.total(),
                    view.x(), view.y(), view.z(), assignment.width(), assignment.depth(),
                    assignment instanceof SchematicBuild b ? b.fingerprint() : null,
                    assignment instanceof SchematicBuild b ? b.prefilled() : null,
                    view.blocks().size() <= 768 ? view : null);
        }
        Site withoutDuplicate(Project selected) {
            if (preview == null || selected == null || selected.status().startsWith("preview")
                    || !name.equals(selected.name()) || !java.util.Objects.equals(x, selected.x())
                    || !java.util.Objects.equals(y, selected.y()) || !java.util.Objects.equals(z, selected.z())
                    || !java.util.Objects.equals(fingerprint, selected.schematic() == null ? null : selected.schematic().fingerprint()))
                return this;
            return new Site(name, status, workers, completed, total, x, y, z, width, depth, fingerprint, prefilled, null);
        }
    }

    record Frame(int version, long timestamp, boolean online, boolean stopped, String world, String dimension,
                 long day, int time, double tps, double mspt, long heapMiB, long maxHeapMiB, String controller,
                 List<String> humans, List<Member> agents, List<LiveTerrain.Cell> terrain,
                 List<ProtectedArea> protectedAreas, List<Event> events, Project project,
                 String profile, String effectiveProfile, int activeTasks, int loadedChunks, double pathMillis, String worldId,
                 List<StorageLedger.Chest> storage, List<Settlement.Building> buildings, int expansion,
                 LiveSurface.Surface surface, List<DistrictJobs.View> projects, TechnicalDesk.View technical, List<Site> construction,
                 Discoveries.View discoveries, List<MaterialDesk.Row> access, MaterialDesk.Review supply) {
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
    private final LiveSurface surface;
    GroveChart groves() { return surface.groves; }
    /** The chart draws a crown under snow where the crew has seen the leaves of it. */
    void woods(KnownWoods seen) { surface.woods = seen; }
    StudioPalette palette() { return surface.palette(); }
    /** What the whole crew knows how to build with. Shared by all residents and saved with the world. */
    Discoveries discoveries() { return surface.discoveries(); }
    private final DiscoveryNews news = new DiscoveryNews();
    final MaterialDesk access;
    /** What the crew of one site can build with, from its packs and the shared chests in walking distance. */
    MaterialAccess access(BlockPos center, List<EntityPlayerMPFake> crew) { return access.at(center, crew, storage); }
    /** The wood to draw a house in at this place, or null for whatever grows there. */
    String wood(BlockPos center) { return access.wood(center, storage, surface.groves); }
    DistrictLayout.Chart districtChart() { return surface.districtChart(); }
    DistrictLayout.Chart districtChart(DistrictLayout.Under seen) { return surface.districtChart(seen); }
    private List<DistrictJobs.View> projects = List.of();
    private List<Site> sites = List.of();
    void projects(List<DistrictJobs.View> views) { projects = List.copyOf(views); }
    private TechnicalDesk.View technical;
    void technical(TechnicalDesk.View view) { technical = view; }
    List<String> surroundings(int centerX, int centerZ) { return surface.surroundings(centerX, centerZ); }
    SiteMaterials materials(BlockPos center, List<EntityPlayerMPFake> crew) { return SiteMaterials.count(ground(center, crew)); }
    /** The surface block of every column around a site that somebody has seen. */
    java.util.Collection<String> ground(BlockPos center, List<EntityPlayerMPFake> crew) {
        var columns = new HashMap<Long, String>();
        // Sample remembered ground within 24 blocks of this site, never the whole world's palette.
        for (int x = -24; x <= 24; x += 2) for (int z = -24; z <= 24; z += 2) {
            var cell = seen(center.getX() + x, center.getZ() + z);
            if (cell != null && Math.abs(cell.y() - center.getY()) <= 12)
                columns.put(BlockPos.asLong(cell.x(), 0, cell.z()), cell.block());
        }
        // At first login the surface map may still be empty. Look at the ground from the crew's eyes.
        for (var p : crew) {
            if (p.level() != p.level().getServer().overworld() || p.blockPosition().distSqr(center) > 20 * 20) continue;
            for (int x = -2; x <= 2; x += 2) for (int z = -2; z <= 2; z += 2) {
                var hit = Sight.soil(p, Vec3.atCenterOf(p.blockPosition().offset(x, -1, z)));
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var at = hit.getBlockPos();
                var id = BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(at).getBlock());
                if (id.getNamespace().equals("minecraft"))
                    columns.put(BlockPos.asLong(at.getX(), 0, at.getZ()), id.getPath());
            }
        }
        return columns.values();
    }

    LiveTerrain.Cell seen(int x, int z) { return terrain.seen(x,z); }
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
        surface = new LiveSurface(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
        terrain = new LiveTerrain(this.roster.size(), surface.discoveries());
        access = new MaterialDesk(server, () -> discoveries().known());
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
              Function<Agent, String> state, Predicate<Agent> combat, Predicate<Agent> canRegroup, Supplier<Project> project, Supplier<List<Site>> construction) {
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
            discoveries().day(Math.floorDiv(server.overworld().getOverworldClockTime(), 24_000));
            terrain.sample(server.overworld(), players, performance.active().mapRays());
            surface.sample(server.overworld(), players, server.getTickCount(), 1 + performance.active().mapRays() / 4);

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
                members.add(member(agent, players[i], state.apply(agent), combat.test(agent), canRegroup.test(agent)));
            }
            var humans = server.getPlayerList().getPlayers().stream()
                    .filter(player -> !(player instanceof EntityPlayerMPFake))
                    .map(player -> player.getGameProfile().name()).toList();
            storage = ledger.snapshot();
            for (var chest : storage) if (chest.fresh() && chest.opened()) {
                for (var item : chest.available().keySet()) discoveries().held(item, true, () ->
                        new Discoveries.Witness(null, new Discoveries.Spot(chest.dimension(), chest.x(), chest.y(), chest.z())));
            }
            report(tick);
            access.tick(players, storage);
            worldId = controller == null ? null : controller.world().toString();
            String link = controller == null ? "off" : controller.ready() ? "ready" : "connecting";
            var selected = project.get();
            sites = construction.get().stream().map(site -> site.withoutDuplicate(selected)).toList();
            writer.publish(frame(true, stopped, tps, link, humans, members, selected, activeTasks));
            reported = false;
        } catch (RuntimeException failure) {
            if (!reported) Olympus.LOG.warn("event=snapshot_capture_failed type={}", failure.getClass().getSimpleName());
            reported = true;
        }
    }

    private Member member(Agent agent, EntityPlayerMPFake player, String state, boolean combat, boolean canRegroup) {
        String id = agent.id().toString();
        if (player == null) return new Member(agent.alias(), id, agent.slot(), false, state, combat, false,
                null, null, null, null, null, null, null, null,
                initiative.mode(agent), initiative.priority(agent), initiative.home(agent), initiative.goal(agent, state));
        var inventory = new ArrayList<Stack>();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; ++slot) {
            var stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) discoveries().held(item(stack), false, () -> here(agent, player));
            if (!stack.isEmpty()) inventory.add(new Stack(item(stack), stack.getCount(), slot));
        }
        discoveries().stands(player.level().dimension().identifier().toString(), () -> here(agent, player));
        var gear = new HashMap<String, String>();
        for (var slot : GEAR) {
            var stack = player.getItemBySlot(slot);
            if (!stack.isEmpty()) gear.put(slot.getName(), item(stack));
        }
        return new Member(agent.alias(), id, agent.slot(), true, state, combat, canRegroup,
                player.getHealth(), player.getFoodData().getFoodLevel(), player.getX(), player.getY(), player.getZ(),
                player.level().dimension().identifier().toString(), inventory, gear,
                initiative.mode(agent), initiative.priority(agent), initiative.home(agent), initiative.goal(agent, state));
    }

    private static Discoveries.Witness here(Agent agent, EntityPlayerMPFake player) {
        var at = player.blockPosition();
        return new Discoveries.Witness(agent.alias(), new Discoveries.Spot(player.level().dimension().identifier().toString(),
                at.getX(), at.getY(), at.getZ()));
    }

    /** New materials go to the feed. The owners also read the bigger ones in chat, a line a minute at most. */
    private void report(int tick) {
        var finds = discoveries().takeNews();
        for (var find : finds) Olympus.LOG.info("event=discovery family={} how={} via={} agent={}", find.family(), find.how(), find.via(), find.by());
        news.add(finds, tick);
        var line = news.feed(tick);
        if (line != null) event(finder(line), line.text(), "discovery");
        line = news.chat(tick);
        if (line == null) return;
        var text = net.minecraft.network.chat.Component.literal("[Olympus] " + (line.by() == null ? "" : line.by() + ": ") + line.text());
        for (var person : server.getPlayerList().getPlayers()) if (Olympus.authorized(person)) person.sendSystemMessage(text);
    }

    private Agent finder(DiscoveryNews.Line line) {
        return roster.stream().filter(agent -> agent.alias().equals(line.by())).findFirst().orElse(null);
    }

    static String item(ItemStack stack) {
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
                settlement.buildings(), online ? settlement.pending() : 0, surface.snapshot(server.getTickCount(), !online),
                online ? projects : List.of(), online ? technical : null, online ? sites : List.of(), discoveries().view(),
                online ? access.rows() : List.of(), online ? access.review(project) : null);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        access.close();
        var offline = roster.stream().map(agent -> member(agent, null, "offline", false, false)).toList();
        // Preserve the last verified transfer even when shutdown precedes the next desktop poll.
        storage = StockArchive.of(server.overworld()).snapshot();
        writer.finish(frame(false, true, 0, "off", List.of(), offline, null, 0));
    }
}
