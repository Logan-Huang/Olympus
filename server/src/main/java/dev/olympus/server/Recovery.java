package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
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
    private final Map<UUID, Long> skipped = new HashMap<>();
    private final PickupRoute stance = new PickupRoute();
    private final Map<UUID, Item> witnessed = new HashMap<>();
    private final Map<Item, Integer> missing = new HashMap<>();
    private final Map<Item, Integer> previous = new HashMap<>();
    private final Set<Item> nearby = new HashSet<>();
    private final UUID owner;
    private final ResourceKey<Level> world;
    private final Vec3 site;
    private final long when;
    private final boolean acrossCountry;
    private Walk approach;
    private Walk detour;
    private int detours;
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

    Recovery(EntityPlayerMPFake dead, boolean civic, Salvage salvage) {
        this.salvage = salvage;
        owner = dead.getUUID();
        world = dead.level().dimension();
        site = dead.position();
        when = dead.level().getGameTime();
        acrossCountry = civic && world == Level.OVERWORLD && !dead.isInLiquid() && !dead.isOnFire();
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

    boolean witnessed() { return total > 0; }
    boolean expired(long tick) { return tick < when || tick - when >= 5800 || recovered == total; }
    boolean personal(EntityPlayerMPFake p) { return owner.equals(p.getUUID()); }
    boolean collecting(int tick) { return tick - nearbyAt < 30; }
    void collected(UUID id, int quantity) {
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

    boolean retry(EntityPlayerMPFake p) {
        if (retries >= 3 || !available(p) || expired(p.level().getGameTime())
                || p.level().getGameTime() < retry || p.getInventory().getFreeSlot() < 0) return false;
        ++retries;
        arrived = false;
        previous.clear();
        nearby.clear();
        reason = "";
        unseen = detours = targetTicks = 0;
        closestApproach = Double.POSITIVE_INFINITY;
        stagnant = 0;
        return true;
    }

    boolean available(EntityPlayerMPFake player) {
        double distance = player.position().distanceToSqr(site);
        boolean extended = acrossCountry && Math.abs(player.getY() - site.y) <= 32;
        return total > 0 && owner.equals(player.getUUID()) && player.isAlive()
                && world == player.level().dimension() && distance <= (extended ? 128 * 128 : 24 * 24)
                && player.level().getGameTime() - when < (extended ? 5400 : 600)
                && !Protection.blocked(player.level(), player.blockPosition());
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (!available(player)) return fail("outside recovery window or area");
        if (player.isPassenger() || player.isSleeping() || player.isOnFire() || player.isInLiquid()
                || player.containerMenu != player.inventoryMenu || player.getHealth() <= 6) return fail("unsafe");
        confirmPickups(player);
        if (recovered == total) return Outcome.SUCCESS;

        if (detour != null) {
            var result = detour.tick(player);
            if (result == Outcome.RUNNING) return result;
            detour.stop(player);
            detour = null;
            return Outcome.RUNNING;
        }

        // Beyond sight, go by the remembered death position alone. Never query distant item entities.
        double distance = player.position().distanceTo(site);
        if (acrossCountry && !arrived && distance > 10) {
            if (distance + 0.75 < closestApproach) {
                closestApproach = distance;
                stagnant = 0;
            }
            // A path can keep alternating two locally valid steps for minutes.
            // Replan from the opposite bank, then let someone else try the pile.
            if (++stagnant > 140 && player.onGround()) {
                if (approach != null) approach.stop(player);
                approach = null;
                stagnant = 0;
                return aroundBank(player) ? Outcome.RUNNING : fail("blocked on the way back to the drop site");
            }
            if (approach == null) {
                if (!player.onGround()) return Outcome.RUNNING;
                approach = new Walk(net.minecraft.core.BlockPos.containing(site), 6.5).surfaceTrip(player.blockPosition());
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
        // A pickup checks the player's box inflated by (1, .5, 1), including its corners.
        // Add one ordinary walking tick because this observation precedes vanilla travel.
        var pickup = player.getBoundingBox().inflate(1.25, 0.75, 1.25);
        for (var item : candidates(player, 16)) {
            if (!witnessed.containsKey(item.getUUID()) || player.distanceToSqr(item) > 16 * 16
                    || !visible(player, item) || !Salvage.unclaimed(item) || salvage.protectedDrop(item)) continue;
            Item type = witnessed.get(item.getUUID());
            if (type == null || !item.getItem().is(type) || missing.get(type) == 0
                    || item.position().distanceToSqr(site) > 24 * 24) continue;
            if (pickup.intersects(item.getBoundingBox())) nearby.add(type);
            if (skipped.getOrDefault(item.getUUID(), 0L) > now || !MenuActions.hasRoom(player, item.getItem().copyWithCount(1))
                    || !salvage.safe(player, item)) continue;
            double score = Salvage.score(player, item);
            if (score > best) {
                best = score;
                closest = item;
            }
        }
        // Return to the remembered site if necessary. Only chase a fly-away stack after it settles.
        boolean seek = closest == null || player.level().getGameTime() - when < 20;
        if (seek && player.position().distanceToSqr(site) <= 2 * 2) {
            navigator.stop(player);
            if (closest == null && ++unseen > 20) return fail("remaining drops not visible");
            return Outcome.RUNNING;
        }
        unseen = 0;
        if (!seek) {
            if (!closest.getUUID().equals(target)) {
                target = closest.getUUID();
                targetTicks = 0;
            }
            var move = stance.approach(player, navigator, closest, ++targetTicks + 18);
            if (targetTicks > 140 || move != Navigator.Result.WALKING && move != Navigator.Result.ARRIVED) {
                skipped.put(target, now + 120);
                target = null;
                navigator.stop(player);
            }
            return Outcome.RUNNING;
        }
        if (!salvage.safePath(player, site)) return fail("drop site temporarily unsafe");
        var result = navigator.tick(player, site, 1.5);
        if (result != Navigator.Result.WALKING && result != Navigator.Result.ARRIVED) {
            navigator.stop(player);
            if (aroundBank(player)) return Outcome.RUNNING;
            return fail("route " + result);
        }
        return Outcome.RUNNING;
    }

    /** Try an observed shoulder of a bank on the way back, not the same blocked step again. */
    private boolean aroundBank(EntityPlayerMPFake p) {
        if (detours >= 2 || !p.onGround() || !acrossCountry) return false;
        var direction = site.subtract(p.position()).horizontal().normalize();
        var terrain = new NavigationTerrain(p);
        int side = (detours++ == 0 ? 1 : -1);
        for (int length : new int[]{5, 3, 2}) {
            for (int sign : new int[]{side, -side}) {
                var target = p.position().add(direction.scale(1.5))
                        .add(-direction.z * sign * length, 0, direction.x * sign * length);
                var block = net.minecraft.core.BlockPos.containing(target);
                var floor = terrain.at(new NavigationRoute.Cell(block.getX(), block.getZ()));
                if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 1) continue;
                var landing = net.minecraft.core.BlockPos.containing(target.x, floor.y(), target.z);
                if (!Protection.permits(p, landing)) continue;
                detour = new Walk(landing, 0.6).surfaceTrip(p.blockPosition());
                Olympus.LOG.info("event=recovery_detour agent={} via={}", p.getScoreboardName(), landing.toShortString());
                return true;
            }
        }
        return false;
    }

    private void confirmPickups(EntityPlayerMPFake player) {
        // The first sample is taken from the new player. Credit an increase only immediately
        // after seeing a matching witnessed drop within pickup distance.
        for (var entry : missing.entrySet()) {
            Item type = entry.getKey();
            int count = player.getInventory().countItem(type);
            Integer before = previous.put(type, count);
            if (before != null && count > before && nearby.contains(type)) {
                int amount = Math.min(count - before, entry.getValue());
                entry.setValue(entry.getValue() - amount);
                recovered += amount;
                if (amount > 0) Olympus.LOG.info("event=recovery_pickup agent={} item={} count={} confirmed=true",
                        player.getScoreboardName(), type, amount);
            }
        }
        nearby.clear();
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
        if (detour != null) detour.stop(player);
        approach = null;
        detour = null;
        navigator.stop(player);
    }
}
