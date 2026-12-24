package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * A finished blueprint house in the snow, six residents with ordinary tools, raw materials round about, and real creepers.
 * {@code -PlabCase=one} blows up the north wall over open ground, {@code three} also a corner and the edge of the roof.
 * {@code all} is {@code three} and {@code human} together, and beside it the crew is building a hut that is hit half way.
 * {@code human} has somebody put glass into one hole of the wall, {@code stop} the owner stop the repair for a while,
 * {@code mob} has a zombie on a post before the breach for the first 1,500 ticks, and {@code night} is the first case at dusk,
 * with a look at how long the wall stays open. As {@code smokeTwinRestart -PtwinScene=BlastHouseProbe} the server stops when half
 * of the blocks are back, and the second start goes on.
 * Before play the scene stages the house, its receipt and what lies in its chests. Afterwards it only looks: at every cell of the
 * drawing, at the ground round it, at what was in the chests and at what the crew left lying about.
 */
public final class BlastHouseProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> NAMES = List.of("Atlas", "Hermes", "Athena", "Ares", "Iris", "Demeter");
    private static final String CASE = System.getProperty("olympus.test.labCase", "one");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 12_000);
    private static final long SEED = Long.getLong("olympus.test.labSeed", 1);
    private static final BlockPos CORNER = TwinStage.LODGE.offset(10, 0, 8);
    private static final Map<String, Integer> STORE = Map.of("iron_ingot", 9, "coal", 12, "bread", 20, "white_wool", 6, "torch", 8, "spruce_log", 16);

    private static final boolean SAVE = "save".equals(System.getProperty("olympus.test.twinBoot")), RESUME = "resume".equals(System.getProperty("olympus.test.twinBoot"));
    private static final Path HANDOVER = Path.of("blast-house.json");
    private static final int GONE = 1500;

    /** What the second start has to know of the first. */
    private record Handover(int age, int lost, int holes, int open, List<int[]> ground, Map<String, String> before) {}

    private final List<Agent> crew = NAMES.stream().map(name -> new Agent(name, name)).toList();
    private final List<Creeper> creepers = new ArrayList<>();
    private final Map<BlockPos, BlockState> ground = new HashMap<>();
    private final Map<Integer, Integer> marks = new TreeMap<>();
    private Map<BlockPos, BlockState> before = Map.of();
    private TwinStage.Order house;
    private AgentManager manager;
    private boolean called;
    private int waited, age = -60, lost, holes, whole = -1, grounded = -1, tidy = -1, shut = -1, still, seenAt;
    private BlockPos wish;
    private Zombie zombie;
    /** The second building, that is not finished when its blast comes. */
    private TwinStage.Order hut;
    private Creeper second;
    private int hutHit = -1, hutLost, hutWhole = -1;
    private int besieged;

    @Override public int limit() { return BUDGET + 4_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 4, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), CORNER.offset(5, 0, 18), 0, 0));
            if (RESUME) reopen(server, level);
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (house == null) {
            TwinStage.check(++waited < 3_000, "The crew did not join");
            if (list.getPlayerCount() < crew.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            stage(server, level);
            return false;
        }
        if (RESUME && list.getPlayerCount() < crew.size()) {
            TwinStage.check(++waited < 3_000, "The crew did not come back");
            return false;
        }
        age++;
        if (age == -40) blasts(level);
        if (age < 0) {
            if (creepers.isEmpty() ? age > -40 : creepers.stream().anyMatch(Creeper::isAlive)) age = Math.min(age, -30);
            return false;
        }
        if (age == 0) {
            var wrong = TwinStage.wrong(level, house);
            lost = wrong.size();
            holes = holes(level).size();
            TwinStage.check(lost > 0 && holes > 0, "The blasts did nothing: " + lost + " " + holes);
            if (CASE.equals("mob")) zombie(level);
            LOG.info("LAB_BLAST case={} seed={} lost={}/{} groundHoles={} cells={}", CASE, SEED, lost, house.plan().targets.size(), holes, wrong);
            server.tickRateManager().setTickRate(Float.parseFloat(System.getProperty("olympus.test.labRate", "200")));
            if (CASE.equals("human") || CASE.equals("all")) glass(level);
            return false;
        }
        if (CASE.equals("stop")) stop(level);
        if (zombie != null) siege(level);
        if (hut != null) hut(server, level);
        if (SAVE && age % 20 == 0 && age > 200) {
            int open = wrong(level).size();
            TwinStage.check(open > 0 && age < BUDGET, "No moment to stop the server: " + open);
            if (open <= lost / 2) {
                write(level, open);
                return true;
            }
        }
        if (age % 20 == 0) {
            int open = wrong(level).size(), pits = holes(level).size();
            if (shut < 0 && doorways(level).isEmpty()) {
                shut = age;
                LOG.info("LAB_SHUT case={} age={} time={}", CASE, age, level.getOverworldClockTime() % 24_000);
            }
            if (open == 0 && whole < 0) whole = age;
            if (open > 0) whole = -1;
            if (pits == 0 && grounded < 0) grounded = age;
            if (pits > 0) grounded = -1;
            // A furnace that still burns cannot be packed up. How long that took is in the result.
            if (whole < 0 || !TwinStage.leftovers(level, house, before, List.of(house)).isEmpty()) tidy = -1;
            else if (tidy < 0) tidy = age;
        }
        if (age % 500 == 0) {
            int open = wrong(level).size();
            marks.put(age, open);
            LOG.info("LAB_STATE case={} age={} open={}/{} groundHoles={} doing={}", CASE, age, open, lost, holes(level).size(),
                    crew.stream().map(a -> a.alias() + "@" + body(server, a).blockPosition().subtract(CORNER).toShortString().replace(" ", "")
                            + " " + StockProbe.tasks().state(a)).toList());
        }
        boolean done = whole >= 0 && grounded >= 0 && tidy >= 0 && age - Math.max(whole, grounded) >= 600 && (hut == null || hutWhole >= 0 && age - hutWhole >= 600);
        if (!done && age < BUDGET) return false;
        var wrong = wrong(level);
        var litter = TwinStage.leftovers(level, house, before, List.of(house));
        var hands = crew.stream().filter(repairs()::working).map(Agent::alias).toList();
        LOG.info("LAB_RESULT case={} seed={} lost={} openAt6000={} open={} wholeAt={} groundHoles={}/{} groundAt={} age={} litter={} litterGoneTicksAfterWhole={} shutAt={} besieged={} stillThere={} open={} stock={} deaths={} marks={} cells={} pits={}",
                CASE, SEED, lost, marks.getOrDefault(6000, wrong.size()), wrong.size(), whole, holes(level).size(), holes, grounded, age, litter, tidy < 0 ? "never" : tidy - whole, shut,
                besieged, hands, repairs().views(), stock(server, level), crew.stream().mapToInt(a -> body(server, a).getStats().getValue(net.minecraft.stats.Stats.CUSTOM
                        .get(net.minecraft.stats.Stats.DEATHS))).sum(), marks, wrong, holes(level));
        if (hut != null) {
            LOG.info("LAB_RESULT case={} seed={} hut hitAt={} lost={} open={} wholeAt={} cells={}", CASE, SEED, hutHit, hutLost,
                    TwinStage.wrong(level, hut).size(), hutWhole, TwinStage.wrong(level, hut));
            TwinStage.check(hutHit >= 0 && hutWhole >= 0, "The hut is not whole: hit at " + hutHit + " " + TwinStage.wrong(level, hut));
        }
        TwinStage.check(wrong.isEmpty(), "Still broken after " + age + " ticks: " + wrong);
        TwinStage.check(litter.isEmpty(), "Left behind: " + litter);
        TwinStage.check(hands.isEmpty() && repairs().views().isEmpty(), "The crew has not gone: " + hands + " " + repairs().views());
        TwinStage.check(missingFromChest(level).isEmpty(), "Not back in the chest: " + missingFromChest(level));
        return true;
    }

    /** What was in the chest and is not in it again. */
    private Map<String, Integer> missingFromChest(ServerLevel level) {
        var chests = chests(level);
        var gone = new TreeMap<String, Integer>();
        STORE.forEach((id, had) -> { if (chests.getOrDefault(id, 0) < had) gone.put(id, had - chests.getOrDefault(id, 0)); });
        return gone;
    }

    /** The crew builds. When half of it stands and nobody is close, a creeper goes off at the wall. */
    private void hut(MinecraftServer server, ServerLevel level) {
        if (age % 20 != 0) return;
        int open = TwinStage.wrong(level, hut).size();
        if (second == null) {
            var at = hut.origin().offset(3, 0, -1);
            if (open <= hut.plan().targets.size() / 2 && open > 0
                    && crew.stream().allMatch(a -> body(server, a).position().distanceTo(Vec3.atCenterOf(at)) > 7)) {
                hutLost = -open;
                creeper(level, at, 0.2);
                second = creepers.getLast();
            }
        } else if (hutHit < 0 && !second.isAlive()) {
            hutHit = age;
            hutLost += open;
            LOG.info("LAB_BLAST case={} hut age={} lost={} open={}/{}", CASE, age, hutLost, open, hut.plan().targets.size());
        }
        if (open > 0) hutWhole = -1;
        else if (hutHit >= 0 && hutWhole < 0) hutWhole = age;
        if (age % 500 == 0) LOG.info("LAB_HUT age={} open={}/{} hitAt={}", age, open, hut.plan().targets.size(), hutHit);
    }

    /** On a post, where no sword reaches it. It stands there until something calls it away. */
    private void zombie(ServerLevel level) {
        var foot = CORNER.offset(5, 0, -8);
        for (int y = 0; y < 5; y++) level.setBlockAndUpdate(foot.above(y), Blocks.OAK_LOG.defaultBlockState());
        zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT);
        TwinStage.check(zombie != null, "No zombie");
        zombie.snapTo(Vec3.atBottomCenterOf(foot.above(5)));
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        TwinStage.check(level.addFreshEntity(zombie), "No room for the zombie");
        still = lost;
    }

    /** From the moment somebody has seen the zombie nobody works on the wall. */
    private void siege(ServerLevel level) {
        if (!zombie.isAlive() || age >= GONE) {
            LOG.info("LAB_ZOMBIE gone age={} killed={} open={}", age, !zombie.isAlive(), wrong(level).size());
            zombie.discard();
            zombie = null;
            return;
        }
        if (besieged > 0) besieged++;
        int open = wrong(level).size();
        if (besieged == 0 && crew.stream().map(a -> body(level.getServer(), a)).anyMatch(p -> p.distanceTo(zombie) < 40 && p.hasLineOfSight(zombie))) {
            besieged = 1;
            seenAt = age;
        }
        if (besieged > 0 && age - seenAt == 100) still = open;
        if (besieged > 0 && age - seenAt > 100) TwinStage.check(open == still, "Repaired under the eyes of a zombie at " + age + ": " + still + " " + open);
    }

    private void write(ServerLevel level, int open) {
        var cells = new HashMap<String, String>();
        before.forEach((at, state) -> cells.put(at.getX() + "," + at.getY() + "," + at.getZ(), BlockStateParser.serialize(state)));
        try {
            Files.writeString(HANDOVER, new Gson().toJson(new Handover(age, lost, holes, open,
                    ground.keySet().stream().map(p -> new int[]{p.getX(), p.getY(), p.getZ()}).toList(), cells)));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        LOG.info("LAB_SAVED case={} age={} open={}/{} report={}", CASE, age, open, lost, repairs().views());
    }

    private void reopen(MinecraftServer server, ServerLevel level) {
        manager = TwinSitesProbe.field(Olympus.class, null, "manager");
        Handover was;
        try {
            was = new Gson().fromJson(Files.readString(HANDOVER), Handover.class);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        var spec = BlastHousePlan.lodge();
        house = hung(TwinStage.order(server, spec, CORNER, spec.blocks()));
        age = was.age;
        lost = was.lost;
        holes = was.holes;
        for (var p : was.ground) ground.put(new BlockPos(p[0], p[1], p[2]), Blocks.DIRT.defaultBlockState());
        before = new HashMap<>();
        was.before.forEach((at, state) -> {
            var p = at.split(",");
            before.put(new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])), TwinStage.state(state));
        });
        own();
        server.tickRateManager().setTickRate(Float.parseFloat(System.getProperty("olympus.test.labRate", "200")));
        LOG.info("LAB_REOPENED age={} open={} wasOpen={} report={}", age, wrong(level).size(), was.open, repairs().views());
        TwinStage.check(wrong(level).size() <= was.open, "The restart undid work");
    }

    /** The owner's own house, as in a world that has been played for a while. Nobody founds a first shelter beside it. */
    private void own() {
        try {
            var field = AgentManager.class.getDeclaredField("ownerHouse");
            field.setAccessible(true);
            field.set(manager, true);
        } catch (ReflectiveOperationException changed) {
            throw new AssertionError(changed);
        }
    }

    /** Cells of the drawing that are not as drawn, but for the one a person has decided on. */
    private List<String> wrong(ServerLevel level) {
        var wrong = new ArrayList<>(TwinStage.wrong(level, house));
        if (wish != null) {
            TwinStage.check(level.getBlockState(wish).is(Blocks.GLASS), "Somebody's glass is gone at " + wish.subtract(CORNER));
            wrong.removeIf(cell -> cell.startsWith(wish.subtract(CORNER).toShortString().replace(" ", "") + "="));
        }
        return wrong;
    }

    /** Somebody wants a window where the wall was. */
    private void glass(ServerLevel level) {
        for (var t : house.plan().targets) if (wish == null && t.z() == 1 && t.y() > 0 && t.item().equals("stone_bricks") && level.getBlockState(house.at(t)).isAir())
            wish = house.at(t);
        TwinStage.check(wish != null, "No hole in the north wall");
        level.setBlockAndUpdate(wish, Blocks.GLASS.defaultBlockState());
    }

    /** The owner's Stop at 300 and Start at 1,500. Nothing happens to the building in between, once hands are off it. */
    private void stop(ServerLevel level) {
        if (age != 300 && age != 400 && age != 1500) return;
        int open = wrong(level).size();
        if (age == 1500) TwinStage.check(open == still, "Worked on after the stop: " + still + " " + open);
        still = open;
        if (age == 400) return;
        var view = repairs().views().getFirst();
        String said = repairs().order(age == 300 ? "stop" : "start", new BlockPos(view.x(), view.y(), view.z()), view.fingerprint());
        LOG.info("LAB_ORDER age={} open={} said={} report={}", age, open, said, view);
    }

    private SiteRepairs repairs() { return TwinSitesProbe.field(AgentManager.class, manager, "repairs"); }

    /** Holes in the outer walls somebody two blocks high could walk through. */
    private List<String> doorways(ServerLevel level) {
        var open = new ArrayList<String>();
        for (var target : house.plan().targets) {
            if (target.y() != 1 || target.item().endsWith("_door")) continue;
            var at = house.at(target);
            if (level.getBlockState(at).getCollisionShape(level, at).isEmpty() && level.getBlockState(at.above()).getCollisionShape(level, at.above()).isEmpty()
                    && !house.plan().state(target).getCollisionShape(level, at).isEmpty()) open.add(target.x() + "," + target.z());
        }
        return open;
    }

    /** Beside a window the game hangs a door on one side only, whatever is drawn. The plan knows which. */
    private static TwinStage.Order hung(TwinStage.Order drawn) {
        var standing = new LinkedHashMap<>(drawn.standing());
        for (var t : drawn.plan().targets) if (drawn.plan().state(t).getBlock() instanceof DoorBlock) {
            var side = drawn.plan().state(t).getValue(DoorBlock.HINGE);
            for (int up = 0; up < 2; up++) standing.computeIfPresent(new BlockPos(t.x(), t.y() + up, t.z()), (cell, text) -> DoorSwing.hung(text, side));
        }
        return new TwinStage.Order(drawn.spec(), drawn.plan(), drawn.origin(), standing);
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        manager = TwinSitesProbe.field(Olympus.class, null, "manager");
        var spec = BlastHousePlan.lodge();
        if (CASE.equals("night")) level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_CLOCK)
                .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 12_300);
        house = hung(TwinStage.order(server, spec, CORNER, spec.blocks()));
        TwinStage.supplies(level, true);
        TwinStage.raise(level, house);
        TwinStage.snow(level, SEED);
        TwinStage.check(TwinStage.wrong(level, house).isEmpty(), "Badly staged: " + TwinStage.wrong(level, house));
        var at0 = CORNER.offset(2, 1, 2);
        var chest = ChestBlock.getContainer((ChestBlock) level.getBlockState(at0).getBlock(), level.getBlockState(at0), level, at0, true);
        TwinStage.check(chest != null, "No chest in the house");
        // The second half of the pair is the one that breaks.
        int slot = 27;
        for (var e : STORE.entrySet()) chest.setItem(slot++, new ItemStack(TwinStage.item(e.getKey()), e.getValue()));
        for (int i = 0; i < crew.size(); i++) {
            var p = body(server, crew.get(i));
            var at = CORNER.offset(-3 + i * 3, 0, 16);
            while (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) at = at.above();
            TwinStage.put(p, at);
            TwinStage.tools(p);
        }
        SchematicArchive archive = archive();
        if (CASE.equals("all")) {
            var spec2 = BlastHousePlan.hut();
            var floor = new HashMap<BlockPos, String>();
            spec2.blocks().forEach((at, text) -> { if (at.getY() == 0) floor.put(at, text); });
            hut = TwinStage.order(server, spec2, CORNER.offset(20, 0, -2), floor);
            for (var at : BlockPos.betweenClosed(hut.origin(), hut.far())) level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
            TwinStage.raise(level, hut);
            TwinStage.receipt(archive, hut);
            for (var agent : crew) TwinStage.give(body(server, agent), "spruce_log", 8);
        }
        var done = new java.util.BitSet();
        done.set(0, house.plan().targets.size());
        archive.record(new SchematicArchive.Site(house.plan().fingerprint, house.plan().name, CORNER.getX(), CORNER.getY(), CORNER.getZ(),
                spec.w(), spec.h(), spec.l(), house.plan().targets.size(), SchematicArchive.encode(done), List.of(), true, false));
        own();
        for (var at : BlockPos.betweenClosed(CORNER.offset(-6, -5, -6), CORNER.offset(BlastHousePlan.WIDE + 5, -1, BlastHousePlan.DEEP + 5)))
            if (level.getBlockState(at).isFaceSturdy(level, at, Direction.UP)) ground.put(at.immutable(), level.getBlockState(at));
        before = TwinStage.survey(level, house);
        LOG.info("LAB_STAGE case={} seed={} house={} targets={} origin={}", CASE, SEED, house.plan().name, house.plan().targets.size(), CORNER.toShortString());
    }

    private void blasts(ServerLevel level) {
        creeper(level, CORNER.offset(3, 0, 0), 0.2);
        if (CASE.equals("one")) return;
        creeper(level, CORNER.offset(10, 0, 8), 0);
        creeper(level, CORNER.offset(1, 5, 8), 0);
    }

    private void creeper(ServerLevel level, BlockPos at, double toward) {
        while (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) at = at.above();
        var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
        TwinStage.check(creeper != null, "No creeper");
        creeper.snapTo(Vec3.atBottomCenterOf(at).add(0, 0, toward));
        creeper.setNoAi(true);
        creeper.ignite();
        TwinStage.check(level.addFreshEntity(creeper), "Failed to prime a creeper");
        creepers.add(creeper);
    }

    /** Natural ground that a blast opened and nobody has closed. What it is closed with is for the crater scenes to judge. */
    private List<String> holes(ServerLevel level) {
        var open = new ArrayList<String>();
        for (var at : ground.keySet())
            if (!level.getBlockState(at).isFaceSturdy(level, at, Direction.UP)) open.add(at.subtract(CORNER).toShortString().replace(" ", ""));
        return open;
    }

    /** Where the contents of the chests are now: had > in a chest / in somebody's pack / lying on the ground. */
    private String stock(MinecraftServer server, ServerLevel level) {
        var chests = chests(level);
        var packs = new TreeMap<String, Integer>();
        for (var agent : crew) {
            var p = body(server, agent);
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) count(packs, p.getInventory().getItem(i));
        }
        var loose = new TreeMap<String, Integer>();
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(CORNER).inflate(32))) count(loose, drop.getItem());
        var out = new LinkedHashMap<String, String>();
        STORE.keySet().stream().sorted().forEach(id -> out.put(id, STORE.get(id) + ">" + chests.getOrDefault(id, 0) + "/" + packs.getOrDefault(id, 0)
                + "/" + loose.getOrDefault(id, 0)));
        return out + " loose=" + loose;
    }

    private Map<String, Integer> chests(ServerLevel level) {
        var chests = new TreeMap<String, Integer>();
        for (var at : BlockPos.betweenClosed(CORNER, CORNER.offset(BlastHousePlan.WIDE, 3, BlastHousePlan.DEEP)))
            if (level.getBlockEntity(at) instanceof ChestBlockEntity chest)
                for (int i = 0; i < chest.getContainerSize(); i++) count(chests, chest.getItem(i));
        return chests;
    }

    private static void count(Map<String, Integer> into, ItemStack stack) {
        if (!stack.isEmpty()) into.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(), stack.getCount(), Integer::sum);
    }

    private SchematicArchive archive() {
        try {
            var method = AgentManager.class.getDeclaredMethod("schematicArchive");
            method.setAccessible(true);
            return (SchematicArchive) method.invoke(manager);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static EntityPlayerMPFake body(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }
}
