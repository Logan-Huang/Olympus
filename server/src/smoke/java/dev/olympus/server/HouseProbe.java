package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Phases 240-242 on real terrain from the owner's seed (7028296076307901882), on the hillside near
 * -10, 90, 40 where a live Hearth house halted three times on 2026-12-19. Test-only setup: the
 * spawn point, a heightmap read for that point, and supplied kits. Everything else is the shipped path.
 * 240 Hearth house, three workers. 243 the same from the second live site. 241 the owner's newest Studio export via "build a house near me".
 * 248 a Hearth house ordered with a Nether portal, which one resident must then build beside it unasked.
 * 240 with -PterraceSurvey=true -PhollowSite=true opens a shaft under one of the cuts, as when a cave lies there, and
 * -PhollowSite=rock puts stone in the last cut. The crew has to survey again before it can place anything.
 * 242 a Hearth house stopped part way ("Replace") and resumed from its receipts ("finish the house").
 * 244 simulate a restart while supplying the graded house, then explicitly approve the recorded empty site.
 */
public final class HouseProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int PHASE = Integer.getInteger("olympus.test.phase", 0);
    private static final boolean ACROSS = "across".equals(System.getProperty("olympus.test.terraceSurvey"));
    private static final boolean TERRACE = ACROSS || Boolean.getBoolean("olympus.test.terraceSurvey");
    private static final boolean SCOUT_LOSS = TERRACE && Boolean.getBoolean("olympus.test.scoutLoss");
    // The owner stood at -10, 94, 27 (screenshot 3). Live sites 1 and 2 were at -5, 92, 17 and -6, 92, 28.
    static final int STAND_X = -10, STAND_Z = 27, SITE_X = -6, SITE_Z = 22;
    private static final String DESIGN = "Studio-Hillside-Cottage.schem";
    private static final List<Agent> ALL = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"),
            new Agent("Athena", "Athena"), new Agent("Ares", "Ares"), new Agent("Apollo", "Apollo"));

    private final List<Agent> crew = ALL.subList(0, PHASE == 241 ? 5 : 3);
    private final Map<String, Integer> supplied = new HashMap<>();
    private int joined, ticks, lastProgress = -1, lastChange, stopAt;
    private AgentManager manager;
    private BlueprintLibrary library;
    private BlockPos stand;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BaseProject house;
    private boolean ordered, stopped, resumed;
    private final LayeredGradeProbe bank = PHASE == 243 && Boolean.getBoolean("olympus.test.bankReplay")
            ? new LayeredGradeProbe() : null;
    private static final boolean ROCK = TERRACE && "rock".equals(System.getProperty("olympus.test.hollowSite"));
    private static final boolean HOLLOW = ROCK || TERRACE && Boolean.getBoolean("olympus.test.hollowSite");
    private BlockPos hollow;
    private Agent shortWorker;
    private boolean milled;
    private int receipts;
    private int relief = -1;

    public static int limit() { return 240_000; }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (bank != null) return bank.tick(server, command);
        var world = server.overworld();
        var list = server.getPlayerList();
        if (joined < crew.size()) {
            if (list.getPlayerCount() != joined) return false;
            if (joined == 0) {
                world.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
                stand = TERRACE ? surface(world, 3, -9) : surface(world, STAND_X, STAND_Z);
                LOG.info("HOUSE_FIXTURE phase={} stand={} site={}", PHASE, stand.toShortString(),
                        surface(world, SITE_X, SITE_Z).toShortString());
            }
            var pos = ACROSS ? surface(world, -19 + 2 * joined, -33 - joined)
                    : TERRACE ? surface(world, -1 + 4 * joined, -10 - joined)
                    : surface(world, stand.getX() - 4 + 2 * joined, stand.getZ() - 3);
            world.setRespawnData(LevelData.RespawnData.of(world.dimension(), pos, 0, 0));
            command.accept("spawn " + crew.get(joined++).alias());
            return false;
        }
        if (list.getPlayerCount() != crew.size() || ticks == 0 && list.getPlayers().stream().anyMatch(p -> !p.onGround()))
            return false;
        if (++ticks == 1) {
            console = command;
            setup(server, command);
            return false;
        }
        if (TERRACE && ticks <= 200) {
            if (ticks == 200) {
                if (SCOUT_LOSS) for (var agent : crew) command.accept("mode " + agent.alias() + " civilization");
                district();
            }
            return false;
        }
        if (SCOUT_LOSS) {
            if (ticks == 240) {
                var scout = list.getPlayerByName("AI.Hermes");
                check(house.active() && scout != null && scout.hurtServer(world, scout.damageSources().genericKill(), 1000),
                        "Scout did not die during the survey");
            }
            check(ticks < 340, "No automatic regroup after losing a surveyor");
            if (ticks <= 240 || field("waitingForPlot") != house) return false;
            check(house.lostScout() && house.rejectedSurvey() && !house.active()
                    && (int)field("nextSurvey") > server.getTickCount(), "Scout loss counted as a manual stop");
            LOG.info("SCOUT_REGROUP_PASS ticks={} status={}", ticks, house.status());
            return true;
        }
        if (PHASE == 244 && !resumed) {
            ProjectJournal journal = field("journal");
            var entry = journal.latest();
            if (!stopped && entry != null) {
                check(entry.verified().isEmpty() && entry.state().equals("building"), "Missed the empty receipt");
                if (Boolean.getBoolean("olympus.test.supplyDanger")) {
                    // Simulate the manager's automatic shift and interrupt it
                    // with the real survival hook instead of a player stop.
                    for (var member : crew) command.accept("mode " + member.alias() + " civilization");
                    try {
                        var flag = AgentManager.class.getDeclaredField("houseSurvey");
                        flag.setAccessible(true);
                        flag.setBoolean(manager, true);
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError(error);
                    }
                    Tasks tasks = field("tasks");
                    var worker = crew.getLast();
                    tasks.interruptedByDanger(worker, (carpet.patches.EntityPlayerMPFake) list.getPlayer(worker.id()));
                    check(field("interruptedGallery") == entry, "Saved supplies did not regroup");
                    stopped = true;
                    stopAt = ticks;
                    return false;
                }
                manager.replaceProject();
                // Discard only the in-memory project in this isolated test, as on a new server boot.
                try {
                    var field = AgentManager.class.getDeclaredField("project");
                    field.setAccessible(true);
                    field.set(manager, null);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
                for (var member : crew) command.accept("mode " + member.alias() + " civilization");
                command.accept("gallery " + entry.workers().getFirst() + " 0");
                stopped = true;
                stopAt = ticks;
                return false;
            }
            if (stopped) {
                check(ticks - stopAt < 600, "No supply crew rejoined");
                BaseProject next = field("project");
                if (next == null) return false;
                var snapshot = next.snapshot();
                check(next != house && next.active() && snapshot.x() == entry.x() && snapshot.y() == entry.y()
                        && snapshot.z() == entry.z() && snapshot.blocks().equals(house.snapshot().blocks()),
                        "Resumed with a different site or materials");
                resumed = true;
            }
        }
        if (PHASE == 244 && resumed && Boolean.getBoolean("olympus.test.roofShortage")) {
            Tasks tasks = field("tasks");
            for (var worker : crew) {
                String state = tasks.state(worker);
                if (!state.startsWith("raising ridge ")) continue;
                var player = list.getPlayer(worker.id());
                var boards = net.minecraft.world.item.Items.OAK_PLANKS;
                var stock = player.getInventory();
                if (shortWorker == null && state.contains("walking") && stock.countItem(boards) > 0) {
                    int removed = stock.countItem(boards);
                    for (int slot = 0; slot < 36; ++slot)
                        if (stock.getItem(slot).is(boards)) stock.removeItem(slot, 64);
                    shortWorker = worker;
                    LOG.info("ROOF_SHORTAGE worker={} removed={} state={}", worker.alias(), removed, state);
                }
                if (worker == shortWorker && stock.countItem(boards) > 0) milled = true;
            }
        }
        if (HOLLOW && hollow == null) hollow = hollow(world);
        return PHASE == 241 ? studio(world, list) : house(world, list);
    }

    /** Once grading has begun, take away the ground under the last cut of the plan, or put rock in it. Null while there is no such cut. */
    private BlockPos hollow(ServerLevel world) {
        try {
            var field = BaseProject.class.getDeclaredField("grade");
            field.setAccessible(true);
            var grade = (Grade) field.get(house);
            if (grade == null || grade.graded() < 1) return null;
            var planned = Grade.class.getDeclaredField("changes");
            planned.setAccessible(true);
            @SuppressWarnings("unchecked") var changes = (List<Grade.Change>) planned.get(grade);
            var last = changes.stream().skip(grade.graded() + 1).filter(Grade.Change::cut).reduce((a, b) -> b).orElse(null);
            if (last == null) return null;
            if (ROCK) world.setBlockAndUpdate(last.feet(), Blocks.STONE.defaultBlockState());
            else for (int depth = 1; depth <= 7; depth++)
                world.setBlockAndUpdate(last.feet().below(depth), Blocks.AIR.defaultBlockState());
            LOG.info("HOUSE_HOLLOW under={} graded={} of={}", last.feet().toShortString(), grade.graded(), changes.size());
            return last.feet();
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static BlockPos surface(ServerLevel world, int x, int z) {
        world.getChunk(x >> 4, z >> 4);
        return new BlockPos(x, world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
    }

    private void setup(MinecraftServer server, Consumer<String> command) {
        server.tickRateManager().setTickRate(PHASE == 241 ? 200.0f : 100.0f);
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            manager = (AgentManager) field.get(null);
            var books = AgentManager.class.getDeclaredField("library");
            books.setAccessible(true);
            library = (BlueprintLibrary) books.get(manager);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        var list = server.getPlayerList();
        for (var agent : crew) {
            command.accept("mode " + agent.alias() + " manual");
            list.getPlayer(agent.id()).getInventory().clearContent();
        }
        if (PHASE == 241) {
            var folder = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints");
            try {
                SchematicProbe.write(folder.resolve(DESIGN), cottage());
                // An older export proves the newest file wins.
                SchematicProbe.write(folder.resolve("Studio-Old-Shed.schem"), SchematicProbe.hut());
                Files.setLastModifiedTime(folder.resolve("Studio-Old-Shed.schem"),
                        java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 86_400_000L));
            } catch (IOException error) {
                throw new AssertionError(error);
            }
            check(DESIGN.equals(StudioDesigns.newest(FabricLoader.getInstance().getConfigDir())), "Newest Studio design not found");
            // Price the kit from the same analysis the order uses, then let the order preview it again.
            LOG.info("HOUSE_PREVIEW {}", manager.preview(DESIGN));
            return;
        }
        for (var agent : crew) studioKit(list.getPlayer(agent.id()));
        list.getPlayer(crew.getFirst().id()).getInventory().add(new ItemStack(net.minecraft.world.item.Items.TORCH, 3));
        if (TERRACE) return;
        LOG.info("HOUSE_PLAN {}", manager.house("hearth", 7, 7, "oak", -1));
        // Phase 243 starts from the second live site, where grading failed on 2026-12-19.
        var site = PHASE == 243 ? surface(server.overworld(), -6, 28) : surface(server.overworld(), SITE_X, SITE_Z);
        LOG.info("HOUSE_START {}", manager.buildNear(crew.get(0), crew.get(1), crew.get(2), null, site));
        house = field("project");
        // What "build a house with a nether portal" sets once its crew has started.
        if (PHASE == 248) try {
            var ask = AgentManager.class.getDeclaredMethod("askPortal", boolean.class);
            ask.setAccessible(true);
            ask.invoke(manager, true);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Simulate prior receipts for spacing only. Survey the generated land in person. */
    private void district() {
        ProjectJournal journal = field("journal");
        var town = journal.settlement();
        for (String style : List.of("hearth", "tide")) {
            var blocks = Blueprint.cottage(style, 7, 7, "oak", 0).blocks();
            boolean first = style.equals("hearth");
            town.record(new ProjectJournal.Entry(1, first ? "Hearth house" : "Tide house", "built",
                    first ? 1 : -13, first ? 104 : 103, first ? -24 : -33, 7, 7,
                    crew.stream().map(Agent::alias).toList(), blocks,
                    java.util.stream.IntStream.range(0, blocks.size()).boxed().toList()));
        }
        town.expand(1);
        var selection = StudioHouses.commission(town.next(1), List.of("oak"));
        check(selection.name().equals("Briarwest house") && selection.plan().width() == 11, "Unexpected town design");
        town.assigned();
        try {
            var start = AgentManager.class.getDeclaredMethod("startProject", Agent.class, Agent.class,
                    Agent.class, ServerPlayer.class, BlueprintLibrary.Selection.class);
            start.setAccessible(true);
            LOG.info("TERRACE_START {}", start.invoke(manager,crew.get(0),crew.get(1),crew.get(2),null,selection));
            if (SCOUT_LOSS) {
                var flag = AgentManager.class.getDeclaredField("houseSurvey");
                flag.setAccessible(true);
                flag.setBoolean(manager, true);
            }
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        house = field("project");
        house.allowSettlementStyle();
        house.lookForTerrace();
        if (HOLLOW) {
            // The way a settlement's own house is run: a builder who fails is replaced, and the house goes on.
            house.commissioned = true;
            for (var agent : crew) console.accept("mode " + agent.alias() + " civilization");
        }
    }

    /** The kit BayHouseProbe gives a Studio cottage crew, in oak. Test only. */
    private void studioKit(ServerPlayer p) {
        give(p, "oak_log", 64);
        give(p, "spruce_log", 32);
        give(p, "birch_log", 32);
        give(p, "glass_pane", 32);
        give(p, "cobblestone", 64);
        give(p, "stone_bricks", 64);
        give(p, "bread", 24);
    }

    private boolean house(ServerLevel world, PlayerList list) {
        if (court != null) return portal(world, list);
        var current = (BaseProject) field("project");
        if (current != house && current != null) {
            LOG.info("HOUSE_SWITCH from={} to={}", house == null ? null : house.status(), current.status());
            house = current;
        }
        check(house != null, "No house project");
        String status = house.status();
        int placed = placements(status);
        if (placed != lastProgress) {
            lastProgress = placed;
            lastChange = ticks;
        }
        if (ticks % 400 == 0) LOG.info("HOUSE_PROGRESS tick={} status={} workers={}", ticks, status,
                list.getPlayers().stream().map(p -> p.getScoreboardName() + " " + p.blockPosition().toShortString()).toList());
        check(ticks - lastChange < 30_000, "No verified placement for 30000 ticks: " + status);
        if (PHASE == 242 && !stopped && placed >= 24) {
            // The owner stops the house part way ("Replace"), then asks to finish it.
            receipts = placed;
            LOG.info("HOUSE_STOP {} | {}", manager.replaceProject(), house.status());
            check(!house.active() && house.status().contains("cancelled"), "Replace did not stop the house: " + house.status());
            stopped = true;
            stopAt = ticks;
            return false;
        }
        if (PHASE == 242 && stopped && !resumed) {
            if (ticks - stopAt < 40) return false;
            ProjectJournal journal = field("journal");
            var entry = journal.latest();
            check(entry != null && entry.state().equals("halted") && entry.verified().size() == receipts,
                    "Expected a halted journal entry with " + receipts + " receipts");
            try {
                var resume = AgentManager.class.getDeclaredMethod("resumeSite", ProjectJournal.Entry.class);
                resume.setAccessible(true);
                LOG.info("HOUSE_RESUME {}", resume.invoke(manager, entry));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
            resumed = true;
            house = field("project");
            check(house != null && house.active(), "Resume did not start a project");
            return false;
        }
        check(!status.contains("halted") || PHASE == 242 && stopped && !resumed, "House halted: " + status);
        if (TERRACE && placed >= 1 && !Boolean.getBoolean("olympus.test.terraceBuild")) {
            var site = house.snapshot();
            check(site.site() != null && site.site().width() * site.site().depth() == 77
                    && !site.placedIndices().isEmpty(), "Wrong surveyed house");
            // A crew may also close the shaft again and build there. Nothing but another site helps against rock.
            if (HOLLOW) check(hollow != null && (logText().contains("event=site_given_up ")
                    || !ROCK && !world.getBlockState(hollow.below()).isAir()), "Nobody noticed the ground at " + hollow);
            LOG.info("TERRACE_PASS origin={},{},{} status={} ticks={}",site.x(),site.y(),site.z(),status,ticks);
            return true;
        }
        if (!house.built()) return false;
        ProjectJournal journal = field("journal");
        var entry = journal.latest();
        check(entry != null && entry.state().equals("built") && entry.verified().size() == entry.cells().size(),
                "Built house without a complete receipt");
        verifyHouse(world, entry);
        if (PHASE == 242) check(logText().contains("event=site_return origin="), "No site return");
        if (PHASE == 244) check(resumed && logText().contains("event=supply_rejoined"), "No supply recovery");
        if (PHASE == 244 && Boolean.getBoolean("olympus.test.roofShortage"))
            check(milled, "No replacement boards were made on the roof");
        String log = logText();
        int at = log.lastIndexOf("event=site origin=");
        String site = at < 0 ? "none" : log.substring(at, log.indexOf('\n', at)).strip();
        LOG.info("HOUSE_SITE {}", site);
        // On this slope the site needs cuts, fills or support piers. Flat ground would not test the fix.
        var terrain = java.util.regex.Pattern.compile("cuts=(\\d+) fills=(\\d+) supports=(\\d+)").matcher(site);
        check(PHASE == 242 || terrain.find() && Integer.parseInt(terrain.group(1)) + Integer.parseInt(terrain.group(2))
                + Integer.parseInt(terrain.group(3)) > 0, "The hillside fixture chose level ground: " + site);
        if (PHASE == 248) {
            planPortal(world, list, entry);
            return false;
        }
        LOG.info("HOUSE_PASS phase={} status={} retries={} gradeDeferred={} floorDeferred={} floorStance={} floorRetained={} ticks={}",
                PHASE, house.status(), count(log, "event=project_retry "), count(log, "event=grade_deferred "),
                count(log, "event=floor_deferred "), count(log, "event=floor_stance "), count(log, "event=floor_retained "), ticks);
        return true;
    }

    // ---- 248: the portal beside the finished house ----

    private PortalCourt court;
    private Consumer<String> console;
    private int planned;

    /** Atlas gets what a diamond-age resident carries, and the crew goes back to choosing its own work. */
    private void planPortal(ServerLevel world, PlayerList list, ProjectJournal.Entry entry) {
        var tasks = StockProbe.tasks();
        court = tasks.portals.court(entry.x(), entry.z(), 32);
        check(court != null && !tasks.portals.wished(), "The finished house has no planned portal");
        planned = ticks;
        var p = list.getPlayer(crew.getFirst().id());
        p.getInventory().clearContent();
        for (var id : List.of("iron_helmet", "iron_chestplate", "iron_leggings", "iron_boots", "iron_sword", "iron_axe", "iron_shovel",
                "diamond_pickaxe", "shield", "flint_and_steel", "crafting_table")) give(p, id, 1);
        give(p, "obsidian", 10);
        give(p, "cobblestone", 32);
        give(p, "torch", 16);
        give(p, "bread", 24);
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        world.clockManager().setTotalTicks(world.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_CLOCK)
                .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 24_500);
        console.accept("mode Atlas civilization");
        LOG.info("HOUSE_PORTAL planned court={} house={}", court, entry.name());
    }

    private boolean portal(ServerLevel world, PlayerList list) {
        var tasks = StockProbe.tasks();
        var atlas = crew.getFirst();
        var p = list.getPlayer(atlas.id());
        if (ticks % 200 == 0) LOG.info("HOUSE_PORTAL tick={} at={} job={} state={}", ticks - planned, p.blockPosition().toShortString(),
                tasks.skill(atlas), tasks.state(atlas));
        check(ticks - planned < 24_000, "No portal beside the house: " + tasks.state(atlas) + " | " + tasks.report(atlas));
        if (tasks.portals.court(court.x(), court.z(), 32) != null || tasks.portalBuilder() != null) return false;
        var cells = new java.util.ArrayList<BlockPos>();
        for (var pos : BlockPos.betweenClosed(court.x() - 28, court.y() - 24, court.z() - 28, court.x() + court.width() + 28,
                court.y() + 24, court.z() + court.depth() + 28)) if (world.getBlockState(pos).is(Blocks.NETHER_PORTAL)) cells.add(pos.immutable());
        check(cells.size() == 6, "Expected one lit portal, found " + cells.size() + " blocks: " + tasks.report(atlas));
        int gap = cells.stream().mapToInt(c -> Math.max(Math.max(court.x() - c.getX(), c.getX() - (court.x() + court.width() - 1)),
                Math.max(court.z() - c.getZ(), c.getZ() - (court.z() + court.depth() - 1)))).min().orElseThrow();
        check(gap > PortalCourt.GAP && gap <= PortalCourt.REACH, "Portal " + gap + " blocks from the house");
        ProjectJournal journal = field("journal");
        verifyHouse(world, journal.latest());
        LOG.info("HOUSE_PASS phase=248 portal={} gap={} ticks={} report={}", cells.getFirst().toShortString(), gap, ticks - planned, tasks.report(atlas));
        return true;
    }

    /** Every receipt is the planned block (or a lit torch on a wall) at its world position. */
    private static void verifyHouse(ServerLevel world, ProjectJournal.Entry entry) {
        int checked = 0;
        for (var b : entry.cells()) {
            var pos = new BlockPos(entry.x() + b.x(), entry.y() + b.y(), entry.z() + b.z());
            var state = world.getBlockState(pos);
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(b.item()));
            if (item instanceof BlockItem block) {
                boolean torch = block.getBlock() == Blocks.TORCH && state.is(Blocks.WALL_TORCH);
                check(state.is(block.getBlock()) || torch, "Expected " + b.item() + " at " + pos.toShortString()
                        + ", found " + BlockStateParser.serialize(state));
                checked++;
            }
        }
        LOG.info("HOUSE_VERIFIED cells={} checked={}", entry.cells().size(), checked);
    }

    private boolean studio(ServerLevel world, PlayerList list) {
        if (!ordered) {
            check(ticks < 1200, "No preview: " + manager.projectStatus());
            if (!manager.projectStatus().contains("preview ready")) return false;
            // Let the shared surface map record the hillside the crew is standing on.
            if (ticks < 200) return false;
            plan = library.schematic();
            check(plan != null, "Preview did not load the Studio design");
            for (var agent : crew) give(list.getPlayer(agent.id()), "bread", 24);
            int k = 0;
            for (var line : plan.bill.entrySet()) {
                for (int i = 0; i < crew.size(); i++) {
                    int share = line.getValue() / crew.size() + (i < line.getValue() % crew.size() ? 1 : 0);
                    give(list.getPlayer(crew.get((i + k) % crew.size()).id()), line.getKey(), share);
                }
                k++;
            }
            for (var agent : crew) give(list.getPlayer(agent.id()), "dirt", 64);
            LOG.info("HOUSE_KIT bill={}", plan.bill);
            library.clear();
            try {
                var order = AgentManager.class.getDeclaredMethod("orderHouse", UUID.class, BlockPos.class, Direction.class, boolean.class,
                    boolean.class);
                order.setAccessible(true);
                // "build a house near me" from the stand, facing down the hill.
                LOG.info("HOUSE_ORDER {}", order.invoke(manager, UUID.randomUUID(), stand, Direction.SOUTH, false, false));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
            ordered = true;
            return false;
        }
        if (build == null) {
            check(ticks < 2400, "The order did not start: " + manager.projectStatus());
            build = manager.schematicBuild();
            if (build == null) return false;
            // Within reach of the point in front of the owner, clear of the owner's own column.
            var ahead = stand.relative(Direction.SOUTH, Math.max(plan.width(), plan.length()) / 2 + 3);
            var center = build.origin.offset((plan.width() - 1) / 2, 0, (plan.length() - 1) / 2);
            check(Math.abs(center.getX() - ahead.getX()) <= StudioSite.REACH && Math.abs(center.getZ() - ahead.getZ()) <= StudioSite.REACH,
                    "Origin " + build.origin.toShortString() + " is not near the owner");
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            for (int x = 0; x < plan.width(); x++) for (int z = 0; z < plan.length(); z++) {
                int y = world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, build.origin.getX() + x, build.origin.getZ() + z);
                low = Math.min(low, y);
                high = Math.max(high, y);
            }
            relief = high - low;
            LOG.info("HOUSE_ORIGIN origin={} ahead={} groundY={}..{}", build.origin.toShortString(), ahead.toShortString(), low - 1, high - 1);
            check(build.snapshot().name().equals("Hillside Cottage"), "Projects name " + build.snapshot().name());
            check(build.snapshot().workers().size() >= 3, "Expected at least three builders: " + build.snapshot().workers());
            lastChange = ticks;
            return false;
        }
        String status = build.status();
        if (build.verified() != lastProgress) {
            lastProgress = build.verified();
            lastChange = ticks;
        }
        if (ticks % 400 == 0) LOG.info("HOUSE_PROGRESS tick={} status={}", ticks, status);
        check(ticks - lastChange < 12_000, "No verified placement for 12000 ticks: " + status);
        check(!status.contains("stopped"), "Studio build stopped: " + status);
        if (!status.contains("built")) return false;
        int exact = 0;
        for (var t : plan.targets) {
            var pos = build.origin.offset(t.x(), t.y(), t.z());
            var target = plan.state(t);
            var actual = world.getBlockState(pos);
            var match = SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(target)),
                    SchematicRules.State.parse(BlockStateParser.serialize(actual)));
            check(match != SchematicRules.Match.WRONG, "Expected " + BlockStateParser.serialize(target) + " at "
                    + pos.toShortString() + ", found " + BlockStateParser.serialize(actual));
            if (match == SchematicRules.Match.EXACT) exact++;
        }
        check(build.outstandingTemporary() == 0 && build.pillars().isEmpty(), "Temporary blocks remain");
        LOG.info("HOUSE_PASS phase=241 status={} targets={} exact={} relief={} workers={} ticks={}", status, plan.targets.size(), exact, relief,
                build.snapshot().workers(), ticks);
        return true;
    }

    /** A 9 x 9 Studio-style cottage: plank floor, log corners, paned walls, a door and a slab roof. */
    static SchematicProbe.Spec cottage() {
        var b = new HashMap<BlockPos, String>();
        int w = 9, h = 5, l = 9;
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            b.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            b.put(new BlockPos(x, 4, z), "minecraft:spruce_slab[type=bottom,waterlogged=false]");
            boolean edge = x == 0 || x == w - 1 || z == 0 || z == l - 1;
            if (!edge) continue;
            boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == l - 1);
            for (int y = 1; y <= 3; y++) {
                boolean window = !corner && y == 2 && (x == 2 || x == 6 || z == 2 || z == 6);
                b.put(new BlockPos(x, y, z), corner ? "minecraft:oak_log[axis=y]" : window
                        ? "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]"
                        : y == 3 ? "minecraft:spruce_planks" : "minecraft:oak_planks");
            }
        }
        b.put(new BlockPos(4, 1, 0), "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]");
        b.put(new BlockPos(4, 2, 0), "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]");
        b.put(new BlockPos(2, 1, 6), "minecraft:crafting_table");
        return new SchematicProbe.Spec("Studio-Hillside-Cottage", w, h, l, b);
    }

    @SuppressWarnings("unchecked")
    private <T> T field(String name) {
        try {
            var field = AgentManager.class.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(manager);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static int placements(String status) {
        var m = java.util.regex.Pattern.compile("\\| (\\d+)/\\d+ placements").matcher(status);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static String logText() {
        try {
            return Files.readString(Path.of("logs/latest.log"));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) n++;
        return n;
    }

    private void give(ServerPlayer p, String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
        int left = count;
        while (left > 0) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            int n = stack.getCount();
            check(p.getInventory().add(stack), "Cannot carry " + id + " for " + p.getScoreboardName());
            left -= n;
        }
        supplied.merge(id, count, Integer::sum);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
