package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * One night at a small settlement: a finished cottage and a finished home, a lodge that is going up, residents with mixed
 * gear at their ordinary work, and creepers that come from every side. A creeper appears the way nature puts one there: in
 * the dark and the open, at least 24 blocks from everybody. After the staging the scene only watches. For each explosion it
 * writes down how far the nearest building was, what it took and what its target was doing.
 * {@code -PlabSeed -PlabCrew -PlabTicks -PlabCreepers} (0 for a night without any) {@code -PlabEvery -PlabNatural=1}
 * (the game's own spawning of every kind of mob instead) {@code -PlabCharged=1} (every fifth is charged).
 */
public final class CreeperSiegeProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final long SEED = Long.getLong("olympus.test.labSeed", 1);
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 14);
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 7_000);
    private static final int CREEPERS = Integer.getInteger("olympus.test.labCreepers", 36);
    private static final int EVERY = Integer.getInteger("olympus.test.labEvery", 180);
    private static final boolean NATURAL = "1".equals(System.getProperty("olympus.test.labNatural"));
    private static final boolean CHARGED = "1".equals(System.getProperty("olympus.test.labCharged"));
    private static final float RATE = Float.parseFloat(System.getProperty("olympus.test.labRate", "400"));
    private static final int JOIN = 3_000, NEAR = 8, BOX = 5, AROUND = 44;
    /** The names under which somebody works on the site. */
    private static final java.util.Set<String> SITE = java.util.Set.of("worker", "schematic", "build", "building");
    private static final BlockPos HOME = TwinStage.LODGE.offset(40, 0, 14);

    /** A lit creeper as it was on the last tick, and the blocks round it. */
    private static final class Fuse {
        Creeper creeper;
        Vec3 at;
        float swell;
        boolean charged;
        String target = "nobody";
        Entity prey;
        Map<BlockPos, BlockState> around = Map.of();
    }

    private record Place(String name, BlockPos from, BlockPos to) {}

    private final List<Agent> crew = Roster.SLOTS.subList(0, Math.clamp(CREW, 3, Roster.SLOTS.size())).stream().map(s -> new Agent(s, s)).toList();
    private final Random random = new Random(SEED * 101 + 17);
    private final List<Place> places = new ArrayList<>();
    private final Map<Creeper, Fuse> fuses = new IdentityHashMap<>();
    private final Map<Agent, ArrayDeque<Vec3>> tracks = new HashMap<>();
    private final Map<Agent, Integer> deaths = new HashMap<>();
    private final Map<String, Integer> causes = new TreeMap<>(), doing = new TreeMap<>(), killers = new TreeMap<>();
    private final List<String> blasts = new ArrayList<>();
    private AgentManager manager;
    private Reflexes reflexes;
    private Tasks tasks;
    private TwinStage.Order lodge, cottage;
    private boolean called;
    private int waited, ticks, spawned, near, onBuilding, ground, hurtBuildings, lit, litNear, killed, before, blastDeaths, charged;
    private long nanos, worst;
    /** Every tick of every resident: what the job was, and what a reflex took from it. */
    private final Map<String, Integer> jobs = new TreeMap<>(), taken = new TreeMap<>();
    /** The home's front door stands open when the night begins. Who shuts it, who gets in or out, and who is kept in. */
    private final Map<Agent, Integer> kept = new HashMap<>();
    private boolean doorOpen = true;
    private int shuts, shutOn, opens, entered, left, keptIn, mobsIn;
    private final java.util.Set<Agent> indoors = new java.util.HashSet<>();

    @Override public int limit() { return BUDGET + JOIN + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 4, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), TwinStage.LODGE.offset(6, 0, 26), 0, 0));
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (lodge == null) {
            TwinStage.check(++waited < JOIN, "The crew did not join: " + list.getPlayerCount() + " of " + crew.size());
            if (!SiteStage.here(server, crew)) return false;
            stage(server, level);
            return false;
        }
        ticks++;
        long spent = server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        nanos += spent;
        worst = Math.max(worst, spent);
        if (!NATURAL && spawned < CREEPERS && ticks % EVERY == 0) appear(level);
        watch(server, level);
        if (ticks % 1_000 == 0) LOG.info("SIEGE tick={} stands={} blasts={} near={} deaths={} killed={} mspt={}", ticks, TwinStage.standing(level, lodge),
                blasts.size(), near, dead(server), killed, mspt());
        if (ticks < BUDGET) return false;
        result(server, level);
        return true;
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        manager = TwinSitesProbe.field(Olympus.class, null, "manager");
        reflexes = TwinSitesProbe.field(AgentManager.class, manager, "reflexes");
        tasks = StockProbe.tasks();
        lodge = TwinStage.lodge(server);
        var whole = TwinPlans.cottage();
        cottage = TwinStage.order(server, whole, TwinStage.COTTAGE, whole.blocks());
        TwinStage.clutter(level, SEED);
        TwinStage.supplies(level, true);
        TwinStage.raise(level, lodge);
        TwinStage.raise(level, cottage);
        home(level);
        var bodies = crew.stream().map(a -> SiteStage.player(server, a)).toList();
        TwinStage.gather(level, bodies, SEED);
        for (int i = 0; i < bodies.size(); i++) {
            kit(bodies.get(i), i);
            deaths.put(crew.get(i), deaths(bodies.get(i)));
            tracks.put(crew.get(i), new ArrayDeque<>());
        }
        places.add(new Place("site", lodge.origin(), lodge.far()));
        places.add(new Place("cottage", cottage.origin(), cottage.far()));
        places.add(new Place("home", HOME, HOME.offset(6, 5, 6)));
        SchematicArchive archive = archive();
        archive.record(new SchematicArchive.Site(cottage.plan().fingerprint, cottage.plan().name, cottage.origin().getX(), cottage.origin().getY(),
                cottage.origin().getZ(), whole.w(), whole.h(), whole.l(), cottage.plan().targets.size(), SchematicArchive.encode(all(cottage.plan().targets.size())),
                List.of(), true, false));
        TwinStage.receipt(archive, lodge);
        before = TwinStage.standing(level, lodge);
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 13_000);
        if (NATURAL) level.getGameRules().set(GameRules.SPAWN_MOBS, true, server);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Creeper c) {
                killed++;
                killers.merge(source.getEntity() == null ? source.getMsgId() : source.getEntity().getScoreboardName(), 1, Integer::sum);
                LOG.info("SIEGE killed tick={} by={} at={} wall={}", ticks, source.getEntity() == null ? source.getMsgId()
                        : source.getEntity().getScoreboardName(), c.blockPosition().toShortString(), one(wall(level, c.position())));
            } else if (entity instanceof EntityPlayerMPFake p) {
                var agent = crew.stream().filter(a -> a.id().equals(p.getUUID())).findFirst().orElseThrow();
                String cause = source.getEntity() == null ? source.getMsgId() : Combat.name(source.getEntity()) + "/" + source.getMsgId();
                causes.merge(cause, 1, Integer::sum);
                if (source.getEntity() instanceof Creeper) blastDeaths++;
                LOG.info("SIEGE death tick={} agent={} cause={} at={} doing={}", ticks, agent.alias(), cause, p.blockPosition().toShortString(), state(agent));
            }
        });
        LOG.info("SIEGE start seed={} crew={} stands={}/{} budget={} creepers={} every={} natural={} waited={}", SEED, crew.size(), before,
                lodge.plan().targets.size(), BUDGET, CREEPERS, EVERY, NATURAL, waited);
        server.tickRateManager().setTickRate(RATE);
    }

    private static BitSet all(int count) {
        var bits = new BitSet(count);
        bits.set(0, count);
        return bits;
    }

    /** A finished starter house of the settlement, so that the residents have a home to come back to. */
    private void home(ServerLevel level) {
        var plan = Blueprint.cottage("hearth", 7, 7, "oak", 0);
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (var b : plan.blocks()) blocks.put(new BlockPos(b.x(), b.y(), b.z()), b.role() == Blueprint.Role.DOOR
                ? "minecraft:oak_door[facing=south,open=true,half=" + (b.y() == 0 ? "lower" : "upper") + "]" : "minecraft:" + b.item());
        for (var b : plan.blocks()) if (b.role() == Blueprint.Role.DOOR && b.y() == 0)
            blocks.put(new BlockPos(b.x(), 1, b.z()), "minecraft:oak_door[facing=south,open=true,half=upper]");
        SiteStage.stand(level, HOME, blocks);
        tasks.settlement.record(new ProjectJournal.Entry(1, "Hearth house", "built", HOME.getX(), HOME.getY(), HOME.getZ(), 7, 7,
                List.of("Atlas", "Hermes", "Athena"), plan.blocks(), IntStream.range(0, plan.blocks().size()).boxed().toList()));
    }

    /** Some have a bow and a shield, some only a sword, some nothing but their tools. */
    private static void kit(EntityPlayerMPFake p, int i) {
        p.getInventory().clearContent();
        if (i % 4 <= 1) TwinStage.give(p, "iron_sword", 1);
        for (var id : List.of("iron_pickaxe", "stone_shovel")) TwinStage.give(p, id, 1);
        if (i % 4 != 3) TwinStage.give(p, "stone_axe", 1);
        TwinStage.give(p, "bread", 24);
        if (i % 4 == 0) {
            TwinStage.give(p, "bow", 1);
            TwinStage.give(p, "arrow", 48);
        }
        if (i % 4 <= 1) TwinStage.give(p, "shield", 1);
        if (i % 4 == 0) TwinStage.give(p, "iron_chestplate", 1);
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    /** One more in the dark, no nearer to anybody than nature allows and no further than a walk from the houses. */
    private void appear(ServerLevel level) {
        for (int i = 0; i < 80; i++) {
            var place = places.get(random.nextInt(places.size()));
            int x = place.from.getX() - AROUND + random.nextInt(place.to.getX() - place.from.getX() + 2 * AROUND);
            int z = place.from.getZ() - AROUND + random.nextInt(place.to.getZ() - place.from.getZ() + 2 * AROUND);
            var at = new BlockPos(x, TwinStage.FLOOR, z);
            level.getChunk(x >> 4, z >> 4);
            if (!level.getBlockState(at).isAir() || !level.getBlockState(at.above()).isAir() || !level.getBlockState(at.below()).isSolidRender()
                    || !level.canSeeSky(at) || level.getBrightness(LightLayer.BLOCK, at) > 0) continue;
            var feet = Vec3.atBottomCenterOf(at);
            if (level.players().stream().anyMatch(p -> p.distanceToSqr(feet) < 24 * 24) || wall(level, feet) < 6) continue;
            var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.NATURAL);
            TwinStage.check(creeper != null, "No creeper");
            creeper.snapTo(feet, random.nextFloat() * 360, 0);
            TwinStage.check(level.addFreshEntity(creeper), "No room for a creeper");
            if (CHARGED && spawned % 5 == 4) {
                // A bolt charges it the way a storm would.
                var bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.EVENT);
                TwinStage.check(bolt != null, "No lightning");
                creeper.thunderHit(level, bolt);
                creeper.setHealth(creeper.getMaxHealth());
                creeper.clearFire();
                charged++;
            }
            spawned++;
            LOG.info("SIEGE appears tick={} at={} wall={}", ticks, at.toShortString(), one(wall(level, feet)));
            return;
        }
    }

    // ---- Watching ----

    private void watch(MinecraftServer server, ServerLevel level) {
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            if (p == null) continue;
            var track = tracks.get(agent);
            track.addLast(p.position());
            if (track.size() > 20) track.removeFirst();
            String skill = tasks.busy(agent) ? tasks.skill(agent) : "idle", reflex = reflexes.state(agent);
            if (reflex.isEmpty()) jobs.merge(skill, 1, Integer::sum);
            else taken.merge(skill + "/" + (reflex.contains("creeper") ? reflex.contains("going out") ? "sortie" : "creeper"
                    : reflex.split(" · ")[0].replaceAll("survival |[0-9/]+", "").strip()), 1, Integer::sum);
            if (ticks % 20 == 0) doing.merge(reflexes.state(agent).isEmpty() ? tasks.busy(agent) ? "work" : "idle"
                    : reflexes.state(agent).replaceAll(" to .*| \\d+/\\d+", ""), 1, Integer::sum);
        }
        door(server, level);
        var yard = new AABB(Vec3.atLowerCornerOf(TwinStage.LODGE.offset(-96, -20, -96)), Vec3.atLowerCornerOf(TwinStage.LODGE.offset(140, 60, 120)));
        for (var c : level.getEntitiesOfClass(Creeper.class, yard, Entity::isAlive)) {
            float swell = c.getSwelling(1);
            var fuse = fuses.get(c);
            if (swell <= 0) {
                if (fuse != null) fuses.remove(c);
                continue;
            }
            if (fuse == null) {
                fuses.put(c, fuse = new Fuse());
                fuse.creeper = c;
                lit++;
                double wall = wall(level, c.position());
                if (wall <= NEAR) litNear++;
                LOG.info("SIEGE lit tick={} at={} wall={} target={}", ticks, c.blockPosition().toShortString(), one(wall), target(server, level, c));
            }
            fuse.at = c.position();
            fuse.swell = swell;
            fuse.charged = c.isPowered();
            fuse.prey = c.getTarget();
            fuse.target = target(server, level, c);
            if (swell > .7f) {
                int box = c.isPowered() ? 2 * BOX : BOX;
                var around = new HashMap<BlockPos, BlockState>();
                for (var at : BlockPos.betweenClosed(c.blockPosition().offset(-box, -box, -box), c.blockPosition().offset(box, box, box))) {
                    var state = level.getBlockState(at);
                    if (!state.isAir() && state.getFluidState().isEmpty()) around.put(at.immutable(), state);
                }
                fuse.around = around;
            }
        }
        for (var fuse : List.copyOf(fuses.values())) {
            if (fuse.creeper.isAlive()) continue;
            fuses.remove(fuse.creeper);
            if (fuse.creeper.getRemovalReason() == Entity.RemovalReason.DISCARDED && fuse.swell > .8f) blast(level, fuse);
        }
    }

    /** The hearth house through the night: its door and everybody who is in there. */
    private void door(MinecraftServer server, ServerLevel level) {
        var room = new AABB(HOME.getX() + 1, HOME.getY() - 1, HOME.getZ() + 1, HOME.getX() + 6, HOME.getY() + 4, HOME.getZ() + 6);
        var now = new java.util.HashSet<Agent>();
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            if (p != null && p.isAlive() && room.contains(p.position())) now.add(agent);
        }
        for (var agent : now) if (indoors.add(agent)) entered++;
        left += (int) indoors.stream().filter(a -> !now.contains(a)).count();
        indoors.retainAll(now);
        boolean open = BlockPos.betweenClosedStream(HOME, HOME.offset(6, 0, 6)).map(level::getBlockState)
                .anyMatch(s -> s.is(net.minecraft.tags.BlockTags.WOODEN_DOORS) && s.getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
        if (open != doorOpen) {
            if (open) opens++;
            else {
                shuts++;
                shutOn += now.size();
            }
            LOG.info("SIEGE door tick={} open={} inside={}", ticks, open, now.stream().map(a -> a.alias() + " \"" + state(a) + "\"").toList());
        }
        doorOpen = open;
        for (var agent : crew) {
            int stay = !open && now.contains(agent) ? kept.merge(agent, 1, Integer::sum) : 0;
            if (stay == 0) kept.remove(agent);
            keptIn = Math.max(keptIn, stay);
        }
        if (ticks % 20 == 0 && !level.getEntitiesOfClass(Creeper.class, room, Entity::isAlive).isEmpty()) mobsIn += 20;
    }

    private void blast(ServerLevel level, Fuse fuse) {
        int walls = 0, soil = 0;
        double wall = Double.MAX_VALUE;
        String nearest = "none";
        for (var cell : fuse.around.entrySet()) {
            boolean built = built(cell.getKey(), cell.getValue());
            if (level.getBlockState(cell.getKey()).isAir()) {
                if (built) walls++;
                else soil++;
            }
        }
        for (var place : places) {
            double d = distance(place, level, fuse.at, fuse.around);
            if (d < wall) {
                wall = d;
                nearest = place.name;
            }
        }
        if (wall <= NEAR) near++;
        onBuilding += walls;
        ground += soil;
        if (walls > 0) hurtBuildings++;
        String line = "tick=" + ticks + " at=" + BlockPos.containing(fuse.at).toShortString().replace(" ", "") + " nearest=" + nearest + " wall=" + one(wall)
                + " lostBuilding=" + walls + " lostGround=" + soil + " charged=" + fuse.charged + " target=" + fuse.target
                + " survived=" + (fuse.prey == null || fuse.prey.isAlive());
        blasts.add(line);
        LOG.info("SIEGE blast {}", line);
    }

    /** The one it is after, how far off, and what that one is doing. */
    private String target(MinecraftServer server, ServerLevel level, Creeper c) {
        var prey = c.getTarget();
        if (!(prey instanceof EntityPlayerMPFake p)) return prey == null ? "nobody" : Combat.name(prey);
        var agent = crew.stream().filter(a -> a.id().equals(p.getUUID())).findFirst().orElse(null);
        if (agent == null) return "stranger";
        var track = tracks.get(agent);
        double moved = track.isEmpty() ? 0 : track.getFirst().distanceTo(p.position());
        int pack = 0;
        for (int i = 0; i < 36; i++) if (!p.getInventory().getItem(i).isEmpty()) pack++;
        return agent.alias() + "[" + one(p.distanceTo(c)) + " hp=" + one(p.getHealth()) + " moved=" + one(moved) + " pack=" + pack
                + (p.isSleeping() ? " asleep" : "") + (p.isBlocking() ? " shield" : "") + (p.getY() > TwinStage.FLOOR + 1.5 ? " up=" + one(p.getY() - TwinStage.FLOOR) : "")
                + " wall=" + one(wall(level, p.position())) + " \"" + state(agent) + "\"]";
    }

    private String state(Agent agent) { return reflexes.state(agent).isEmpty() ? tasks.state(agent) : reflexes.state(agent); }

    /** Part of a drawing or of the home, and not a tree or a stone that happens to stand in the yard. */
    private boolean built(BlockPos at, BlockState state) {
        for (var order : List.of(lodge, cottage)) if (order.spec().blocks().containsKey(at.subtract(order.origin()))) return true;
        var rel = at.subtract(HOME);
        return rel.getX() >= 0 && rel.getX() < 7 && rel.getZ() >= 0 && rel.getZ() < 7 && rel.getY() >= -1 && !state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK);
    }

    /** Distance to the nearest block of any building that stands. */
    private double wall(ServerLevel level, Vec3 from) {
        double nearest = Double.MAX_VALUE;
        for (var place : places) nearest = Math.min(nearest, distance(place, level, from, Map.of()));
        return nearest;
    }

    /** Over the box of the place, or over what stood a moment before within reach of a blast. */
    private double distance(Place place, ServerLevel level, Vec3 from, Map<BlockPos, BlockState> before) {
        double best = Double.MAX_VALUE;
        for (var cell : before.entrySet()) if (inside(place, cell.getKey()) && built(cell.getKey(), cell.getValue()))
            best = Math.min(best, Math.sqrt(new AABB(cell.getKey()).distanceToSqr(from)));
        if (best < Double.MAX_VALUE) return best;
        return Math.sqrt(new AABB(Vec3.atLowerCornerOf(place.from), Vec3.atLowerCornerOf(place.to.offset(1, 1, 1))).distanceToSqr(from));
    }

    private static boolean inside(Place place, BlockPos at) {
        return at.getX() >= place.from.getX() && at.getX() <= place.to.getX() && at.getZ() >= place.from.getZ() && at.getZ() <= place.to.getZ();
    }

    // ---- The end ----

    private void result(MinecraftServer server, ServerLevel level) {
        for (var line : blasts) LOG.info("SIEGE_BLAST {}", line);
        LOG.info("SIEGE_DOING {}", doing);
        LOG.info("SIEGE_KILLS {}", killers);
        LOG.info("SIEGE_JOBS {}", jobs);
        LOG.info("SIEGE_TAKEN {}", taken);
        int building = jobs.entrySet().stream().filter(e -> SITE.contains(e.getKey())).mapToInt(Map.Entry::getValue).sum();
        int lost = taken.entrySet().stream().filter(e -> SITE.contains(e.getKey().split("/")[0])).mapToInt(Map.Entry::getValue).sum();
        LOG.info("LAB_RESULT siegework seed={} building={} lost={} lostSortie={} watch={} doorShut={} insideWhenShut={} doorOpened={} entered={} left={}"
                        + " longestShutIn={} creeperIndoors={}", SEED, building, lost, taken.entrySet().stream().filter(e -> SITE.contains(e.getKey().split("/")[0])
                        && e.getKey().endsWith("/sortie")).mapToInt(Map.Entry::getValue).sum(), jobs.getOrDefault("watch", 0), shuts, shutOn, opens, entered, left,
                keptIn, mobsIn);
        int now = TwinStage.standing(level, lodge);
        LOG.info("LAB_RESULT siege seed={} crew={} ticks={} appeared={} charged={} lit={} litNear={} blasts={} near8={} hurtBuildings={} lostBuilding={} lostGround={} killed={}"
                        + " deaths={} blastDeaths={} causes={} placed={} cottageWrong={} mspt={} worst={}", SEED, crew.size(), ticks, spawned, charged, lit, litNear,
                blasts.size(), near, hurtBuildings, onBuilding, ground, killed, dead(server), blastDeaths, causes, now - before,
                TwinStage.wrong(level, cottage).size(), mspt(), worst / 1_000_000);
    }

    private int dead(MinecraftServer server) { return crew.stream().mapToInt(a -> deaths(SiteStage.player(server, a)) - deaths.get(a)).sum(); }

    private static int deaths(EntityPlayerMPFake p) { return p == null ? 0 : p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS)); }

    private String mspt() { return String.format(Locale.ROOT, "%.2f", nanos / 1e6 / Math.max(1, ticks)); }

    private static String one(double value) { return String.format(Locale.ROOT, "%.1f", value); }

    private SchematicArchive archive() {
        try {
            var method = AgentManager.class.getDeclaredMethod("schematicArchive");
            method.setAccessible(true);
            return (SchematicArchive) method.invoke(manager);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
