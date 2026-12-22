package dev.olympus.smoke;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.util.RandomSource;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/**
 * Phase 270. Many independent duels between one worker and live ranged mobs on a flat disposable world,
 * several arenas at a time, 160 blocks apart. The fixture supplies gear, builds the arena, places the mobs
 * and points them at the worker. Every step, draw, shot, block and swing after that is vanilla.
 *
 * <p>The number of a duel fixes its start: distance, bearing and the mob's own random stream. Two builds
 * therefore meet the same starts. Vanilla seeds the scatter of each arrow from the clock, so a single duel
 * does not repeat exactly and only the counts over many duels compare.
 *
 * <p>A lethal hit ends the duel instead of the life, so no respawn or walk back mixes into the next one.
 */
final class RangedDuelProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int SPACING = 160;
    /** Quiet ticks out of the archers' range or sight before a duel counts as left. */
    private static final int LEFT = 160;
    private static final int LIMIT = 1800;
    /** Situation and starting distance, kit, and health at the start. */
    private static final String STANDARD = "flat8:shield flat8:sword flat8:axe flat8:hands flat8:bow "
            + "flat16:shield flat16:sword flat16:axe flat16:hands flat16:bow "
            + "two8:shield two8:sword two16:shield two16:sword two16:axe two16:hands two16:bow three16:shield three16:sword "
            + "uphill14:shield uphill14:sword uphill14:axe ledge14:shield ledge14:sword ledge14:bow "
            + "gap10:shield gap10:sword gap10:bow wall16:shield wall16:sword wall16:hands "
            + "tunnel12:shield tunnel12:sword tunnel12:axe "
            + "flat16:shield:10 flat16:sword:10 flat16:axe:10 flat16:hands:10 flat8:sword:10 two16:sword:10 "
            + "pillager12:shield pillager12:sword witch8:shield witch8:sword";
    /** Not part of the standard table: other ranged mobs, fliers and thinner variants of the above. */
    private static final String EXTRA = "stray12:shield stray12:sword bogged12:shield bogged12:sword "
            + "blaze12:shield blaze12:sword blaze12:bow phantom16:sword phantom16:bow pillager12:bow witch8:bow "
            + "ghast24:bow ghast24:sword gap10:hands ledge14:hands wall16:axe tunnel12:hands three16:axe flat16:sword:6";

    private record Case(String name, String place, int distance, String kit, float health) {
        static Case of(String text) {
            var part = text.split(":");
            int digit = 0;
            while (!Character.isDigit(part[0].charAt(digit))) digit++;
            return new Case(text, part[0].substring(0, digit), Integer.parseInt(part[0].substring(digit)), part[1],
                    part.length > 2 ? Float.parseFloat(part[2]) : 20);
        }
    }

    private record Duel(Case plan, int number) {}

    /** Counts for one duel, or summed over a case. */
    private static final class Count {
        int duels, won, died, left, stale, other;
        long ticks;
        double lost, worst;
        int shots, blocked, struck, own, ownHit, swings, firstHit, reached, worn;
        final List<Double> losses = new ArrayList<>();
    }

    private final class Lane {
        final String alias;
        final Vec3 origin;
        final Map<BlockPos, BlockState> changed = new LinkedHashMap<>();
        final List<Mob> mobs = new ArrayList<>();
        Duel duel;
        Count count;
        int age, wait, quiet, blockedBefore, wornBefore;
        String ended;

        Lane(String alias, Vec3 origin) {
            this.alias = alias;
            this.origin = origin;
        }
    }

    private final int each = Integer.getInteger("olympus.test.duelCount", 20);
    private final int first = Integer.getInteger("olympus.test.duelFrom", 0);
    private final long seed = Long.getLong("olympus.test.duelSeed", 1L);
    private final int arenas = Math.clamp(Integer.getInteger("olympus.test.duelArenas", 12), 1, ServerScenario.CREW_SIZE);
    private final boolean trace = Boolean.getBoolean("olympus.test.duelTrace");
    private final ArrayDeque<Duel> waiting = new ArrayDeque<>();
    private final Map<String, Count> table = new LinkedHashMap<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final Map<UUID, Lane> workers = new HashMap<>();
    private final Map<Integer, Lane> archers = new HashMap<>();
    private final StringBuilder rows = new StringBuilder("case,number,outcome,ticks,lost,shots,blocked,struck,own,ownHit,swings,firstHit,worn\n");
    private int ticks;
    private long started;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        if (++ticks == 1) {
            setup(server, level, command);
            return false;
        }
        if (workers.size() < lanes.size()) {
            check(ticks < 2400, "The fighters did not join");
            for (var lane : lanes) {
                var p = player(server, lane);
                if (p == null) return false;
                if (workers.containsKey(p.getUUID())) continue;
                if (lane.wait++ == 0) {
                    p.snapTo(lane.origin.x, lane.origin.y, lane.origin.z, 0, 0);
                    p.connection.resetPosition();
                }
                if (lane.wait > 40 && p.onGround()) workers.put(p.getUUID(), lane);
            }
            started = System.nanoTime();
            return false;
        }
        boolean busy = false;
        for (var lane : lanes) busy |= advance(server, level, lane, command);
        if (ticks % 2000 == 0) LOG.info("DUEL_PROGRESS ticks={} waiting={} seconds={}", ticks, waiting.size(),
                (System.nanoTime() - started) / 1_000_000_000L);
        if (busy) return false;
        report();
        return true;
    }

    private void setup(MinecraftServer server, ServerLevel level, Consumer<String> command) {
        var only = System.getProperty("olympus.test.duelCases", "standard");
        var list = only.equals("standard") ? STANDARD : only.equals("extra") ? EXTRA : only.equals("all") ? STANDARD + " " + EXTRA
                : only.replace(',', ' ');
        var plans = new ArrayList<Case>();
        for (var text : list.trim().split(" +")) {
            var plan = Case.of(text);
            plans.add(plan);
            table.put(plan.name, new Count());
        }
        // Round the table by number so that a slow patch of the machine is shared by every case.
        for (int i = first; i < first + each; i++) for (var plan : plans) waiting.add(new Duel(plan, i));
        server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.duelRate", 100));
        var rules = level.getGameRules();
        rules.set(GameRules.SPAWN_MOBS, false, server);
        rules.set(GameRules.ADVANCE_TIME, false, server);
        rules.set(GameRules.ADVANCE_WEATHER, false, server);
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD), 18000L);
        int crew = Math.min(arenas, waiting.size());
        for (int i = 0; i < crew; i++) {
            String alias = i == 0 ? "Atlas" : ServerScenario.OTHERS.get(i - 1);
            if (i > 0) command.accept("spawn " + alias);
            lanes.add(new Lane(alias, new Vec3(200.5 + SPACING * i, -60, 200.5)));
        }
        ServerLivingEntityEvents.ALLOW_DEATH.register(this::dying);
        ServerLivingEntityEvents.AFTER_DAMAGE.register(this::damaged);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> struck(entity, source));
        ServerEntityEvents.ENTITY_LOAD.register((entity, where) -> loosed(entity));
    }

    private static ServerPlayer player(MinecraftServer server, Lane lane) {
        return server.getPlayerList().getPlayerByName("AI." + lane.alias);
    }

    // ---- What the server decided ----

    private boolean dying(LivingEntity entity, DamageSource source, float amount) {
        var lane = workers.get(entity.getUUID());
        if (lane == null) return true;
        if (lane.count != null && lane.ended == null) {
            lane.ended = "died";
            lane.count.lost += amount;
            if (source.getDirectEntity() instanceof Projectile) lane.count.struck++;
            if (trace) LOG.info("DUEL_DEATH agent={} by={}", lane.alias, source.getMsgId());
        }
        entity.setHealth(entity.getMaxHealth());
        return false;
    }

    private void damaged(LivingEntity entity, DamageSource source, float base, float taken, boolean blocked) {
        var lane = workers.get(entity.getUUID());
        if (lane != null && lane.count != null && lane.ended == null) {
            lane.count.lost += taken;
            if (taken > 0 && source.getDirectEntity() instanceof Projectile) lane.count.struck++;
            if (trace) LOG.info("DUEL_HURT agent={} taken={} blocked={} by={} health={}", lane.alias, taken, blocked,
                    source.getMsgId(), entity.getHealth());
        }
        struck(entity, source);
    }

    private void struck(LivingEntity entity, DamageSource source) {
        var lane = archers.get(entity.getId());
        if (lane == null || lane.count == null || !(source.getEntity() instanceof Player)) return;
        if (source.getDirectEntity() instanceof AbstractArrow) lane.count.ownHit++;
        else lane.count.swings++;
        if (lane.count.reached == 0) {
            lane.count.reached = 1;
            lane.count.firstHit = lane.age;
        }
    }

    private void loosed(Entity entity) {
        if (!(entity instanceof Projectile shot) || shot.getOwner() == null) return;
        var lane = archers.get(shot.getOwner().getId());
        if (lane != null && lane.count != null) lane.count.shots++;
        lane = workers.get(shot.getOwner().getUUID());
        if (lane != null && lane.count != null) lane.count.own++;
    }

    // ---- One arena ----

    private boolean advance(MinecraftServer server, ServerLevel level, Lane lane, Consumer<String> command) {
        var p = player(server, lane);
        check(p != null && p.isAlive(), lane.alias + " is gone");
        if (lane.duel == null) {
            if (waiting.isEmpty()) return false;
            lane.duel = waiting.removeFirst();
            lane.wait = 0;
            command.accept("stop " + lane.alias);
            prepare(level, lane, p);
            return true;
        }
        if (lane.count == null) {
            // Landed, dressed and with a full swing. The reflexes start a moment before the mob does.
            if (++lane.wait < 30 || !p.onGround() && lane.wait < 100) return true;
            if (lane.wait == 30) {
                command.accept("combat " + lane.alias + " true");
                command.accept("resume " + lane.alias);
                return true;
            }
            if (lane.wait < 36) return true;
            begin(level, lane, p);
            return true;
        }
        lane.age++;
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        if (blocked > lane.blockedBefore) lane.count.blocked++;
        lane.blockedBefore = blocked;
        if (trace) trace(lane, p);
        if (lane.ended == null) lane.ended = judge(lane, p);
        if (lane.ended == null) return true;
        finish(level, lane, p);
        return true;
    }

    private String judge(Lane lane, ServerPlayer p) {
        boolean alive = false, near = false;
        for (var mob : lane.mobs) {
            if (mob.isAlive()) {
                alive = true;
                double distance = mob.distanceTo(p);
                near |= distance <= 20 && p.hasLineOfSight(mob) || distance <= 5;
            }
        }
        // Archers that shoot each other are a win for whoever led them to it. A mob lost to the arena alone is not.
        if (!alive) return lane.count.swings + lane.count.ownHit > 0 ? "won" : "other";
        lane.quiet = near || p.hurtTime > 0 ? 0 : lane.quiet + 1;
        if (lane.quiet >= LEFT) return "left";
        return lane.age >= LIMIT ? "stale" : null;
    }

    private void finish(ServerLevel level, Lane lane, ServerPlayer p) {
        var one = lane.count;
        one.worn = Math.max(0, p.getOffhandItem().is(Items.SHIELD) ? p.getOffhandItem().getDamageValue() : 0);
        var sum = table.get(lane.duel.plan.name);
        sum.duels++;
        switch (lane.ended) {
            case "won" -> sum.won++;
            case "died" -> sum.died++;
            case "left" -> sum.left++;
            case "stale" -> sum.stale++;
            default -> sum.other++;
        }
        sum.ticks += lane.age;
        sum.lost += one.lost;
        sum.losses.add(one.lost);
        sum.shots += one.shots;
        sum.blocked += one.blocked;
        sum.struck += one.struck;
        sum.own += one.own;
        sum.ownHit += one.ownHit;
        sum.swings += one.swings;
        sum.reached += one.reached;
        sum.firstHit += one.firstHit;
        sum.worn += one.worn;
        rows.append(String.format(Locale.ROOT, "%s,%d,%s,%d,%.2f,%d,%d,%d,%d,%d,%d,%d,%d%n", lane.duel.plan.name, lane.duel.number,
                lane.ended, lane.age, one.lost, one.shots, one.blocked, one.struck, one.own, one.ownHit, one.swings,
                one.reached == 0 ? -1 : one.firstHit, one.worn));
        LOG.info("DUEL_END agent={} case={} number={} outcome={} ticks={} lost={}", lane.alias, lane.duel.plan.name, lane.duel.number,
                lane.ended, lane.age, String.format(Locale.ROOT, "%.1f", one.lost));
        clear(level, lane);
        lane.duel = null;
        lane.count = null;
        lane.ended = null;
    }

    // ---- Test-only arena ----

    private void clear(ServerLevel level, Lane lane) {
        for (var mob : lane.mobs) archers.remove(mob.getId());
        lane.mobs.clear();
        for (Entity entity : level.getEntities((Entity) null, new AABB(lane.origin, lane.origin).inflate(70),
                e -> !(e instanceof Player))) entity.discard();
        for (var entry : lane.changed.entrySet()) level.setBlockAndUpdate(entry.getKey(), entry.getValue());
        lane.changed.clear();
    }

    private void prepare(ServerLevel level, Lane lane, ServerPlayer p) {
        clear(level, lane);
        p.snapTo(lane.origin.x, lane.origin.y, lane.origin.z, lane.duel.number % 4 * 90, 0);
        p.connection.resetPosition();
        p.setDeltaMovement(Vec3.ZERO);
        p.stopUsingItem();
        p.removeAllEffects();
        p.clearFire();
        p.setHealth(lane.duel.plan.health);
        // Enough food to sprint and too little to heal, so lost health is damage taken.
        p.getFoodData().setFoodLevel(17);
        p.getFoodData().setSaturation(0);
        p.getCooldowns().removeCooldown(p.getCooldowns().getCooldownGroup(new ItemStack(Items.SHIELD)));
        var pack = p.getInventory();
        pack.clearContent();
        pack.setSelectedSlot(0);
        switch (lane.duel.plan.kit) {
            case "shield" -> {
                pack.setItem(0, new ItemStack(Items.IRON_SWORD));
                p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            }
            case "sword" -> pack.setItem(0, new ItemStack(Items.IRON_SWORD));
            case "axe" -> pack.setItem(0, new ItemStack(Items.STONE_AXE));
            case "hands" -> { }
            case "bow" -> {
                pack.setItem(0, new ItemStack(Items.STONE_SWORD));
                pack.setItem(1, new ItemStack(Items.BOW));
                pack.setItem(9, new ItemStack(Items.ARROW, 32));
            }
            default -> throw new AssertionError("Unknown kit " + lane.duel.plan.kit);
        }
        build(level, lane);
    }

    /** Local coordinates: the mob stands toward +z before the arena is turned by quarter turns. */
    private void put(ServerLevel level, Lane lane, int x, int y, int z, BlockState state) {
        var at = BlockPos.containing(turn(lane, x, y, z));
        lane.changed.putIfAbsent(at, level.getBlockState(at));
        level.setBlockAndUpdate(at, state);
    }

    private static Vec3 turn(Lane lane, double x, double y, double z) {
        return switch (lane.duel.number % 4) {
            case 0 -> lane.origin.add(x, y, z);
            case 1 -> lane.origin.add(-z, y, x);
            case 2 -> lane.origin.add(-x, y, -z);
            default -> lane.origin.add(z, y, -x);
        };
    }

    private void build(ServerLevel level, Lane lane) {
        var stone = Blocks.STONE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        switch (lane.duel.plan.place) {
            case "uphill" -> {
                for (int x = -14; x <= 14; x++) for (int z = 3; z <= 24; z++) for (int y = 0; y < Math.min(4, z / 3); y++)
                    put(level, lane, x, y, z, stone);
            }
            // No stair leads up. The archer stands four blocks above the worker and may jump down after it.
            case "ledge" -> {
                for (int x = -7; x <= 7; x++) for (int z = 8; z <= 20; z++) for (int y = 0; y < 4; y++)
                    put(level, lane, x, y, z, stone);
            }
            // A cut of lava with a fence on the far bank, which arrows clear and the archer does not.
            case "gap" -> {
                for (int x = -30; x <= 30; x++) {
                    for (int z = 4; z <= 7; z++) {
                        put(level, lane, x, -1, z, air);
                        put(level, lane, x, -2, z, Blocks.LAVA.defaultBlockState());
                    }
                    put(level, lane, x, 0, 8, Blocks.NETHER_BRICK_FENCE.defaultBlockState());
                }
            }
            case "wall" -> {
                for (int x = 3; x <= 6; x++) for (int y = 0; y < 3; y++) put(level, lane, x, y, 1, stone);
            }
            case "tunnel" -> {
                for (int z = -13; z <= 21; z++) for (int x = -2; x <= 2; x++) for (int y = 0; y <= 3; y++)
                    if (Math.abs(x) == 2 || y == 3 || z == -13 || z == 21) put(level, lane, x, y, z, stone);
            }
            default -> { }
        }
    }

    private void begin(ServerLevel level, Lane lane, ServerPlayer p) {
        var plan = lane.duel.plan;
        var random = RandomSource.create(seed * 1_000_003L + plan.name.hashCode() * 31L + lane.duel.number * 7919L);
        boolean open = List.of("flat", "two", "three", "pillager", "witch", "stray", "bogged", "blaze", "phantom", "ghast").contains(plan.place);
        double bearing = open ? (random.nextDouble() - .5) * Math.PI / 2 : 0;
        double distance = plan.distance + (random.nextDouble() - .5) * (open ? 1.5 : .6);
        double side = open ? 0 : (random.nextDouble() - .5) * .8;
        double height = plan.place.equals("uphill") || plan.place.equals("ledge") ? 4 : plan.place.equals("phantom") ? 14
                : plan.place.equals("ghast") ? 8 : plan.place.equals("blaze") ? 2 : 0;
        var type = switch (plan.place) {
            case "pillager" -> EntityTypes.PILLAGER;
            case "witch" -> EntityTypes.WITCH;
            case "stray" -> EntityTypes.STRAY;
            case "bogged" -> EntityTypes.BOGGED;
            case "blaze" -> EntityTypes.BLAZE;
            case "phantom" -> EntityTypes.PHANTOM;
            case "ghast" -> EntityTypes.GHAST;
            default -> EntityTypes.SKELETON;
        };
        // Archers in a group stand five blocks apart, as a pair in the field does.
        int group = plan.place.equals("three") ? 3 : plan.place.equals("two") ? 2 : 1;
        lane.count = new Count();
        lane.age = lane.quiet = 0;
        lane.ended = null;
        for (int i = 0; i < group; i++) {
            double beside = side + 5 * (i - (group - 1) / 2.0);
            double x = Math.sin(bearing) * distance + Math.cos(bearing) * beside;
            double z = Math.cos(bearing) * distance - Math.sin(bearing) * beside;
            var at = turn(lane, x, height, z);
            var mob = spawn(level, type, at, p, random.nextLong());
            lane.mobs.add(mob);
            archers.put(mob.getId(), lane);
        }
        lane.blockedBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        LOG.info("DUEL_START agent={} case={} number={} mobs={}", lane.alias, plan.name, lane.duel.number, lane.mobs.size());
    }

    private static Mob spawn(ServerLevel level, EntityType<? extends Mob> type, Vec3 at, ServerPlayer p, long random) {
        var mob = type.create(level, EntitySpawnReason.EVENT);
        check(mob != null, "Missing fixture " + type);
        mob.getRandom().setSeed(random);
        if (type == EntityTypes.PILLAGER) mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CROSSBOW));
        else if (type == EntityTypes.SKELETON || type == EntityTypes.STRAY || type == EntityTypes.BOGGED)
            mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        var face = p.position().subtract(at);
        mob.snapTo(at, (float) Math.toDegrees(Math.atan2(-face.x, face.z)), 0);
        mob.setYHeadRot(mob.getYRot());
        check(level.addFreshEntity(mob), "Fixture rejected " + type);
        mob.setTarget(p);
        return mob;
    }

    // ---- Output ----

    private void trace(Lane lane, ServerPlayer p) {
        var line = new StringBuilder();
        for (var mob : lane.mobs) line.append(String.format(Locale.ROOT, " [%.1f,%.1f,%.1f hp=%.0f d=%.1f %s%s]",
                mob.getX() - lane.origin.x, mob.getY() - lane.origin.y, mob.getZ() - lane.origin.z, mob.getHealth(),
                mob.distanceTo(p), mob.isUsingItem() ? "draw" + mob.getTicksUsingItem() : "-", p.hasLineOfSight(mob) ? "" : " hidden"));
        var v = p.getDeltaMovement();
        LOG.info("DUEL_TRACE {} t={} at={} v={} hp={} held={} use={} block={} sprint={} ground={} yaw={} charge={} mobs={}", lane.alias, lane.age,
                String.format(Locale.ROOT, "%.1f,%.1f,%.1f", p.getX() - lane.origin.x, p.getY() - lane.origin.y, p.getZ() - lane.origin.z),
                String.format(Locale.ROOT, "%.2f,%.2f", v.x, v.z), Math.round(p.getHealth() * 10) / 10.0, p.getMainHandItem().getItem(),
                p.isUsingItem() ? p.getTicksUsingItem() : 0, p.isBlocking(), p.isSprinting(), p.onGround(), Math.round(p.getYRot()),
                Math.round(p.getAttackStrengthScale(0) * 100), line);
    }

    private void report() throws IOException {
        Files.writeString(Path.of("duels.csv"), rows);
        var total = new Count();
        for (var entry : table.entrySet()) {
            line(entry.getKey(), entry.getValue());
            var one = entry.getValue();
            total.duels += one.duels;
            total.won += one.won;
            total.died += one.died;
            total.left += one.left;
            total.stale += one.stale;
            total.other += one.other;
            total.ticks += one.ticks;
            total.lost += one.lost;
            total.losses.addAll(one.losses);
            total.shots += one.shots;
            total.blocked += one.blocked;
            total.struck += one.struck;
            total.own += one.own;
            total.ownHit += one.ownHit;
            total.swings += one.swings;
            total.reached += one.reached;
            total.firstHit += one.firstHit;
            total.worn += one.worn;
        }
        line("ALL", total);
        LOG.info("RANGED_DUELS seed={} from={} each={} arenas={} ticks={} seconds={}", seed, first, each, lanes.size(), ticks,
                (System.nanoTime() - started) / 1_000_000_000L);
    }

    /** Averages per duel except the outcomes. {@code lost} is damage taken, {@code p90} its ninetieth percentile. */
    private static void line(String name, Count c) {
        double n = Math.max(1, c.duels);
        c.losses.sort(null);
        double p90 = c.losses.isEmpty() ? 0 : c.losses.get((int) Math.min(c.losses.size() - 1, Math.floor(.9 * c.losses.size())));
        LOG.info(String.format(Locale.ROOT, "RANGED_DUEL case=%-18s duels=%d won=%d died=%d left=%d stale=%d other=%d lost=%.1f p90=%.1f "
                        + "ticks=%.0f shots=%.1f blocked=%.1f struck=%.1f own=%.1f ownHit=%.1f hits=%.1f firstHit=%.0f worn=%.0f",
                name, c.duels, c.won, c.died, c.left, c.stale, c.other, c.lost / n, p90, c.ticks / n, c.shots / n, c.blocked / n,
                c.struck / n, c.own / n, c.ownHit / n, c.swings / n, c.reached == 0 ? -1 : (double) c.firstHit / c.reached, c.worn / n));
    }

    static int limit() { return 600_000; }
}
