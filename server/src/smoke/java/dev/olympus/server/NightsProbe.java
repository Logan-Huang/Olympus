package dev.olympus.server;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Survival benchmark, phase 274. A crew joins with empty packs at the natural spawn of a generated world,
 * normal difficulty, natural spawning and production defaults. After the start the probe only watches: it
 * never gives, moves, heals or edits anything. {@code nightsFrom} may set the clock once before the first
 * counted tick, so a short run can begin near dusk.
 *
 * <p>It reports every death with its cause and the twelve seconds before it, every fight, when each player
 * first had a weapon, a shield and armor, where the crew spent the dark hours, which jobs came back after an
 * interruption and what became of the gear dropped by a death. A fight here is any exchange of blows with a
 * mob. It ends after five seconds without contact, whatever the combat engine calls it.
 */
public final class NightsProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
    /** Darkness that lets hostiles spawn in the open. Vanilla's clock, not this fixture's tick. */
    private static final int DARK = 13_000, LIGHT = 23_000;
    private static final int QUIET = 100, GAP = 200, HOME = 32;
    private static final double SIGHT = 24;

    private final int budget = budget();
    private final int crew = Math.clamp(Integer.getInteger("olympus.test.nightsCrew", 10), 1, Roster.SLOTS.size());
    private final float rate = Float.parseFloat(System.getProperty("olympus.test.nightsRate", "200"));
    private final int from = Integer.getInteger("olympus.test.nightsFrom", -1);
    private final Map<UUID, Track> tracks = new LinkedHashMap<>();
    private final List<Drop> drops = new ArrayList<>();
    private final Map<String, Integer> killed = new TreeMap<>(), causes = new TreeMap<>(), places = new TreeMap<>();
    private final Map<String, Float> pain = new TreeMap<>();
    private Tasks tasks;
    private Reflexes reflexes;
    private Map<Agent, ?> paused;
    private int ticks, house = -1, houses, nightTicks;
    private long started;

    public static int budget() { return Integer.getInteger("olympus.test.nightsTicks", 48_000); }

    /** A new world draws its house design from its random identity. Runs that compare house times must draw the same one. */
    public NightsProbe() {
        var style = System.getProperty("olympus.test.nightsStyle", "");
        if (style.isEmpty()) return;
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            var id = java.util.stream.LongStream.range(0, 1_000).mapToObj(n -> new UUID(0, n))
                    .filter(n -> style.equals(TownDesign.preference(n))).findFirst()
                    .orElseThrow(() -> new AssertionError("No founding design called " + style));
            try {
                Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-world-id"), id.toString(), StandardOpenOption.CREATE_NEW);
            } catch (IOException ex) {
                throw new AssertionError("Expected a fresh test world", ex);
            }
        });
    }

    /** The roster slots this benchmark spawns, in roster order. */
    public static List<String> crew() {
        return Roster.SLOTS.subList(0, Math.clamp(Integer.getInteger("olympus.test.nightsCrew", 10), 1, Roster.SLOTS.size()));
    }

    private enum First { WEAPON, STONE_WEAPON, SHIELD_OWNED, SHIELD_HELD, ARMOR_WORN, IRON_CHEST, IRON_PICK, FOOD, PICK, STONE_PICK, STONE_AXE,
        DIAMOND, DIAMOND_PICK, DIAMOND_SWORD, DIAMOND_AXE, DIAMOND_ARMOR }
    private static final int STUCK = 1200;

    /** A mob in continuous view. */
    private static final class Seen {
        final int since;
        int last;
        Seen(int since) { this.since = last = since; }
    }

    private static final class Fight {
        final int from;
        final float health;
        final String gear, place;
        final Map<UUID, String> foes = new LinkedHashMap<>();
        final Set<UUID> dead = new HashSet<>();
        int contact, firstHit = -1, hits, blocks;
        float lost, low;

        Fight(int from, float health, String gear, String place) {
            this.from = contact = from;
            this.health = low = health;
            this.gear = gear;
            this.place = place;
        }
    }

    private static final class Track {
        final Agent agent;
        final int[] first = new int[First.values().length];
        final Map<UUID, Seen> seen = new HashMap<>();
        final ArrayDeque<String> trail = new ArrayDeque<>();
        final List<BlockPos> graves = new ArrayList<>();
        final Set<UUID> game = new HashSet<>();
        Fight fight;
        float before;
        int alive, deaths, nightAlive, nightOut, nightUnder, nightIn, asleep, low, starving;
        int underAttack, still, hitAt = -1000;
        Vec3 last;
        boolean yielded, reflex, held;
        BlockPos post = BlockPos.ZERO;
        int posted, idle;
        int food = 20, meals;
        float health = 20, healed;
        int yields, resumed, lost, dropped, fights, won, left;
        float fightLoss;

        Track(Agent agent) {
            this.agent = agent;
            java.util.Arrays.fill(first, -1);
        }
    }

    /** One stack scattered by a death. The entity is followed, never touched. */
    private static final class Drop {
        final Track owner;
        final UUID id;
        final String item;
        final boolean gear;
        ItemEntity entity;
        String fate = "left";
        boolean settled;

        Drop(Track owner, ItemEntity entity) {
            this.owner = owner;
            this.entity = entity;
            id = entity.getUUID();
            item = LiveSnapshot.item(entity.getItem());
            gear = gear(entity.getItem());
        }
    }

    public boolean tick(MinecraftServer server) {
        var list = server.getPlayerList();
        var world = server.overworld();
        if (ticks == 0) {
            if (list.getPlayerCount() < crew) return false;
            for (var slot : crew()) {
                var p = list.getPlayer(new Agent(slot, slot).id());
                if (p == null || !p.onGround()) return false;
                require(p.getInventory().isEmpty(), "Expected no starting items for " + slot);
            }
            begin(server, world);
        }
        ticks++;
        long clock = Math.floorMod(world.getOverworldClockTime(), 24_000L);
        boolean night = clock >= DARK && clock < LIGHT;
        if (night) nightTicks++;
        int built = tasks.settlement.completed().size();
        if (built > houses) {
            if (house < 0) house = ticks;
            LOG.info("NIGHTS house number={} tick={} clock={}", built, ticks, clock);
        }
        houses = built;
        for (var track : tracks.values()) {
            var p = list.getPlayer(track.agent.id());
            require(p != null, "Lost " + track.agent.slot());
            if (p.isAlive()) watch(track, p, night, clock);
        }
        follow(server);
        if (ticks % 6000 == 0) progress(server, clock);
        else if (ticks % 600 == 0) for (var track : tracks.values()) {
            var p = list.getPlayer(track.agent.id());
            LOG.info("NIGHTS doing agent={} tick={} hp={} at={} task={}", track.agent.slot(), ticks, one(p.getHealth()), p.blockPosition().toShortString(),
                    reflexes.state(track.agent).isEmpty() ? tasks.state(track.agent) : reflexes.state(track.agent));
            if (p.isAlive()) kit(track.agent, p);
        }
        if (ticks < budget) return false;
        for (var track : tracks.values()) if (track.fight != null) close(track, "open");
        summary(server);
        return true;
    }

    private void begin(MinecraftServer server, ServerLevel world) {
        tasks = StockProbe.tasks();
        reflexes = field(AgentManager.class, field(Olympus.class, null, "manager"), "reflexes");
        paused = field(Tasks.class, tasks, "interrupted");
        for (var slot : crew()) {
            var agent = new Agent(slot, slot);
            tracks.put(agent.id(), new Track(agent));
        }
        if (from >= 0) world.clockManager().setTotalTicks(world.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), from);
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            var track = tracks.get(entity.getUUID());
            if (track != null) track.before = entity.getHealth() + entity.getAbsorptionAmount();
            return true;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            var track = tracks.get(entity.getUUID());
            if (track != null) struck(track, (ServerPlayer) entity, source,
                    Math.max(0, track.before - entity.getHealth() - entity.getAbsorptionAmount()), blocked);
            else dealt(entity, source, false);
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            var track = tracks.get(entity.getUUID());
            if (track != null) died(track, (ServerPlayer) entity, source);
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            var track = tracks.get(entity.getUUID());
            if (track == null) {
                dealt(entity, source, true);
                return;
            }
            var scattered = new ArrayList<ItemEntity>();
            entity.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), entity.getBoundingBox().inflate(2),
                    drop -> drop.tickCount == 0 && drop.getAge() == 0, scattered, 64);
            for (var drop : scattered) drops.add(new Drop(track, drop));
        });
        server.tickRateManager().setTickRate(rate);
        started = System.nanoTime();
        LOG.info("NIGHTS begin crew={} ticks={} rate={} from={} seed={} spawn={} difficulty={}", crew, budget, rate,
                world.getOverworldClockTime(), world.getSeed(), world.getRespawnData().pos().toShortString(), world.getDifficulty());
    }

    // ---- Fights and deaths ----

    private Fight fight(Track track, ServerPlayer p, float health) {
        if (track.fight == null) {
            track.fight = new Fight(ticks, health, gear(p), place(p));
            track.fights++;
        }
        track.fight.contact = ticks;
        return track.fight;
    }

    private void struck(Track track, ServerPlayer p, DamageSource source, float loss, boolean blocked) {
        String cause = source.getEntity() == null ? source.getMsgId() : kind(source.getEntity());
        pain.merge(cause, loss, Float::sum);
        if (!(source.getEntity() instanceof Mob mob)) return;
        var fight = fight(track, p, track.before);
        fight.foes.putIfAbsent(mob.getUUID(), kind(mob));
        if (blocked && loss == 0) fight.blocks++;
        else {
            fight.hits++;
            track.hitAt = ticks;
            if (fight.firstHit < 0) fight.firstHit = ticks;
        }
        fight.lost += loss;
        track.fightLoss += loss;
        fight.low = Math.min(fight.low, p.getHealth());
    }

    private void dealt(LivingEntity victim, DamageSource source, boolean dead) {
        if (!(victim instanceof Mob) || source.getEntity() == null) return;
        var track = tracks.get(source.getEntity().getUUID());
        // Dinner is not a fight.
        if (track == null || !(victim instanceof Enemy) && (track.fight == null || !track.fight.foes.containsKey(victim.getUUID()))) return;
        var p = (ServerPlayer) source.getEntity();
        if (!p.isAlive()) return;
        var fight = fight(track, p, p.getHealth());
        fight.foes.putIfAbsent(victim.getUUID(), kind(victim));
        if (dead) {
            killed.merge(kind(victim), 1, Integer::sum);
            for (var other : tracks.values()) if (other.fight != null && other.fight.foes.containsKey(victim.getUUID()))
                other.fight.dead.add(victim.getUUID());
        }
    }

    private void died(Track track, ServerPlayer p, DamageSource source) {
        var killer = source.getEntity();
        String cause = killer == null ? source.getMsgId() : kind(killer)
                + (source.getDirectEntity() == killer || source.getDirectEntity() == null ? "" : "/" + kind(source.getDirectEntity()));
        if (killer == null && track.fight != null) cause += "+" + String.join("+", new HashSet<>(track.fight.foes.values()));
        if (killer instanceof Mob mob) {
            var fight = fight(track, p, track.before);
            fight.foes.putIfAbsent(mob.getUUID(), kind(mob));
            fight.lost += track.before;
            track.fightLoss += track.before;
            pain.merge(kind(mob), track.before, Float::sum);
            if (fight.firstHit < 0) fight.firstHit = ticks;
        } else pain.merge(source.getMsgId(), track.before, Float::sum);
        track.deaths++;
        long clock = Math.floorMod(((ServerLevel) p.level()).getServer().overworld().getOverworldClockTime(), 24_000L);
        String place = place(p) + (clock >= DARK && clock < LIGHT ? "/night" : "/day") + (nearHome(p) ? "/home" : "/away");
        causes.merge(cause, 1, Integer::sum);
        places.merge(place, 1, Integer::sum);
        var at = p.blockPosition();
        long again = track.graves.stream().filter(grave -> grave.distSqr(at) <= 16 * 16).count();
        track.graves.add(at.immutable());
        var sight = killer == null ? null : track.seen.get(killer.getUUID());
        var fight = track.fight;
        LOG.info("NIGHTS death agent={} tick={} clock={} cause={} place={} at={} sightSeconds={} hitSeconds={} fight=[{}] engaged={} now=[{}] task={} samePlace={}",
                track.agent.slot(), ticks, clock, cause, place, at.toShortString(),
                sight == null ? "unseen" : seconds(ticks - sight.since), fight == null || fight.firstHit < 0 ? "-" : seconds(ticks - fight.firstHit),
                fight == null ? "" : foes(fight), fight == null ? "-" : one(fight.health) + "hp " + fight.gear + " in " + fight.place,
                gear(p) + " food=" + p.getFoodData().getFoodLevel(), tasks.state(track.agent), again);
        for (var line : track.trail) LOG.info("NIGHTS trail agent={} {}", track.agent.slot(), line);
        track.trail.clear();
        if (fight != null) close(track, "died");
        track.seen.clear();
        track.last = null;
        track.hitAt = -1000;
        // The respawned body starts fed and whole. That is not a meal.
        track.food = 20;
        track.health = 20;
    }

    private void close(Track track, String outcome) {
        var fight = track.fight;
        track.fight = null;
        if (outcome.equals("won")) track.won++;
        if (outcome.equals("left")) track.left++;
        LOG.info("NIGHTS fight agent={} tick={} seconds={} foes=[{}] killed={}/{} hits={} blocked={} lost={} health={} low={} gear=[{}] place={} outcome={}",
                track.agent.slot(), fight.from, seconds(fight.contact - fight.from), foes(fight), fight.dead.size(), fight.foes.size(),
                fight.hits, fight.blocks, one(fight.lost), one(fight.health), one(fight.low), fight.gear, fight.place, outcome);
    }

    private static String foes(Fight fight) {
        var counts = new TreeMap<String, Integer>();
        for (var foe : fight.foes.values()) counts.merge(foe, 1, Integer::sum);
        return counts.toString().replaceAll("[{}]", "");
    }

    // ---- Per player observation ----

    private void watch(Track track, ServerPlayer p, boolean night, long clock) {
        track.alive++;
        var inventory = p.getInventory();
        var agent = track.agent;
        if (ticks % 5 == 0) for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) {
                first(track, First.WEAPON);
                if (!LiveSnapshot.item(stack).startsWith("wooden_")) first(track, First.STONE_WEAPON);
            }
            if (stack.is(Items.SHIELD)) first(track, First.SHIELD_OWNED);
            if (stack.is(Items.IRON_PICKAXE)) first(track, First.IRON_PICK);
            if (stack.is(ItemTags.PICKAXES)) {
                first(track, First.PICK);
                if (!stack.is(Items.WOODEN_PICKAXE)) first(track, First.STONE_PICK);
            }
            if (stack.is(ItemTags.AXES) && !stack.is(Items.WOODEN_AXE)) first(track, First.STONE_AXE);
            if (stack.is(Items.DIAMOND)) first(track, First.DIAMOND);
            if (stack.is(Items.DIAMOND_PICKAXE)) first(track, First.DIAMOND_PICK);
            if (stack.is(Items.DIAMOND_SWORD)) first(track, First.DIAMOND_SWORD);
            if (stack.is(Items.DIAMOND_AXE)) first(track, First.DIAMOND_AXE);
            if (Reflexes.edible(stack)) first(track, First.FOOD);
        }
        if (p.getOffhandItem().is(Items.SHIELD)) {
            first(track, First.SHIELD_OWNED);
            first(track, First.SHIELD_HELD);
        }
        if (p.getArmorValue() > 0) first(track, First.ARMOR_WORN);
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET))
            if (LiveSnapshot.item(p.getItemBySlot(slot)).startsWith("diamond_")) first(track, First.DIAMOND_ARMOR);
        stays(track, p);
        if (p.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE) || p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE))
            first(track, First.IRON_CHEST);
        if (p.getHealth() <= 8) track.low++;
        int food = p.getFoodData().getFoodLevel();
        if (food > track.food) track.meals++;
        track.food = food;
        track.healed += Math.max(0, p.getHealth() - track.health);
        track.health = p.getHealth();
        if (p.getHealth() < p.getMaxHealth() && p.getFoodData().getFoodLevel() < 18) track.starving++;
        if (night) {
            track.nightAlive++;
            if (p.isSleeping()) track.asleep++;
            switch (place(p)) {
                case "surface" -> track.nightOut++;
                case "house" -> track.nightIn++;
                default -> track.nightUnder++;
            }
        }
        // Standing still while something is landing blows is the worst thing a player can do.
        if (ticks - track.hitAt <= 40) {
            track.underAttack++;
            if (track.last != null && track.last.distanceToSqr(p.position()) < 0.0004 && !p.isUsingItem() && !p.isSwinging()) track.still++;
        }
        track.last = p.position();
        String reflex = reflexes.state(agent);
        jobs(track, agent, reflex);
        // Spread the sight rays over four ticks.
        if ((ticks + agent.id().hashCode()) % 4 == 0) look(track, p);
        if (ticks % 20 == 0) {
            Mob near = null;
            for (var id : track.seen.keySet()) if (p.level().getEntity(id) instanceof Mob mob && mob.isAlive()
                    && (near == null || p.distanceToSqr(mob) < p.distanceToSqr(near))) near = mob;
            track.trail.addLast("tick=" + ticks + " hp=" + one(p.getHealth()) + " food=" + p.getFoodData().getFoodLevel()
                    + " at=" + p.blockPosition().toShortString() + " near=" + (near == null ? "-" : kind(near) + "@" + one(p.distanceTo(near)))
                    + " seen=" + track.seen.size() + " guard=" + p.isBlocking() + " hand=" + LiveSnapshot.item(p.getMainHandItem())
                    + " state=" + (reflex.isEmpty() ? tasks.state(agent) : reflex));
            if (track.trail.size() > 12) track.trail.removeFirst();
        }
        if (track.fight != null && ticks - track.fight.contact > QUIET)
            close(track, track.fight.dead.size() == track.fight.foes.size() ? "won" : "left");
    }

    /** Who has not left a small spot for a whole minute, and what is around them. For the reader of the log only. */
    private void stays(Track track, ServerPlayer p) {
        if (reflexes.state(track.agent).isEmpty() && !tasks.busy(track.agent)) track.idle++;
        if (!track.post.closerThan(p.blockPosition(), 3)) {
            track.post = p.blockPosition().immutable();
            track.posted = ticks;
        }
        if (p.isSleeping() || ticks == track.posted || (ticks - track.posted) % STUCK != 0) return;
        LOG.info("NIGHTS stays agent={} tick={} for={} at={} hp={} food={} ground={} water={} state={}/{}", track.agent.slot(), ticks, ticks - track.posted,
                p.blockPosition().toShortString(), one(p.getHealth()), p.getFoodData().getFoodLevel(), p.onGround(), p.isInWater(),
                reflexes.state(track.agent), tasks.state(track.agent));
        if (ticks - track.posted != STUCK) return;
        for (int y = 3; y >= -1; y--) {
            var row = new StringBuilder();
            for (int z = -2; z <= 2; z++) {
                for (int x = -2; x <= 2; x++) {
                    var state = p.level().getBlockState(p.blockPosition().offset(x, y, z));
                    var fluid = state.getFluidState();
                    row.append(state.isAir() ? "." : BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath() + (fluid.isEmpty() ? "" : fluid.isSource() ? "!" : fluid.getAmount())).append(' ');
                }
                row.append("| ");
            }
            LOG.info("NIGHTS around agent={} y={} {}", track.agent.slot(), y, row);
        }
    }

    /** What somebody would meet the next monster with, and whether there was anything to hunt. For the reader of the log only. */
    private void kit(Agent agent, ServerPlayer p) {
        int ready = 0, raw = 0, iron = p.getInventory().countItem(Items.IRON_INGOT);
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (Reflexes.edible(stack)) ready += stack.getCount();
            else if (!stack.is(Items.ROTTEN_FLESH) && (stack.is(ItemTags.MEAT) || stack.is(Items.COD) || stack.is(Items.SALMON))) raw += stack.getCount();
        }
        int game = 0;
        for (var animal : p.level().getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, p.getBoundingBox().inflate(48, 12, 48)))
            if (animal.isAlive() && !animal.isBaby() && Hunt.species(animal) != null && p.hasLineOfSight(animal)) game++;
        LOG.info("NIGHTS kit agent={} tick={} place={} hp={} food={} full={} armor={} shield={} ready={} raw={} iron={} game={} rawIron={} boards={} coal={} y={}", agent.slot(), ticks,
                place(p), one(p.getHealth()), p.getFoodData().getFoodLevel(), one(p.getFoodData().getSaturationLevel()), p.getArmorValue(),
                p.getOffhandItem().is(Items.SHIELD), ready, raw, iron, game,
                p.getInventory().countItem(Items.RAW_IRON), p instanceof carpet.patches.EntityPlayerMPFake body ? SupplyWork.boards(body) : 0,
                p.getInventory().countItem(Items.COAL), p.getBlockY());
    }

    private void first(Track track, First what) {
        if (track.first[what.ordinal()] >= 0) return;
        track.first[what.ordinal()] = ticks;
        LOG.info("NIGHTS first agent={} what={} tick={}", track.agent.slot(), what.name().toLowerCase(Locale.ROOT), ticks);
    }

    private void look(Track track, ServerPlayer p) {
        var near = new ArrayList<Mob>();
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(SIGHT, 12, SIGHT), mob -> mob instanceof Enemy && mob.isAlive(), near, 24);
        for (var mob : near) if (p.hasLineOfSight(mob)) track.seen.computeIfAbsent(mob.getUUID(), id -> new Seen(ticks)).last = ticks;
        track.seen.values().removeIf(seen -> ticks - seen.last > GAP);
        // Dinner that walked past in plain sight.
        if (ticks % 20 >= 4) return;
        var herd = new ArrayList<Animal>();
        p.level().getEntities(EntityTypeTest.forClass(Animal.class), p.getBoundingBox().inflate(32, 12, 32),
                animal -> animal.isAlive() && !animal.isBaby() && Hunt.species(animal) != null, herd, 16);
        for (var animal : herd) if (p.hasLineOfSight(animal)) track.game.add(animal.getUUID());
    }

    /** Follow a job through a danger response: paused and resumed, paused and never resumed, or cancelled at once. */
    private void jobs(Track track, Agent agent, String reflex) {
        boolean danger = reflex.startsWith("survival") && !reflex.equals("survival EAT") && !reflex.startsWith("survival RECOVER");
        boolean yielded = paused.containsKey(agent);
        boolean busy = tasks.busy(agent);
        if (danger && !track.reflex && track.held && !busy) track.dropped++;
        if (yielded && !track.yielded && danger) track.yields++;
        else if (!yielded && track.yielded) {
            if (busy) track.resumed++;
            else track.lost++;
        }
        track.yielded = yielded;
        track.reflex = danger;
        track.held = busy;
    }

    // ---- Dropped gear ----

    private void follow(MinecraftServer server) {
        for (var drop : drops) {
            if (drop.settled) continue;
            var item = drop.entity;
            if (!item.isRemoved()) continue;
            var reason = item.getRemovalReason();
            if (reason == Entity.RemovalReason.UNLOADED_TO_CHUNK || reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
                if (ticks % 20 == 0 && item.level().getEntity(drop.id) instanceof ItemEntity back) drop.entity = back;
                continue;
            }
            drop.settled = true;
            if (reason == Entity.RemovalReason.KILLED) drop.fate = "destroyed";
            else if (item.getAge() >= 5990) drop.fate = "despawned";
            else {
                ServerPlayer taker = null;
                for (var p : server.getPlayerList().getPlayers()) if (p.isAlive() && p.level() == item.level()
                        && p.distanceToSqr(item) <= 4 * 4 && (taker == null || p.distanceToSqr(item) < taker.distanceToSqr(item))) taker = p;
                drop.fate = taker == null ? "merged" : taker.getUUID().equals(drop.owner.agent.id()) ? "self" : "mate";
            }
        }
    }

    private static boolean gear(ItemStack stack) {
        return stack.isDamageableItem() || stack.is(Items.IRON_INGOT) || stack.is(Items.RAW_IRON) || stack.is(Items.DIAMOND);
    }

    // ---- Descriptions ----

    private static String kind(Entity entity) { return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath(); }

    /** Inside a finished house, under the open sky or below rock. Trees leave some sky light. */
    private String place(ServerPlayer p) {
        if (p.level().dimension() != Level.OVERWORLD) return p.level().dimension().identifier().getPath();
        var at = p.blockPosition();
        for (var home : tasks.settlement.completed())
            if (at.getX() >= home.x() && at.getX() < home.x() + home.width() && at.getZ() >= home.z()
                    && at.getZ() < home.z() + home.depth() && at.getY() >= home.y() - 1 && at.getY() < home.y() + 12) return "house";
        return p.level().getBrightness(LightLayer.SKY, BlockPos.containing(p.getEyePosition())) >= 6 ? "surface" : "cave";
    }

    private boolean nearHome(ServerPlayer p) {
        var at = p.blockPosition();
        var built = tasks.settlement.completed();
        var yard = tasks.claims().meetingPoint();
        if (built.isEmpty()) return yard != null && yard.atY(at.getY()).distSqr(at) <= HOME * HOME;
        for (var home : built) if (new BlockPos(home.x() + home.width() / 2, at.getY(), home.z() + home.depth() / 2).distSqr(at) <= HOME * HOME) return true;
        return false;
    }

    private static String gear(ServerPlayer p) {
        String weapon = "none";
        int best = -1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (!stack.is(ItemTags.SWORDS) && !stack.is(ItemTags.AXES)) continue;
            int tier = stack.getMaxDamage();
            if (tier > best) {
                best = tier;
                weapon = LiveSnapshot.item(stack);
            }
        }
        String shield = p.getOffhandItem().is(Items.SHIELD) ? "held" : p.getInventory().countItem(Items.SHIELD) > 0 ? "packed" : "none";
        return "armor=" + p.getArmorValue() + " shield=" + shield + " weapon=" + weapon;
    }

    private static String one(double value) { return String.format(Locale.ROOT, "%.1f", value); }
    private static String seconds(int ticks) { return one(ticks / 20.0); }

    // ---- Reports ----

    private void progress(MinecraftServer server, long clock) {
        LOG.info("NIGHTS progress tick={} clock={} tps={} houses={} deaths={}", ticks, clock,
                one(ticks / ((System.nanoTime() - started) / 1e9)), houses, tracks.values().stream().mapToInt(t -> t.deaths).sum());
        for (var track : tracks.values()) {
            var p = server.getPlayerList().getPlayer(track.agent.id());
            var bag = new TreeMap<String, Integer>();
            for (var stack : p.getInventory().getNonEquipmentItems()) if (!stack.isEmpty()) bag.merge(LiveSnapshot.item(stack), stack.getCount(), Integer::sum);
            LOG.info("NIGHTS status agent={} tick={} hp={} food={} at={} place={} {} task={} bag={}", track.agent.slot(), ticks, one(p.getHealth()),
                    p.getFoodData().getFoodLevel(), p.blockPosition().toShortString(), place(p), gear(p),
                    reflexes.state(track.agent).isEmpty() ? tasks.state(track.agent) : reflexes.state(track.agent), bag);
        }
    }

    private void summary(MinecraftServer server) {
        long alive = 0, nightAlive = 0, out = 0, in = 0, under = 0, asleep = 0, low = 0, starving = 0, attacked = 0, still = 0;
        var game = new HashSet<UUID>();
        int meals = 0;
        float healed = 0;
        int deaths = 0, repeat = 0, yields = 0, resumed = 0, lost = 0, dropped = 0, fights = 0, won = 0, left = 0;
        float fightLoss = 0;
        for (var t : tracks.values()) {
            alive += t.alive; nightAlive += t.nightAlive; out += t.nightOut; in += t.nightIn; under += t.nightUnder;
            asleep += t.asleep; low += t.low; starving += t.starving; attacked += t.underAttack; still += t.still;
            deaths += t.deaths; yields += t.yields; resumed += t.resumed; lost += t.lost; dropped += t.dropped;
            meals += t.meals; healed += t.healed; game.addAll(t.game);
            fights += t.fights; won += t.won; left += t.left; fightLoss += t.fightLoss;
            for (int i = 1; i < t.graves.size(); i++) {
                var at = t.graves.get(i);
                if (t.graves.subList(0, i).stream().anyMatch(grave -> grave.distSqr(at) <= 16 * 16)) repeat++;
            }
            var tools = new java.util.TreeSet<String>();
            var wearer = server.getPlayerList().getPlayer(t.agent.id());
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                var id = LiveSnapshot.item(wearer.getInventory().getItem(i));
                if (id.endsWith("_pickaxe") || id.endsWith("_axe") || id.endsWith("_sword") || id.endsWith("_shovel")) tools.add(id);
            }
            LOG.info("NIGHTS tools agent={} idle={} {}", t.agent.slot(), percent(t.idle, t.alive), tools);
            LOG.info("NIGHTS agent={} deaths={} fights={} won={} left={} lostHealth={} nightOutside={} lowSeconds={} meals={} healed={} gameSeen={} yields={} resumed={} lost={} dropped={}",
                    t.agent.slot(), t.deaths, t.fights, t.won, t.left, one(t.fightLoss), percent(t.nightOut, t.nightAlive), t.low / 20,
                    t.meals, one(t.healed), t.game.size(), t.yields, t.resumed, t.lost, t.dropped);
        }
        var fates = new TreeMap<String, Integer>();
        var gearFates = new TreeMap<String, Integer>();
        for (var drop : drops) {
            fates.merge(drop.fate, 1, Integer::sum);
            if (drop.gear) gearFates.merge(drop.fate, 1, Integer::sum);
        }
        double hours = alive / 72_000.0;
        for (var what : First.values()) {
            var times = tracks.values().stream().mapToInt(t -> t.first[what.ordinal()]).filter(t -> t >= 0).sorted().toArray();
            LOG.info("NIGHTS gear what={} reached={}/{} first={} median={} last={}", what.name().toLowerCase(Locale.ROOT), times.length, tracks.size(),
                    times.length == 0 ? "-" : times[0], 2 * times.length <= tracks.size() ? "-" : times[tracks.size() / 2],
                    times.length < tracks.size() ? "-" : times[times.length - 1]);
        }
        LOG.info("NIGHTS causes {}", causes);
        LOG.info("NIGHTS places {}", places);
        var damage = new TreeMap<String, String>();
        pain.forEach((kind, amount) -> damage.put(kind, one(amount)));
        LOG.info("NIGHTS damage {}", damage);
        LOG.info("NIGHTS killed {} total={}", killed, killed.values().stream().mapToInt(n -> n).sum());
        LOG.info("NIGHTS drops stacks={} gear={}", fates, gearFates);
        LOG.info("NIGHTS result seed={} crew={} ticks={} nightTicks={} tps={} deaths={} perAgentHour={} samePlace={} fights={} won={} left={} lossPerFight={} house={} houses={} nightOutside={} nightCave={} nightHouse={} asleep={} lowHealth={} hungryWounds={} stillUnderAttack={} yields={} resumed={} lost={} dropped={} killed={} meals={} healed={} gameSeen={}",
                server.overworld().getSeed(), tracks.size(), ticks, nightTicks, one(ticks / ((System.nanoTime() - started) / 1e9)), deaths,
                String.format(Locale.ROOT, "%.2f", deaths / Math.max(0.001, hours)), repeat, fights, won, left, one(fightLoss / Math.max(1, fights)), house, houses,
                percent(out, nightAlive), percent(under, nightAlive), percent(in, nightAlive), percent(asleep, nightAlive), percent(low, alive),
                percent(starving, alive), percent(still, attacked), yields, resumed, lost, dropped, killed.values().stream().mapToInt(n -> n).sum(),
                meals, one(healed), game.size());
    }

    private static String percent(long part, long whole) { return one(100.0 * part / Math.max(1, whole)) + "%"; }

    @SuppressWarnings("unchecked")
    private static <T> T field(Class<?> type, Object owner, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Benchmark cannot observe " + name, error);
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
