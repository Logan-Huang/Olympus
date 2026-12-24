package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import carpet.patches.FakeClientConnection;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * Creepers right at the wall of a finished home, in the situations where one can go off there. Every case has its own house,
 * far from the others, and all run side by side. A round puts house, people and creepers in place and then only watches.
 * <ul>
 * <li>{@code scaffold}: two unarmed builders with full packs on pillars two high in front of the house, three creepers.</li>
 * <li>{@code follow}: an unarmed resident on the way home through the open door, a creeper eight blocks behind.</li>
 * <li>{@code along}: an unarmed resident at the wall, a creeper that comes along it.</li>
 * <li>{@code armed}: the same with a stone sword, and two creepers.</li>
 * <li>{@code corner}: an unarmed resident between the wall and a stone wall, a creeper from the open side.</li>
 * <li>{@code player}: a person who stands still at the wall, two armed residents at leisure twenty blocks off.</li>
 * <li>{@code alone}: the same person with nobody about.</li>
 * <li>{@code indoors}: one asleep and one unarmed in the house, its door open, a creeper in front of it.</li>
 * </ul>
 * {@code -PlabCase=name,name -PlabSeed -PlabRounds=6 -PlabTicks=500} (each round).
 */
public final class CreeperWallProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase",
            "scaffold,follow,along,armed,corner,player,alone,indoors").split(","));
    private static final long SEED = Long.getLong("olympus.test.labSeed", 1);
    private static final int ROUNDS = Integer.getInteger("olympus.test.labRounds", 6), BUDGET = Integer.getInteger("olympus.test.labTicks", 500);
    /** Longer than any sighting is remembered, so that one round knows nothing of the last. */
    private static final int PAUSE = 200;
    private static final int JOIN = 4_000, NEAR = 8, SPACING = 112, YARD = 14;

    /** Somebody at work on one spot. Walks there when it is not there, and leaves it whenever danger asks. */
    private static final class Post implements Skill {
        private final Walk walk;
        private boolean there;

        Post(BlockPos goal) { walk = goal == null ? null : new Walk(goal, 1.2); }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (walk != null && !there && walk.tick(p) != Outcome.RUNNING) {
                there = true;
                walk.stop(p);
            }
            if (walk == null || there) Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }

        @Override public String detail() { return walk == null || there ? "working at the wall" : "walking home"; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
        @Override public boolean canResumeAway() { return true; }
        @Override public void stop(EntityPlayerMPFake p) { if (walk != null) walk.stop(p); }
    }

    private static final class Scene {
        final String name;
        final BlockPos home;
        final List<Agent> crew = new ArrayList<>();
        final List<BlockPos> from = new ArrayList<>();
        final List<Creeper> creepers = new ArrayList<>();
        final Map<BlockPos, BlockState> stands = new HashMap<>();
        EntityPlayerMPFake person;
        int blasts, near, deaths, personDeaths, killed, lostHouse, lostGround, lit, hurtRounds;

        Scene(String name, BlockPos home) {
            this.name = name;
            this.home = home;
        }

        /** So many blocks off the wall with the door, which is at x = 3. */
        BlockPos door(int x, int off) { return home.offset(x, 0, -off); }
        AABB box() { return new AABB(home.getX(), home.getY() - 1, home.getZ(), home.getX() + 7, home.getY() + 6, home.getZ() + 7); }
    }

    private final List<Scene> scenes = new ArrayList<>();
    private final Map<Creeper, String> fuses = new IdentityHashMap<>();
    private final Map<Creeper, Float> swells = new IdentityHashMap<>();
    private final Random random = new Random(SEED * 7919 + 5);
    private final List<String> blasts = new ArrayList<>();
    private Reflexes reflexes;
    private Blueprint plan;
    private Map<BlockPos, String> house;
    private boolean called, staged, running;
    private int waited, round, ticks, pause, persons;

    @Override public int limit() { return JOIN + ROUNDS * (BUDGET + PAUSE + 1_500) + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            int next = 0;
            for (var name : CASES) {
                var scene = new Scene(name, new BlockPos(300 + SPACING * scenes.size(), SiteStage.FLOOR, 300));
                for (int i = 0; i < hands(name); i++) scene.crew.add(new Agent(Roster.SLOTS.get(next), Roster.SLOTS.get(next++)));
                scenes.add(scene);
            }
            for (var agent : crew()) command.accept("spawn " + agent.alias());
            return false;
        }
        if (!staged) {
            SiteStage.check(++waited < JOIN, "The residents did not join");
            if (!SiteStage.here(server, crew())) return false;
            stage(server, level, command);
            staged = true;
            return false;
        }
        if (!running) {
            if (++pause < PAUSE) return false;
            SiteStage.check(pause < PAUSE + 1_500, "Somebody did not come back, or the ground is not awake");
            if (!SiteStage.here(server, crew()) || scenes.stream().anyMatch(s -> !level.isPositionEntityTicking(s.home)
                    || s.from.stream().anyMatch(at -> !level.isPositionEntityTicking(at)))) return false;
            for (var scene : scenes) begin(server, level, scene);
            running = true;
            ticks = 0;
            LOG.info("WALL round={} starts waited={}", round, pause);
            return false;
        }
        ticks++;
        for (var scene : scenes) watch(server, level, scene);
        if (ticks < BUDGET) return false;
        for (var scene : scenes) end(server, level, scene);
        running = false;
        pause = 0;
        if (++round < ROUNDS) {
            for (var scene : scenes) place(server, level, scene);
            return false;
        }
        for (var line : blasts) LOG.info("WALL_BLAST {}", line);
        int near = 0, lost = 0, deaths = 0;
        for (var s : scenes) {
            LOG.info("LAB_RESULT wall case={} seed={} rounds={} creepers={} lit={} blasts={} near8={} hurtRounds={} lostHouse={} lostGround={} killed={} deaths={} personDeaths={}",
                    s.name, SEED, ROUNDS, s.from.size() * ROUNDS, s.lit, s.blasts, s.near, s.hurtRounds, s.lostHouse, s.lostGround, s.killed, s.deaths, s.personDeaths);
            near += s.near;
            lost += s.lostHouse;
            deaths += s.deaths + s.personDeaths;
        }
        LOG.info("LAB_RESULT walls seed={} rounds={} near8={} lostHouse={} deaths={}", SEED, ROUNDS, near, lost, deaths);
        return true;
    }

    private List<Agent> crew() { return scenes.stream().flatMap(s -> s.crew.stream()).toList(); }

    private static int hands(String name) {
        return switch (name) {
            case "scaffold", "player", "indoors" -> 2;
            case "alone" -> 0;
            case "follow", "along", "armed", "corner" -> 1;
            default -> throw new IllegalArgumentException("No such case: " + name);
        };
    }

    private void stage(MinecraftServer server, ServerLevel level, Consumer<String> command) {
        AgentManager manager = TwinSitesProbe.field(Olympus.class, null, "manager");
        reflexes = TwinSitesProbe.field(AgentManager.class, manager, "reflexes");
        plan = Blueprint.cottage("hearth", 7, 7, "oak", 0);
        house = new LinkedHashMap<>();
        for (var b : plan.blocks()) house.put(new BlockPos(b.x(), b.y(), b.z()), b.role() == Blueprint.Role.DOOR
                ? "minecraft:oak_door[facing=south,open=true,half=" + (b.y() == 0 ? "lower" : "upper") + "]" : "minecraft:" + b.item());
        for (var b : plan.blocks()) if (b.role() == Blueprint.Role.DOOR && b.y() == 0) {
            house.put(new BlockPos(b.x(), 1, b.z()), "minecraft:oak_door[facing=south,open=true,half=upper]");
            LOG.info("WALL door of the plan at {} {}", b.x(), b.z());
        }
        for (var agent : crew()) command.accept("mode " + agent.alias() + " manual");
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
        for (var scene : scenes) {
            StockProbe.tasks().settlement.record(new ProjectJournal.Entry(1, "Hearth house", "built", scene.home.getX(), scene.home.getY(), scene.home.getZ(), 7, 7,
                    List.of("Atlas", "Hermes", "Athena"), plan.blocks(), IntStream.range(0, plan.blocks().size()).boxed().toList()));
            place(server, level, scene);
        }
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            var scene = scenes.stream().min(java.util.Comparator.comparingDouble(s -> s.home.distToCenterSqr(entity.position()))).orElseThrow();
            if (entity instanceof Creeper) scene.killed++;
            else if (entity instanceof EntityPlayerMPFake p) {
                boolean person = p == scene.person;
                if (person) scene.personDeaths++;
                else scene.deaths++;
                LOG.info("WALL death case={} round={} tick={} who={} cause={}", scene.name, round, ticks, p.getScoreboardName(), source.getMsgId());
            } else return;
            LOG.info("WALL died case={} round={} tick={} what={} by={} at={}", scene.name, round, ticks, Combat.name(entity),
                    source.getEntity() == null ? source.getMsgId() : source.getEntity().getScoreboardName(), entity.blockPosition().toShortString());
        });
        server.tickRateManager().setTickRate(400);
    }

    /** House and ground as they were, everybody where the next round begins, and nothing in the way of the last one. */
    private void place(MinecraftServer server, ServerLevel level, Scene s) {
        var area = s.box().inflate(YARD * 3, 20, YARD * 3);
        for (var creeper : s.creepers) if (creeper.isAlive()) creeper.discard();
        s.creepers.clear();
        level.getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard);
        for (var at : BlockPos.betweenClosed(s.home.offset(-YARD, 0, -YARD), s.home.offset(6 + YARD, 7, 6 + YARD))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            if (!level.getBlockState(at).isAir() && !house.containsKey(at.subtract(s.home))) level.setBlock(at, SiteStage.state("minecraft:air"), 2 | 16);
        }
        for (var at : BlockPos.betweenClosed(s.home.offset(-YARD, -6, -YARD), s.home.offset(6 + YARD, -1, 6 + YARD)))
            level.setBlock(at, SiteStage.state(at.getY() == SiteStage.FLOOR - 1 ? "minecraft:grass_block" : "minecraft:dirt"), 2 | 16);
        SiteStage.stand(level, s.home, house);
        switch (s.name) {
            case "scaffold" -> {
                for (int x : new int[]{1, 5}) for (int y = 0; y < 2; y++) level.setBlock(s.door(x, 2).above(y), SiteStage.state("minecraft:cobblestone"), 2 | 16);
            }
            case "corner" -> {
                for (int off = 1; off <= 6; off++) for (int y = 0; y < 3; y++) level.setBlock(s.door(1, off).above(y), SiteStage.state("minecraft:cobblestone"), 2 | 16);
            }
            default -> {}
        }
        s.stands.clear();
        for (var at : BlockPos.betweenClosed(s.home.offset(-YARD, -5, -YARD), s.home.offset(6 + YARD, 7, 6 + YARD))) {
            var state = level.getBlockState(at);
            if (!state.isAir()) s.stands.put(at.immutable(), state);
        }
        s.from.clear();
        int side = random.nextBoolean() ? 1 : -1, shift = random.nextInt(5) - 2;
        switch (s.name) {
            case "scaffold" -> s.from.addAll(List.of(s.door(3 + shift, 14), s.door(-8, 9 + shift), s.door(14, 9 - shift)));
            case "follow" -> s.from.add(s.door(3 + shift, 34));
            case "along" -> s.from.add(s.door(3 + side * 11, 1 + Math.abs(shift)));
            case "armed" -> s.from.addAll(List.of(s.door(3 + side * 11, 1 + Math.abs(shift)), s.door(3 + shift, 13)));
            case "corner" -> s.from.add(s.door(13, 3 + shift));
            case "player", "alone" -> s.from.add(s.door(3 + 3 * shift, 14));
            default -> s.from.add(s.door(3 + 2 * shift, 9));
        }
        for (int i = 0; i < s.crew.size(); i++) if (SiteStage.player(server, s.crew.get(i)) != null) seat(server, s, i);
        if (s.name.equals("player") || s.name.equals("alone")) person(server, level, s);
    }

    private BlockPos seat(Scene s, int i) {
        return switch (s.name) {
            case "scaffold" -> s.door(i == 0 ? 1 : 5, 2).above(2);
            case "follow" -> s.door(3, 26);
            case "along", "armed" -> s.door(3, 1);
            case "corner" -> s.door(2, 1);
            case "player" -> s.door(i == 0 ? -16 : 22, 12);
            default -> room(s, i);
        };
    }

    /** Free cells of the room, the one furthest from the door first. */
    private BlockPos room(Scene s, int i) {
        var free = BlockPos.betweenClosedStream(new BlockPos(1, 0, 1), new BlockPos(5, 0, 5)).map(BlockPos::immutable)
                .filter(at -> !house.containsKey(at) && !house.containsKey(at.above())).sorted(java.util.Comparator.comparingInt(at -> at.getZ() * 10 + Math.abs(at.getX() - 3))).toList();
        SiteStage.check(free.size() >= 4, "No room in the house: " + free);
        return s.home.offset(i == 0 ? free.getFirst() : free.get(free.size() / 2));
    }

    private void seat(MinecraftServer server, Scene s, int i) {
        var agent = s.crew.get(i);
        var p = SiteStage.player(server, agent);
        StockProbe.tasks().cancel(agent, p);
        reflexes.stop(agent, p);
        if (p.isSleeping()) p.stopSleepInBed(true, true);
        p.clearFire();
        SiteStage.kit(p, switch (s.name) {
            case "armed" -> Map.of("stone_sword", 1, "stone_pickaxe", 1, "oak_planks", 64, "bread", 8);
            case "player" -> i == 0 ? Map.of("iron_sword", 1, "bow", 1, "arrow", 48, "bread", 8) : Map.of("iron_sword", 1, "shield", 1, "bread", 8);
            case "scaffold" -> Map.of("stone_pickaxe", 1, "cobblestone", 64 * 20, "oak_planks", 64 * 8, "bread", 8);
            default -> Map.of("stone_pickaxe", 1, "oak_planks", 64, "bread", 8);
        });
        SiteStage.put(p, seat(s, i));
    }

    /** A person at the keyboard who looks away: stands still and does nothing about it. */
    private void person(MinecraftServer server, ServerLevel level, Scene s) {
        var feet = s.door(3, 1);
        if (s.person == null || !s.person.isAlive() || s.person.isRemoved()) {
            var profile = new GameProfile(UUID.randomUUID(), "QA.Person" + ++persons);
            s.person = EntityPlayerMPFake.respawnFake(server, level, profile, ClientInformation.createDefault());
            s.person.snapTo(Vec3.atBottomCenterOf(feet), 0, 0);
            server.getPlayerList().placeNewPlayer(new FakeClientConnection(PacketFlow.SERVERBOUND), s.person, CommonListenerCookie.createInitial(profile, false));
            s.person.setGameMode(GameType.SURVIVAL);
        }
        SiteStage.put(s.person, feet);
        s.person.setHealth(s.person.getMaxHealth());
    }

    private void begin(MinecraftServer server, ServerLevel level, Scene s) {
        for (int i = 0; i < s.crew.size(); i++) {
            seat(server, s, i);
            var p = SiteStage.player(server, s.crew.get(i));
            if (s.name.equals("player")) continue;
            if (s.name.equals("indoors") && i == 0) {
                var bed = p.blockPosition();
                level.setBlock(bed, SiteStage.state("minecraft:red_bed[facing=east,part=foot]"), 2 | 16);
                level.setBlock(bed.east(), SiteStage.state("minecraft:red_bed[facing=east,part=head]"), 2 | 16);
                p.startSleeping(bed.east());
                continue;
            }
            StockProbe.tasks().start(s.crew.get(i), p, UUID.randomUUID(), new Post(s.name.equals("follow") ? s.door(3, -3) : null), ignored -> {});
        }
        for (var at : s.from) {
            var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.NATURAL);
            SiteStage.check(creeper != null, "No creeper");
            creeper.snapTo(Vec3.atBottomCenterOf(at), random.nextFloat() * 360, 0);
            SiteStage.check(level.addFreshEntity(creeper), "No room for a creeper");
            // It has noticed somebody already. That is where the case begins.
            if (s.person != null) creeper.setTarget(s.person);
            else if (!s.crew.isEmpty()) creeper.setTarget(SiteStage.player(server, s.crew.getLast()));
            s.creepers.add(creeper);
        }
    }

    // ---- Watching ----

    private void watch(MinecraftServer server, ServerLevel level, Scene s) {
        for (var c : List.copyOf(s.creepers)) {
            if (c.isAlive()) {
                float swell = c.getSwelling(1);
                if (swell > 0 && swells.getOrDefault(c, 0f) <= 0) s.lit++;
                swells.put(c, swell);
                fuses.put(c, "at=" + rel(s, c.position()) + " wall=" + one(wall(s, c.position())) + " target=" + target(server, s, c));
                continue;
            }
            s.creepers.remove(c);
            float swell = swells.getOrDefault(c, 0f);
            if (c.getRemovalReason() != Entity.RemovalReason.DISCARDED || swell < .8f) continue;
            s.blasts++;
            if (wall(s, c.position()) <= NEAR) s.near++;
            String line = "case=" + s.name + " round=" + round + " tick=" + ticks + " " + fuses.get(c);
            blasts.add(line);
            LOG.info("WALL blast {}", line);
        }
        if (ticks % 60 == 0) LOG.info("WALL see case={} round={} tick={} crew={} creepers={}", s.name, round, ticks,
                s.crew.stream().map(a -> who(server, s, a)).toList(), s.creepers.stream().map(c -> rel(s, c.position())).toList());
    }

    private String who(MinecraftServer server, Scene s, Agent agent) {
        var p = SiteStage.player(server, agent);
        return agent.alias() + (p == null ? " away" : " " + rel(s, p.position()) + (p.isSleeping() ? " asleep" : "") + " hp=" + one(p.getHealth()) + " \""
                + (reflexes.state(agent).isEmpty() ? StockProbe.tasks().state(agent) : reflexes.state(agent)) + "\"");
    }

    private String target(MinecraftServer server, Scene s, Creeper c) {
        var prey = c.getTarget();
        if (prey == null) return "nobody";
        if (prey == s.person) return "the person[" + one(prey.distanceTo(c)) + "]";
        for (var agent : s.crew) if (agent.id().equals(prey.getUUID())) return "[" + one(prey.distanceTo(c)) + " " + who(server, s, agent) + "]";
        return prey.getScoreboardName();
    }

    private void end(MinecraftServer server, ServerLevel level, Scene s) {
        int walls = 0, soil = 0;
        for (var e : s.stands.entrySet()) if (level.getBlockState(e.getKey()).isAir()) {
            if (s.box().contains(Vec3.atCenterOf(e.getKey()))) walls++;
            else soil++;
        }
        s.lostHouse += walls;
        s.lostGround += soil;
        if (walls > 0) s.hurtRounds++;
        LOG.info("WALL end case={} round={} lostHouse={} lostGround={} left={} crew={}", s.name, round, walls, soil, s.creepers.size(),
                s.crew.stream().map(a -> who(server, s, a)).toList());
    }

    private static double wall(Scene s, Vec3 at) { return Math.sqrt(s.box().distanceToSqr(at)); }
    private static String rel(Scene s, Vec3 at) { return one(at.x - s.home.getX()) + "," + one(at.y - s.home.getY()) + "," + one(at.z - s.home.getZ()); }
    private static String one(double value) { return String.format(Locale.ROOT, "%.1f", value); }
}
