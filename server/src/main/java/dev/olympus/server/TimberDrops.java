package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Short-lived, private receipts for timber seen falling from a player's own confirmed breaks. */
final class TimberDrops {
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private final Map<UUID, ArrayDeque<Lot>> pending = new HashMap<>();

    private static boolean visible(EntityPlayerMPFake p, ItemEntity stack) {
        return stack.isAlive() && !stack.isInvisibleTo(p) && p.distanceToSqr(stack) <= Sight.RANGE * Sight.RANGE
                && NavigationTerrain.loaded(p.level(), p.blockPosition(), stack.blockPosition())
                && Protection.canWalk(p, stack.blockPosition()) && p.hasLineOfSight(stack)
                && Salvage.unclaimed(stack) && stack.getItem().getComponentsPatch().isEmpty();
    }

    static boolean room(EntityPlayerMPFake p, Item item) {
        var inv = p.getInventory();
        return inv.getFreeSlot() >= 0 || inv.getSlotWithRemainingSpace(new ItemStack(item)) >= 0;
    }

    static final class Lot {
        private final UUID owner;
        private final ResourceKey<Level> dimension;
        private final Item item;
        private final BlockPos stance;
        private final Set<UUID> drops = new HashSet<>();
        private final long expires;
        private BlockPos last;
        private PickupRoute route = new PickupRoute();
        Navigator.Result approach(EntityPlayerMPFake p, Navigator navigator, ItemEntity drop, int age) {
            return route.approach(p, navigator, drop, age);
        }
        /** Release a swing at a supporting leaf when the pickup ends early. */
        void halt(EntityPlayerMPFake p) { route.stop(p); }
        boolean opening() { return route.opening(); }
        /** The drop is hidden in the cut column. Open a stance beside it, one leaf at a time. */
        boolean openPocket(EntityPlayerMPFake p, BlockPos cut) {
            return route.continueOpening(p) || route.openPocket(p, cut);
        }
        private long retry;
        private int misses;

        private Lot(EntityPlayerMPFake p, Item item) {
            this.owner = p.getUUID();
            this.dimension = p.level().dimension();
            this.item = item;
            this.stance = p.blockPosition().immutable();
            this.expires = p.level().getGameTime() + 5600;
        }

        private boolean matches(EntityPlayerMPFake p) {
            return p.getUUID().equals(owner) && p.level().dimension() == dimension
                    && p.level().getGameTime() < expires && !Protection.blocked(p.level(), stance)
                    && !Protection.blocked(p.level(), last);
        }

        // Even with a receipt, inspect only visible items near the last sighting.
        // Merging can destroy one of our IDs. Never adopt an unrelated surviving stack.
        ItemEntity nearest(EntityPlayerMPFake p) {
            if (!matches(p) || last.distSqr(p.blockPosition()) > 26 * 26) return null;
            var candidates = new ArrayList<ItemEntity>();
            // A stack picked up on one side of a broad crown can be more than
            // four blocks from the next stack on the opposite branch. Retain
            // the same small entity budget and require an exact witnessed ID.
            int span = drops.size() > 1 ? 10 : 4;
            p.level().getEntities(ITEMS, new AABB(last).inflate(span, 9, span), Entity::isAlive, candidates, 32);
            ItemEntity nearest = null;
            for (var stack : candidates) {
                if (!drops.contains(stack.getUUID()) || !visible(p, stack)
                        || !stack.getItem().is(item) || stack.getItem().getCount() > drops.size()) continue;
                if (nearest == null || p.distanceToSqr(stack) < p.distanceToSqr(nearest)) nearest = stack;
            }
            if (nearest != null) last = nearest.blockPosition().immutable();
            return nearest;
        }

    }

    /** Called immediately after STOP_DESTROY_BLOCK and verification that the target is air. */
    Lot witnessed(EntityPlayerMPFake p, Item item, BlockPos block, Lot previous, Claims claims) {
        var fresh = new ArrayList<ItemEntity>();
        p.level().getEntities(ITEMS, new AABB(block), Entity::isAlive, fresh, 12);
        ItemEntity found = null;
        for (var stack : fresh) {
            if (!visible(p, stack) || !stack.blockPosition().equals(block) || stack.getAge() != 0
                    || !stack.hasPickUpDelay() || stack.getItem().getCount() != 1 || !stack.getItem().is(item)) continue;
            if (found != null) return previous; // Ambiguous, never choose a stranger's drop.
            found = stack;
        }
        if (found == null) return previous;
        var lot = previous;
        if (lot == null) {
            lot = new Lot(p, item);
            var queue = pending.computeIfAbsent(p.getUUID(), ignored -> new ArrayDeque<>());
            if (queue.size() >= 8) queue.removeFirst();
            queue.addLast(lot);
        }
        lot.drops.add(found.getUUID());
        lot.last = block.immutable();
        // A leaf the last route was still opening would stay claimed for good.
        lot.halt(p);
        lot.route = new PickupRoute(claims);
        return lot;
    }

    void clear(Lot lot) {
        if (lot == null) return;
        var queue = pending.get(lot.owner);
        if (queue != null) queue.remove(lot);
    }

    private static boolean safe(EntityPlayerMPFake p) {
        return p.isAlive() && !p.isSleeping() && !p.isPassenger() && !p.isInLiquid() && !p.isOnFire()
                && p.getHealth() > 6 && p.getFoodData().getFoodLevel() > 0 && !p.isUsingItem()
                && p.containerMenu == p.inventoryMenu;
    }

    Skill plan(EntityPlayerMPFake p, Claims claims) {
        var queue = pending.get(p.getUUID());
        if (queue == null || queue.isEmpty() || !safe(p) || !p.onGround()) return null;
        long now = p.level().getGameTime();
        queue.removeIf(lot -> now >= lot.expires || lot.misses >= 3);
        for (var lot : queue) {
            if (lot.retry > now || !lot.matches(p) || !room(p, lot.item)
                    || lot.stance.distSqr(p.blockPosition()) > 48 * 48
                    || Math.abs(lot.stance.getY() - p.getBlockY()) > 9) continue;
            return new Recover(lot, claims, p.getInventory().countItem(lot.item));
        }
        return null;
    }

    /** Follow the remembered approach only until the exact drop can be seen again. */
    private final class Recover implements Skill {
        private final Lot lot;
        private final Claims claims;
        private final int before;
        private final Navigator navigator = new Navigator();
        private Walk back;
        private int age;
        private int unseen;
        private boolean saw, failed, looked;
        private UUID sighted;

        Recover(Lot lot, Claims claims, int before) {
            this.lot = lot;
            this.claims = claims;
            this.before = before;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var result = step(p);
            failed = result == Outcome.FAILED;
            return result;
        }

        private Outcome step(EntityPlayerMPFake p) {
            if (!lot.matches(p) || !safe(p) || ++age > 480) return Outcome.FAILED;
            var stack = lot.nearest(p);
            int gained = p.getInventory().countItem(lot.item) - before;
            if (saw && gained > 0 && stack == null) {
                clear(lot);
                claims.timberPickup(p);
                Olympus.LOG.info("event=timber_recovered agent={} count={}", p.getScoreboardName(), gained);
                return Outcome.SUCCESS;
            }
            if (!room(p, lot.item)) return Outcome.FAILED;
            if (stack == null) {
                if (saw || lot.stance.distSqr(p.blockPosition()) <= 1) {
                    navigator.stop(p);
                    // The crown can hide a stack in the cut column. Open a leaf beside it and look again.
                    if (lot.openPocket(p, lot.last)) {
                        unseen = 0;
                        return Outcome.RUNNING;
                    }
                    looked |= !saw;
                    return ++unseen > 20 ? Outcome.FAILED : Outcome.RUNNING;
                }
                if (back == null) back = new Walk(lot.stance, 0.6).surfaceTrip(p.blockPosition());
                return back.tick(p) == Outcome.FAILED ? Outcome.FAILED : Outcome.RUNNING;
            }
            if (back != null) { back.stop(p); back = null; }
            saw = true;
            sighted = stack.getUUID();
            unseen = 0;
            if (p.getBoundingBox().inflate(1, 0.5, 1).intersects(stack.getBoundingBox())) {
                navigator.stop(p);
                return Outcome.RUNNING;
            }
            var result = lot.route.approach(p, navigator, stack, age);
            if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) return Outcome.RUNNING;
            return age > 50 ? Outcome.FAILED : Outcome.RUNNING;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            if (back != null) back.stop(p);
            lot.halt(p);
            navigator.stop(p);
            // Back where we cut, and no stack of ours is in sight: it was taken, merged or
            // has gone. Close the receipt instead of walking back to look twice more.
            if (failed && looked && !saw) clear(lot);
            else if (room(p, lot.item)) lot.retry = p.level().getGameTime() + 100L * ++lot.misses;
            // We stood near it and could not pick it up. Spare the crew the same walk.
            if (failed && sighted != null) claims.salvage.strand(sighted, p.level().getServer().getTickCount());
        }
        @Override public String detail() { return "recovering dropped logs"; }
    }

}
