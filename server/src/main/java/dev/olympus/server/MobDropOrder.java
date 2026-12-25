package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CombatPlan.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A finite order for drops that only hostile mobs carry: bones and arrows, rotten flesh, string and spider
 * eyes, gunpowder at night, phantom membranes and slimeballs. The agent waits near home for dark, chooses one
 * visible quarry at a time and lets {@link Combat} fight it. It credits only kills the server attributes to
 * this player, collects only the requested item from those kill sites and counts only its real inventory,
 * including what it already held. Never sleeps while active ({@link NightWork}).
 *
 * <p>Work is bounded: one mob query every ten ticks (16 candidates, six sight rays), one drop query every
 * five ticks per recent kill site (at most four sites, eight items each) and a fixed set of tracked mobs.
 */
final class MobDropOrder implements Skill, NightWork {
    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    /** Horizontal hunting range around home. Patrol legs and quarries stay inside it. */
    static final int RANGE = 40;
    private static final int SCAN = 24;
    private static final int CANDIDATES = 16;
    private static final int RAYS = 6;
    private static final int TRACKED = 16;
    private static final int SITES = 4;
    private static final int[] RINGS = {12, 20, 28};

    /** Where a credited mob fell and when it was last seen alive. Its drops are younger than that. */
    private record Site(Vec3 at, long seen) {}
    private record Watched(Mob mob, long seen) {}

    private final Claims claims;
    private final MobDrops.Source source;
    private final Item item;
    private final int goal;
    private final BlockPos home;
    private final boolean combat;
    private final boolean patrol;
    private final Navigator navigator = new Navigator();
    private final MobDrops.Nights nights = new MobDrops.Nights();
    private final Map<UUID, Watched> watched = new LinkedHashMap<>();
    private final Set<UUID> credited = new HashSet<>();
    private final Set<UUID> missed = new HashSet<>();
    private final List<Site> sites = new ArrayList<>();
    private final Map<Integer, String> skipped = new java.util.HashMap<>();
    private Mob quarry;
    private ItemEntity pickup;
    private Vec3 leg;
    private BlockPos post;
    private Outcome result;
    private String status = "getting ready";
    private int ticks, held, kills, legs, close, chase, travel, idle, resting, homing, pause, refusals, killStat;
    private long nextScan, nextLook, nextNotice, lastTick;
    private boolean started, insomnia, rested;

    /** An owner's order: patrol near home after dark until the goal, the night budget or a stop. */
    MobDropOrder(Claims claims, MobDrops.Request request, BlockPos home, boolean combat) {
        this(claims, request, home, combat, true);
    }

    private MobDropOrder(Claims claims, MobDrops.Request request, BlockPos home, boolean combat, boolean patrol) {
        this.claims = claims;
        this.source = request.source();
        this.goal = request.count();
        this.item = item(source.item());
        this.home = home.immutable();
        this.combat = combat;
        this.patrol = patrol;
    }

    /**
     * A recipe's short supply step: only after dark (or in a dark place), only when a huntable source is
     * already in sight and never for phantoms, which need nights of waiting. Null otherwise.
     */
    static MobDropOrder forPlanner(EntityPlayerMPFake p, Claims claims, String id, int due) {
        return supply(p, claims, id, due, false);
    }

    /** One armed hand of a building crew goes round near the site by night. By day there is nothing to hunt. */
    static MobDropOrder forCrew(EntityPlayerMPFake p, Claims claims, String id, int due) {
        return supply(p, claims, id, Math.min(due, 16), true);
    }

    private static MobDropOrder supply(EntityPlayerMPFake p, Claims claims, String id, int due, boolean patrol) {
        var source = MobDrops.TABLE.get(id);
        if (source == null || !source.chase() || source.insomnia() || due < 1) return null;
        var level = p.level();
        boolean night = MobDrops.night(level.getOverworldClockTime());
        if (level.dimension() != Level.OVERWORLD || !night && !dark(level, p.blockPosition()) || !p.onGround()
                || p.getHealth() < 14 || p.getFoodData().getFoodLevel() <= 6 || !weapon(p)
                || !MenuActions.hasRoom(p, new ItemStack(item(id)))) return null;
        int goal = Math.min(MobDrops.MAX, p.getInventory().countItem(item(id)) + due);
        var order = new MobDropOrder(claims, new MobDrops.Request(id, goal), p.blockPosition(), true, patrol);
        if (patrol) return night ? order : null;
        var seen = order.choose(p, level.getGameTime(), night);
        claims.release(order);
        return seen == null ? null : order;
    }

    String item() { return source.item(); }

    /** Crew selection: prefer someone who already holds some, is armed and, for phantoms, has a bow. */
    static double fit(EntityPlayerMPFake p, MobDrops.Request want) {
        int held = p.getInventory().countItem(item(want.item()));
        return Math.min(held, want.count()) * 15 + (weapon(p) ? 10 : -50)
                + (bow(p) >= 0 ? want.source().insomnia() ? 8 : 2 : 0) + p.getHealth() / 4;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var level = p.level();
        long now = level.getGameTime();
        ticks++;
        int before = held;
        held = p.getInventory().countItem(item);
        if (!started) {
            started = true;
            killStat = killStat(p);
            lastTick = now;
            Olympus.LOG.info("event=drops_start agent={} item={} goal={} held={} home={} night={}", p.getScoreboardName(),
                    source.item(), goal, held, home.toShortString(), MobDrops.night(level.getOverworldClockTime()));
        } else if (held != before) {
            Olympus.LOG.info("event=drops_count agent={} item={} held={} goal={}", p.getScoreboardName(), source.item(), held, goal);
        }
        nights.observe(level.getOverworldClockTime());
        if (result == null && held >= goal) decide(p, Outcome.SUCCESS, "in my inventory");
        if (result != null) return homeward(p);
        if (!combat) return fail(p, "my combat is disabled, so I can't hunt");
        if (level.dimension() != Level.OVERWORLD) return fail(p, "I only hunt in the Overworld");
        if (!p.isAlive() || p.isSleeping() || p.isPassenger() || p.containerMenu != p.inventoryMenu)
            return fail(p, "unsafe to continue");
        if (!Protection.permits(p, p.blockPosition())) return fail(p, "standing on protected ground");
        if (!MenuActions.hasRoom(p, new ItemStack(item))) return fail(p, "my inventory is full");
        if (!weapon(p)) return fail(p, "I need a sword, an axe or a bow with arrows to hunt");
        int food = p.getFoodData().getFoodLevel();
        if (food <= 3 || food <= 6 && !hasFood(p)) return give(p, "too hungry to keep hunting");
        if (ticks > budget()) return give(p, "out of time");
        // A fight runs under Reflexes, so this order may not have ticked while its quarry died.
        boolean resumed = now - lastTick > 1;
        if (resumed || now >= nextNotice) notice(p, now);
        int explained = kills;
        credit(p, now);
        unseen(p, kills - explained);
        if (resumed) nextScan = now;
        lastTick = now;
        var collecting = collect(p, now);
        if (collecting != null) return collecting;
        boolean night = nights.dark();
        int allowed = MobDrops.nights(source);
        if (!night && nights.ended() >= allowed && quarry == null)
            return give(p, "dawn after " + allowed + (allowed == 1 ? " night" : " nights"));
        if (resting > 0 || p.getHealth() < 12) return rest(p);
        if (source.insomnia()) return phantoms(p, now, night);
        return hunt(p, now, night);
    }

    // ---- Hunting ----

    private Outcome hunt(EntityPlayerMPFake p, long now, boolean night) {
        if (quarry == null && now >= nextScan) {
            nextScan = now + 10;
            quarry = choose(p, now, night);
            if (quarry != null) {
                close = chase = 0;
                idle = 0;
                leg = null;
                Olympus.LOG.info("event=drops_target agent={} target={} id={} distance={} night={}", p.getScoreboardName(),
                        Combat.name(quarry), quarry.getId(), round(p.distanceTo(quarry)), night);
            }
        }
        if (quarry != null) return pursue(p, now);
        if (!night) return await(p, "waiting for nightfall to hunt " + source.quarry());
        if (!patrol) {
            if (++idle > 400) return give(p, "no more " + source.quarry() + " nearby");
            return await(p, "watching for " + source.quarry());
        }
        return patrol(p);
    }

    private Outcome pursue(EntityPlayerMPFake p, long now) {
        if (!valid(p, quarry)) {
            drop(p);
            return Outcome.RUNNING;
        }
        watched.put(quarry.getUUID(), new Watched(quarry, now));
        HuntIntent.mark(p, quarry, 200);
        var kind = Hostiles.profile(quarry).kind();
        boolean ranged = kind == Kind.RANGED || kind == Kind.FLYING;
        // Without a shield or a bow, close on an archer only to the range where combat will charge it.
        double reach = ranged ? (bow(p) >= 0 || shield(p) ? HuntIntent.RANGED - 2 : 7) : HuntIntent.MELEE - 2;
        double distance = p.distanceTo(quarry);
        status = "hunting a " + Combat.name(quarry) + " for " + source.label(goal);
        if (distance <= reach && p.hasLineOfSight(quarry)) {
            navigator.stop(p);
            Survival.inputs(p).stopMovement();
            Navigator.face(p, quarry.getEyePosition(), 30);
            if (++close > (kind == Kind.FLYING ? 400 : 100)) return miss(p, "it would not come to a fight");
            return Outcome.RUNNING;
        }
        if (kind == Kind.FLYING) {
            // Never chase a flier on foot. Wait at the post for its next pass.
            if (++close > 400) return miss(p, "it stayed out of reach");
            return Outcome.RUNNING;
        }
        if (++chase > 400 || horizontal(p.position(), home) > RANGE + 8) return miss(p, "it led me too far from home");
        homing = 0;
        var step = navigator.tick(p, quarry.position(), Math.max(2, reach - 2));
        if (step == Navigator.Result.WALKING || step == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        return miss(p, "no safe way to reach it");
    }

    /** The nearest eligible source in sight. Also remembers every source nearby, to credit kills later. */
    private Mob choose(EntityPlayerMPFake p, long now, boolean night) {
        var level = p.level();
        var found = new ArrayList<Mob>();
        level.getEntities(MOBS, p.getBoundingBox().inflate(SCAN, source.insomnia() ? 40 : 10, SCAN),
                mob -> mob.isAlive() && source(mob), found, CANDIDATES);
        found.sort(Comparator.comparingDouble(p::distanceToSqr));
        int rays = 0;
        Mob best = null;
        for (var mob : found) {
            track(mob, now);
            if (best != null || !source.chase() || !eligible(p, mob, found, night) || rays++ >= RAYS
                    || !p.hasLineOfSight(mob) || !claims.reserveAnimal(mob.getUUID(), this)) continue;
            best = mob;
        }
        return best;
    }

    private boolean eligible(EntityPlayerMPFake p, Mob mob, List<Mob> nearby, boolean night) {
        var profile = Hostiles.profile(mob);
        if (profile == null || profile.kind() == Kind.NEUTRAL || profile.kind() == Kind.AVOID
                || profile.kind() == Kind.EXPLOSIVE || missed.contains(mob.getUUID())) return false;
        // Someone's mob, a mount or rider, one in a water or lava channel, a burning one or a curable villager.
        if (Hostiles.protectedEntity(mob) || mob.isPersistenceRequired() || mob.isInvisibleTo(p) || !mob.isPickable()
                || mob.isPassenger() || mob.isVehicle() || mob.isInWater() || mob.isInLava() || mob.isOnFire()
                || mob instanceof ZombieVillager || p.isAlliedTo(mob) || !p.canAttack(mob)) return false;
        var pos = mob.blockPosition();
        var level = p.level();
        if (!NavigationTerrain.loaded(level, p.blockPosition(), pos) || !Protection.permits(p, pos)
                || claims.building(pos) || claims.inYard(pos) || horizontal(mob.position(), home) > RANGE
                || !level.getWorldBorder().isWithinBounds(mob.getBoundingBox())) return false;
        if (profile.kind() != Kind.FLYING && Math.abs(mob.getY() - p.getY()) > 6) return false;
        // A cluster of one kind is a spawner or a farm, never wandering game.
        int crowd = 0;
        for (var other : nearby) if (other != mob && other.getType() == mob.getType() && other.distanceToSqr(mob) < 16) crowd++;
        if (crowd >= 4) return false;
        // By day, only a mob that is standing in the dark.
        return night || dark(level, pos);
    }

    private boolean valid(EntityPlayerMPFake p, Mob mob) {
        return mob.level() == p.level() && mob.isAlive() && !mob.isRemoved() && !mob.isInvisibleTo(p)
                && !Hostiles.protectedEntity(mob) && !mob.isOnFire() && horizontal(mob.position(), home) <= RANGE + 4
                && p.distanceToSqr(mob) <= 32 * 32 && Protection.permits(p, mob.blockPosition())
                && NavigationTerrain.loaded(p.level(), p.blockPosition(), mob.blockPosition());
    }

    private Outcome miss(EntityPlayerMPFake p, String why) {
        Olympus.LOG.info("event=drops_miss agent={} target={} reason=\"{}\"", p.getScoreboardName(), Combat.name(quarry), why);
        missed.add(quarry.getUUID());
        drop(p);
        status = "gave up on one: " + why;
        if (++refusals >= 8 && kills == 0) return give(p, "no " + source.quarry() + " would come to a fight");
        return Outcome.RUNNING;
    }

    private void drop(EntityPlayerMPFake p) {
        if (quarry == null) return;
        quarry = null;
        HuntIntent.clear(p);
        navigator.stop(p);
        claims.release(this);
    }

    private Outcome patrol(EntityPlayerMPFake p) {
        if (pause > 0) {
            pause--;
            return await(p, "watching for " + source.quarry() + " from home");
        }
        if (leg == null) {
            int bearing = Math.floorMod(p.getUUID().hashCode() + legs * 3, 8);
            int radius = RINGS[(legs / 8) % RINGS.length];
            double angle = bearing * Math.PI / 4;
            leg = new Vec3(home.getX() + .5 + Math.sin(angle) * radius, home.getY(), home.getZ() + .5 + Math.cos(angle) * radius);
            legs++;
        }
        status = "patrolling near home for " + source.quarry();
        homing = 0;
        var step = navigator.tick(p, leg, 3);
        if (step == Navigator.Result.WALKING) return Outcome.RUNNING;
        navigator.stop(p);
        leg = null;
        if (legs % 8 == 0) pause = 160;
        return Outcome.RUNNING;
    }

    // ---- Phantoms ----

    private Outcome phantoms(EntityPlayerMPFake p, long now, boolean night) {
        int awake = p.getStats().getValue(Stats.CUSTOM, Stats.TIME_SINCE_REST);
        boolean ready = MobDrops.insomniac(awake);
        if (!rested || ready != insomnia) {
            rested = true;
            insomnia = ready;
            Olympus.LOG.info("event=drops_insomnia agent={} ready={} timeSinceRest={} nights={}", p.getScoreboardName(),
                    ready, awake, nights.ended());
        }
        String rest = MobDrops.daysAwake(awake) + " days since I slept";
        if (!night) {
            post = null;
            drop(p);
            return await(p, "staying awake for phantoms, " + rest + (ready ? "" : "; they come after 3"));
        }
        if (post == null) {
            post = openSky(p);
            if (post == null) return give(p, "no open sky near home where phantoms could find me");
            if (post.getY() < p.level().getSeaLevel()) return give(p, "home is below sea level, where phantoms never spawn");
        }
        if (quarry == null && now >= nextScan) {
            nextScan = now + 10;
            quarry = choose(p, now, true);
            if (quarry != null) {
                close = 0;
                Olympus.LOG.info("event=drops_target agent={} target=phantom id={} distance={} timeSinceRest={}",
                        p.getScoreboardName(), quarry.getId(), round(p.distanceTo(quarry)), awake);
            }
        }
        var spot = Vec3.atBottomCenterOf(post);
        if (horizontal(p.position(), spot) > 1.2) {
            var step = navigator.tick(p, spot, 0.6);
            status = "heading to open sky near home";
            if (step == Navigator.Result.WALKING || step == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            navigator.stop(p);
            post = p.level().canSeeSky(p.blockPosition()) ? p.blockPosition() : null;
            if (post == null) return give(p, "couldn't reach open sky near home");
        }
        navigator.stop(p);
        if (quarry != null) {
            if (!valid(p, quarry)) drop(p);
            else {
                HuntIntent.mark(p, quarry, 200);
                watched.put(quarry.getUUID(), new Watched(quarry, now));
                Navigator.face(p, quarry.getEyePosition(), 20);
                status = "a phantom is overhead, " + (bow(p) >= 0 ? "bow ready" : "waiting for its dive");
                if (++close > 600) return miss(p, "it stayed out of reach");
                return Outcome.RUNNING;
            }
        }
        // A bow in hand is the natural answer to a flier. Combat still chooses every swing and shot.
        int bow = bow(p);
        if (bow >= 0 && bow != p.getInventory().getSelectedSlot() && p.onGround()) Craft.select(p, bow);
        Survival.inputs(p).stopMovement();
        status = ready ? "under open sky watching for phantoms, " + rest
                : "under open sky, but phantoms only come after 3 days without sleep (" + rest + ")";
        return Outcome.RUNNING;
    }

    /** Open sky at or near home, at walking height. Only home's own surroundings, never a search. */
    private BlockPos openSky(EntityPlayerMPFake p) {
        var level = p.level();
        if (horizontal(p.position(), home) <= 8 && standable(level, p.blockPosition()) && level.canSeeSky(p.blockPosition()))
            return p.blockPosition().immutable();
        for (int radius = 0; radius <= 8; radius += 2) {
            for (int bearing = 0; bearing < (radius == 0 ? 1 : 8); bearing++) {
                double angle = bearing * Math.PI / 4;
                var column = home.offset((int) Math.round(Math.sin(angle) * radius), 0, (int) Math.round(Math.cos(angle) * radius));
                for (int dy : new int[]{0, 1, -1}) {
                    var at = column.above(dy);
                    if (standable(level, at) && level.canSeeSky(at) && Protection.permits(p, at)
                            && (radius == 0 || Sight.sees(p, at.below()))) return at;
                }
            }
        }
        return null;
    }

    private static boolean standable(Level level, BlockPos at) {
        return level.isLoaded(at) && level.getBlockState(at).getCollisionShape(level, at).isEmpty()
                && level.getBlockState(at.above()).getCollisionShape(level, at.above()).isEmpty()
                && level.getFluidState(at).isEmpty()
                && !level.getBlockState(at.below()).getCollisionShape(level, at.below()).isEmpty();
    }

    // ---- Kills and drops ----

    private void track(Mob mob, long now) {
        var id = mob.getUUID();
        if (!watched.containsKey(id) && watched.size() >= TRACKED) {
            var oldest = watched.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        watched.put(id, new Watched(mob, now));
    }

    /** Source mobs that died nearby since the last look, including ones the combat engine took on by itself. */
    private void notice(EntityPlayerMPFake p, long now) {
        nextNotice = now + 10;
        var dying = new ArrayList<Mob>(8);
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(SCAN, 10, SCAN),
                mob -> mob.isDeadOrDying() && !credited.contains(mob.getUUID()) && source(mob), dying, 8);
        for (var mob : dying) {
            if (!watched.containsKey(mob.getUUID()) && watched.size() >= TRACKED) continue;
            // Its loot appeared when it died, deathTime ticks ago.
            watched.put(mob.getUUID(), new Watched(mob, now - mob.deathTime - 1));
        }
    }

    /**
     * The vanilla kill statistic counts every kill the server credits to this player. Kills it shows that no
     * tracked mob explains happened out of sight of this order, during a fight. Their drops lie near where the
     * fight left the player, and are no older than the gap.
     */
    private void unseen(EntityPlayerMPFake p, int explained) {
        int stat = killStat(p);
        int fresh = stat - killStat - explained;
        killStat = stat;
        if (fresh <= 0) return;
        kills += fresh;
        sites.add(new Site(p.position(), lastTick));
        if (sites.size() > SITES) sites.removeFirst();
        Olympus.LOG.info("event=drops_kill agent={} target={} kills={} held={} goal={} unseen={}", p.getScoreboardName(),
                source.quarry(), kills, held, goal, fresh);
    }

    private int killStat(EntityPlayerMPFake p) {
        int total = 0;
        for (var id : source.mobs()) {
            var type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace(id));
            if (type.isPresent()) total += p.getStats().getValue(Stats.ENTITY_KILLED, (EntityType<?>) type.get());
        }
        return total;
    }

    /** Credit only deaths the server attributes to this player. Teammates' kills are theirs. */
    private void credit(EntityPlayerMPFake p, long now) {
        var it = watched.values().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var mob = entry.mob();
            boolean dead = mob.isDeadOrDying() || mob.isRemoved() && mob.getRemovalReason() == Entity.RemovalReason.KILLED;
            if (!dead) {
                if (mob.isRemoved() || now - entry.seen() > 1200) it.remove();
                continue;
            }
            it.remove();
            if (!credited.add(mob.getUUID())) continue;
            if (mob.getLastHurtByMob() == p) {
                kills++;
                sites.add(new Site(mob.position(), entry.seen()));
                if (sites.size() > SITES) sites.removeFirst();
                Olympus.LOG.info("event=drops_kill agent={} target={} kills={} held={} goal={}", p.getScoreboardName(),
                        Combat.name(mob), kills, held, goal);
            }
            if (mob == quarry) drop(p);
        }
        // Vanilla despawns drops after five minutes. A site older than two is not worth walking to.
        sites.removeIf(site -> now - site.seen() > 2400);
    }

    private Outcome collect(EntityPlayerMPFake p, long now) {
        if (pickup != null) {
            if (pickup.isRemoved() || !pickup.isAlive()) {
                pickup = null;
                navigator.stop(p);
            } else if (++travel <= 200 && usable(p, pickup, now)) {
                return reach(p);
            } else {
                // A drop that cannot be reached in ten seconds is left. A briefly unsafe one is looked at again.
                if (travel > 200) missed.add(pickup.getUUID());
                pickup = null;
                navigator.stop(p);
            }
        }
        if (sites.isEmpty() || now < nextLook) return null;
        nextLook = now + 5;
        ItemEntity best = null;
        double nearest = Double.MAX_VALUE;
        for (var site : sites) {
            var found = new ArrayList<ItemEntity>(8);
            // A flier's drop falls from where it died, so its site reaches down to the ground.
            var box = source.insomnia() ? new AABB(site.at().add(-6, -32, -6), site.at().add(6, 3, 6))
                    : AABB.ofSize(site.at(), 8, 6, 8);
            p.level().getEntities(ITEMS, box, drop -> drop.isAlive() && drop.getItem().is(item), found, 8);
            for (var drop : found) {
                double distance = p.distanceToSqr(drop);
                if (distance < nearest && drop.getAge() <= now - site.seen() + 20 && usable(p, drop, now)) {
                    best = drop;
                    nearest = distance;
                }
            }
        }
        if (best == null) return null;
        pickup = best;
        travel = 0;
        drop(p);
        Olympus.LOG.info("event=drops_collect agent={} item={} id={} count={} distance={}", p.getScoreboardName(),
                source.item(), best.getId(), best.getItem().getCount(), round(Math.sqrt(nearest)));
        return reach(p);
    }

    private boolean usable(EntityPlayerMPFake p, ItemEntity drop, long now) {
        String why = skip(p, drop);
        if (why != null && (skipped.size() < 32 || skipped.containsKey(drop.getId())) && !why.equals(skipped.put(drop.getId(), why)))
            Olympus.LOG.info("event=drops_skip agent={} item={} id={} reason={}", p.getScoreboardName(), source.item(), drop.getId(), why);
        return why == null;
    }

    /** Never another player's drop: no thrower, target, human scatter or death site, and only our own kill sites. */
    private String skip(EntityPlayerMPFake p, ItemEntity drop) {
        if (missed.contains(drop.getUUID())) return "missed";
        if (!drop.getItem().is(item) || !drop.getItem().getComponentsPatch().isEmpty()) return "modified";
        if (!Salvage.unclaimed(drop) || claims.salvage.protectedDrop(drop)) return "owned";
        var pos = drop.blockPosition();
        if (drop.level() != p.level() || drop.isInvisibleTo(p) || p.distanceToSqr(drop) > 32 * 32
                || !NavigationTerrain.loaded(p.level(), p.blockPosition(), pos)) return "far";
        if (!p.hasLineOfSight(drop)) return "hidden";
        if (!Protection.permits(p, pos) || claims.building(pos) || claims.inYard(pos)) return "protected";
        if (horizontal(drop.position(), home) > RANGE + 8) return "away";
        if (!claims.salvage.safe(p, drop)) return "unsafe";
        if (!MenuActions.hasRoom(p, drop.getItem().copyWithCount(1))) return "full";
        return null;
    }

    private Outcome reach(EntityPlayerMPFake p) {
        status = "collecting " + source.label(2) + " from my kill";
        if (p.getBoundingBox().inflate(1, .5, 1).intersects(pickup.getBoundingBox())) {
            // Vanilla pickup happens on contact once the drop's short delay has passed.
            navigator.stop(p);
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        var step = navigator.tick(p, pickup.position(), .5);
        if (step != Navigator.Result.WALKING && step != Navigator.Result.ARRIVED) {
            missed.add(pickup.getUUID());
            pickup = null;
            navigator.stop(p);
        }
        return Outcome.RUNNING;
    }

    // ---- Waiting, resting and returning ----

    private Outcome await(EntityPlayerMPFake p, String why) {
        drop(p);
        status = why;
        var spot = Vec3.atBottomCenterOf(home);
        if (horizontal(p.position(), spot) > 3 && homing < 600) {
            homing++;
            var step = navigator.tick(p, spot, 2);
            if (step == Navigator.Result.WALKING || step == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            homing = 600;
        }
        if (horizontal(p.position(), spot) <= 3) homing = 0;
        navigator.stop(p);
        Survival.inputs(p).stopMovement();
        return Outcome.RUNNING;
    }

    private Outcome rest(EntityPlayerMPFake p) {
        if (p.getHealth() >= 16) {
            resting = 0;
            return Outcome.RUNNING;
        }
        if (++resting > 1200) return give(p, "too hurt to keep hunting");
        if (resting == 1) Olympus.LOG.info("event=drops_rest agent={} health={}", p.getScoreboardName(), p.getHealth());
        return await(p, "catching my breath at home before the next fight");
    }

    /** End the hunt and walk home before reporting. */
    private Outcome give(EntityPlayerMPFake p, String why) {
        decide(p, Outcome.FAILED, why);
        return homeward(p);
    }

    private void decide(EntityPlayerMPFake p, Outcome outcome, String why) {
        result = outcome;
        status = why;
        homing = 0;
        pickup = null;
        drop(p);
        Olympus.LOG.info("event=drops_done agent={} item={} outcome={} held={} goal={} kills={} nights={} ticks={} reason=\"{}\"",
                p.getScoreboardName(), source.item(), outcome, held, goal, kills, nights.ended(), ticks, why);
    }

    private Outcome homeward(EntityPlayerMPFake p) {
        var spot = Vec3.atBottomCenterOf(home);
        if (horizontal(p.position(), spot) <= 3 || !p.isAlive()) return finish(p, "");
        if (++homing > 600) return finish(p, ", but I couldn't walk all the way home");
        var step = navigator.tick(p, spot, 2);
        if (step == Navigator.Result.UNREACHABLE) return finish(p, ", but I couldn't find a way home");
        // A blocked or briefly unsafe step is tried again from a fresh plan, within the same time limit.
        if (step != Navigator.Result.WALKING && step != Navigator.Result.ARRIVED) navigator.stop(p);
        return Outcome.RUNNING;
    }

    private Outcome finish(EntityPlayerMPFake p, String suffix) {
        navigator.stop(p);
        Survival.inputs(p).stopMovement();
        if (!suffix.isEmpty() && !status.endsWith(suffix)) status += suffix;
        return result;
    }

    private Outcome fail(EntityPlayerMPFake p, String why) {
        status = why;
        drop(p);
        Olympus.LOG.info("event=drops_done agent={} item={} outcome=FAILED held={} goal={} kills={} reason=\"{}\"",
                p.getScoreboardName(), source.item(), held, goal, kills, why);
        return Outcome.FAILED;
    }

    private int budget() {
        // Waiting for the first night plus the nights allowed, with a little time to walk home.
        return (MobDrops.nights(source) + 1) * MobDrops.DAY;
    }

    // ---- Helpers ----

    private boolean source(Mob mob) {
        var id = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        return id.getNamespace().equals("minecraft") && source.mobs().contains(id.getPath());
    }

    static Item item(String id) {
        return switch (id) {
            case "bone" -> Items.BONE;
            case "arrow" -> Items.ARROW;
            case "rotten_flesh" -> Items.ROTTEN_FLESH;
            case "string" -> Items.STRING;
            case "spider_eye" -> Items.SPIDER_EYE;
            case "gunpowder" -> Items.GUNPOWDER;
            case "phantom_membrane" -> Items.PHANTOM_MEMBRANE;
            case "slime_ball" -> Items.SLIME_BALL;
            default -> throw new IllegalArgumentException("Unknown mob drop");
        };
    }

    /** A melee weapon combat will use, or a loaded launcher. */
    static boolean weapon(EntityPlayerMPFake p) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if ((stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) && FieldTools.usable(stack)) return true;
        }
        return bow(p) >= 0;
    }

    private static int bow(EntityPlayerMPFake p) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if ((stack.is(Items.BOW) || stack.is(Items.CROSSBOW)) && FieldTools.usable(stack)
                    && !p.getProjectile(stack).isEmpty()) return i;
        }
        return -1;
    }

    private static boolean shield(EntityPlayerMPFake p) {
        if (p.getOffhandItem().is(Items.SHIELD)) return true;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (p.getInventory().getItem(i).is(Items.SHIELD)) return true;
        return false;
    }

    private static boolean hasFood(EntityPlayerMPFake p) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (Reflexes.edible(p.getInventory().getItem(i))) return true;
        return false;
    }

    /** As dark as monster country: what any player standing there would see. */
    private static boolean dark(Level level, BlockPos pos) {
        return level instanceof ServerLevel && level.isLoaded(pos) && level.getMaxLocalRawBrightness(pos) <= 7;
    }

    private static double horizontal(Vec3 a, Vec3 b) { return Math.hypot(a.x - b.x, a.z - b.z); }

    private static double horizontal(Vec3 a, BlockPos b) { return horizontal(a, Vec3.atBottomCenterOf(b)); }

    private static double round(double value) { return Math.round(value * 100) / 100.0; }

    // ---- Skill ----

    @Override public String detail() {
        var text = MobDrops.progress(held, goal, source) + " · " + status;
        if (source.insomnia()) text += " · " + nights.ended() + (nights.ended() == 1 ? " night" : " nights") + " waited";
        return text;
    }

    @Override public int step() {
        if (result != null) return 2;
        return quarry != null || pickup != null || kills > 0 ? 1 : 0;
    }

    @Override public String skillName() { return "drops"; }

    /** Phantoms come only to a player who has not slept, so a membrane order must keep its agent up all day too. */
    @Override public boolean sleepless() { return source.insomnia(); }

    /** Every phase is a safe checkpoint: walking, waiting or watching. Pickups and targets are re-checked on resume. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        navigator.stop(p);
        leg = null;
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        HuntIntent.clear(p);
        navigator.stop(p);
        claims.release(this);
        quarry = null;
        pickup = null;
    }
}
