package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.DropOrigin;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-server shared observations. No remote polling of drops or other players' inventories. */
final class Salvage {
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private record PrivateSite(ResourceKey<Level> world, Vec3 site, long until) {}
    private record Hazard(Vec3 position, double radius) {}
    private record View(int tick, ResourceKey<Level> world, ArrayList<Hazard> hazards) {}
    private final Map<UUID, View> views = new HashMap<>();
    private final ArrayDeque<PrivateSite> privateSites = new ArrayDeque<>();
    private final ArrayDeque<Recovery> reports = new ArrayDeque<>();
    private final Map<UUID, Trip> trips = new HashMap<>();
    private final Map<UUID, Integer> next = new HashMap<>();
    private record Attempt(UUID worker, UUID item) {}
    private record Retry(int count, int next) {}
    private final Map<Attempt, Retry> missed = new HashMap<>();
    /** Stacks a crew member walked to and could not reach. Shared, so that the rest of
     * the crew does not make the same trip in turn. The stack itself is not forgotten. */
    private final Map<UUID, Retry> stranded = new HashMap<>();
    private int round, scans;

    void strand(UUID item, int tick) {
        int count = Math.min(4, stranded.getOrDefault(item, new Retry(0, 0)).count + 1);
        stranded.put(item, new Retry(count, tick + 600 * count * count));
    }

    boolean stranded(ItemEntity drop, int tick) {
        var retry = stranded.get(drop.getUUID());
        return retry != null && retry.next > tick;
    }

    Recovery witness(EntityPlayerMPFake dead, boolean civic) {
        var receipt = new Recovery(dead, civic, this);
        if (civic && receipt.witnessed()) {
            if (reports.size() >= 32) reports.removeLast();
            reports.addFirst(receipt);
            next.clear();
            Olympus.LOG.info("event=drop_report agent={} stock={}", dead.getScoreboardName(), receipt.detail());
        }
        return receipt;
    }

    /** A veto only. Never inspect a human's inventory or use their death as a destination. */
    void protect(ServerPlayer p) {
        long now = p.level().getGameTime();
        privateSites.removeIf(area -> now >= area.until);
        if (privateSites.size() == 64) privateSites.removeFirst();
        privateSites.add(new PrivateSite(p.level().dimension(), p.position(), now + 6200));
        // This callback runs with the player's death, before the launch scatters
        // the drops across the ground. Do not read the contents of any stack.
        var veto = DropVeto.of(p.level());
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(ITEMS, p.getBoundingBox().inflate(2),
                d -> d.getAge() <= 1 && d.hasPickUpDelay(), drops, 80);
        for (var drop : drops) veto.protect(drop.getUUID(), now);
    }

    static boolean unclaimed(ItemEntity item) {
        var origin = (DropOrigin) item;
        return origin.olympus$thrower() == null && origin.olympus$target() == null
                && item.level() instanceof ServerLevel level
                && !DropVeto.of(level).contains(item.getUUID(), level.getGameTime());
    }

    boolean protectedDrop(ItemEntity item) {
        for (var zone : privateSites)
            if (zone.world == item.level().dimension() && zone.until > item.level().getGameTime()
                    && zone.site.distanceToSqr(item.position()) <= 20 * 20) return true;
        return false;
    }

    static double score(EntityPlayerMPFake p, ItemEntity drop) {
        var stack = drop.getItem();
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        int value = DropPriority.value(id, Reflexes.edible(stack));
        double worth = value * 640.0 + Math.min(64, stack.getCount());
        return worth - p.distanceToSqr(drop);
    }

    /** Inspect only nearby visible hazards and claimed items. A nearby player is never a source of supplies. */
    boolean safe(EntityPlayerMPFake p, ItemEntity drop) {
        return Protection.permits(p, drop.blockPosition()) && safePath(p, drop.position());
    }

    boolean safePath(EntityPlayerMPFake p, Vec3 point) {
        for (var zone : privateSites)
            if (zone.world == p.level().dimension() && zone.until > p.level().getGameTime()
                    && zone.site.distanceToSqr(point) <= 20 * 20) return false;
        var view = views.get(p.getUUID());
        int tick = p.level().getServer().getTickCount();
        if (view == null || view.tick != tick || view.world != p.level().dimension()) {
            view = new View(tick, p.level().dimension(), hazards(p));
            views.put(p.getUUID(), view);
        }
        var direction = point.subtract(p.position());
        for (var hazard : view.hazards) {
            double t = hazard.position.subtract(p.position()).dot(direction) / Math.max(.01, direction.lengthSqr());
            var nearest = p.position().add(direction.scale(Math.clamp(t, 0, 1)));
            if (nearest.distanceToSqr(hazard.position) < hazard.radius * hazard.radius) return false;
        }
        return true;
    }

    private ArrayList<Hazard> hazards(EntityPlayerMPFake p) {
        var hazards = new ArrayList<Entity>();
        var result = new ArrayList<Hazard>();
        p.level().getEntities(EntityTypeTest.forClass(Entity.class), p.getBoundingBox().inflate(24, 8, 24),
                e -> e != p && e.isAlive() && !e.isSpectator() && (e instanceof ServerPlayer && !(e instanceof EntityPlayerMPFake)
                        || e instanceof Mob && e instanceof Enemy || e instanceof ItemEntity stack
                        && (!unclaimed(stack) || protectedDrop(stack))), hazards, 32);
        if (hazards.size() == 32) result.add(new Hazard(p.position(), 1));
        for (var entity : hazards) {
            if (!entity.isInvisibleTo(p) && NavigationTerrain.loaded(p.level(), p.blockPosition(), entity.blockPosition())
                    && p.hasLineOfSight(entity)) result.add(new Hazard(entity.position(), entity instanceof Enemy ? 6 : 3));
        }
        return result;
    }

    Skill plan(EntityPlayerMPFake p, Claims claims) {
        int tick = p.level().getServer().getTickCount();
        if (!p.onGround() || !Farm.ready(p) || next.getOrDefault(p.getUUID(), 0) > tick
                || !Protection.permits(p, p.blockPosition())) return null;
        if (tick != round) {
            round = tick;
            scans = 0;
        }
        if (++scans > 2) return null;
        next.put(p.getUUID(), tick + 10);
        missed.values().removeIf(previous -> tick >= previous.next + 1200);
        stranded.values().removeIf(previous -> tick >= previous.next + 12000);
        reports.removeIf(r -> r.expired(p.level().getGameTime()));
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(ITEMS, p.getBoundingBox().inflate(24, 10, 24), Entity::isAlive, drops, 64);
        double best = Double.NEGATIVE_INFINITY;
        ItemEntity selected = null;
        String kind = "";
        for (var drop : drops) {
            var attempt = missed.get(new Attempt(p.getUUID(), drop.getUUID()));
            if (p.distanceToSqr(drop) > 24 * 24 || attempt != null && attempt.next > tick || stranded(drop, tick)
                    || !Recovery.visible(p, drop)
                    || drop.hasPickUpDelay() || !drop.onGround()
                    || !unclaimed(drop) || protectedDrop(drop) || reserved(p, drop) || claims.harvesting(p, drop.blockPosition())
                    || !MenuActions.hasRoom(p, drop.getItem().copyWithCount(1))) continue;
            Recovery report = null;
            for (var receipt : reports) if (receipt.recognizes(drop)) {
                report = receipt;
                break;
            }
            boolean personal = report != null && report.personal(p);
            // Leave a redundant crew tool for someone who can use it. Recover
            // personal drops as usual and put incidental spares into storage.
            if (!personal && FieldTools.redundant(p, FieldTools.id(drop.getItem()))) continue;
            if (report != null && !personal && report.collecting(tick)) continue;
            var score = score(p, drop);
            if (report == null && !ordinary(drop.getItem())) continue;
            score += personal ? 1280 : report != null ? 640 : 0;
            if (score <= best || !safe(p, drop)) continue;
            best = score;
            selected = drop;
            kind = personal ? "personal" : report != null ? "crew" : "loose";
        }
        if (selected != null) {
            var trip = new Trip(selected, kind, claims);
            trips.put(selected.getUUID(), trip);
            return trip;
        }
        for (var receipt : reports) if (receipt.retry(p)) return receipt;
        // Make room for the rest of the roster in subsequent two-worker scans.
        next.put(p.getUUID(), tick + 20);
        return null;
    }

    private static boolean ordinary(ItemStack stack) {
        var patch = stack.getComponentsPatch();
        return patch.isEmpty() || stack.isDamaged() && patch.size() == 1;
    }

    private boolean reserved(EntityPlayerMPFake p, ItemEntity drop) {
        for (var trip : trips.values())
            if (trip.world == p.level().dimension() && trip.seen.distanceToSqr(drop.position()) <= 4 * 4) return true;
        return false;
    }

    /** A real walk to a witnessed stack. A despawn, another collector or a merged entity is no proof of pickup. */
    private final class Trip implements Skill {
        final ItemEntity drop;
        final ResourceKey<Level> world;
        Vec3 seen;
        final String source;
        final ItemStack stack;
        final Navigator navigator = new Navigator();
        final PickupRoute route;
        int age, before, possible, unseen;
        String reason = "";
        boolean gained, unreachable, canopy;

        Trip(ItemEntity drop, String source, Claims claims) {
            route = new PickupRoute(claims);
            this.drop = drop;
            this.source = source;
            world = drop.level().dimension();
            seen = drop.position();
            stack = drop.getItem().copy();
        }

        private int count(EntityPlayerMPFake p) {
            int n = 0;
            for (var item : p.getInventory().getNonEquipmentItems())
                if (ItemStack.isSameItemSameComponents(item, stack)) n += item.getCount();
            return n;
        }

        private Outcome fail(String message) {
            reason = " · " + message;
            return Outcome.FAILED;
        }

        /** Walked toward it and could not get it: a reason for the whole crew to wait. */
        private Outcome stranded(String message) {
            unreachable = true;
            return fail(message);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (p.level().dimension() != world || !Farm.ready(p)) return fail("unsafe to collect");
            if (++age > 240) return stranded("pickup timed out");
            int now = count(p);
            if (possible > 0 && now > before && (!drop.isAlive() || Recovery.visible(p, drop)
                    && drop.getItem().getCount() < possible)) {
                gained = true;
                for (var report : reports) report.collected(drop.getUUID(), Math.min(possible, now - before));
                Olympus.LOG.info("event=salvage agent={} source={} item={} count={} confirmed=true",
                        p.getScoreboardName(), source, stack.getItem(), Math.min(possible, now - before));
                return Outcome.SUCCESS;
            }
            if (!drop.isAlive() || drop.level() != p.level()) return fail("stack gone");
            if (!unclaimed(drop) || protectedDrop(drop)) return fail("reserved item");
            if (!MenuActions.hasRoom(p, stack.copyWithCount(1))) return fail("pack full");
            if (!Recovery.visible(p, drop)) {
                // Crossing a dip can put the far bank between the player and the
                // stack. Continue toward the last sighting only. A hidden item
                // cannot redirect the walk or establish a pickup receipt.
                possible = 0;
                if (++unseen > 60 || p.distanceToSqr(seen) > 26 * 26) return stranded("lost sight of stack");
                if (!Protection.permits(p, BlockPos.containing(seen)) || !safePath(p, seen))
                    return fail("unsafe approach");
                // A stack seen on a crown is hidden from below. Walk under its last sighting.
                var under = canopy ? new Vec3(seen.x, p.getY(), seen.z) : seen;
                return navigator.tick(p, under, 0.8) == Navigator.Result.WALKING
                        ? Outcome.RUNNING : stranded("stack out of sight at last location");
            }
            unseen = 0;
            if (p.distanceToSqr(drop) > 26 * 26 || !safe(p, drop)) return fail("unsafe approach");
            if (!ItemStack.isSameItemSameComponents(drop.getItem(), stack) || drop.getItem().getCount() > stack.getCount())
                return fail("stack changed");
            seen = drop.position();
            canopy = PickupRoute.inCanopy(p, drop);
            before = now;
            possible = p.getBoundingBox().inflate(1.35, .75, 1.35).intersects(drop.getBoundingBox())
                    ? drop.getItem().getCount() : 0;
            // On a slope the item itself can be in an impassable cell. Give the
            // adjacent-stance search a chance before marking the pile unreachable.
            var move = route.approach(p, navigator, drop, age + 18);
            return move == Navigator.Result.WALKING || move == Navigator.Result.ARRIVED
                    ? Outcome.RUNNING : stranded("cannot reach stack · " + move);
        }

        @Override public String detail() { return "collecting " + source + " supplies · " + stack.getItem() + reason; }
        @Override public void stop(EntityPlayerMPFake p) {
            route.stop(p);
            navigator.stop(p);
            if (!gained && unreachable) strand(drop.getUUID(), p.level().getServer().getTickCount());
            trips.remove(drop.getUUID(), this);
            next.remove(p.getUUID());
            var key = new Attempt(p.getUUID(), drop.getUUID());
            if (gained) missed.remove(key);
            else {
                // A blocked approach from this side need not block a different rescuer.
                int attempts = Math.min(4, missed.getOrDefault(key, new Retry(0, 0)).count + 1);
                missed.put(key, new Retry(attempts, p.level().getServer().getTickCount() + 20 * attempts * attempts));
            }
        }
    }
}
