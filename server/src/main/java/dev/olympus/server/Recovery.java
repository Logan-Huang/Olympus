package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.resources.ResourceKey;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Return to personal witnessed drops on foot. No remote entity tracking or inventory restoration. */
final class Recovery implements Skill {
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private final Navigator navigator = new Navigator();
    private final Salvage salvage;
    private final Claims claims;
    private final Map<UUID, Long> skipped = new HashMap<>();
    private final PickupRoute stance;
    private final Map<UUID, BlockPos> sightings = new HashMap<>();
    private final Set<BlockPos> lookouts = new HashSet<>();
    private Walk sweep;
    private BlockPos sweepGoal;
    private int sweepTicks;
    private final Map<UUID, Item> witnessed = new HashMap<>();
    private final Map<Item, Integer> missing = new HashMap<>();
    private record Contact(Item type, int count, AABB box, long seen, boolean resting, boolean close) {}
    private record Inventory(int held, int pickups) {}
    private final Map<Item, Inventory> previous = new HashMap<>();
    private final Map<UUID, Contact> nearby = new HashMap<>();
    private final Set<BlockPos> tried = new HashSet<>();
    private final UUID owner;
    private final ResourceKey<Level> world;
    private final Vec3 site;
    private final long when;
    private final boolean acrossCountry;
    private Equipment dressing;
    private Walk approach;
    private TunnelReturn tunnel;
    private Skill detour;
    private BlockPos stair;
    private int stairs, lastLooks;
    private final Set<BlockPos> shoulders = new HashSet<>();
    private int detours, nearDetours;
    private boolean arrived;
    private int recovered;
    private int total;
    private int unseen;
    private String reason = "";
    private int retries, targetTicks;
    private double closestApproach = Double.POSITIVE_INFINITY;
    private int stagnant;
    private int nearbyAt = -100;
    private UUID target;
    private long retry;

    Recovery(EntityPlayerMPFake dead, boolean civic, Claims claims) {
        this.claims = claims;
        this.salvage = claims.salvage;
        owner = dead.getUUID();
        world = dead.level().dimension();
        site = dead.position();
        when = dead.level().getGameTime();
        acrossCountry = civic && world == Level.OVERWORLD && !dead.isInLiquid() && !dead.isOnFire();
        stance = acrossCountry ? new PickupRoute(claims) : new PickupRoute();
        if (!dead.isDeadOrDying() || Protection.blocked(dead.level(), dead.blockPosition())) return;
        // Vanilla scatters its death drops from the player's column without tagging the thrower.
        // Require the initial scatter, visibility and pick-up delay. Ignore older nearby loot.
        for (var item : candidates(dead, 2)) {
            if (!visible(dead, item) || !Salvage.unclaimed(item) || !item.hasPickUpDelay()
                    || item.getAge() < 0 || item.getAge() > 1 || salvage.protectedDrop(item)) continue;
            var delta = item.position().subtract(site);
            if (delta.y < -0.4 || delta.y > 2 || delta.horizontalDistance() > (item.getAge() == 0 ? 0.05 : 0.55)) continue;
            var stack = item.getItem();
            if (stack.isEmpty()) continue;
            witnessed.put(item.getUUID(), stack.getItem());
            missing.merge(stack.getItem(), stack.getCount(), Integer::sum);
            total += stack.getCount();
        }
        retry = when + 40;
    }

    /** The steps this miner cut and walked before dying. Without them nobody finds back into a mine. */
    void through(java.util.List<BlockPos> steps) {
        if (acrossCountry) tunnel = TunnelReturn.to(steps, BlockPos.containing(site));
    }

    boolean witnessed() { return total > 0; }
    boolean expired(long tick) { return tick < when || tick - when >= 5800 || recovered == total; }
    boolean personal(EntityPlayerMPFake p) { return owner.equals(p.getUUID()); }
    boolean collecting(int tick) { return tick - nearbyAt < 30; }
    // A teammate may follow the original distress call, never a hidden entity.
    BlockPos distress(EntityPlayerMPFake p) {
        long now = p.level().getGameTime();
        if (!acrossCountry || world != p.level().dimension() || personal(p) || expired(now)
                || now - when < 60 || collecting(p.level().getServer().getTickCount())
                || Math.abs(p.getY() - site.y) > 12 || witnessed.isEmpty()) return null;
        double distance = p.position().distanceToSqr(site);
        return distance > 3 * 3 && distance <= 48 * 48 ? BlockPos.containing(site) : null;
    }
    void collected(UUID id, int quantity) {
        sightings.remove(id);
        var item = witnessed.remove(id);
        if (item == null) return;
        int credit = Math.min(missing.get(item), quantity);
        recovered += credit;
        missing.put(item, missing.get(item) - credit);
    }
    boolean recognizes(ItemEntity drop) {
        return drop.level().dimension() == world && witnessed.get(drop.getUUID()) == drop.getItem().getItem()
                && drop.position().distanceToSqr(site) <= 24 * 24;
    }

    private boolean visiblePersonalDrop(EntityPlayerMPFake p, ItemEntity item) {
        return witnessed.containsKey(item.getUUID()) && visible(p, item) && recognizes(item)
                && missing.get(item.getItem().getItem()) > 0 && Salvage.unclaimed(item) && !salvage.protectedDrop(item);
    }

    boolean retry(EntityPlayerMPFake p) {
        if (retries >= 3 || !available(p) || !worthwhile(p) || expired(p.level().getGameTime())
                || p.level().getGameTime() < retry || p.getInventory().getFreeSlot() < 0) return false;
        ++retries;
        arrived = false;
        previous.clear();
        nearby.clear();
        reason = "";
        unseen = detours = nearDetours = targetTicks = 0;
        closestApproach = Double.POSITIVE_INFINITY;
        stagnant = 0;
        return true;
    }

    /** A new life starts without a weapon. Not even a full pack of timber is worth a walk through the night like that. */
    boolean worthwhile(EntityPlayerMPFake p) {
        if (!acrossCountry) return true;
        boolean gear = missing.entrySet().stream().anyMatch(e -> e.getValue() > 0 && DropPriority.hardWon(FieldTools.id(e.getKey().getDefaultInstance())));
        return DropPriority.setOut(TrekPlan.dark(Math.floorMod(p.level().getOverworldClockTime(), 24000L)),
                p.getOffhandItem().is(net.minecraft.world.item.Items.SHIELD) && Armory.armed(p), gear, p.position().distanceTo(site));
    }

    boolean available(EntityPlayerMPFake player) {
        double distance = player.position().distanceToSqr(site);
        boolean extended = acrossCountry && Math.abs(player.getY() - site.y) <= (tunnel == null ? 32 : 100);
        return total > 0 && owner.equals(player.getUUID()) && player.isAlive()
                && world == player.level().dimension() && distance <= (extended ? 128 * 128 : 24 * 24)
                && player.level().getGameTime() - when < (extended ? 5400 : 600)
                && (!acrossCountry || !salvage.unsafeReturn(player, site))
                && !Protection.blocked(player.level(), player.blockPosition());
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (!available(player)) return fail("outside recovery window or area");
        if (player.isPassenger() || player.isSleeping() || player.isOnFire() || player.isInLiquid()
                || player.containerMenu != player.inventoryMenu || player.getHealth() <= 6) return fail("unsafe");
        int beforePickup = recovered;
        confirmPickups(player);
        // The pack has 36 slots, but a death can scatter five more worn stacks.
        // Put recovered armor and the shield straight back on. A new pickup
        // changes the menu snapshot, so choose again before the next click.
        if (acrossCountry && recovered > beforePickup) {
            if (dressing != null) dressing.stop(player);
            dressing = Equipment.ready(player) ? new Equipment() : null;
        }
        if ((detour != null || stance.opening() || !arrived || dressing != null)
                && player.position().distanceToSqr(site) <= 27 * 27) {
            for (var item : candidates(player, 3)) {
                if (visiblePersonalDrop(player, item)) rememberContact(player, item);
            }
        }
        if (dressing != null && detour == null && !stance.opening() && player.onGround()) {
            Survival.inputs(player).stopMovement();
            if (dressing.tick(player) != Outcome.RUNNING) dressing = null;
            return Outcome.RUNNING;
        }
        if (recovered == total) return Outcome.SUCCESS;
        if (stance.opening()) {
            stance.continueOpening(player);
            return Outcome.RUNNING;
        }

        if (detour != null) {
            var result = detour.tick(player);
            if (result == Outcome.RUNNING) return result;
            detour.stop(player);
            detour = null;
            if (stair != null) {
                if (result == Outcome.SUCCESS) {
                    Olympus.LOG.info("event=recovery_step agent={} at={}", player.getScoreboardName(), stair.toShortString());
                    detour = new Walk(stair, 0.35);
                }
                stair = null;
            }
            return Outcome.RUNNING;
        }

        // Beyond sight, go by the remembered death position alone. Never query distant item entities.
        double distance = player.position().distanceTo(site);
        // Stacks can roll well down the slope. Once a personal drop is
        // visible within pickup-route range, head for it instead of the ridge.
        if (acrossCountry && !arrived && distance <= 18 && player.onGround()
                && player.level().getServer().getTickCount() % 5 == 0) {
            for (var drop : candidates(player, 12)) {
                if (visiblePersonalDrop(player, drop) && salvage.safe(player, drop)
                        && MenuActions.hasRoom(player, drop.getItem().copyWithCount(1))) {
                    arrived = true;
                    break;
                }
            }
        }
        if (acrossCountry && !arrived && distance > 5) {
            // Check the exposed approach before reaching the pile. Leave
            // the receipt available for an equipped worker or a later try.
            if (player.onGround() && player.level().getGameTime() % 10 == 0
                    && !Combat.readyForArrows(player) && !salvage.safePath(player, site))
                return fail("drop approach temporarily unsafe");
            if (tunnel != null) {
                var way = tunnel.tick(player);
                if (way == Outcome.RUNNING) return way;
                Olympus.LOG.info("event=recovery_tunnel agent={} outcome={} at={} detail={}", player.getScoreboardName(), way,
                        player.blockPosition().toShortString(), tunnel.detail());
                tunnel.stop(player);
                tunnel = null;
                if (!available(player)) return fail("the way into the mine is gone");
            }
            if (distance + 0.75 < closestApproach) {
                closestApproach = distance;
                stagnant = 0;
            }
            if (distance <= 16 && player.onGround() && (stairs > 0 || stagnant >= 60 || retries > 0)
                    && shoulder(player)) {
                if (approach != null) approach.stop(player);
                approach = null;
                return Outcome.RUNNING;
            }
            if (distance <= 16 && stagnant >= 60 && stagnant % 10 == 0 && player.onGround()
                    && bankStep(player)) {
                if (approach != null) approach.stop(player);
                approach = null;
                stagnant = 0;
                return Outcome.RUNNING;
            }
            // A path can keep alternating two locally valid steps for minutes.
            // Replan from the opposite bank, then let someone else try the pile.
            if (++stagnant > 230 && player.onGround()) {
                if (approach != null) approach.stop(player);
                approach = null;
                stagnant = 0;
                return aroundBank(player) ? Outcome.RUNNING : fail("blocked on the way back to the drop site");
            }
            if (approach == null) {
                if (!player.onGround()) return Outcome.RUNNING;
                // A nearby leaf wall can still hide the whole pile. Allow the same
                // witnessed natural openings as the trip back from logging.
                var trip = new Walk(BlockPos.containing(site), 4);
                approach = distance > 16 && detours == 0 && retries == 0
                        ? trip.surfaceTrip(player.blockPosition()) : trip.timberTrip(player.blockPosition(), claims).homeward();
            }
            var outcome = approach.tick(player);
            if (outcome == Outcome.FAILED) {
                String blocked = approach.detail();
                approach.stop(player);
                approach = null;
                if (!aroundBank(player)) return fail("cannot return to the drop site · " + blocked);
                return Outcome.RUNNING;
            }
            if (outcome == Outcome.RUNNING) return outcome;
        }
        arrived = true;
        nearbyAt = player.level().getServer().getTickCount();
        if (approach != null) {
            approach.stop(player);
            approach = null;
        }

        ItemEntity closest = null;
        double best = Double.NEGATIVE_INFINITY;
        long now = player.level().getGameTime();
        var crest = BlockPos.containing(site);
        boolean checkCrest = acrossCountry && recovered == 0 && witnessed.size() > 1 && player.getY() >= site.y - 3
                && (sweep == null ? !lookouts.contains(crest) : crest.equals(sweepGoal));
        boolean downhill = false;
        for (var item : candidates(player, 16)) {
            if (player.distanceToSqr(item) > 16 * 16 || !visiblePersonalDrop(player, item)) continue;
            if (player.distanceToSqr(item) <= 4 * 4) rememberContact(player, item);
            if (!MenuActions.hasRoom(player, item.getItem().copyWithCount(1)) || !salvage.safe(player, item)) continue;
            if (acrossCountry && item.onGround()) sightings.put(item.getUUID(), item.blockPosition().immutable());
            if (skipped.getOrDefault(item.getUUID(), 0L) > now) continue;
            // Check the ridge before a long lateral detour downhill. Avoid
            // backing away from a direct descent into the nearby scatter.
            if (checkCrest && item.getY() < Math.min(player.getY() - 2, site.y - 3) && item.onGround()
                    && item.position().subtract(site).horizontalDistance() > 6) {
                downhill = true;
                continue;
            }
            double score = Salvage.score(player, item);
            if (score > best) {
                best = score;
                closest = item;
            }
        }
        // Return to the remembered site if necessary. Only chase a fly-away stack after it settles.
        boolean seek = closest == null || player.level().getGameTime() - when < 20;
        if (sweep != null) {
            // Don't interrupt a climb to a sighting just because it comes back
            // into view. Commit until we can try a close pickup from this side.
            boolean climbing = !seek && closest.blockPosition().equals(sweepGoal) && player.distanceToSqr(closest) > 2 * 2;
            if ((seek || climbing) && ++sweepTicks <= 100 && distance <= 16
                    && salvage.safePath(player, Vec3.atBottomCenterOf(sweepGoal)) && sweep.tick(player) == Outcome.RUNNING)
                return Outcome.RUNNING;
            sweep.stop(player);
            sweep = null;
        }
        if (seek && downhill && player.onGround() && inspect(player, crest)) return Outcome.RUNNING;
        if (acrossCountry && seek && distance <= 16 && !sightings.isEmpty() && player.onGround()
                && lookAround(player, true)) return Outcome.RUNNING;
        if (seek && distance <= 2) {
            navigator.stop(player);
            if (closest == null && ++unseen > (acrossCountry ? 32 : 20) && !lookAround(player, false))
                return fail("remaining drops not visible");
            return Outcome.RUNNING;
        }
        if (!seek) {
            unseen = 0;
            if (!closest.getUUID().equals(target)) {
                target = closest.getUUID();
                targetTicks = 0;
            }
            var move = stance.approach(player, navigator, closest, ++targetTicks + 18);
            if (targetTicks > 140 || move != Navigator.Result.WALKING && move != Navigator.Result.ARRIVED) {
                // Try the stack once more before the local search ends. A
                // repeated miss needs a new viewpoint, not another tight loop.
                skipped.put(target, now + (acrossCountry && !skipped.containsKey(target) ? 30 : 120));
                target = null;
                navigator.stop(player);
            }
            return Outcome.RUNNING;
        }
        if (!salvage.safePath(player, site)) return fail("drop site temporarily unsafe");
        if (acrossCountry && distance > 5 && ++unseen > 15) {
            navigator.stop(player);
            arrived = false;
            unseen = 0;
            return Outcome.RUNNING;
        }
        var result = navigator.tick(player, site, 1.5);
        if (result != Navigator.Result.WALKING && result != Navigator.Result.ARRIVED) {
            navigator.stop(player);
            // The first stack can roll off a ridge. If the short pickup route
            // then fails, walk back up to the witnessed scatter before giving up.
            if (acrossCountry && recovered > 0 && distance <= 7 && lastLooks < 2) {
                if (!player.onGround()) return Outcome.RUNNING;
                lastLooks++;
                detour = new Walk(BlockPos.containing(site), 0.65).timberTrip(player.blockPosition(), claims);
                return Outcome.RUNNING;
            }
            if ((distance <= 10 && lookAround(player, false)) || aroundBank(player)) return Outcome.RUNNING;
            return fail("route " + result);
        }
        return Outcome.RUNNING;
    }

    /** Stacks rolling down a hillside can vanish from sight at its lip. Visit
     * their last observed resting spots and recheck from several angles before
     * abandoning a nearby pile. These memories cannot grant pickup credit. */
    private boolean lookAround(EntityPlayerMPFake p, boolean rememberedOnly) {
        if (!acrossCountry || !p.onGround() || !Farm.ready(p) || lookouts.size() >= 12) return false;
        var known = sightings.entrySet().iterator();
        while (known.hasNext()) {
            var observation = known.next();
            var type = witnessed.get(observation.getKey());
            var point = observation.getValue();
            known.remove();
            if (type == null || missing.get(type) == 0 || point.distToCenterSqr(p.position()) > 16 * 16) continue;
            if (inspect(p, point)) return true;
        }
        if (rememberedOnly) return false;
        var terrain = new NavigationTerrain(p, true).surfaceTrip();
        var center = BlockPos.containing(site);
        for (int radius : new int[]{0, 2, 4}) {
            for (var dir : Direction.Plane.HORIZONTAL) {
                var column = center.relative(dir, radius);
                var surface = terrain.at(new NavigationRoute.Cell(column.getX(), column.getZ()));
                if (surface.usable() && inspect(p, new BlockPos(column.getX(), (int)Math.floor(surface.y()), column.getZ())))
                    return true;
            }
        }
        return false;
    }

    private boolean inspect(EntityPlayerMPFake p, BlockPos point) {
        if (lookouts.size() >= 12 || point.equals(p.blockPosition()) || lookouts.contains(point) || !Protection.canWalk(p, point)
                || !salvage.safePath(p, Vec3.atBottomCenterOf(point))) return false;
        lookouts.add(point);
        navigator.stop(p);
        unseen = sweepTicks = 0;
        sweepGoal = point;
        sweep = new Walk(point, 0.55).timberTrip(p.blockPosition(), claims);
        Olympus.LOG.info("event=recovery_look agent={} via={}", p.getScoreboardName(), point.toShortString());
        return true;
    }

    /** Try an observed shoulder of a bank on the way back, not the same blocked step again. */
    private boolean aroundBank(EntityPlayerMPFake p) {
        if (!p.onGround() || !acrossCountry) return false;
        // A long walk from spawn can spend its whole detour budget on the
        // first hill. Reserve a second pair for obstacles around the pile.
        boolean near = p.position().distanceToSqr(site) <= 16 * 16;
        if (near && bankStep(p)) return true;
        if ((near ? nearDetours : detours) >= 2) return false;
        var direction = site.subtract(p.position()).horizontal().normalize();
        var terrain = new NavigationTerrain(p);
        int side = ((near ? nearDetours++ : detours++) + retries) % 2 == 0 ? 1 : -1;
        for (int length : new int[]{5, 3, 2}) {
            for (int sign : new int[]{side, -side}) {
                var target = p.position().add(direction.scale(1.5))
                        .add(-direction.z * sign * length, 0, direction.x * sign * length);
                var block = BlockPos.containing(target);
                var floor = terrain.at(new NavigationRoute.Cell(block.getX(), block.getZ()));
                if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 1) continue;
                var landing = BlockPos.containing(target.x, floor.y(), target.z);
                if (!Protection.permits(p, landing) || !tried.add(landing)) continue;
                detour = new Walk(landing, 0.6).timberTrip(p.blockPosition(), claims);
                arrived = false;
                Olympus.LOG.info("event=recovery_detour agent={} via={}", p.getScoreboardName(), landing.toShortString());
                return true;
            }
        }
        return false;
    }

    /** Follow a visible ridge toward the pile before committing to a blind descent
     * off its side. Require a full walking step and re-observe after each move. */
    private boolean shoulder(EntityPlayerMPFake p) {
        if (shoulders.size() >= 10 || p.getBlockY() < site.y - 1 || !Farm.ready(p)) return false;
        var here = p.blockPosition();
        var delta = site.subtract(p.position());
        var dir = Math.abs(delta.x) > Math.abs(delta.z)
                ? delta.x > 0 ? Direction.EAST : Direction.WEST
                : delta.z > 0 ? Direction.SOUTH : Direction.NORTH;
        if (delta.dot(dir.getUnitVec3()) < 3) return false;
        var next = here.relative(dir);
        if (!Protection.permits(p, next)) return false;
        var terrain = new NavigationTerrain(p).surfaceTrip();
        var start = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        var floor = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
        if (!start.level(here.getY()) || !floor.reachableFrom(start, site.y)
                || floor.y() < Math.max(site.y - 1, start.y() - 1)
                || floor.y() != Math.floor(floor.y())) return false;
        var landing = new BlockPos(next.getX(), (int)floor.y(), next.getZ());
        if (!Protection.permits(p, landing) || !shoulders.add(landing)) return false;
        detour = new Walk(landing, 0.32).surfaceTrip(here);
        return true;
    }

    /** Cut a single exposed grassy lip into a step on the final approach.
     * Require a visible dirt face below it and dry, open headroom above it. */
    private boolean bankStep(EntityPlayerMPFake p) {
        if (stairs >= 3 || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0
                || p.getBlockY() > site.y + 1 || !salvage.safePath(p, site)) return false;
        var here = p.blockPosition();
        var bearing = site.subtract(p.position());
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (bearing.dot(dir.getUnitVec3()) <= 0) continue;
            var lip = here.relative(dir).above();
            if (tried.contains(lip) || claims.inYard(lip) || claims.building(lip) || claims.building(lip.below())
                    || !Protection.permits(p, lip) || !Protection.permits(p, lip.below())) continue;
            // The upper face can hide the centre of its support. Aim just
            // inside each face from this side of the bank.
            var point = Vec3.atCenterOf(lip).subtract(dir.getUnitVec3().scale(0.45));
            if (!Sight.hits(Sight.ray(p,point,3,ClipContext.Fluid.ANY),lip)
                    || !Sight.hits(Sight.ray(p,point.add(0,-1,0),3,ClipContext.Fluid.ANY),lip.below())) continue;
            var state = p.level().getBlockState(lip);
            if (!state.is(Blocks.GRASS_BLOCK) || !p.level().getBlockState(lip.below()).is(Blocks.DIRT)) continue;
            var clear = Sight.ray(p,point.add(0,1,0),3,ClipContext.Fluid.ANY);
            if (clear == null || clear.getType() != HitResult.Type.MISS || !p.level().getBlockState(lip.above()).isAir()) continue;
            tried.add(lip);
            stairs++;
            stair = lip;
            arrived = false;
            detour = Excavate.rescue(claims,lip,state,point,-1);
            return true;
        }
        return false;
    }

    private void rememberContact(EntityPlayerMPFake player, ItemEntity item) {
        var box = item.getBoundingBox();
        nearby.put(item.getUUID(), new Contact(item.getItem().getItem(), item.getItem().getCount(), box,
                player.level().getGameTime(), item.onGround(),
                player.getBoundingBox().inflate(1.25, 0.75, 1.25).intersects(box)));
    }

    private void confirmPickups(EntityPlayerMPFake player) {
        // A sprint or landing can reach a stack between observations. Require a
        // vanilla pickup, matching inventory gain and contact with the box just
        // seen. Never read a hidden item's new position to make this decision.
        long now = player.level().getGameTime();
        // A lip can hide a resting stack for an entire jump. Never extrapolate a moving one.
        nearby.entrySet().removeIf(e -> now - e.getValue().seen() > (e.getValue().resting() ? 20 : 1)
                || !witnessed.containsKey(e.getKey()));
        var pickup = player.getBoundingBox().inflate(1, 0.5, 1);
        for (var entry : missing.entrySet()) {
            if (entry.getValue() == 0) continue;
            Item type = entry.getKey();
            var stock = new Inventory(player.getInventory().countItem(type), player.getStats().getValue(Stats.ITEM_PICKED_UP, type));
            var before = previous.put(type, stock);
            if (before == null) continue;
            int gain = Math.min(stock.held() - before.held(), stock.pickups() - before.pickups());
            if (gain > 0) {
                int touched = nearby.values().stream().filter(contact -> contact.type() == type
                        && ((contact.close() && now - contact.seen() <= 1) || pickup.intersects(contact.box())))
                        .mapToInt(Contact::count).sum();
                int amount = Math.min(Math.min(gain, touched), entry.getValue());
                entry.setValue(entry.getValue() - amount);
                recovered += amount;
                if (amount > 0) Olympus.LOG.info("event=recovery_pickup agent={} item={} count={} confirmed=true",
                        player.getScoreboardName(), type, amount);
            }
        }
    }

    static ArrayList<ItemEntity> candidates(EntityPlayerMPFake player, int range) {
        var result = new ArrayList<ItemEntity>();
        player.level().getEntities(ITEMS, player.getBoundingBox().inflate(range), Entity::isAlive, result, 48);
        return result;
    }

    static boolean visible(EntityPlayerMPFake player, ItemEntity item) {
        return !item.isInvisibleTo(player) && !Protection.blocked(player.level(), item.blockPosition())
                && NavigationTerrain.loaded(player.level(), player.blockPosition(), item.blockPosition())
                && player.hasLineOfSight(item);
    }

    private Outcome fail(String message) {
        reason = " " + message;
        return Outcome.FAILED;
    }

    @Override public String detail() {
        return "recover " + recovered + "/" + total + (detour != null ? " · walking around a blocked bank"
                : approach == null ? "" : " · returning to my drops") + reason;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (!available(player) || player.containerMenu != player.inventoryMenu) return false;
        stop(player);
        arrived = false;
        // Pickups while another skill controls the inputs cannot be attributed to this trip.
        previous.clear();
        nearby.clear();
        unseen = 0;
        return true;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        nearbyAt = -100;
        retry = player.level().getGameTime() + 40L * (retries + 1);
        if (approach != null) approach.stop(player);
        if (tunnel != null) tunnel.stop(player);
        if (detour != null) detour.stop(player);
        if (sweep != null) sweep.stop(player);
        if (dressing != null) dressing.stop(player);
        dressing = null;
        stance.stop(player);
        sweep = null;
        stair = null;
        approach = null;
        detour = null;
        navigator.stop(player);
    }
}
