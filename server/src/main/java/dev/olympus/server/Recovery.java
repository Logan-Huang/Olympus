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

/** One short trip for freshly witnessed drops. No remote entity tracking or inventory restoration. */
final class Recovery implements Skill {
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private final Navigator navigator = new Navigator();
    private final Map<UUID, Item> witnessed = new HashMap<>();
    private final Map<Item, Integer> missing = new HashMap<>();
    private final Map<Item, Integer> previous = new HashMap<>();
    private final Set<Item> nearby = new HashSet<>();
    private final UUID owner;
    private final ResourceKey<Level> world;
    private final Vec3 site;
    private final long when;
    private int recovered;
    private int total;
    private int unseen;
    private String reason = "";

    Recovery(EntityPlayerMPFake dead) {
        owner = dead.getUUID();
        world = dead.level().dimension();
        site = dead.position();
        when = dead.level().getGameTime();
        if (!dead.isDeadOrDying() || Protection.blocked(dead.level(), dead.blockPosition())) return;
        // Vanilla scatters its death drops from the player's column without tagging the thrower.
        // Require the initial scatter, visibility and pick-up delay. Ignore older nearby loot.
        for (var item : candidates(dead, 2)) {
            if (!visible(dead, item) || !item.hasPickUpDelay() || item.getAge() < 0 || item.getAge() > 1) continue;
            var delta = item.position().subtract(site);
            if (delta.y < -0.4 || delta.y > 2 || delta.horizontalDistance() > (item.getAge() == 0 ? 0.05 : 0.55)) continue;
            var stack = item.getItem();
            if (stack.isEmpty()) continue;
            witnessed.put(item.getUUID(), stack.getItem());
            missing.merge(stack.getItem(), stack.getCount(), Integer::sum);
            total += stack.getCount();
        }
    }

    boolean available(EntityPlayerMPFake player) {
        return total > 0 && owner.equals(player.getUUID()) && player.isAlive()
                && world == player.level().dimension() && player.position().distanceToSqr(site) <= 24 * 24
                && player.level().getGameTime() - when < 600 && !Protection.blocked(player.level(), player.blockPosition());
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (!available(player)) return fail("outside recovery window or area");
        if (player.isPassenger() || player.isSleeping() || player.isOnFire() || player.isInLiquid()
                || player.containerMenu != player.inventoryMenu || player.getHealth() <= 6) return fail("unsafe");
        confirmPickups(player);
        if (recovered == total) return Outcome.SUCCESS;

        ItemEntity closest = null;
        // A pickup checks the player's box inflated by (1, .5, 1), including its corners.
        // Add one ordinary walking tick because this observation precedes vanilla travel.
        var pickup = player.getBoundingBox().inflate(1.25, 0.75, 1.25);
        for (var item : candidates(player, 12)) {
            if (player.distanceToSqr(item) > 12 * 12 || !visible(player, item)) continue;
            Item type = witnessed.get(item.getUUID());
            if (type == null || !item.getItem().is(type) || missing.get(type) == 0
                    || item.position().distanceToSqr(site) > 10 * 10) continue;
            if (pickup.intersects(item.getBoundingBox())) nearby.add(type);
            if (closest == null || player.distanceToSqr(item) < player.distanceToSqr(closest)) closest = item;
        }
        // Return to the remembered site if necessary. Only chase a fly-away stack after it settles.
        boolean seek = closest == null || player.level().getGameTime() - when < 20;
        if (seek && player.position().distanceToSqr(site) <= 2 * 2) {
            navigator.stop(player);
            if (closest == null && ++unseen > 20) return fail("remaining drops not visible");
            return Outcome.RUNNING;
        }
        unseen = 0;
        var result = navigator.tick(player, seek ? site : closest.position(), seek ? 1.5 : 0.55);
        if (result != Navigator.Result.WALKING && result != Navigator.Result.ARRIVED) {
            return fail("route " + result);
        }
        return Outcome.RUNNING;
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
            }
        }
        nearby.clear();
    }

    private static ArrayList<ItemEntity> candidates(EntityPlayerMPFake player, int range) {
        var result = new ArrayList<ItemEntity>();
        player.level().getEntities(ITEMS, player.getBoundingBox().inflate(range), Entity::isAlive, result, 48);
        return result;
    }

    private static boolean visible(EntityPlayerMPFake player, ItemEntity item) {
        return !item.isInvisibleTo(player) && !Protection.blocked(player.level(), item.blockPosition())
                && NavigationTerrain.loaded(player.level(), player.blockPosition(), item.blockPosition())
                && player.hasLineOfSight(item);
    }

    private Outcome fail(String message) {
        reason = " " + message;
        return Outcome.FAILED;
    }

    @Override public String detail() { return "recover " + recovered + "/" + total + reason; }

    @Override public void stop(EntityPlayerMPFake player) { navigator.stop(player); }
}
