package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One resident in the open at night and one mob in the saddle, or with a spear. Every case has its own field, far from
 * the others, and all run side by side. The scene hands out gear and puts the mobs down. Their own minds do the rest.
 * <ul>
 * <li>{@code idle, walk, work}: diamond armor, shield, a diamond sword in the pack and a pickaxe in the hand, against a zombie
 * with an iron spear on a zombie horse, as the game itself spawns them. At leisure, on the way somewhere, cutting stone.</li>
 * <li>{@code bare}: the same rider against stone tools without armor or shield.</li>
 * <li>{@code foot}: a zombie with an iron spear and no horse. {@code chicken}: a baby zombie on a chicken.</li>
 * <li>{@code camel}: a husk with a spear and a parched on one camel husk. {@code trap}: a skeleton on a skeleton horse.</li>
 * <li>{@code spider}: a skeleton on a spider. {@code ravager}: a vindicator on a ravager.</li>
 * <li>{@code nautilus}: a drowned with a trident on a zombie nautilus in a pool, the resident on the shore.</li>
 * </ul>
 * It measures and never fails on a lost fight. {@code -PlabCase=name,name -PlabRounds=3 -PlabTicks=1200 -PlabTrace=true}.
 */
public final class RiderProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase",
            "idle,walk,work,bare,blade,foot,chicken,camel,trap,spider,ravager,nautilus").split(","));
    private static final int ROUNDS = Integer.getInteger("olympus.test.labRounds", 3), BUDGET = Integer.getInteger("olympus.test.labTicks", 1200);
    private static final int SHIFT = Integer.getInteger("olympus.test.labShift", 0);
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.labTrace");
    private static final int JOIN = 4_000, PAUSE = 60, SPACING = 640, FIELD = 34, AFTER = 80;
    private static final int[] FAR = {8, 15, 22};

    private static final class Scene {
        final String name;
        final Agent agent;
        final BlockPos home;
        final List<Mob> foes = new ArrayList<>();
        Mob mount;
        EntityPlayerMPFake p;
        Vec3 last;
        final Map<String, Integer> states = new LinkedHashMap<>();
        int drawn, seen, hit, dead, blocked, hits, taken, spared, over, finished;
        Tasks.Completion job;
        double lost, walked, ran, farthest;
        float health;
        boolean fell;

        Scene(String name, Agent agent, BlockPos home) {
            this.name = name;
            this.agent = agent;
            this.home = home;
        }
    }

    private final List<Scene> scenes = new ArrayList<>();
    private final Map<Entity, Scene> owners = new IdentityHashMap<>();
    private final Map<String, List<String>> table = new LinkedHashMap<>();
    private Reflexes reflexes;
    private boolean called, staged, running;
    private int waited, pause, round, ticks;

    @Override public int limit() { return JOIN + ROUNDS * (BUDGET + PAUSE + 1_500) + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            for (var name : CASES) {
                int i = scenes.size();
                scenes.add(new Scene(name, new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i)), new BlockPos(400 + SPACING * i, SiteStage.FLOOR, 400)));
                table.put(name, new ArrayList<>());
            }
            for (var scene : scenes) command.accept("spawn " + scene.agent.alias());
            return false;
        }
        var crew = scenes.stream().map(s -> s.agent).toList();
        if (!staged) {
            SiteStage.check(++waited < JOIN, "The residents did not join");
            if (!SiteStage.here(server, crew)) return false;
            AgentManager manager = TwinSitesProbe.field(Olympus.class, null, "manager");
            reflexes = TwinSitesProbe.field(AgentManager.class, manager, "reflexes");
            for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD), 18_000L);
            listen();
            for (var scene : scenes) clear(server, level, scene);
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            staged = true;
            return false;
        }
        if (!running) {
            if (++pause < PAUSE) return false;
            SiteStage.check(pause < PAUSE + 1_500, "Somebody did not come back, or the ground is not awake");
            if (!SiteStage.here(server, crew) || scenes.stream().anyMatch(s -> !level.isPositionEntityTicking(s.home)
                    || !level.isPositionEntityTicking(s.home.south(FAR[(round + SHIFT) % FAR.length])))) return false;
            for (var scene : scenes) begin(server, level, scene);
            running = true;
            ticks = 0;
            return false;
        }
        ticks++;
        boolean open = false;
        for (var scene : scenes) if (scene.over == 0) {
            watch(server, scene);
            open |= scene.over == 0;
        }
        if (open) return false;
        running = false;
        pause = 0;
        if (++round < ROUNDS) {
            for (var scene : scenes) clear(server, level, scene);
            return false;
        }
        table.forEach((name, rows) -> rows.forEach(row -> LOG.info("LAB_RESULT {}", row)));
        return true;
    }

    private void listen() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, damage, blocked) -> {
            var scene = owners.get(entity);
            if (scene == null || !running) return;
            if (entity == scene.p) {
                if (damage > 0) scene.taken++;
                LOG.info("RIDER_HURT case={} round={} tick={} by={} source={} base={} damage={} blocked={} at={}", scene.name, round, ticks,
                        source.getEntity() == null ? "none" : Combat.name(source.getEntity()), source.getMsgId(), r(base), r(damage), blocked,
                        source.getEntity() == null ? 0 : r(source.getEntity().distanceTo(entity)));
            } else if (source.getEntity() == scene.p) {
                if (entity == scene.mount) scene.spared++;
                else {
                    scene.hits++;
                    if (scene.hit == 0) scene.hit = ticks;
                }
                LOG.info("RIDER_HIT case={} round={} tick={} what={} damage={} left={} at={} mount={} held={}", scene.name, round, ticks, Combat.name(entity),
                        r(damage), r(((net.minecraft.world.entity.LivingEntity) entity).getHealth()), r(entity.distanceTo(scene.p)), entity == scene.mount,
                        scene.p.getMainHandItem().getItem());
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            var scene = owners.get(entity);
            if (scene == null || !running) return;
            if (entity == scene.p) scene.fell = true;
            LOG.info("RIDER_DEAD case={} round={} tick={} what={} by={}", scene.name, round, ticks, Combat.name(entity),
                    source.getEntity() == null ? source.getMsgId() : Combat.name(source.getEntity()));
        });
    }

    /** The ground as it was, nobody left of the last round, and the resident rested and dressed at its place. */
    private void clear(MinecraftServer server, ServerLevel level, Scene s) {
        // A resident that runs takes its rider far out of the field, so those go by name and not by place.
        for (var foe : s.foes) foe.discard();
        if (s.mount != null) s.mount.discard();
        for (var entity : level.getEntities((Entity) null, new AABB(s.home).inflate(96, 24, 96), e -> !(e instanceof Player))) entity.discard();
        s.foes.clear();
        s.mount = null;
        for (var at : BlockPos.betweenClosed(s.home.offset(-FIELD, -5, -FIELD), s.home.offset(FIELD, 4, FIELD))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            String wanted = at.getY() >= SiteStage.FLOOR ? "minecraft:air" : at.getY() == SiteStage.FLOOR - 1 ? "minecraft:grass_block" : at.getY() >= SiteStage.FLOOR - 4 ? "minecraft:dirt" : "minecraft:stone";
            int x = at.getX() - s.home.getX(), y = at.getY() - s.home.getY(), z = at.getZ() - s.home.getZ();
            // A ledge to cut stone from, behind the resident, and a pool four deep before it.
            if (s.name.equals("work") && z >= -6 && z <= -4 && Math.abs(x) <= 6 && y >= 0 && y < 2) wanted = "minecraft:stone";
            if (s.name.equals("nautilus") && z >= 4 && z <= 24 && Math.abs(x) <= 10 && y < 0 && y >= -4) wanted = "minecraft:water";
            var state = SiteStage.state(wanted);
            if (!level.getBlockState(at).equals(state)) level.setBlock(at, state, 2 | 16);
        }
        var p = SiteStage.player(server, s.agent);
        if (p != null) dress(p, s);
    }

    private void dress(EntityPlayerMPFake p, Scene s) {
        StockProbe.tasks().cancel(s.agent, p);
        reflexes.stop(s.agent, p);
        p.clearFire();
        p.removeAllEffects();
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND)) p.setItemSlot(slot, ItemStack.EMPTY);
        SiteStage.kit(p, Map.of());
        p.getInventory().setSelectedSlot(0);
        if (s.name.equals("blade")) p.getInventory().setItem(1, new ItemStack(Items.STONE_SWORD));
        else if (s.name.equals("bare")) {
            p.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.STONE_SWORD));
            p.getInventory().setItem(2, new ItemStack(Items.STONE_AXE));
        } else {
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.DIAMOND_SWORD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        SiteStage.give(p, "bread", 8);
        SiteStage.give(p, "dirt", 32);
        SiteStage.put(p, s.name.equals("walk") ? s.home.west(24) : s.home);
    }

    private void begin(MinecraftServer server, ServerLevel level, Scene s) {
        s.p = SiteStage.player(server, s.agent);
        dress(s.p, s);
        s.states.clear();
        s.job = null;
        s.finished = 0;
        s.drawn = s.seen = s.hit = s.dead = s.hits = s.taken = s.spared = s.over = 0;
        s.lost = s.walked = s.ran = s.farthest = 0;
        s.fell = false;
        s.health = s.p.getHealth();
        s.last = s.p.position();
        s.blocked = s.p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        var tasks = StockProbe.tasks();
        if (s.name.equals("walk")) tasks.start(s.agent, s.p, UUID.randomUUID(), new Walk(s.home.east(24), 1.5), done -> s.job = done);
        if (s.name.equals("work")) tasks.start(s.agent, s.p, UUID.randomUUID(), new RockFaces(tasks.claims(), 40, false).near(), done -> s.job = done);
        double turn = new Random(31L * round + 7 + SHIFT).nextDouble() * 0.8 - 0.4;
        int far = s.name.equals("nautilus") ? 9 : FAR[(round + SHIFT) % FAR.length];
        var at = Vec3.atBottomCenterOf(s.home).add(far * Math.sin(turn), 0, far * Math.cos(turn));
        var field = s.home;
        switch (s.name) {
            case "foot" -> rider(level, s, EntityTypes.ZOMBIE, at, Items.IRON_SPEAR);
            case "chicken" -> {
                mount(level, s, EntityTypes.CHICKEN, at);
                ((net.minecraft.world.entity.animal.chicken.Chicken) s.mount).setChickenJockey(true);
                rider(level, s, EntityTypes.ZOMBIE, at, null).setBaby(true);
            }
            case "camel" -> {
                mount(level, s, EntityTypes.CAMEL_HUSK, at);
                rider(level, s, EntityTypes.HUSK, at, Items.IRON_SPEAR);
                rider(level, s, EntityTypes.PARCHED, at, Items.BOW);
            }
            case "trap" -> {
                mount(level, s, EntityTypes.SKELETON_HORSE, at);
                rider(level, s, EntityTypes.SKELETON, at, Items.BOW);
            }
            case "spider" -> {
                mount(level, s, EntityTypes.SPIDER, at);
                rider(level, s, EntityTypes.SKELETON, at, Items.BOW);
            }
            case "ravager" -> {
                mount(level, s, EntityTypes.RAVAGER, at);
                rider(level, s, EntityTypes.VINDICATOR, at, Items.IRON_AXE);
            }
            case "nautilus" -> {
                mount(level, s, EntityTypes.ZOMBIE_NAUTILUS, at.add(0, -2, 0));
                rider(level, s, EntityTypes.DROWNED, at.add(0, -2, 0), Items.TRIDENT);
            }
            default -> {
                mount(level, s, EntityTypes.ZOMBIE_HORSE, at);
                rider(level, s, EntityTypes.ZOMBIE, at, Items.IRON_SPEAR);
            }
        }
        // A ridden spider or ravager is as much an enemy as its rider.
        if (s.mount != null && Hostiles.expendable(s.mount)) s.foes.add(s.mount);
        owners.put(s.p, s);
        for (var foe : s.foes) owners.put(foe, s);
        if (s.mount != null) owners.put(s.mount, s);
        LOG.info("RIDER_START case={} round={} foes={} mount={} far={} busy={} at={}", s.name, round, s.foes.stream().map(Combat::name).toList(),
                Combat.name(s.mount), far, tasks.busy(s.agent), field.toShortString());
    }

    private static Mob spawn(ServerLevel level, EntityType<? extends Mob> type, Vec3 at) {
        var mob = type.create(level, EntitySpawnReason.JOCKEY);
        SiteStage.check(mob != null, "Cannot make " + type);
        mob.snapTo(at.x, at.y, at.z, 180, 0);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.JOCKEY, null);
        // Luck decides about age, helmets and a chicken. The same fight each time instead.
        if (mob.isPassenger()) mob.stopRiding();
        mob.setBaby(false);
        for (var slot : EquipmentSlot.values()) if (slot.isArmor()) mob.setItemSlot(slot, ItemStack.EMPTY);
        mob.snapTo(at.x, at.y, at.z, 180, 0);
        SiteStage.check(level.addFreshEntity(mob), "Cannot place " + type);
        return mob;
    }

    private static void mount(ServerLevel level, Scene s, EntityType<? extends Mob> type, Vec3 at) { s.mount = spawn(level, type, at); }

    private static Mob rider(ServerLevel level, Scene s, EntityType<? extends Mob> type, Vec3 at, net.minecraft.world.item.Item held) {
        var mob = spawn(level, type, at);
        mob.setItemSlot(EquipmentSlot.MAINHAND, held == null ? ItemStack.EMPTY : new ItemStack(held));
        if (s.mount != null) SiteStage.check(mob.startRiding(s.mount, true, false), "Cannot mount " + type);
        s.foes.add(mob);
        return mob;
    }

    private static boolean weapon(EntityPlayerMPFake p) { return p.getMainHandItem().is(ItemTags.SWORDS) || p.getMainHandItem().is(ItemTags.AXES); }

    private void watch(MinecraftServer server, Scene s) {
        var p = s.p;
        var state = reflexes.state(s.agent);
        s.states.merge(state.isEmpty() ? StockProbe.tasks().busy(s.agent) ? "(job)" : "(idle)" : state.replace("survival ", "").replaceAll(" \\(\\d+ hits?\\)", ""), 1, Integer::sum);
        double step = Math.hypot(p.getX() - s.last.x, p.getZ() - s.last.z);
        s.last = p.position();
        s.walked += step;
        if (state.contains("retreating") || state.contains("getting away") || state.contains("sidestepping")) s.ran += step;
        s.farthest = Math.max(s.farthest, p.position().distanceTo(Vec3.atBottomCenterOf(s.home)));
        if (p.getHealth() < s.health) s.lost += s.health - p.getHealth();
        s.health = p.getHealth();
        if (s.seen == 0 && s.foes.stream().anyMatch(f -> f.isAlive() && p.hasLineOfSight(f))) s.seen = ticks;
        if (s.drawn == 0 && weapon(p)) s.drawn = ticks;
        boolean cleared = s.foes.stream().noneMatch(Mob::isAlive);
        if (cleared && s.dead == 0) s.dead = ticks;
        if (TRACE && ticks % 4 == 0 && s.dead == 0) {
            var foe = s.foes.stream().filter(Mob::isAlive).findFirst().orElse(s.foes.getFirst());
            LOG.info("RIDER_TRACE case={} round={} tick={} gap={} dy={} pace={} using={} aggressive={} mine={} charge={} shield={} sprint={} state={}", s.name, round, ticks,
                    r(Math.hypot(foe.getX() - p.getX(), foe.getZ() - p.getZ())), r(foe.getY() - p.getY()), r(foe.getRootVehicle().getKnownSpeed().horizontalDistance()), foe.isUsingItem(), foe.isAggressive(),
                    r(step), r(p.getAttackStrengthScale(0)), p.isBlocking(), p.isSprinting(), state);
        }
        // The fight is only an interruption. Whoever had something to do goes back to it and brings it to an end.
        boolean errand = s.name.equals("walk") || s.name.equals("work");
        if (errand && s.job != null && s.finished == 0) s.finished = ticks;
        if (!s.fell && ticks < BUDGET && (s.dead == 0 || ticks < s.dead + AFTER || errand && s.job == null)) return;
        s.over = ticks;
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) - s.blocked;
        var top = s.states.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(5).map(e -> e.getKey() + "=" + e.getValue()).toList();
        table.get(s.name).add(String.format(Locale.ROOT, "rider case=%s round=%d far=%d result=%s drawn=%s firstHit=%s dead=%s ticks=%d hits=%d hurt=%d lost=%.1f blocked=%.1f walked=%.0f ran=%.0f farthest=%.0f mountHits=%d mountAlive=%s left=%d job=%s states=%s",
                s.name, round, s.name.equals("nautilus") ? 9 : FAR[(round + SHIFT) % FAR.length], s.fell ? "DIED" : s.dead > 0 ? "won" : "open", none(s.drawn), none(s.hit), none(s.dead), ticks, s.hits, s.taken, s.lost, blocked / 10.0,
                s.walked, s.ran, s.farthest, s.spared, s.mount == null ? "-" : s.mount.isAlive(), s.foes.stream().filter(Mob::isAlive).count(),
                !errand ? "-" : s.job == null ? "unfinished" : s.job.status() + "@" + s.finished + "/" + p.getInventory().countItem(Items.COBBLESTONE), top));
        LOG.info("RIDER_END {}", table.get(s.name).getLast());
    }

    private static String none(int tick) { return tick == 0 ? "never" : String.valueOf(tick); }

    private static double r(double value) { return Math.round(value * 100) / 100.0; }
}
