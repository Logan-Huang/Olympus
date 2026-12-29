package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Disposable phases 93 to 96. A schematic file is written into this test world's blueprint folder,
 * previewed through the owner's path and built by the crew in survival.
 * 93: a supplied mixed house with impossible blocks that must be reported and skipped.
 * 94: a small oak hut from empty inventories beside fixture trees.
 * 95: a large Studio-style hall, supplied in refills, for throughput.
 * 96: the mixed house across a restart (boot "save" stops part way, boot "resume" finishes).
 */
public final class SchematicProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int PHASE = Integer.getInteger("olympus.test.phase", 0);
    private static final String BOOT = System.getProperty("olympus.test.schematicBoot", "");
    private static final String STUDIO = System.getProperty("olympus.test.studioFixture", "");
    private static final boolean ASTRA = PHASE == 93 && "astra".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean SNOW = PHASE == 93 && "snow".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean WINTER = PHASE == 93 && "winter".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean WINDOW_REST = PHASE == 93 && "windowRest".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean WINDOW = WINDOW_REST || PHASE == 93 && "window".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean PERMIT = PHASE == 93 && "permit".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean DRIFT = PERMIT || PHASE == 93 && "drift".equals(System.getProperty("olympus.test.schematicHands"));
    private static final ProtectedArea EXCLUSION = new ProtectedArea("minecraft:overworld", 4, -60, 4, 9, -60, 8);
    private List<ProtectedArea> originalAreas, restrictedAreas;
    private static final boolean EAVE = PHASE == 93 && "eave".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean COTTAGE = EAVE || PHASE == 93 && "cottage".equals(System.getProperty("olympus.test.schematicHands"));
    private boolean secondFall;
    // The larger furnished export bills 117 oak logs plus 39 stripped oak
    // wood. A 16-tree grove cannot even cover those two lines.
    private static final boolean ESTATE_GROVE = "estate".equals(System.getProperty("olympus.test.studioJoinery"));
    private static final boolean JOINERY = !STUDIO.isEmpty() && (ESTATE_GROVE || Boolean.getBoolean("olympus.test.studioJoinery"));
    private static final boolean TIMBER = JOINERY || (!STUDIO.isEmpty() && Boolean.getBoolean("olympus.test.studioTimber"));
    private static final List<String> PARTS = List.of("oak_door", "oak_fence", "spruce_stairs", "spruce_slab", "spruce_trapdoor");
    private static boolean withheld(String id) { return (TIMBER && WITHHELD.contains(id)) || (JOINERY && PARTS.contains(id)); }
    private static final List<String> WITHHELD = List.of("oak_log", "oak_wood", "stripped_oak_wood", "oak_planks");
    private static final int TREES = ESTATE_GROVE ? 48 : 16;
    private static final int SPRUCES = ESTATE_GROVE ? 18 : 12;
    private static BlockPos grove(int i) {
        int across = ESTATE_GROVE ? 8 : 4;
        return ORIGIN.offset(-6 + i % across * 5, 0, -12 - i / across * 5);
    }
    private static BlockPos spruce(int i) { return ORIGIN.offset(-11 - i % 3 * 5, 0, -12 - i / 3 * 5); }
    private static final int CREW_SIZE = Math.clamp(Integer.getInteger("olympus.test.schematicCrew", 3), 1, 5);
    private static final boolean PATCH = PHASE == 93 && "patch".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean HANDS = PATCH || Boolean.getBoolean("olympus.test.schematicHands");
    private static final boolean SITE = "start".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean NEAR = PHASE == 93 && "near".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean UNDER_BANK = PHASE == 93 && "underBank".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean EXIT_SOIL = PHASE == 93 && "exitSoil".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean COVERED = PHASE == 93 && "coveredFloor".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean TERRACE = PHASE == 93 && "terrace".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean LAWN = PHASE == 93 && "lawn".equals(System.getProperty("olympus.test.schematicHands"));
    private boolean lawnWork, lawnLink;
    private static final boolean PACK = PHASE == 93 && "pack".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean SHARED = PHASE == 93 && "shared".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean WALL = PHASE == 93 && "wall".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean TREED = PHASE == 93 && "trees".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean RIM = PHASE == 93 && "rim".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean LANDING = PHASE == 93 && "landing".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean TOOLS = "tools".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean RECOVERY = PHASE == 93 && "recovery".equals(System.getProperty("olympus.test.schematicHands"));
    private int recovery, savedCells, existing;
    private static final boolean PARALLEL = RECOVERY || PHASE == 93 && "parallel".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean BANKS = "banks".equals(System.getProperty("olympus.test.schematicHands"));
    private static final boolean SUPPLY = BANKS || "supply".equals(System.getProperty("olympus.test.schematicHands"));
    private static final int BUDGET = Integer.getInteger("olympus.test.schematicTicks", 0);
    private static final BlockPos ORIGIN = new BlockPos(0, -60, 0);
    private static final BlockPos ROOF_STEP = ORIGIN.offset(5, 5, 3);
    private static final BlockPos WELL = ORIGIN.offset(7, 0, 2);
    private static final List<Agent> ALL = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"),
            new Agent("Athena", "Athena"), new Agent("Ares", "Ares"), new Agent("Apollo", "Apollo"), new Agent("Iris", "Iris"));
    private static final List<String> SCAFFOLD = List.of("dirt");

    private static final boolean ROSTER = PHASE == 93 && "roster".equals(System.getProperty("olympus.test.schematicHands"));
    private final List<Agent> crew = ROSTER ? java.util.stream.IntStream.range(0, 25)
            .mapToObj(i -> new Agent(Roster.SLOTS.get(i), "bot" + (i + 1))).toList()
            : PARALLEL ? ALL : ALL.subList(0, CREW_SIZE);
    private final QuartzProbe quartz = PHASE == 93 && QuartzProbe.enabled() ? new QuartzProbe() : null;
    private final Map<String, Integer> supplied = new HashMap<>();
    private final Map<BlockPos, Boolean> paidSoil = new HashMap<>();
    private int dirtUses;
    private int joined, ticks, started;
    private int previewTicks;
    private int peakScouts;
    private boolean concurrentSupply;
    private BlockPos obstruction, hole;
    private AgentManager manager;
    private BlueprintLibrary library;
    private Spec spec;
    private SchematicPlan plan;
    private SchematicBuild build;
    private boolean launched;
    private boolean joinedBuild;
    private int lastVerified = -1, lastChange;

    /** Scenario tick limit for ServerScenario. */
    public static int limit() { return PHASE == 95 ? 400_000 : 160_000; }

    record Spec(String name, int w, int h, int l, Map<BlockPos, String> blocks) {}

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var world = server.overworld();
        var list = server.getPlayerList();
        if (joined < crew.size()) {
            if (list.getPlayerCount() != joined) return false;
            world.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            var pos = PACK ? ORIGIN.offset(5, 0, 2) : ORIGIN.offset(PARALLEL && joined == 3 ? 124 : 1 + 2 * joined, 0, -4);
            world.setRespawnData(LevelData.RespawnData.of(world.dimension(), pos, 0, 0));
            command.accept("spawn " + crew.get(joined++).alias());
            return false;
        }
        if (list.getPlayerCount() != crew.size() || ticks == 0 && list.getPlayers().stream().anyMatch(p -> !p.onGround()))
            return false;
        if (SHARED) return sharedEscape(world, list);
        if (PHASE == 93 && "astraBridge".equals(System.getProperty("olympus.test.schematicHands")))
            return drawingBridge(world, list, command);
        if (PHASE == 93 && "pillar".equals(System.getProperty("olympus.test.schematicHands"))) {
            ticks++;
            return pillar((carpet.patches.EntityPlayerMPFake) list.getPlayer(crew.getFirst().id()));
        }
        if (ROSTER) {
            for (var member : crew) {
                var player = list.getPlayer(member.id());
                check(player != null && Survival.allowed(member, player)
                        && player.getInventory().isEmpty(), "Wrong profile or starting kit for " + member.alias());
            }
            LOG.info("ROSTER_OK players={} empty=true first={} last={}", list.getPlayerCount(),
                    crew.getFirst().profileName(), crew.getLast().profileName());
            return true;
        }
        if (++ticks == 1) return setup(server, world, command);
        if (PARALLEL) return parallel(server);
        if (plan == null) {
            check(ticks < 1200, "No schematic preview: " + manager.projectStatus());
            if (!manager.projectStatus().contains("preview ready")) return false;
            if (SITE) {
                check(manager.schematicBuild() == null && crew.stream().noneMatch(a -> StockProbe.tasks().busy(a)),
                        "A preview assigned real work before approval");
                if (++previewTicks < 40) return false;
            }
            plan = library.schematic();
            check(plan != null, "Preview did not load a general schematic: " + manager.projectStatus());
            if (quartz == null) report();
            if (quartz != null) quartz.prepare(server, plan);
            else if (SITE) prepareSite(world, list);
            else if (SUPPLY) prepareSupplies(list);
            else kit(list);
            var center = ORIGIN.offset((plan.width() - 1) / 2, 0, (plan.length() - 1) / 2);
            if (SITE) {
                manager.stop(crew.getFirst());
                try {
                    manager.hallCrew(crew.getFirst().alias(), center);
                    throw new AssertionError("Started an assignment with no eligible builders");
                } catch (IllegalStateException expected) {
                    check(manager.schematicBuild() == null && manager.projectStatus().contains("preview ready"),
                            "An unavailable crew consumed the preview");
                }
            }
            check(!HANDS || crew.size() >= 2, "Use at least two residents to test joining");
            var assigned = HANDS ? crew.subList(0, crew.size()-1) : crew;
            if (PERMIT) {
                originalAreas = Protection.areas();
                restrictedAreas = new java.util.ArrayList<>(originalAreas);
                restrictedAreas.add(EXCLUSION);
                try {
                    Protection.configure(restrictedAreas);
                    manager.launchSchematic(new CrewOrder<>(assigned,Map.of(),java.util.Set.of()), center, true);
                    throw new AssertionError("Approved a site with a protected interior");
                } catch (IllegalStateException expected) {
                    check(expected.getMessage().contains("protected area") && manager.schematicBuild() == null
                            && crew.stream().noneMatch(a -> StockProbe.tasks().busy(a))
                            && !StockProbe.tasks().claims().inYard(center), "Rejected order consumed workers or land");
                } finally {
                    Protection.configure(originalAreas);
                }
            }
            String names = String.join("+", assigned.stream().map(Agent::alias).toList());
            // Keep the solo and volunteer microbenchmarks at their original crew sizes.
            LOG.info("SCHEMATIC_START {}", assigned.size() < CrewOrder.MIN
                    ? manager.launchSchematic(new CrewOrder<>(assigned,Map.of(),java.util.Set.of()),center,true)
                    : manager.hallCrew(names, center));
            build = manager.schematicBuild();
            check(build != null && build.origin.equals(ORIGIN), "Unexpected schematic origin");
            if (UNDER_BANK) {
                previousSteps(world);
                var outside = ORIGIN.offset(11, 6, -3);
                check(build.arrival(outside).equals(build.rally().above()) && build.atSiteFloor(ORIGIN.offset(11, 5, 2))
                        && !build.atSiteFloor(outside) && !build.atSiteFloor(ORIGIN.offset(3, 1, 4))
                        && !build.atSiteFloor(ORIGIN.offset(0, 5, 4)) && build.atSiteFloor(build.rally().above()),
                        "A returning worker should stop on the graded floor, never on an imaginary apron or below ground");
                var stores = ORIGIN.offset(4, 1, 14);
                check(!build.needsApproach(stores, 0) && build.needsApproach(stores, 6)
                        && !build.needsApproach(build.rally().above(), 6),
                        "A worker missing roof jobs at the low stores should regroup on the house floor");
                check(build.rally().equals(center.above(5)) && build.rally().equals(StockProbe.tasks().claims().meetingPoint()),
                        "Builders and haulers must meet on the floor, not at the schematic bottom");
            }
            if (PERMIT) Protection.configure(restrictedAreas);
            if (EAVE || EXIT_SOIL) previousSteps(world);
            if (WINDOW || COVERED) windowReceipts();
            if (WINDOW_REST) {
                var resting = list.getPlayer(crew.getFirst().id());
                resting.setHealth(4);
                resting.getFoodData().setFoodLevel(10);
            }
            if (SITE) check(build.snapshot().workers().size() == crew.size() - 1
                    && !build.snapshot().workers().contains(crew.getFirst().alias()), "Bad partial crew");
            if (HANDS) {
                check(!build.snapshot().workers().contains(crew.getLast().alias()), "Idle helper already assigned");
                command.accept("mode " + crew.getLast().alias() + " civilization");
            }
            if (!STUDIO.isEmpty() && BOOT.isEmpty() && plan.bill.containsKey("dirt")) {
                for (var t : plan.targets) if ("dirt".equals(t.item())) {
                    var pos = ORIGIN.offset(t.x(), t.y(), t.z());
                    check(world.getBlockState(pos).isAir(), "Expected an empty soil target at " + pos);
                    paidSoil.put(pos.immutable(), false);
                }
                check(paidSoil.size() == plan.bill.get("dirt"), "Expected one dirt per soil target");
            }
            started = server.getTickCount();
            launched = true;
            return false;
        }
        if (PHASE == 95 && ticks % 10 == 0) refill(list);
        if (RIM) check(build.ticks() < 2400, "Worker could not enter or finish the two-high rim");
        if (HANDS && !joinedBuild) joinedBuild = build.snapshot().workers().contains(crew.getLast().alias());
        if (PATCH && joinedBuild && !resumed) checkReturnToWork(world, list);
        if (UNDER_BANK) check(build.ticks() < 3200, "No progress out of bank " + manager.projectStatus());
        if (EXIT_SOIL) observeExit(world, list.getPlayer(crew.getFirst().id()));
        if (COVERED) {
            check(build.ticks() < 2400, "Covered floor stalled " + build.snapshot().materials());
            if (!supplied.containsKey("lantern") && build.verified() == 28) {
                check(build.due().equals(Map.of("lantern", 1)), "The trim must wait for both funded placements");
                // Simulate loss of an earlier receipt just before the last click.
                world.setBlockAndUpdate(ORIGIN.offset(0, 2, 2), Blocks.AIR.defaultBlockState());
                give(list.getPlayer(crew.getFirst().id()), "lantern", 1);
            }
        }
        if (LAWN) {
            if (world.getBlockState(ORIGIN).is(Blocks.DIRT)) {
                if (world.getBlockState(ORIGIN.offset(0, 1, 2)).is(Blocks.COBBLESTONE)) lawnWork = true;
                if (build.temporary().stream().anyMatch(a -> a.size() == 4 && a.get(3) == 2)) lawnLink = true;
                if (lawnWork && lawnLink && ticks % 20 == 0)
                    world.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 256, server);
            }
            check(build.ticks() < 4000, "Lawn stalled. Work " + lawnWork + " link " + lawnLink + " " + build.snapshot().materials());
        }
        if (PACK) {
            var p = list.getPlayer(crew.getFirst().id());
            check(p.getBlockX() >= 0 && p.getBlockX() < spec.w() && p.getBlockZ() >= 0 && p.getBlockZ() < spec.l(),
                    "Left the site to craft from carried supplies at " + p.blockPosition());
            check(build.scouting().isEmpty(), "Started a supply trip with the ingredients in hand");
        }
        if (NEAR) {
            int x = list.getPlayer(crew.getFirst().id()).getBlockX();
            if (x >= 14) {
                crossed = true;
                check(build.verified() >= 20, "Left the near pad after only " + build.verified() + " placements");
            } else check(!crossed, "Crossed back for a missed block");
        }
        if (!paidSoil.isEmpty()) observeSoil(world, list);
        String status = build.status();
        if (quartz != null && quartz.observe(server, build)) return true;
        if (ticks % 200 == 0 || status.contains("stopped"))
            LOG.info("SCHEMATIC_PROGRESS tick={} status={} clicks={} workers={}", ticks, status, build.clicks(),
                    list.getPlayers().stream().map(p -> p.getScoreboardName() + " " + p.blockPosition().toShortString()
                            + " " + StockProbe.tasks().state(crew.stream().filter(a -> a.id().equals(p.getUUID()))
                            .findFirst().orElseThrow())).toList());
        if (build.verified() != lastVerified) { lastVerified = build.verified(); lastChange = ticks; }
        if (ticks - lastChange > 8000) {
            dump(world, list);
            if (PHASE == 95) throughput(world, "stalled");
            throw new AssertionError("No verified placement for 8000 ticks: " + status);
        }
        if (PERMIT && Protection.areas().contains(EXCLUSION)) {
            for (int x = 4; x <= 9; x++) for (int z = 4; z <= 8; z++)
                check(world.getBlockState(ORIGIN.offset(x,0,z)).is(Blocks.SNOW), "Cut or placed in a protected cell");
            for (var a : crew) check(!StockProbe.tasks().state(a).contains("unsafe or reserved cut"),
                    "Dispatched a forbidden cut");
            if (build.ticks() >= 300) {
                check(build.verified() > 0 && build.verified() <= 150, "Permitted work stalled");
                LOG.info("SITE_PERMISSION refused=true protected=30 progress={}", build.verified());
                Protection.configure(originalAreas);
            }
        }
        if (DRIFT && build.ticks() > 2000) throw new AssertionError("Drift stalled " + status);
        if (SNOW && build.ticks() > 500 && build.verified() == 0)
            throw new AssertionError("No clicks on snow after 500 ticks");
        if (WINTER) {
            if (!secondFall && build.ticks() > 50) {
                secondFall = true;
                world.setBlockAndUpdate(ORIGIN.offset(3,1,1), Blocks.SNOW.defaultBlockState());
            }
            check(build.ticks() <= 3600, "Winter workshop stalled " + status);
        }
        check(!status.contains("stopped"), "Schematic build stopped: " + status);
        if (SITE) return startedOnSite(world, list);
        if (SUPPLY) {
            var out = build.scouting();
            peakScouts = Math.max(peakScouts, out.size());
            check(out.size() <= Math.max(1, crew.size() / 2) && out.stream().distinct().count() == out.size(),
                    "Duplicate material trip or too few builders left at the site " + out);
            if (build.ticks() >= (BUDGET > 0 ? BUDGET : 6000)) return supplyProgress(list);
        }
        if (PHASE == 96 && BOOT.equals("save") && build.verified() * 5 >= build.total() * 2) {
            // Simulate interrupted scouting only in this disposable save, without planting a sighting.
            var forage = StockProbe.tasks().claims().vision.forage;
            for (int i = 0; i < 5; i++) forage.departed("mangrove_log", i % 4);
            LOG.info("SCHEMATIC_SAVE verified={} total={} clicks={} ticks={}", build.verified(), build.total(),
                    build.clicks(), build.ticks());
            return true;
        }
        if (PHASE == 95 && BUDGET > 0 && build.ticks() >= BUDGET) {
            throughput(world, "budget");
            return true;
        }
        if (!status.contains("built")) return false;
        if (WINDOW_REST) {
            check(list.getPlayer(crew.getFirst().id()).getHealth() <= 4 && StockProbe.tasks().busy(crew.getFirst()),
                    "Expected a teammate still recovering at sign-off");
            check(!StockProbe.tasks().claims().inYard(ORIGIN), "Cleanup held the yard during recovery");
        }
        if (HANDS) {
            var volunteer = list.getPlayer(crew.getLast().id());
            int paid = plan.bill.keySet().stream().mapToInt(id -> volunteer.getStats().getValue(Stats.ITEM_USED, item(id))).sum();
            check(joinedBuild && paid > 0, "Spare resident never joined and paid for work");
            LOG.info("SCHEMATIC_VOLUNTEER agent={} uses={} assigned={}", crew.getLast().alias(), paid, crew.size()-1);
        }
        if (PATCH) check(resumed, "No paid placement after repairing the blast and taking cover");
        verify(world, list);
        if (PHASE == 95) throughput(world, "built");
        return true;
    }

    private Skill interrupted;
    private boolean claimed, resumed, crossed;
    private java.util.UUID checkpoint;
    private int usesBefore;
    private void checkReturnToWork(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        var agent = crew.getLast();
        var p = (carpet.patches.EntityPlayerMPFake) list.getPlayer(agent.id());
        var tasks = StockProbe.tasks();
        var hole = ORIGIN.offset(4, -1, -4);
        int uses = plan.bill.keySet().stream().mapToInt(id -> p.getStats().getValue(Stats.ITEM_USED, item(id))).sum();
        if (interrupted == null) {
            if (uses == 0) return;
            interrupted = tasks.job(agent);
            check(interrupted != null, "Expected a working volunteer");
            // Isolate dispatch from explosion physics (exercised separately in CraterProbe).
            Craters.lost(world, hole, world.getBlockState(hole), net.minecraft.world.phys.Vec3.atCenterOf(hole));
            check(Craters.recorded(world, hole), "Did not remember the fixture blast");
            world.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
            return;
        }
        check(tasks.job(agent) == interrupted, "Lost the original assignment");
        if (Craters.recorded(world, hole)) {
            claimed |= Craters.view(world).stream().anyMatch(c -> agent.id().equals(c.worker));
            return;
        }
        if (checkpoint == null) {
            check(claimed && world.getBlockState(hole).is(Blocks.DIRT), "Missing volunteer soil repair");
            if (!interrupted.detail().startsWith("building ")) return;
            usesBefore = uses;
            // Exercise the same checkpoint a hostile triggers without random mob movement.
            checkpoint = tasks.yieldForRetreat(agent, p);
            check(checkpoint != null, "Construction refused to take cover");
            return;
        }
        check(tasks.current(agent, checkpoint), "Retreat replaced the assignment");
        resumed = uses > usesBefore && tasks.assigned(agent, interrupted);
        if (resumed) LOG.info("SCHEMATIC_RETURN agent={} repaired=true usesBefore={} usesAfter={}", agent.alias(), usesBefore, uses);
    }

    private SchematicBuild first, second;
    private boolean progressed;
    // The survey leaves a natural shelf, clears an uphill lip (including
    // exterior air at Y=0), then steps the new floor down to the low side.
    private static Spec terrace(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int z = 0; z < 3; z++) {
            world.setBlockAndUpdate(ORIGIN.south(z), Blocks.DIRT.defaultBlockState());
            world.setBlockAndUpdate(ORIGIN.offset(0, 1, z), Blocks.DIRT.defaultBlockState());
            world.setBlockAndUpdate(ORIGIN.offset(1, 0, z), Blocks.STONE.defaultBlockState());
            put(blocks, 1, 0, z, "structure_void");
            put(blocks, 1, 1, z, "oak_planks");
            put(blocks, 2, 0, z, "cobblestone");
            put(blocks, 2, 1, z, "oak_planks");
            put(blocks, 3, 0, z, "cobblestone");
        }
        return new Spec("Studio-Site-Terrace", 4, 2, 3, blocks);
    }

    private static Spec lawn(ServerLevel world) {
        world.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, world.getServer());
        for (int x = -9; x <= 9; x++) for (int z = -9; z <= 9; z++)
            world.setBlockAndUpdate(ORIGIN.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        world.setBlockAndUpdate(ORIGIN.east(3), Blocks.GRASS_BLOCK.defaultBlockState());
        var blocks = new LinkedHashMap<BlockPos, String>();
        put(blocks, 0, 0, 0, "grass_block");
        put(blocks, 0, 0, 2, "cobblestone");
        put(blocks, 0, 1, 2, "cobblestone");
        return new Spec("lawn", 1, 2, 3, blocks);
    }

    private static final BlockPos SHAFT = ORIGIN.offset(4, 0, 4);
    private HoleExit soilExit;
    private int opened;
    private boolean surveyed;

    /** Same grade as underBank. The only way to the glass is up through three recorded targets.
     * The two empty cells below them are untouched subsoil, so a step there becomes ground. */
    private Spec exitSoil(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 11; x++) for (int z = 0; z < 9; z++) for (int y = 0; y < 5; y++) {
            var pos = ORIGIN.offset(x, y, z);
            boolean shaft = pos.atY(SHAFT.getY()).equals(SHAFT);
            if (!shaft || y >= 2) world.setBlockAndUpdate(pos, (shaft ? Blocks.DIRT : Blocks.COBBLESTONE).defaultBlockState());
            put(blocks, x, y, z, shaft && y >= 2 ? "dirt" : "structure_void");
        }
        put(blocks, 9, 5, 4, "glass");
        SiteStage.put(SiteStage.player(world.getServer(), crew.getFirst()), SHAFT);
        return new Spec("Studio-Site-UnderBank", 11, 6, 9, blocks);
    }

    private void observeExit(ServerLevel world, net.minecraft.server.level.ServerPlayer p) {
        var dirt = item("dirt");
        int mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT);
        int due = build.due().getOrDefault("dirt", 0);
        if (!surveyed && build.prefilled() == 3) {
            check(build.verified() == 3 && due == 0 && mined == 0 && build.clicks() == 0, "Invalid initial bank receipts");
            surveyed = true;
        }
        check(build.ticks() < 3200, "Soil escape stalled at " + p.blockPosition() + " opened=" + opened
                + " due=" + due + " mined=" + mined + " uses=" + p.getStats().getValue(Stats.ITEM_USED, dirt)
                + " temporary=" + build.temporary() + " " + build.status());
        var worker = StockProbe.tasks().job(crew.getFirst());
        if (worker == null) return;
        try {
            var field = worker.getClass().getDeclaredField("climb");
            field.setAccessible(true);
            var exit = (HoleExit) field.get(worker);
            if (exit == null) return;
            // An initial refusal to cut verified work may precede the first productive escape.
            check(soilExit == null || exit == soilExit, "Repeated escape after opening the bank");
            if (exit.cuts() == opened) return;
            var pos = SHAFT.above(2 + opened);
            check(surveyed && SHAFT.equals(exit.start()) && exit.cuts() == opened + 1 && opened < 3
                    && world.getBlockState(pos).isAir() && mined == exit.cuts() && due == mined
                    && build.prefilled() == 3 - due && build.verified() == 3 - due, "Missing reopened receipt at " + pos);
            soilExit = exit;
            opened++;
            LOG.info("EXIT_SOIL cut={} at={} due={} verified={} ticks={}", opened, pos, due, build.verified(), build.ticks());
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    /** Deliberately larger than SitePocket.ROOM. Both players start above
     * the bottom of the survey but under two layers of natural dirt. */
    private Spec underBank(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 20; x++) for (int z = 0; z < 10; z++) {
            for (int y = 0; y < 5; y++) {
                boolean chamber = x > 0 && x < 10 && z > 0 && z < 9 && (y == 1 || y == 2);
                var pos = new BlockPos(x, y, z);
                boolean well = x == 11 && (z == 2 || z == 5 || z == 7) && y >= 1;
                if (!chamber && (!well || z == 5 && y >= 3))
                    world.setBlockAndUpdate(ORIGIN.offset(pos), Blocks.DIRT.defaultBlockState());
                put(blocks, x, y, z, well ? "dirt" : "structure_void");
            }
            if (x >= 14 && z >= 2 && z <= 7) put(blocks, x, 5, z, "oak_planks");
        }
        // A hillside can have an intact turf block and short grass at the
        // bottom of its open column. The tuft has an outline but no collision.
        world.setBlockAndUpdate(ORIGIN.offset(11, 0, 2), Blocks.GRASS_BLOCK.defaultBlockState());
        world.setBlockAndUpdate(ORIGIN.offset(11, 1, 2), Blocks.SHORT_GRASS.defaultBlockState());
        for (int i = 0; i < crew.size(); i++) {
            var pos = ORIGIN.offset(3 + i, 1, 4);
            world.getServer().getPlayerList().getPlayer(crew.get(i).id()).setPos(pos.getX()+0.5, pos.getY(), pos.getZ()+0.5);
        }
        return new Spec("Studio-Site-UnderBank", 20, 6, 10, blocks);
    }

    private static Spec pack() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 3; x <= 7; x++) for (int z = 0; z <= 4; z++) {
            int dx = Math.abs(x - 5), dz = Math.abs(z - 2);
            if (Math.max(dx, dz) == 2) put(blocks, x, 0, z, "polished_diorite");
            else if (dx == 1 && dz == 1) put(blocks, x, 0, z, "oak_planks");
        }
        return new Spec("pack", 11, 2, 11, blocks);
    }

    private static Spec wall() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 11; y++) for (int x = 0; x < 3; x++) put(blocks, x, y, 0, "cobblestone");
        return new Spec("wall", 3, 11, 1, blocks);
    }

    /** Of the acacias, the last log of each limb. Both hang outside the plan. */
    private static final List<BlockPos> LIMBS = List.of(ORIGIN.offset(4, 6, 9), ORIGIN.offset(4, 7, 10));
    private static final List<BlockPos> STANDING = new java.util.ArrayList<>();

    /** A floor and clear air over it, where an acacia stands whose limb leans over the edge of the plan. */
    private static Spec glade(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) put(blocks, x, 0, z, "stone_bricks");
        var acacia = Blocks.ACACIA_LOG.defaultBlockState();
        var leaf = Blocks.ACACIA_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int y = 0; y < 4; y++) world.setBlockAndUpdate(ORIGIN.offset(4, y, 6), acacia);
        for (var log : List.of(ORIGIN.offset(5, 3, 6), ORIGIN.offset(6, 4, 6), ORIGIN.offset(4, 4, 7), ORIGIN.offset(4, 5, 8)))
            world.setBlockAndUpdate(log, acacia);
        for (var log : LIMBS) world.setBlockAndUpdate(log, acacia);
        // Another tree against that limb and a beam with boards on it. Neither is in the way.
        for (int y = 0; y < 8; y++) STANDING.add(ORIGIN.offset(5, y, 11));
        for (var log : STANDING) world.setBlockAndUpdate(log, acacia);
        var beam = ORIGIN.offset(3, 5, 9);
        world.setBlockAndUpdate(beam, acacia.setValue(BlockStateProperties.AXIS, net.minecraft.core.Direction.Axis.X));
        world.setBlockAndUpdate(beam.west(), Blocks.OAK_PLANKS.defaultBlockState());
        STANDING.add(beam);
        for (var top : List.of(ORIGIN.offset(6, 5, 6), ORIGIN.offset(4, 8, 10), ORIGIN.offset(5, 8, 11)))
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                if (world.getBlockState(top.offset(x, 0, z)).isAir()) world.setBlockAndUpdate(top.offset(x, 0, z), leaf);
        return new Spec("glade", 9, 9, 9, blocks);
    }

    // Only the disposable world receives the existing shell, weather and raw inputs.
    /** Both end strips of a small ridge still need to be reached over snowy eaves. */
    /** Disposable setup only. A previous worker left a single tracked dirt step
     * on the far eave, out of reach from the ground. */
    @SuppressWarnings("unchecked")
    private void previousSteps(ServerLevel world) {
        try {
            // Seed only the receipts normally read by the constructor on resume.
            // The real survey must recheck each cell and remove the tracked step.
            var receipt = SchematicBuild.class.getDeclaredField("attempted");
            receipt.setAccessible(true);
            if (EXIT_SOIL) {
                var attempted = (java.util.BitSet) receipt.get(build);
                for (int i = 0; i < plan.targets.size(); i++) if (plan.targets.get(i).item().equals("dirt")) attempted.set(i);
                return;
            }
            ((java.util.BitSet) receipt.get(build)).set(0, plan.targets.size());
            var field = SchematicBuild.class.getDeclaredField("outstanding");
            field.setAccessible(true);
            var scaffold = (java.util.Set<BlockPos>) field.get(build);
            if (UNDER_BANK) {
                for (int y = 1; y <= 2; y++) {
                    var support = ORIGIN.offset(11, y, 7);
                    world.setBlockAndUpdate(support, Blocks.COBBLESTONE.defaultBlockState());
                    scaffold.add(support);
                }
            } else {
                world.setBlockAndUpdate(ROOF_STEP, Blocks.DIRT.defaultBlockState());
                scaffold.add(ROOF_STEP);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Spec cottage(ServerLevel world) {
        var layers = List.of(
                "LSSSSSL L.....L L.....L PPPPPPP .S...S. ..SSS..",
                ".SSSSS. .LS.SL. .LS.SL. PLSPSLP .SS.SS. ..SSS..",
                ".SPPPS. .SP..S. .S...S. PS...SP .S...S. ..SSS..",
                ".SPPPS. .S..PS. ....... PS...SP .S...S. ..SSS..",
                ".SPPPS. .SC.PS. .S...S. PS...SP .S...S. ..SSS..",
                ".SSSSS. .LSSSL. .LS.SL. PLSSSLP .SSSSS. ..SSS..",
                "....... ....... ....... P.....P .S...S. ..SSS..");
        var b = new LinkedHashMap<BlockPos, String>();
        for (int z = -6; z < 13; z++) for (int x = -6; x < 13; x++) {
            int top = -1;
            if (x >= 0 && x < 7 && z >= 0 && z < 7) for (int y = 0; y < 6; y++) {
                var block = switch (layers.get(z).charAt(y * 8 + x)) {
                    case 'S' -> Blocks.SANDSTONE;
                    case 'L' -> Blocks.SPRUCE_LOG;
                    case 'P' -> Blocks.SPRUCE_PLANKS;
                    case 'C' -> Blocks.CRAFTING_TABLE;
                    default -> null;
                };
                if (block == null) continue;
                put(b, x, y, z, SchematicPlan.path(block));
                if (!EAVE && y == 5 && (z < 2 || z > 4)) continue;
                world.setBlockAndUpdate(ORIGIN.offset(x, y, z), block.defaultBlockState());
                top = y;
            }
            world.setBlockAndUpdate(ORIGIN.offset(x, top + 1, z), Blocks.SNOW.defaultBlockState());
        }
        return new Spec("Snowy-Ridge", 7, 6, 7, b);
    }

    /** A paid deck over an empty masonry target. The only opening is through a recorded plank. */
    private Spec coveredFloor(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
            boolean gap = x == 1 && y == 1 && z == 1;
            put(blocks, x, y, z, gap ? "mossy_cobblestone" : "spruce_planks");
            if (!gap) world.setBlockAndUpdate(ORIGIN.offset(x, y, z), Blocks.SPRUCE_PLANKS.defaultBlockState());
        }
        put(blocks, 1, 3, 2, "cobbled_deepslate_stairs[facing=south,half=bottom]");
        put(blocks, 2, 3, 0, "lantern");
        var start = ORIGIN.offset(1, 3, 0);
        world.getServer().getPlayerList().getPlayer(crew.getFirst().id()).setPos(start.getX()+0.5, start.getY(), start.getZ()+0.5);
        return new Spec("Studio-Site-CoveredFloor", 3, 4, 3, blocks);
    }

    /** Disposable resume with both ends and all sides of a missing upright beam sealed. */
    private static Spec window(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x=0; x<5; x++) for (int z=0; z<5; z++) {
            put(blocks,x,0,z,"spruce_planks");
            world.setBlockAndUpdate(ORIGIN.offset(x,0,z), Blocks.SPRUCE_PLANKS.defaultBlockState());
        }
        for (int y=1; y<=3; y++) {
            put(blocks,2,y,2,"glass");
            world.setBlockAndUpdate(ORIGIN.offset(2,y,2), Blocks.GLASS.defaultBlockState());
        }
        put(blocks,2,4,2,"spruce_log[axis=y]");
        for (var side : net.minecraft.core.Direction.values()) {
            if (side == net.minecraft.core.Direction.DOWN) continue;
            var pos = new BlockPos(2,4,2).relative(side);
            put(blocks,pos.getX(),pos.getY(),pos.getZ(),"spruce_planks");
            world.setBlockAndUpdate(ORIGIN.offset(pos), Blocks.SPRUCE_PLANKS.defaultBlockState());
        }
        return new Spec("Studio-Sealed-Window",5,6,5,blocks);
    }

    private void windowReceipts() {
        try {
            // The archive restores the same attempted bit for every previously paid target.
            var receipt = SchematicBuild.class.getDeclaredField("attempted");
            receipt.setAccessible(true);
            var attempted = (java.util.BitSet) receipt.get(build);
            for (int t=0; t<plan.targets.size(); t++) {
                String id = plan.targets.get(t).item();
                if (id.equals("glass") || id.equals("spruce_planks")) attempted.set(t);
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static Spec winter(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = -12; x <= 16; x++) for (int z = -12; z <= 16; z++)
            world.setBlockAndUpdate(ORIGIN.offset(x, 0, z), Blocks.SNOW.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS, 2));
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
            for (int y : new int[]{0, 3}) {
                put(blocks, x, y, z, "spruce_planks");
                world.setBlockAndUpdate(ORIGIN.offset(x,y,z), Blocks.SPRUCE_PLANKS.defaultBlockState());
            }
            world.setBlockAndUpdate(ORIGIN.offset(x,4,z), Blocks.SNOW.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS, 1 + x));
        }
        world.setBlockAndUpdate(ORIGIN.offset(1,1,1), Blocks.SNOW.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS, 3));
        for (int x : new int[]{0,4}) {
            put(blocks,x,1,0,"stone_bricks");
            put(blocks,x,2,0,"glass");
        }
        return new Spec("Studio-Winter-Workshop", 5, 5, 5, blocks);
    }

    private static Spec drift(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = -8; x < 23; x++) for (int z = -8; z < 20; z++)
            world.setBlockAndUpdate(ORIGIN.offset(x,0,z), Blocks.SNOW.defaultBlockState());
        for (int x = 4; x <= 9; x++) for (int z = 4; z <= 8; z++)
            world.setBlockAndUpdate(ORIGIN.offset(x,0,z), Blocks.SNOW.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS, 2));
        for (int x = 0; x < 15; x++) for (int z = 0; z < 12; z++) put(blocks,x,0,z,"spruce_planks");
        return new Spec("Studio-Drift", 15, 1, 12, blocks);
    }

    private static Spec snow(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) {
            world.setBlockAndUpdate(ORIGIN.offset(x, 0, z), Blocks.SNOW.defaultBlockState());
            put(blocks, x, 0, z, "sandstone");
        }
        for (int i = 1; i <= 2; i++) {
            put(blocks, i, 1, 2, "chest");
            put(blocks, 5, 1, 2+i, "chest");
            put(blocks, i, 1, 5, "chest[facing=north,type=single,waterlogged=false]");
        }
        return new Spec("Studio-Snow-Lodge", 7, 2, 7, blocks);
    }

    private static Spec yards(ServerLevel world) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int edge : new int[]{0, 24}) for (int x=0; x<4; x++) for (int z=0; z<5; z++)
            put(blocks, edge+x, 0, z, "cobblestone");
        world.setBlockAndUpdate(ORIGIN.east(4), Blocks.SHORT_GRASS.defaultBlockState());
        world.setBlockAndUpdate(ORIGIN.east(5), Blocks.GRASS_BLOCK.defaultBlockState());
        return new Spec("yards", 28, 2, 5, blocks);
    }

    /** A crew finishing the rim first must still be able to see and reach the inside floor. */
    private static Spec rim(ServerLevel world) {
        var blocks = new HashMap<BlockPos, String>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) {
            if (x > 0 && z > 0 && x < 8 && z < 8) put(blocks, x, 0, z, "oak_planks");
            else for (int y = 0; y < 2; y++) {
                put(blocks, x, y, z, "cobblestone");
                world.setBlockAndUpdate(ORIGIN.offset(x, y, z), Blocks.COBBLESTONE.defaultBlockState());
            }
        }
        return new Spec("rim", 9, 2, 9, blocks);
    }

    private static Spec landing() {
        var blocks = new LinkedHashMap<BlockPos,String>();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
            blocks.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            blocks.put(new BlockPos(x, 4, z), "minecraft:polished_diorite");
        }
        return new Spec("landing", 5, 5, 5, blocks);
    }

    private static Spec panels() {
        var blocks = new LinkedHashMap<BlockPos,String>();
        for (int x=0; x<6; x++) for (int z=0; z<6; z++) blocks.put(new BlockPos(x,0,z),"minecraft:oak_planks");
        return new Spec("Studio-Oakbrook",6,1,6,blocks);
    }

    private Skill climb;
    private BlockPos foot;
    private final java.util.Set<BlockPos> paid = new java.util.HashSet<>();
    private int phase, takeoffs;
    private boolean airborne;

    /** Two workers caught in one cell need to clear it together for a single paid click. */
    private final Skill[] escapes = new Skill[2];

    private boolean sharedEscape(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        check(crew.size() == 2 && ++ticks < 80, "Expected two builders to share a single lift");
        if (foot == null) {
            // In the forest hut a worker's feet overlapped the north cell by 0.02.
            // Checking only for other players caused repeated unsuccessful bench clicks.
            var builder = (carpet.patches.EntityPlayerMPFake) list.getPlayer(crew.getFirst().id());
            builder.setPos(2.53, ORIGIN.getY(), -1.72);
            var north = builder.blockPosition().north();
            check(builder.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(north)),
                    "Worker did not straddle the bench cell");
            var spot = SchematicSupply.bench(builder, StockProbe.tasks().claims(), null, null);
            check(spot != null && !builder.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(spot)),
                    "Bench must fit beside the worker");
            foot = ORIGIN;
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var wall = foot.relative(side);
                world.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                world.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            }
            for (int i = 0; i < crew.size(); i++) {
                var p = list.getPlayer(crew.get(i).id());
                p.setPos(foot.getX() + (i == 0 ? 0.32 : 0.68), foot.getY(), foot.getZ() + 0.5);
                give(p, "dirt", 1);
                escapes[i] = SchematicBuild.SchematicPillar.escape(StockProbe.tasks().claims(), paid, foot, "dirt");
            }
            return false;
        }
        int left = 0;
        for (int i = 0; i < crew.size(); i++) {
            var p = (carpet.patches.EntityPlayerMPFake) list.getPlayer(crew.get(i).id());
            if (escapes[i] != null) {
                if (ticks == 2) check(SchematicBuild.enclosedStep(p), "Builder is outside the pocket");
                var outcome = Solo.tick(escapes[i], p);
                check(outcome != Skill.Outcome.FAILED, "Shared lift failed: " + escapes[i].detail());
                if (outcome == Skill.Outcome.SUCCESS) {
                    escapes[i].stop(p);
                    escapes[i] = null;
                }
            }
            left += p.getInventory().countItem(item("dirt"));
        }
        if (escapes[0] != null || escapes[1] != null) return false;
        check(left == 1 && paid.equals(java.util.Set.of(foot)) && world.getBlockState(foot).is(Blocks.DIRT),
                "Shared lift was not paid exactly once");
        for (var member : crew) check(list.getPlayer(member.id()).blockPosition().equals(foot.above()),
                "Builder left behind in pocket");
        LOG.info("SHARED_LIFT workers=2 paid=1 ticks={}", ticks);
        return true;
    }

    /** A passable torch is not scaffold space. Short grass can be replaced with a real click. */
    private boolean pillar(carpet.patches.EntityPlayerMPFake p) {
        check(ticks < 120, "Builder kept jumping at " + foot);
        if (foot == null) {
            foot = p.blockPosition();
            give(p, "dirt", 3);
            p.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(item("shield")));
            p.level().setBlockAndUpdate(foot.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            p.level().setBlockAndUpdate(foot, Blocks.TORCH.defaultBlockState());
            check(p.level().getBlockState(foot).is(Blocks.TORCH), "No standing torch");
        }
        if (climb == null) climb = SchematicBuild.SchematicPillar.up(StockProbe.tasks().claims(), paid,
                foot, foot.above(2), java.util.List.of("dirt", "dirt"));
        if (!p.onGround() && !airborne) takeoffs++;
        airborne = !p.onGround();
        var result = Solo.tick(climb, p);
        if (result == Skill.Outcome.RUNNING) return false;
        climb.stop(p);
        if (phase == 0) {
            check(result == Skill.Outcome.FAILED && takeoffs == 0 && p.level().getBlockState(foot).is(Blocks.TORCH)
                    && paid.isEmpty(), "Jumped " + takeoffs + " times over the same torch: " + climb.detail());
            phase++;
            climb = null;
            p.level().setBlockAndUpdate(foot, Blocks.SHORT_GRASS.defaultBlockState());
            check(p.level().getBlockState(foot).is(Blocks.SHORT_GRASS), "No tuft underfoot");
            check(!SchematicBuild.enclosedStep(p), "Open yard mistaken for a trap");
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                p.level().setBlockAndUpdate(foot.above().relative(side), Blocks.STONE.defaultBlockState());
            check(SchematicBuild.enclosedStep(p), "No escape from a narrow open wall pocket");
            p.level().setBlockAndUpdate(foot.above(2), Blocks.STONE.defaultBlockState());
            check(!SchematicBuild.enclosedStep(p), "Jumping into a ceiling");
            p.level().setBlockAndUpdate(foot.above(2), Blocks.AIR.defaultBlockState());
            return false;
        }
        check(result == Skill.Outcome.SUCCESS && p.blockPosition().equals(foot.above(2)) && p.onGround()
                && takeoffs == 2 && paid.equals(java.util.Set.of(foot, foot.above()))
                && p.level().getBlockState(foot).is(Blocks.DIRT) && p.level().getBlockState(foot.above()).is(Blocks.DIRT)
                && p.getInventory().countItem(item("dirt")) == 1 && p.getOffhandItem().is(item("shield")),
                "Failed to climb through grass: " + climb.detail() + " takeoffs " + takeoffs + " paid " + paid);
        LOG.info("PILLAR_VERIFIED obstructed=0 takeoffs={} paid={} ticks={}", takeoffs, paid.size(), ticks);
        return true;
    }

    private boolean parallel(MinecraftServer server) {
        var players = server.getPlayerList();
        var claims = StockProbe.tasks().claims();
        check(ticks < 8000,"Parallel timeout " + manager.siteViews());
        if (second == null) {
            if (!manager.projectStatus().contains("preview ready")) return false;
            var center = ORIGIN.offset(2,0,2);
            if (first == null) {
                if (RECOVERY) {
                    for (var site : List.of(ORIGIN, ORIGIN.east(14))) {
                        for (var offset : List.of(BlockPos.ZERO, new BlockPos(2,0,2), new BlockPos(2,0,3),
                                new BlockPos(3,0,2), new BlockPos(3,0,3))) {
                            var cell = site.offset(offset);
                            server.overworld().setBlockAndUpdate(cell.below(), Blocks.GRASS_BLOCK.defaultBlockState());
                            server.overworld().setBlockAndUpdate(cell, Blocks.SHORT_GRASS.defaultBlockState());
                        }
                    }
                    // Supply scaffold so an unnecessary lookout really could be built over the grass.
                    for (var agent : crew) {
                        var player = players.getPlayer(agent.id());
                        give(player, "cobblestone", 8);
                        give(player, "stone_pickaxe", 1);
                    }
                }
                for (var agent : crew) give(players.getPlayer(agent.id()),"oak_planks",32);
                manager.hallCrew("Atlas+Hermes+Athena",center);
                first = manager.schematicBuild();
                manager.preview(spec.name()+".schem");
                return false;
            }
            check(manager.siteViews().size()==1 && first.active(),"Preview replaced unfinished work");
            try {
                manager.hallCrew("Ares+Apollo+Iris",center);
                throw new AssertionError("Overlapping sites accepted");
            } catch (IllegalStateException expected) {
                check(manager.siteViews().size()==1 && manager.siteViews().getFirst().workers().size()==3
                        && library.schematic()!=null,"Overlap changed the crew or preview");
            }
            // Take one priority worker and a busy walker. The remaining resident backfills the first site.
            var ares = crew.get(3);
            check(players.getPlayer(ares.id()).blockPosition().distSqr(center.east(14)) > 96 * 96,
                    "Expected a distant walker");
            StockProbe.tasks().start(ares,(carpet.patches.EntityPlayerMPFake) players.getPlayer(ares.id()),
                    java.util.UUID.randomUUID(),new Walk(ORIGIN.west(40),2),ignored -> {});
            manager.hallCrew("Atlas+Ares+Apollo",center.east(14));
            second = manager.schematicBuild();
            var rows = manager.siteViews();
            var selected = second.snapshot();
            check(rows.getFirst().withoutDuplicate(selected).preview() != null
                    && rows.getFirst().preview().schematic().drawing().cells().size() == 72
                    && rows.getFirst().preview().x().equals(rows.getFirst().x())
                    && rows.getLast().withoutDuplicate(selected).preview() == null,
                    "Both sites must retain their own model and coordinates when the same design is built twice");
            check(rows.size()==2 && rows.getFirst().workers().contains("Iris") && rows.getLast().workers().contains("Atlas")
                    && rows.stream().allMatch(row -> row.workers().size()==3 && row.width()==6 && row.depth()==6)
                    && rows.stream().flatMap(row->row.workers().stream()).distinct().count()==6,
                    "Invalid crew transfer " + rows);
            check(first.origin.equals(ORIGIN) && second.origin.equals(ORIGIN.east(14)), "Receipts changed the second site");
            return false;
        }
        if (first.active() && second.active() && first.verified()>0 && second.verified()>0) progressed=true;
        if (RECOVERY && recovery < 3) {
            if (recovery == 0 && first.verified() >= 2) {
                var worker = crew.get(1);
                StockProbe.tasks().cancel(worker, (carpet.patches.EntityPlayerMPFake)players.getPlayer(worker.id()));
                check(first.active() && first.snapshot().workers().size() == 2 && claims.inYard(first.origin),
                        "Individual worker loss stopped the commission");
                recovery++;
            } else if (recovery == 1 && first.snapshot().workers().size() == 3) {
                check(first.active(), "No backfill before project completion");
                savedCells = first.verified();
                existing = (int) spec.blocks().keySet().stream().filter(pos ->
                        server.overworld().getBlockState(first.origin.offset(pos)).is(Blocks.OAK_PLANKS)).count();
                check(existing >= savedCells, "Receipt credited unpaid work");
                try {
                    manager.construction("stop", first.origin.north(), first.fingerprint());
                    throw new AssertionError("Accepted stale site command");
                } catch (IllegalArgumentException expected) {
                    check(first.active() && second.active(), "Stale command affected work");
                }
                manager.construction("stop", first.origin, first.fingerprint());
                check(!first.active() && !claims.inYard(first.origin) && second.active()
                        && manager.siteViews().stream().anyMatch(row -> row.status().equals("stopped")
                            && row.completed() == savedCells && row.fingerprint().equals(first.fingerprint())), "Stop lost receipt");
                manager.construction("start", first.origin, first.fingerprint());
                recovery++;
            } else if (recovery == 2 && manager.schematicBuild() != second) {
                first = manager.schematicBuild();
                check(first.active() && first.origin.equals(ORIGIN), "Reopened wrong site");
                recovery++;
            }
            return false;
        }
        if (first.active() || second.active()) {
            check(claims.inYard(first.origin)==first.active() && claims.inYard(second.origin)==second.active(),
                    "Wrong yard released");
            return false;
        }
        check(progressed && first.built() && second.built(),"No parallel progress " + first.status()+" / "+second.status());
        check(manager.siteViews().isEmpty() && !claims.inYard(first.origin) && !claims.inYard(second.origin),"Stale sites");
        for (var site : List.of(first,second)) for (var cell:spec.blocks().keySet())
            check(server.overworld().getBlockState(site.origin.offset(cell)).is(Blocks.OAK_PLANKS),"Missing paid floor");
        check(players.getPlayer(crew.get(3).id()).blockPosition().distSqr(second.origin)<32 * 32,
                "Selected walker did not reach the site");
        int remaining=crew.stream().mapToInt(a->players.getPlayer(a.id()).getInventory().countItem(item("oak_planks"))).sum();
        check(remaining==32*crew.size()-72,"Unexpected inventory debit " + remaining);
        if (RECOVERY) {
            for (var agent : crew)
                check(players.getPlayer(agent.id()).getStats().getValue(Stats.ITEM_USED, item("cobblestone")) == 0,
                        "Built a scaffold for flat ground at " + agent.alias());
            check(first.prefilled() == existing && second.prefilled() == 0,
                    "Reopening did not revalidate paid cells " + first.prefilled() + "/" + existing);
            LOG.info("RECOVERY_VERIFIED backfill=1 preserved={} debited=72", savedCells);
        }
        LOG.info("PARALLEL_VERIFIED distinct=6 builds=2 debited=72 ticks={}",ticks);
        return true;
    }

    private boolean setup(MinecraftServer server, ServerLevel world, Consumer<String> command) {
        server.tickRateManager().setTickRate(PHASE == 95 ? 400.0f : 200.0f);
        if (TOOLS) {
            // Irrigate the empty plot from outside the footprint. Random ticks can otherwise
            // turn bare farmland back into dirt before the last worker has finished.
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                world.setBlockAndUpdate(WELL.relative(side), Blocks.STONE.defaultBlockState());
            world.setBlockAndUpdate(WELL, Blocks.WATER.defaultBlockState());
        }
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
        spec = EXIT_SOIL ? exitSoil(world) : COVERED ? coveredFloor(world) : RIM ? rim(world) : NEAR ? yards(world) : LANDING ? landing() : PARALLEL ? panels() : quartz != null ? QuartzProbe.spec() : switch (PHASE) {
            case 94 -> hut();
            case 95 -> hall();
            default -> WINDOW ? window(world) : COTTAGE ? cottage(world) : DRIFT ? drift(world) : WINTER ? winter(world) : SNOW ? snow(world) : UNDER_BANK ? underBank(world) : TERRACE ? terrace(world) : LAWN ? lawn(world) : PACK ? pack() : WALL ? wall() : TREED ? glade(world) : TOOLS ? toolGarden() : mixed(PHASE == 93);
        };
        var folder = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints");
        try {
            if (ASTRA) {
                var drawing = new Protocol.Drawing(6, 5, List.of("sandstone 0 0 0 5 3 4", "air 1 1 1 4 2 3",
                        "air 1 1 0 1 2 0", "glass 3 2 0 4 2 0", "sandstone 0 4 2 2 4 2"));
                var survey = new AstraHouse.Survey(new SiteMaterials(50, 48, 0, 2, 0, null), List.of(),
                        List.of("sandstone", "glass"), List.of("sandstone", "glass"), Map.of(), 0, false);
                var generated = AstraDrawing.prepare(folder.getParent(), drawing, survey,
                        SchematicRecipes.capture(server));
                spec = new Spec(generated.name.replace(".schem", ""), 6, 5, 5, Map.of());
            } else if (!STUDIO.isEmpty()) {
                var file = Path.of(STUDIO);
                var model = SchematicFile.read(file);
                spec = new Spec("Studio-cottage", model.width(), model.height(), model.length(), Map.of());
                Files.createDirectories(folder);
                Files.copy(file, folder.resolve(spec.name() + ".schem"));
            } else write(folder.resolve(spec.name() + ".schem"), spec);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        if (PHASE == 94 || TIMBER) for (int i = 0; i < (TIMBER ? TREES : 8); i++) tree(world, grove(i), 5);
        if (SUPPLY) for (int i = 0; i < 16; i++) {
            tree(world, grove(i), 5);
            var base = grove(i).east(21);
            for (int y = 0; y < 5; y++) world.setBlockAndUpdate(base.above(y), Blocks.BIRCH_LOG.defaultBlockState());
            world.setBlockAndUpdate(base.above(5), Blocks.BIRCH_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
        }
        if (BANKS) {
            // Exposed clay and calcite beyond the project's protected margin, never inside the plot.
            for (int i = -16; i <= 36; i++) for (int d : new int[]{-36, 56}) {
                var rock = i % 3 == 0 ? Blocks.CLAY : Blocks.CALCITE;
                var ns = ORIGIN.offset(i, 0, d);
                var ew = ORIGIN.offset(d, 0, i);
                world.getChunkAt(ns);
                world.getChunkAt(ew);
                world.setBlockAndUpdate(ns, rock.defaultBlockState());
                world.setBlockAndUpdate(ew, rock.defaultBlockState());
            }
        }
        if (JOINERY) for (int i = 0; i < SPRUCES; i++) {
            var base = spruce(i);
            for (int y = 0; y < 5; y++) world.setBlockAndUpdate(base.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
            world.setBlockAndUpdate(base.above(5), Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
        }
        for (var agent : crew) {
            command.accept("mode " + agent.alias() + " manual");
            // The restart boot keeps what the saved players carried.
            if (!BOOT.equals("resume")) server.getPlayerList().getPlayer(agent.id()).getInventory().clearContent();
        }
        if (PHASE == 96 && BOOT.equals("resume")) {
            var forage = StockProbe.tasks().claims().vision.forage;
            String log = "mangrove_log";
            int next = forage.freeHeading(log, 3, 0);
            check(next == 1 && forage.reach(log) == 2 * ForageMap.FIRST_ROUND
                    && forage.expeditionOffset(log, next) != 0f, "Timber search reset on restart");
            LOG.info("SCHEMATIC_SEARCH_RESUME heading={} range={} offset={}", next, forage.reach(log),
                    forage.expeditionOffset(log, next));
        }
        LOG.info("SCHEMATIC_FIXTURE phase={} name={} size={}x{}x{} blocks={} boot={}", PHASE, spec.name(), spec.w(),
                spec.h(), spec.l(), STUDIO.isEmpty() ? spec.blocks().size() : "Studio", BOOT);
        LOG.info("SCHEMATIC_PREVIEW {}", manager.preview(spec.name() + ".schem"));
        return false;
    }

    private void report() {
        var r = plan.report;
        LOG.info("SCHEMATIC_REPORT blocks={} targets={} buildable={} supplied={} unsupported={} impossible={} temporary={} effort={} skipped={} notes={} top={}",
                r.blocks(), r.targets(), r.buildable(), r.supplied(), r.unsupported(), r.impossible(), r.temporary(),
                r.effortTicks(), r.skipped(), r.notes(), r.materials().stream().limit(12).toList());
        if (!STUDIO.isEmpty()) {
            check(r.skipped().isEmpty(), "Studio export would be incomplete " + r.skipped());
            check(plan.targets.stream().anyMatch(t -> t.item().endsWith("_bed")), "Missing the Studio bed");
            check(plan.targets.stream().anyMatch(t -> t.item().endsWith("_door")), "Missing the Studio door");
            if (TIMBER) {
                check(plan.bill.containsKey("oak_log") && plan.bill.containsKey("stripped_oak_wood"), "Expected an oak design");
                check(r.materials().stream().anyMatch(line -> line.item().equals("stripped_oak_wood")
                        && line.tier().equals("buildable")), "No axe route for stripped oak wood");
            }
        } else if (WINDOW) {
            check(r.skipped().isEmpty() && plan.targets.size()==34, "Missing sealed window cells");
        } else if (COTTAGE) {
            check(r.skipped().isEmpty() && plan.targets.size() == 142, "Missing cottage cells");
        } else if (DRIFT) {
            check(r.skipped().isEmpty() && plan.targets.size() == 180, "Missing drift floor cells");
        } else if (WINTER) {
            check(r.skipped().isEmpty() && plan.targets.size() == 54, "Missing workshop targets");
        } else if (SNOW) {
            check(r.skipped().isEmpty() && plan.targets.size() == 55, "Expected snow, two pairs and two singles");
        } else if (ASTRA) {
            check(crew.size() >= 3 && r.skipped().isEmpty() && r.supplied() == 0 && plan.targets.size() == 97,
                    "Astra drawing must reopen with all 97 targets sourceable");
        } else if (EXIT_SOIL) {
            check(crew.size() == 1 && plan.model.ground() == 5 && r.skipped().isEmpty()
                    && plan.bill.equals(Map.of("dirt", 3, "glass", 1)), "Expected one builder under three planned soil cells");
        } else if (UNDER_BANK) {
            check(crew.size() == 2 && r.skipped().isEmpty() && plan.targets.size() == 48, "Expected paired hillside workers");
        } else if (COVERED) {
            check(crew.size() == 1 && r.skipped().isEmpty() && plan.targets.size() == 29 && plan.model.ground() == 1,
                    "Expected one builder and a surveyed deck");
        } else if (TERRACE) {
            check(r.skipped().isEmpty() && plan.targets.size() == 12, "Expected two paid terrace levels");
        } else if (LAWN) {
            check(crew.size() == 1 && r.skipped().isEmpty() && plan.targets.size() == 3, "Expected lawn with a stone post");
        } else if (PACK || WALL) {
            check(crew.size() == 1 && r.skipped().isEmpty() && plan.targets.size() == (PACK ? 20 : 33),
                    "Use one builder and the exact craft or wall fixture");
        } else if (TREED) {
            check(r.skipped().isEmpty() && plan.targets.size() == 81, "Expected a plain floor");
        } else if (NEAR) {
            check(crew.size() == 1 && plan.targets.size() == 40, "Expected one worker and two pads");
        } else if (RIM) {
            check(crew.size() == 1 && r.skipped().isEmpty() && plan.targets.size() == 113,
                    "Expected one builder, 64 existing wall blocks and 49 floor placements");
        } else if (LANDING) {
            check(r.skipped().isEmpty() && r.temporary() == 3 && plan.targets.size() == 50,
                    "Expected two full courses and a three-block support");
        } else if (TOOLS) {
            check(r.skipped().isEmpty() && plan.targets.size() == 3, "Expected three tool actions");
        } else if (PHASE == 93) {
            check(r.impossible() == 3, "Expected three impossible blocks, got " + r.impossible());
            var skipped = r.skipped().stream().map(SchematicPlan.Issue::block).toList();
            for (var id : List.of("bedrock", "command_block", "infested_stone"))
                check(skipped.stream().anyMatch(s -> s.contains(id)), "Missing impossible report for " + id + " in " + skipped);
            check(r.unsupported() == 0, "Unexpected unsupported blocks " + r.skipped());
            check(plan.targets.size() == spec.blocks().size() - 3 - 2, "Doors and beds are one target each, impossible blocks none");
        }
        if (PHASE == 94) check(r.supplied() == 0 && r.impossible() == 0, "The oak hut should be buildable from trees: " + r.materials());
    }

    /** Deliberately withhold almost the whole bill. The crew can only do early work. */
    private void prepareSite(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        check(crew.size() >= 3, "Need two working builders and one unavailable resident");
        var floor = plan.targets.stream().filter(t -> t.y() == 0 && t.item().equals("cobblestone"))
                .map(t -> ORIGIN.offset(t.x(), t.y(), t.z())).toList();
        check(floor.size() >= 12, "Need a cobblestone footing");
        obstruction = floor.getFirst();
        hole = floor.get(1).below();
        world.setBlockAndUpdate(obstruction, Blocks.DIRT.defaultBlockState());
        world.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
        for (int i = 1; i < crew.size(); i++) {
            var player = list.getPlayer(crew.get(i).id());
            give(player, "bread", 4);
            give(player, "stone_pickaxe", 1);
            if (i < 3) {
                give(player, "dirt", 8);
                give(player, "cobblestone", 12);
            }
        }
    }

    private boolean startedOnSite(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        int paid = 0, cleared = 0;
        for (var agent : crew) {
            var stats = list.getPlayer(agent.id()).getStats();
            paid += stats.getValue(Stats.ITEM_USED, item("cobblestone"));
            cleared += stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT);
            if (build.verified() > 0 && build.verified() < 24
                    && StockProbe.tasks().state(agent).contains(" gather ")) concurrentSupply = true;
        }
        boolean filled = world.getBlockState(hole).is(Blocks.DIRT);
        boolean clear = world.getBlockState(obstruction).is(Blocks.COBBLESTONE);
        check(paid <= 24, "Reused a paid block " + paid);
        check(build.ticks() < 1800, "Early work stalled " + build.status() + " paid=" + paid + " cleared="
                + cleared + " obstruction=" + obstruction + " " + world.getBlockState(obstruction)
                + " hole=" + hole + " " + world.getBlockState(hole) + " above=" + world.getBlockState(hole.above()));
        int goal = Math.min(24, plan.bill.getOrDefault("cobblestone", 0));
        if (!clear || !filled || cleared == 0 || paid < goal || build.verified() < goal) return false;
        check(!StockProbe.tasks().busy(crew.getFirst()), "Paused builder was assigned work");
        if (crew.size() > 3) check(concurrentSupply, "No supply trip overlapped construction");
        LOG.info("SCHEMATIC_SITE preview={} workers={}/{} verified={}/{} paid={} cleared={} filled={} sourcing={} ticks={}",
                previewTicks, build.snapshot().workers().size(), crew.size(), build.verified(), build.total(), paid,
                cleared, filled, concurrentSupply, build.ticks());
        return true;
    }

    /** A mining crew can start with quarried stone and ordinary tools but no joinery or decorations. */
    private void prepareSupplies(net.minecraft.server.players.PlayerList list) {
        check(!STUDIO.isEmpty() && !TIMBER && plan.bill.containsKey("stripped_oak_wood"), "Need the furnished Studio export");
        for (var member : crew) {
            var p = list.getPlayer(member.id());
            give(p, "stone_axe", 1);
            give(p, "stone_pickaxe", 1);
            give(p, "bread", 16);
            give(p, "cobblestone", 40);
            give(p, "andesite", 16);
            give(p, "stone", 8);
            give(p, "dirt", 16);
        }
        LOG.info("SCHEMATIC_SUPPLIES bill={} supplied={}", plan.bill, supplied);
    }

    private boolean supplyProgress(net.minecraft.server.players.PlayerList list) {
        int logs = 0, birch = 0, clay = 0, calcite = 0;
        for (var member : crew) {
            var stats = list.getPlayer(member.id()).getStats();
            logs += stats.getValue(Stats.BLOCK_MINED, Blocks.OAK_LOG);
            birch += stats.getValue(Stats.BLOCK_MINED, Blocks.BIRCH_LOG);
            clay += stats.getValue(Stats.BLOCK_MINED, Blocks.CLAY);
            calcite += stats.getValue(Stats.BLOCK_MINED, Blocks.CALCITE);
        }
        var placed = new java.util.TreeMap<String, Integer>();
        var due = build.due();
        plan.bill.forEach((id, count) -> {
            int n = count - due.getOrDefault(id, 0);
            if (n > 0) placed.put(id, n);
        });
        LOG.info("SCHEMATIC_SUPPLY ticks={} verified={} oakLogs={} birchLogs={} clay={} calcite={} peakScouts={} placed={}",
                build.ticks(), build.verified(), logs, birch, clay, calcite, peakScouts, placed);
        check(logs > 0 && birch > 0 && build.verified() > 180 && placed.containsKey("stripped_oak_wood")
                && placed.containsKey("birch_planks"), "No timber run or crews stopped during the first floor");
        if (BANKS) check(calcite > 0 && placed.containsKey("calcite"), "Failed to install field stone");
        return true;
    }

    /** Supplied phases: split the bill across the crew. Large builds get rolling refills instead. */
    private void kit(net.minecraft.server.players.PlayerList list) {
        if (BOOT.equals("resume")) return;
        // Pillaring and mining make workers hungry. The navigator refuses discretionary walks when starving,
        // so every crew carries food, as a player would. Food is never a building material here.
        for (var agent : crew) {
            // Hold one original worker in recovery until the other signs off.
            if (WINDOW_REST && agent.equals(crew.getFirst())) continue;
            give(list.getPlayer(agent.id()), "bread", 24);
        }
        if (WINTER) {
            for (var agent : crew) {
                var player = list.getPlayer(agent.id());
                give(player, "cobblestone", 32);
                give(player, "sand", 4);
                give(player, "coal", 4);
                give(player, "crafting_table", 1);
                give(player, "dirt", 8);
            }
            return;
        }
        if (PHASE == 94) return;
        if (EXIT_SOIL) {
            var p = list.getPlayer(crew.getFirst().id());
            give(p, "dirt", 12);
            give(p, "glass", 1);
            return;
        }
        if (LAWN) {
            var p = list.getPlayer(crew.getFirst().id());
            give(p, "dirt", 12);
            give(p, "cobblestone", 2);
            return;
        }
        if (PACK) {
            var p = list.getPlayer(crew.getFirst().id());
            give(p, "oak_log", 1);
            give(p, "diorite", 16);
            return;
        }
        // Keep room for tools and temporary supports. For a large palette
        // pack rare details together instead of occupying three slots with
        // three flowers. Everyone still has to place from their own pack.
        boolean packDetails = !STUDIO.isEmpty() && plan.bill.size() > 30;
        int k = 0;
        for (var line : plan.bill.entrySet()) {
            if (withheld(line.getKey())) continue;
            if (COVERED && line.getKey().equals("lantern")) continue;
            int total = line.getValue();
            if (COTTAGE) {
                if (EAVE || !line.getKey().equals("sandstone")) continue;
                total = 12;
            }
            int carriers = packDetails ? Math.clamp(total / 4, 1, crew.size()) : crew.size();
            for (int i = 0; i < carriers; i++) {
                int share = total / carriers + (i < total % carriers ? 1 : 0);
                if (PHASE == 95) share = Math.min(share, 64);
                String stock = TOOLS && line.getKey().equals("stripped_oak_log") ? "oak_log" : line.getKey();
                // Only the active builder can carry the one replacement log.
                var carrier = WINDOW_REST ? crew.getLast() : crew.get((i + k) % crew.size());
                give(list.getPlayer(carrier.id()), stock, share);
            }
            k += packDetails ? carriers : 1;
        }
        // The soil ledger also allows a control with ordinary dirt pillars
        // at the same stack count as the default netherrack kit.
        boolean shared = !STUDIO.isEmpty() && BOOT.isEmpty() && Boolean.getBoolean("olympus.test.dirtPillars");
        var scaffold = plan.bill.containsKey("dirt") && !shared ? List.of("netherrack") : SCAFFOLD;
        for (var agent : crew) {
            var player = list.getPlayer(agent.id());
            // Nothing to climb on but the wood of the trees, as at the start of an ordinary house.
            if (TREED) continue;
            for (var block : scaffold) give(player, block, 64);
            if (UNDER_BANK) give(player, "dirt", 16);
            if (scaffold.contains("netherrack")) give(player, "stone_pickaxe", 1);
            if (plan.targets.stream().anyMatch(t -> t.mode() == SchematicPlan.Mode.PATH)) give(player, "wooden_shovel", 1);
            if (plan.targets.stream().anyMatch(t -> t.mode() == SchematicPlan.Mode.TILL)) give(player, "wooden_hoe", 1);
            if (TOOLS) {
                give(player, "wooden_axe", 1);
                player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(item("shield")));
            }
        }
        LOG.info("SCHEMATIC_KIT bill={} supplied={}", plan.bill, supplied);
    }

    private void refill(net.minecraft.server.players.PlayerList list) {
        var due = build.due();
        for (var agent : crew) {
            var p = list.getPlayer(agent.id());
            for (var line : due.entrySet()) {
                if (line.getValue() <= 0) continue;
                var item = item(line.getKey());
                if (p.getInventory().countItem(item) >= 16) continue;
                give(p, line.getKey(), Math.min(48, line.getValue()));
            }
            if (p.getInventory().countItem(item("dirt")) < 16) give(p, "dirt", 48);
        }
    }

    /** The isolated bridge supplies a deterministic reply. Use the real request and placement path. */
    private boolean drawingBridge(ServerLevel world, net.minecraft.server.players.PlayerList list, Consumer<String> command) {
        boolean founding = "founding".equals(System.getenv("OLYMPUS_TEST_DRAWING"));
        check(founding || "mock".equals(System.getenv("OLYMPUS_TEST_DRAWING")), "Use the offline Astra bridge fixture");
        if (++ticks == 1) {
            try {
                var field = Olympus.class.getDeclaredField("manager");
                field.setAccessible(true);
                manager = (AgentManager) field.get(null);
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            for (var a : crew) {
                var player = list.getPlayer(a.id());
                give(player, "sandstone", 40);
                give(player, "glass", 2);
                give(player, "stone_pickaxe", 1);
                give(player, "stone_shovel", 1);
                give(player, "dirt", 16);
            }
            if (founding) command.accept("group mode civilization");
        }
        if (!founding && started == 0 && ticks % 40 == 0) {
            try {
                manager.base(crew.get(0), crew.get(1), crew.get(2), null);
                started = ticks;
            } catch (IllegalStateException e) {
                check(ticks < 1000, e.getMessage());
            }
        }
        var job = manager.schematicBuild();
        check(ticks < 8000, "Astra did not finish. " + manager.projectStatus());
        if (job == null || !job.built()) return false;
        check(job.verified() == 97, "Drawing changed");
        for (int y = 0; y < 5; y++) for (int z = 0; z < 5; z++) for (int x = 0; x < 6; x++) {
            boolean hollow = (y == 1 || y == 2) && (x > 0 && x < 5 && z > 0 && z < 4 || x == 1 && z == 0);
            var expected = hollow || y == 4 && (x > 2 || z != 2) ? Blocks.AIR
                    : z == 0 && y == 2 && (x == 3 || x == 4) ? Blocks.GLASS : Blocks.SANDSTONE;
            check(world.getBlockState(job.origin.offset(x,y,z)).is(expected), "Drawing mismatch");
        }
        LOG.info("ASTRA_BRIDGE founding={} exact=97 air=53 ticks={}", founding, ticks);
        return true;
    }

    private void give(net.minecraft.server.level.ServerPlayer p, String id, int count) {
        var item = item(id);
        int left = count;
        while (left > 0) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            int n = stack.getCount();
            check(p.getInventory().add(stack) && stack.isEmpty(), "Cannot carry " + id + " for " + p.getScoreboardName());
            left -= n;
        }
        supplied.merge(id, count, Integer::sum);
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
    }

    // Imported gardens can share their soil material with temporary
    // supports. Track the actual placement at each billed cell before
    // it is turned into path or farmland. Every use, including a pillar,
    // must still reconcile with the crew's inventory at the end.
    private void observeSoil(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        int used = list.getPlayers().stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, item("dirt"))).sum();
        int placed = 0;
        for (var cell : paidSoil.entrySet()) {
            var state = world.getBlockState(cell.getKey());
            if (cell.getValue()) {
                check(!state.isAir(), "Paid soil removed at " + cell.getKey());
            } else if (state.is(Blocks.DIRT)) {
                placed++;
                cell.setValue(true);
            }
        }
        check(placed <= used - dirtUses, "Missing survival dirt placement receipt");
        dirtUses = used;
    }

    /** Every target matches, impossible blocks were skipped and no scaffold remains. */
    private void verify(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        if (EAVE) check(!world.getBlockState(ROOF_STEP).is(Blocks.DIRT), "Left a step on the eave");
        int exact = 0, tolerated = 0;
        for (var t : plan.targets) {
            var pos = ORIGIN.offset(t.x(), t.y(), t.z());
            var actual = world.getBlockState(pos);
            var target = plan.state(t);
            if (SNOW && t.item().equals("chest") && t.z() != 5) {
                check(actual.is(Blocks.CHEST), "Missing chest");
                var box = net.minecraft.world.level.block.ChestBlock.getContainer(
                        (net.minecraft.world.level.block.ChestBlock) Blocks.CHEST, actual, world, pos, false);
                check(box != null && box.getContainerSize() == 54, "Expected a working double chest at " + pos);
                exact++;
                continue;
            }
            var match = SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(target)),
                    SchematicRules.State.parse(BlockStateParser.serialize(actual)));
            check(match != SchematicRules.Match.WRONG, "Expected " + BlockStateParser.serialize(target) + " at "
                    + pos.toShortString() + ", found " + BlockStateParser.serialize(actual));
            if (match == SchematicRules.Match.EXACT) exact++; else tolerated++;
            var partner = SchematicPlan.partner(target, pos);
            if (partner != null) check(world.getBlockState(partner).is(target.getBlock()), "Missing second half at " + partner);
        }
        for (var e : spec.blocks().entrySet()) {
            String id = SchematicRules.State.parse(e.getValue()).id();
            if (SchematicRules.impossible(id) == null) continue;
            var pos = ORIGIN.offset(e.getKey().getX(), e.getKey().getY(), e.getKey().getZ());
            check(world.getBlockState(pos).isAir(), "Impossible block cell was filled at " + pos.toShortString());
        }
        // No pillar or temporary support is left inside or around the site.
        for (int y = 0; y <= plan.height() + 1; y++) for (int x = -4; x < plan.width() + 4; x++) for (int z = -4; z < plan.length() + 4; z++) {
            var pos = ORIGIN.offset(x, y, z);
            var s = world.getBlockState(pos);
            boolean inside = x >= 0 && z >= 0 && y < plan.height() && x < plan.width() && z < plan.length();
            if (inside) continue;
            if (LAWN && pos.equals(ORIGIN.east(3)) && s.is(Blocks.GRASS_BLOCK)) continue;
            if (WINTER && (s.is(Blocks.SNOW) || s.is(Blocks.FURNACE) || s.is(Blocks.CRAFTING_TABLE))) continue;
            if ((DRIFT || COTTAGE) && s.is(Blocks.SNOW)) continue;
            if (TOOLS && y == 0 && WELL.distManhattan(pos) <= 1) {
                check(s.is(WELL.equals(pos) ? Blocks.WATER : Blocks.STONE), "Damaged irrigation at " + pos);
                continue;
            }
            if (PHASE == 94 && (s.is(Blocks.OAK_LOG) || s.is(Blocks.OAK_LEAVES) || s.is(Blocks.CRAFTING_TABLE))) continue;
            if (TREED && (s.is(Blocks.ACACIA_LEAVES) || s.is(Blocks.OAK_PLANKS) || STANDING.contains(pos))) continue;
            check(s.isAir(), "Leftover " + BlockStateParser.serialize(s) + " at " + pos.toShortString());
        }
        check(build.outstandingTemporary() == 0 && build.pillars().isEmpty(), "Temporary blocks remain");
        if (PACK) {
            var p = list.getPlayer(crew.getFirst().id());
            check(exact == 20 && build.clicks() == 20, "Expected exactly 20 paid placements");
            for (var id : List.of("oak_log", "diorite", "oak_planks", "polished_diorite"))
                check(p.getInventory().countItem(item(id)) == 0, "Left over " + id);
            for (var line : plan.bill.entrySet())
                check(!supplied.containsKey(line.getKey())
                        && p.getStats().getValue(Stats.ITEM_USED, item(line.getKey())) == line.getValue(),
                        "Incorrect debit for crafted " + line.getKey());
            LOG.info("SCHEMATIC_PACK inputLogs=1 inputDiorite=16 paid={} ticks={}", exact, build.ticks());
        }
        if (TREED) {
            check(LIMBS.stream().allMatch(pos -> world.getBlockState(pos).isAir()), "Left a limb hanging over the yard");
            check(STANDING.stream().allMatch(pos -> world.getBlockState(pos).is(Blocks.ACACIA_LOG)), "Cut another tree or a beam");
            LOG.info("SCHEMATIC_TREES limbs={} kept={} ticks={}", LIMBS.size(), STANDING.size(), build.ticks());
        }
        if (NEAR) {
            check(world.getBlockState(ORIGIN.east(4)).isAir() && world.getBlockState(ORIGIN.east(5)).isAir(),
                    "Grass left in explicitly empty yard cells");
            check(build.clicks() == 40 && list.getPlayers().getFirst().getStats().getValue(Stats.ITEM_USED, item("dirt")) == 0,
                    "Unnecessary scaffolding on a level pad");
            LOG.info("LOCAL_WORK_OK nearbyFirst=true distance=24 clearAir=2 scaffold=0");
        }
        if (LANDING) {
            check(build.clicks() >= plan.targets.size() + 3, "No temporary support paid");
            for (int y = 1; y < 4; y++) for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++)
                check(world.getBlockState(ORIGIN.offset(x, y, z)).isAir(), "Temporary support left inside the house");
        }
        if (TOOLS) {
            check(build.ticks() < 1500, "Crew went gathering despite carrying the materials and tools");
            for (var p : list.getPlayers()) {
                check(!p.isShiftKeyDown() && p.getOffhandItem().is(item("shield")), "Changed shield or left sneak pressed");
                check(p.getInventory().countItem(item("oak_log")) == 0, "Unspent raw log");
            }
            for (var id : List.of("wooden_axe", "wooden_hoe", "wooden_shovel", "oak_log")) {
                int uses = list.getPlayers().stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, item(id))).sum();
                check(uses == 1, "Expected one use of " + id + ", observed " + uses);
            }
            check(!supplied.containsKey("stripped_oak_log") && supplied.getOrDefault("oak_log", 0) == 1,
                    "Only the raw log may be supplied");
            LOG.info("SCHEMATIC_TOOLS stripped=1 tilled=1 paths=1 shields={} ticks={}", crew.size(), build.ticks());
        }
        if (WINTER) {
            check(secondFall && world.getBlockState(ORIGIN.offset(1,1,1)).isAir()
                    && world.getBlockState(ORIGIN.offset(3,1,1)).isAir(), "Indoor snow left behind");
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++)
                check(world.getBlockState(ORIGIN.offset(x,4,z)) == Blocks.SNOW.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS, 1 + x),
                        "Snow depth changed on roof");
            for (var id : List.of("stone_bricks", "glass"))
                check(!supplied.containsKey(id) && list.getPlayers().stream().mapToInt(p ->
                        p.getStats().getValue(Stats.ITEM_USED, item(id))).sum() == 2, "Missing paid " + id);
            LOG.info("WINTER_WORKSHOP indoorCleared=2 roofKept=25 bricks=2 glass=2");
        }
        if (UNDER_BANK) {
            for (var agent : crew) {
                var player = list.getPlayer(agent.id());
                int placed = player.getStats().getValue(Stats.ITEM_USED, item("oak_planks"));
                check(placed > 0 && player.getBlockY() >= ORIGIN.getY()+5, "Builder did not reach surface and resume work: " + agent.alias());
                LOG.info("HILLSIDE_RETURN agent={} y={} paid={} ticks={}", agent.alias(), player.getBlockY(), placed, build.ticks());
            }
        }
        if (TERRACE) {
            for (int z = 0; z < 3; z++) {
                check(world.getBlockState(ORIGIN.south(z)).isAir() && world.getBlockState(ORIGIN.offset(0, 1, z)).isAir(),
                        "Unexcavated terrace");
                check(world.getBlockState(ORIGIN.offset(1, 0, z)).is(Blocks.STONE), "Natural shelf disturbed");
            }
            LOG.info("SCHEMATIC_TERRACE exact={} excavated=6 preserved=3 ticks={}", exact, build.ticks());
        }
        if (LAWN) {
            check(lawnWork && lawnLink && world.getBlockState(ORIGIN).is(Blocks.GRASS_BLOCK)
                    && world.getBlockState(ORIGIN.east(3)).is(Blocks.GRASS_BLOCK), "Expected growth via a temporary bridge");
            LOG.info("SCHEMATIC_LAWN exact={} linkRemoved=true postWhileGrowing=true ticks={}", exact, build.ticks());
        }
        if (PHASE != 94 && !PACK && !LAWN && !WINTER && !BOOT.equals("resume")) {
            for (var line : plan.bill.entrySet()) {
                if (withheld(line.getKey()) || TOOLS && line.getKey().equals("stripped_oak_log")) continue;
                var item = item(line.getKey());
                int left = list.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(item)).sum();
                int paid = supplied.getOrDefault(line.getKey(), 0) - left;
                if (COVERED && line.getKey().equals("spruce_planks")) {
                    var p = list.getPlayer(crew.getFirst().id());
                    int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, item);
                    // While the fixture withholds the lantern, the worker can prepare
                    // one batch of sticks for its torch. Account for both plank sinks.
                    int sticks = p.getStats().getValue(Stats.ITEM_CRAFTED, item("stick"));
                    int placed = p.getStats().getValue(Stats.ITEM_USED, item);
                    check((sticks == 0 || sticks == 4) && p.getInventory().countItem(item("stick")) == sticks,
                            "Unexpected stick inventory during repair: " + sticks);
                    check(exact == 29 && build.clicks() == 5 && placed == 2 && paid + picked == placed + sticks / 2,
                            "Cap repair exact=" + exact + " clicks=" + build.clicks() + " plank uses=" + placed
                                    + " net=" + paid + " pickups=" + picked + " sticks=" + sticks);
                    LOG.info("COVERED_FLOOR exact={} clicks={} placed={} picked={} sticks={}", exact, build.clicks(), placed, picked, sticks);
                    continue;
                }
                if (EXIT_SOIL && line.getKey().equals("dirt")) {
                    var p = list.getPlayer(crew.getFirst().id());
                    int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, item);
                    int used = p.getStats().getValue(Stats.ITEM_USED, item);
                    int mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT);
                    check(opened == 3 && soilExit.placed() > 0 && p.getBlockY() >= ORIGIN.getY() + 5
                            && exact == 4 && build.verified() == 4 && build.prefilled() == 0 && build.clicks() == 4
                            && build.temporary().isEmpty() && build.due().isEmpty(), "Unfinished escape repair");
                    check(paid + picked == used && used >= soilExit.placed() + 3 && used - mined == 2
                            && world.getBlockState(SHAFT).is(Blocks.DIRT) && world.getBlockState(SHAFT.above()).is(Blocks.DIRT),
                            "Soil mismatch mined=" + mined + " picked=" + picked + " used=" + used + " left=" + left);
                    LOG.info("EXIT_SOIL repaired=3 steps={} mined={} picked={} used={} left={} ticks={}",
                            soilExit.placed(), mined, picked, used, left, build.ticks());
                    continue;
                }
                if (UNDER_BANK && line.getKey().equals("dirt")) {
                    // Both players recover soil from the ceiling and the cap.
                    int picked = list.getPlayers().stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_PICKED_UP, item)).sum();
                    int used = list.getPlayers().stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, item)).sum();
                    check(paid + picked == used && used >= line.getValue() && build.clicks() == 48,
                            "Hillside dirt mismatch " + paid + " net, " + picked + " pickups, " + used + " uses, " + build.clicks() + " clicks");
                    LOG.info("HILLSIDE_SOIL holes=3 paid={} uses={} pickups={}", line.getValue(), used, picked);
                    continue;
                }
                if ("dirt".equals(line.getKey()) && !paidSoil.isEmpty()) {
                    int picked = list.getPlayers().stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_PICKED_UP, item)).sum();
                    check(paid + picked == dirtUses, "Dirt inventory does not reconcile with pickups and uses");
                    paid = (int) paidSoil.values().stream().filter(Boolean::booleanValue).count();
                    LOG.info("STUDIO_SOIL paid={} uses={} pickups={} left={}", paid, dirtUses, picked, left);
                }
                int expected = RIM && line.getKey().equals("cobblestone") ? 0 : line.getValue();
                if (COTTAGE) expected = !EAVE && line.getKey().equals("sandstone") ? 12 : 0;
                if (WINDOW) expected = line.getKey().equals("spruce_planks") ? 0 : 1;
                check(paid == expected, "Debit for " + line.getKey() + " was " + paid + ", expected " + expected);
            }
        }
        if (TIMBER) {
            int logs = 0;
            for (int i = 0; i < TREES; i++) for (int y = 0; y < 5; y++)
                if (!world.getBlockState(grove(i).above(y)).is(Blocks.OAK_LOG)) logs++;
            int stripped = plan.bill.get("stripped_oak_wood");
            int whole = plan.bill.get("oak_log");
            check(WITHHELD.stream().noneMatch(supplied::containsKey), "Timber was supplied");
            check(logs >= whole + 4 * Math.ceilDiv(stripped, 3), "Too few harvested logs");
            int axes = list.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(item("wooden_axe"))).sum();
            check(axes > 0 && !supplied.containsKey("wooden_axe"), "Expected a crafted axe");
            LOG.info("STUDIO_TIMBER harvested={} installedLogs={} strippedWood={} craftedAxes={} suppliedLogs=0", logs, whole, stripped, axes);
            if (JOINERY) {
                check(PARTS.stream().allMatch(plan.bill::containsKey) && PARTS.stream().noneMatch(supplied::containsKey), "Expected to craft all timber parts");
                int spruceLogs = 0;
                for (int i = 0; i < SPRUCES; i++) for (int y = 0; y < 5; y++)
                    if (!world.getBlockState(spruce(i).above(y)).is(Blocks.SPRUCE_LOG)) spruceLogs++;
                int boards = 6 * Math.ceilDiv(plan.bill.get("spruce_stairs"), 4) + 3 * Math.ceilDiv(plan.bill.get("spruce_slab"), 6)
                        + 6 * Math.ceilDiv(plan.bill.get("spruce_trapdoor"), 2);
                check(spruceLogs * 4 >= boards, "Too few spruce logs");
                var surplus = new java.util.TreeMap<String, Integer>();
                for (String id : PARTS) {
                    int left = list.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(item(id))).sum();
                    int batchSize = CraftPlan.bill(CraftPlan.recipeFor(id), id).orElseThrow().count();
                    check(left == Math.floorMod(-plan.bill.get(id), batchSize), "Unexpected " + id + " surplus " + left);
                    surplus.put(id, left);
                }
                LOG.info("STUDIO_JOINERY harvestedSpruce={} minimumBoards={} surplus={}", spruceLogs, boards, surplus);
            }
        }
        if (!STUDIO.isEmpty() || ASTRA) {
            // Include all bed/door partners, empty room space and every neighbour-derived state.
            // No tolerated or skipped differences in this reference export.
            int blocks = 0;
            var cells = plan.model.cells();
            for (int i = 0; i < cells.length; i++) {
                var pos = ORIGIN.offset(i % plan.width(), i / (plan.width() * plan.length()), i / plan.width() % plan.length());
                var want = cells[i] < 0 ? Blocks.AIR.defaultBlockState() : plan.entries[cells[i]].state();
                var have = world.getBlockState(pos);
                check(want == have, "Studio mismatch at " + pos.toShortString() + " expected "
                        + BlockStateParser.serialize(want) + ", found " + BlockStateParser.serialize(have));
                if (!want.isAir()) blocks++;
            }
            LOG.info("STUDIO_EXACT blocks={} air={} materials={}", blocks, cells.length - blocks, plan.bill.size());
        }
        if (PHASE == 94) crewReport(world, list);
        if (!plan.bill.containsKey("dirt") && !PATCH && BOOT.isEmpty()) {
            int dirt = list.getPlayers().stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, item("dirt"))).sum();
            if (RIM) check(exact == 113 && build.prefilled() == 64 && build.clicks() == 49 && dirt > 0 && dirt <= 2,
                    "Expected one entry, at most one exit and 49 paid floor blocks, used " + dirt + " dirt");
            if (WALL) check(dirt > 0 && dirt <= 18 && exact == 33 && build.clicks() == 33,
                    "Expected a paid climb and at most one rebuild for the wall, used " + dirt + " dirt");
            LOG.info("SCHEMATIC_ACCESS name={} dirtUses={} targets={} ticks={}", spec.name(), dirt, plan.targets.size(), build.ticks());
        }
        LOG.info("SCHEMATIC_BUILT phase={} boot={} targets={} exact={} tolerated={} clicks={} prefilled={} ticks={} serverTicks={} workers={}",
                PHASE, BOOT, plan.targets.size(), exact, tolerated, build.clicks(), build.prefilled(), build.ticks(),
                world.getServer().getTickCount() - started, crew.size());
        if (BOOT.equals("resume"))
            check(build.prefilled() * 5 >= plan.targets.size() * 2, "The restart did not resume from built work: prefilled "
                    + build.prefilled());
    }

    /** Diagnostics for a stall: every cell that differs from the plan, and what each worker stands on. */
    private void dump(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        var cells = plan.model.cells();
        for (int y = -1; y <= plan.height() + 1; y++) for (int z = -2; z < plan.length() + 2; z++) for (int x = -2; x < plan.width() + 2; x++) {
            var pos = ORIGIN.offset(x, y, z);
            var actual = world.getBlockState(pos);
            boolean inside = x >= 0 && z >= 0 && y >= 0 && y < plan.height() && x < plan.width() && z < plan.length();
            String want = inside && cells[(y * plan.length() + z) * plan.width() + x] >= 0
                    ? BlockStateParser.serialize(plan.entries[cells[(y * plan.length() + z) * plan.width() + x]].state()) : y < 0 ? null : "minecraft:air";
            if (want == null) continue;
            String have = BlockStateParser.serialize(actual);
            if (!have.equals(want)) LOG.info("SCHEMATIC_DIFF {} {} want={} have={}", x + "," + y + "," + z, pos.toShortString(), want, have);
        }
        crewReport(world, list);
    }

    /** What each worker stands on and carries. For the hut, what is left of the wood. */
    private void crewReport(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        for (var p : list.getPlayers()) {
            var carried = new java.util.TreeMap<String, Integer>();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                var stack = p.getInventory().getItem(i);
                if (!stack.isEmpty()) carried.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(),
                        stack.getCount(), Integer::sum);
            }
            LOG.info("SCHEMATIC_WORKER {} at {} on {} pos={} carrying={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                    BlockStateParser.serialize(world.getBlockState(p.blockPosition().below())), p.position(), carried);
        }
        if (PHASE == 94) {
            // What is left of the fixture forest, and loose wood lying around.
            int logs = 0;
            var tables = new java.util.ArrayList<String>();
            for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-8, 0, -19), ORIGIN.offset(11, 6, -10)))
                if (world.getBlockState(pos).is(Blocks.OAK_LOG)) logs++;
            for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-24, -1, -24), ORIGIN.offset(28, 6, 28)))
                if (world.getBlockState(pos).is(Blocks.CRAFTING_TABLE)) tables.add(pos.subtract(ORIGIN).toShortString());
            var loose = new java.util.TreeMap<String, Integer>();
            for (var item : world.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(ORIGIN).inflate(40)))
                loose.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).getPath(),
                        item.getItem().getCount(), Integer::sum);
            LOG.info("SCHEMATIC_FOREST logs={} tables={} loose={}", logs, tables, loose);
        }
    }

    private void throughput(ServerLevel world, String end) {
        int ticks = Math.max(1, build.ticks());
        LOG.info("SCHEMATIC_THROUGHPUT end={} verified={} total={} clicks={} ticks={} perMinute={} workers={}", end,
                build.verified(), build.total(), build.clicks(), ticks, build.verified() * 1200L / ticks, crew.size());
        check(build.verified() > 0, "No verified placements");
        int sealed = 0;
        for (var target : plan.targets) {
            if (target.y() != 1) continue;
            var floor = ORIGIN.offset(target.x(), 1, target.z());
            if (world.getBlockState(floor).is(plan.state(target).getBlock())
                    && !world.getBlockState(floor.below()).is(Blocks.STONE_BRICKS)) sealed++;
        }
        LOG.info("SCHEMATIC_PLINTH sealed={}", sealed);
        check(sealed == 0, "Covered " + sealed + " unfinished foundation cells");
    }

    // ---- Fixtures written into this disposable world only ----

    static void write(Path file, Spec spec) throws IOException { write(file, spec, null); }

    /** With the master plan of a large base in the metadata of the file. */
    static void write(Path file, Spec spec, String sections) throws IOException {
        var palette = new LinkedHashMap<String, Integer>();
        palette.put("minecraft:air", 0);
        var data = new ByteArrayOutputStream();
        for (int y = 0; y < spec.h(); y++) for (int z = 0; z < spec.l(); z++) for (int x = 0; x < spec.w(); x++) {
            String state = spec.blocks().getOrDefault(new BlockPos(x, y, z), "minecraft:air");
            Integer id = palette.get(state);
            if (id == null) {
                id = palette.size();
                palette.put(state, id);
            }
            int v = id;
            while ((v & ~0x7f) != 0) {
                data.write(v & 0x7f | 0x80);
                v >>>= 7;
            }
            data.write(v);
        }
        var table = new CompoundTag();
        palette.forEach(table::putInt);
        var blocks = new CompoundTag();
        blocks.put("Palette", table);
        blocks.putByteArray("Data", data.toByteArray());
        blocks.put("BlockEntities", new ListTag());
        var schematic = new CompoundTag();
        schematic.putInt("Version", 3);
        if (spec.name().equals("Studio-Site-UnderBank") || spec.name().equals("Studio-Site-CoveredFloor")) {
            var metadata = new CompoundTag();
            metadata.putInt("OlympusSiteFloor", spec.name().equals("Studio-Site-UnderBank") ? 5 : 1);
            schematic.put("Metadata", metadata);
        }
        if (sections != null) {
            var metadata = new CompoundTag();
            metadata.putString(SchematicFile.SECTIONS, sections);
            schematic.put("Metadata", metadata);
        }
        schematic.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        schematic.putShort("Width", (short) spec.w());
        schematic.putShort("Height", (short) spec.h());
        schematic.putShort("Length", (short) spec.l());
        schematic.putIntArray("Offset", new int[3]);
        schematic.put("Blocks", blocks);
        var root = new CompoundTag();
        root.put("Schematic", schematic);
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(root, file);
    }

    private static void put(Map<BlockPos, String> b, int x, int y, int z, String state) {
        b.put(new BlockPos(x, y, z), "minecraft:" + state);
    }

    /** Three separate cells each requiring a placement followed by a different tool action. */
    private static Spec toolGarden() {
        var b = new HashMap<BlockPos, String>();
        put(b, 0, 0, 0, "stripped_oak_log[axis=y]");
        put(b, 2, 0, 0, "dirt_path");
        put(b, 4, 0, 0, "farmland[moisture=0]");
        return new Spec("Tool-garden", 5, 2, 5, b);
    }

    /** Stairs, slabs of three kinds, a door, a bed, torches, a hanging lantern, panes, fences, a ladder, a trapdoor and a porch overhang. */
    static Spec mixed(boolean impossible) {
        var b = new HashMap<BlockPos, String>();
        int w = 7, h = 6, l = 8;
        for (int x = 0; x < w; x++) {
            // The navigator walks slabs but not stair treads, so the step sits beside the door path.
            put(b, x, 0, 0, x == 0 || x == 6 ? "oak_planks" : x == 1
                    ? "oak_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]" : "spruce_slab[type=bottom,waterlogged=false]");
            for (int z = 1; z < l; z++) put(b, x, 0, z, x == 0 || x == 6 || z == 1 || z == 7 ? "cobblestone" : "oak_planks");
        }
        for (int y = 1; y <= 3; y++) for (int x = 0; x < w; x++) for (int z = 1; z < l; z++) {
            if (x != 0 && x != 6 && z != 1 && z != 7) continue;
            put(b, x, y, z, (x == 0 || x == 6) && (z == 1 || z == 7) ? "oak_log[axis=y]" : "cobblestone");
        }
        put(b, 3, 1, 1, "oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        put(b, 3, 2, 1, "oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        for (int x : new int[]{1, 5}) put(b, x, 2, 1, "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]");
        put(b, 3, 2, 7, "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]");
        for (int x : new int[]{0, 6}) put(b, x, 2, 4, "glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]");
        for (int x : new int[]{0, 6}) {
            for (int y = 1; y <= 2; y++) put(b, x, y, 0, "oak_fence[east=false,north=false,south=true,waterlogged=false,west=false]");
            put(b, x, 3, 0, "oak_log[axis=y]");
        }
        for (int x = 1; x <= 5; x++) put(b, x, 3, 0, "spruce_slab[type=top,waterlogged=false]");
        for (int x = 0; x < w; x++) for (int z = 1; z < l; z++) {
            put(b, x, 4, z, z == 1 ? "oak_log[axis=x]" : "oak_planks");
            put(b, x, 5, z, "oak_slab[type=bottom,waterlogged=false]");
        }
        put(b, 5, 4, 2, "oak_trapdoor[facing=north,half=top,open=false,powered=false,waterlogged=false]");
        for (int y = 1; y <= 3; y++) put(b, 5, y, 2, "ladder[facing=west,waterlogged=false]");
        put(b, 1, 1, 5, "red_bed[facing=south,occupied=false,part=foot]");
        put(b, 1, 1, 6, "red_bed[facing=south,occupied=false,part=head]");
        put(b, 3, 1, 6, "chest[facing=north,type=single,waterlogged=false]");
        put(b, 4, 1, 6, "spruce_slab[type=double,waterlogged=false]");
        put(b, 5, 1, 6, "torch");
        put(b, 2, 2, 2, "wall_torch[facing=south]");
        put(b, 5, 3, 4, "wall_torch[facing=west]");
        put(b, 3, 3, 4, "lantern[hanging=true,waterlogged=false]");
        if (impossible) {
            put(b, 2, 5, 4, "command_block[conditional=false,facing=up]");
            put(b, 3, 5, 4, "bedrock");
            put(b, 4, 5, 4, "infested_stone");
        }
        return new Spec(impossible ? "mixed" : "restart", w, h, l, b);
    }

    /** An oak hut the crew can gather, craft and build from nothing. */
    static Spec hut() {
        var b = new HashMap<BlockPos, String>();
        int w = 5, h = 4, l = 5;
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            put(b, x, 0, z, "oak_planks");
            put(b, x, 3, z, "oak_slab[type=bottom,waterlogged=false]");
            if (x != 0 && x != 4 && z != 0 && z != 4) continue;
            for (int y = 1; y <= 2; y++)
                put(b, x, y, z, (x == 0 || x == 4) && (z == 0 || z == 4) ? "oak_log[axis=y]" : "oak_planks");
        }
        put(b, 2, 1, 0, "oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        put(b, 2, 2, 0, "oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        put(b, 1, 1, 3, "crafting_table");
        put(b, 3, 1, 3, "oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]");
        return new Spec("hut", w, h, l, b);
    }

    /** A Studio-style hall: plinth, log frame, paned bays, three floors, lanterns and a stepped stair roof. */
    static Spec hall() {
        var b = new HashMap<BlockPos, String>();
        int w = 35, l = 35, walls = 13, h = walls + l / 2 + 1;
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            put(b, x, 0, z, "stone_bricks");
            boolean edge = x == 0 || z == 0 || x == w - 1 || z == l - 1;
            if (!edge) {
                put(b, x, 1, z, "spruce_planks");
                put(b, x, 5, z, (x + z) % 2 == 0 ? "oak_planks" : "spruce_planks");
                put(b, x, 9, z, "spruce_planks");
            }
        }
        for (int y = 1; y < walls; y++) for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            boolean edge = x == 0 || z == 0 || x == w - 1 || z == l - 1;
            if (!edge) continue;
            int along = x == 0 || x == w - 1 ? z : x;
            boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == l - 1);
            String block;
            if (corner || along % 6 == 0) block = "spruce_log[axis=y]";
            else if (y == 5 || y == 9) block = "stripped_spruce_log[axis=" + (x == 0 || x == w - 1 ? "z" : "x") + "]";
            else if ((y == 2 || y == 3 || y == 6 || y == 7 || y == 10 || y == 11) && along % 3 != 0)
                block = x == 0 || x == w - 1 ? "glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]"
                        : "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]";
            else block = y == 1 ? "cobblestone" : "white_terracotta";
            if (z == 0 && x == w / 2 && y >= 2 && y <= 3) block = "air";
            put(b, x, y, z, block);
        }
        put(b, w / 2, 2, 0, "oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        put(b, w / 2, 3, 0, "oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        put(b, w / 2, 1, 0, "spruce_planks");
        for (int x = 5; x < w - 4; x += 6) for (int z = 5; z < l - 4; z += 6)
            for (int y : new int[]{4, 8, 12}) put(b, x, y, z, "lantern[hanging=true,waterlogged=false]");
        // A stepped gable of stairs and a slab ridge over solid planks.
        for (int k = 0; k <= l / 2; k++) {
            int y = walls + k;
            for (int x = 0; x < w; x++) {
                int north = k, south = l - 1 - k;
                if (north > south) break;
                if (north == south) put(b, x, y, north, "spruce_slab[type=bottom,waterlogged=false]");
                else {
                    put(b, x, y, north, "spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]");
                    put(b, x, y, south, "spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");
                    if (x == 0 || x == w - 1) for (int z = north + 1; z < south; z++) put(b, x, y, z, "spruce_planks");
                    else if (k == 0) for (int z = north + 1; z < south; z++) put(b, x, y, z, "spruce_planks");
                }
            }
        }
        b.entrySet().removeIf(e -> e.getValue().equals("minecraft:air"));
        return new Spec("hall", w, h, l, b);
    }

    private static void tree(ServerLevel level, BlockPos base, int height) {
        for (int y = 0; y < height; y++) level.setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(base.above(height), Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
