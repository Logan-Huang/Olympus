package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.DropOrigin;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageTypes;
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
    private static final int TIMBER_RADIUS = 16;
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private record PrivateSite(ResourceKey<Level> world, Vec3 site, long until) {}
    private record ArrowWarning(ResourceKey<Level> world, Vec3 site, long until) {}
    private record Hazard(Vec3 position, double radius, UUID id) {}
    private record View(int tick, ResourceKey<Level> world, ArrayList<Hazard> hazards) {}
    private final Map<UUID, View> views = new HashMap<>();
    private final ArrayDeque<PrivateSite> privateSites = new ArrayDeque<>();
    private final ArrayDeque<ArrowWarning> warnings = new ArrayDeque<>();
    private final ArrayDeque<Recovery> reports = new ArrayDeque<>();
    private final Map<Recovery, UUID> owners = new HashMap<>();
    private final Map<UUID, Trip> trips = new HashMap<>();
    private final Map<Recovery, Integer> dispatch = new HashMap<>();
    private final Map<Recovery, Scout> searching = new HashMap<>();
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
        // One blocked side of a slope shouldn't black out the stack for its
        // entire lifetime. Keep individual failures on a longer cooldown.
        stranded.put(item, new Retry(count, tick + 20 * count * count));
    }

    boolean stranded(ItemEntity drop, int tick) {
        var retry = stranded.get(drop.getUUID());
        return retry != null && retry.next > tick;
    }

    Recovery witness(EntityPlayerMPFake dead, boolean civic, Claims claims) {
        var receipt = new Recovery(dead, civic, claims);
        var hit = dead.getLastDamageSource(3);
        if (civic && dead.isDeadOrDying() && hit != null && hit.is(DamageTypes.ARROW)) {
            // Report only our own last position and injury. A second
            // death nearby matters even if that worker had no items left.
            long now = dead.level().getGameTime();
            warnings.removeIf(w -> w.until <= now);
            int delay = warned(dead, dead.position()) ? 1200 : 600;
            if (warnings.size() == 32) warnings.removeFirst();
            warnings.addLast(new ArrowWarning(dead.level().dimension(), dead.position(), now + delay));
            Olympus.LOG.info("event=arrow_warning agent={} at={} ticks={}", dead.getScoreboardName(),
                    dead.blockPosition().toShortString(), delay);
        }
        if (civic && receipt.witnessed()) {
            if (reports.size() >= 32) owners.remove(reports.removeLast());
            reports.addFirst(receipt);
            owners.put(receipt, dead.getUUID());
            next.clear();
            Olympus.LOG.info("event=drop_report agent={} stock={} at={}", dead.getScoreboardName(), receipt.detail(),
                    dead.blockPosition().toShortString());
        }
        return receipt;
    }

    private boolean warned(EntityPlayerMPFake p, Vec3 point) {
        for (var warning : warnings)
            if (warning.world == p.level().dimension() && warning.until > p.level().getGameTime()
                    && warning.site.distanceToSqr(point) <= 16 * 16) return true;
        return false;
    }

    boolean unsafeReturn(EntityPlayerMPFake p, Vec3 point) {
        return warned(p, point) && !Combat.readyForArrows(p);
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

    /** A player threw this down or lost it by dying. {@code residents} are the crew's own. */
    static boolean players(ItemEntity item, java.util.Set<UUID> residents) {
        var thrower = ((DropOrigin) item).olympus$thrower();
        return thrower != null && !residents.contains(thrower.getUUID())
                || item.level() instanceof ServerLevel level && DropVeto.of(level).contains(item.getUUID(), level.getGameTime());
    }

    /** A player died near here within the last five minutes. */
    boolean diedNear(Level level, Vec3 at) {
        return privateSites.stream().anyMatch(zone -> zone.world == level.dimension() && zone.until > level.getGameTime() && zone.site.distanceToSqr(at) <= 20 * 20);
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
        return Protection.canWalk(p, drop.blockPosition()) && safePath(p, drop.position());
    }

    boolean safePath(EntityPlayerMPFake p, Vec3 point) {
        return safePath(p, point, null);
    }

    /** A paid-workshop throw is normally a hazard for every collector.
     * Only its own thrower, with the exact receipt, can walk back to it. */
    boolean safeReturn(EntityPlayerMPFake p, ItemEntity pile) {
        var origin = (DropOrigin) pile;
        var receipt = pile.getUUID();
        return origin.olympus$thrower() != null && origin.olympus$target() == null
                && pile.getOwner() == p && !protectedDrop(pile)
                && !DropVeto.of(p.level()).contains(receipt, p.level().getGameTime())
                && Protection.canWalk(p, pile.blockPosition()) && safePath(p, pile.position(), receipt);
    }

    private boolean safePath(EntityPlayerMPFake p, Vec3 point, UUID receipt) {
        if (unsafeReturn(p, point)) return false;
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
            if (receipt != null && receipt.equals(hazard.id())) continue;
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
        if (hazards.size() == 32) result.add(new Hazard(p.position(), 1, null));
        for (var entity : hazards) {
            if (entity.isInvisibleTo(p) || !NavigationTerrain.loaded(p.level(), p.blockPosition(), entity.blockPosition())
                    || !p.hasLineOfSight(entity)) continue;
            int radius = entity instanceof Enemy ? 6 : 3;
            if (entity instanceof Mob mob && RangedCover.threat(mob) && !RangedCover.phantom(mob)
                    && !Combat.readyForArrows(p)) radius = 16;
            result.add(new Hazard(entity.position(), radius, entity.getUUID()));
        }
        return result;
    }

    private boolean beginScan(EntityPlayerMPFake p, int tick) {
        if (!p.onGround() || !Farm.ready(p) || next.getOrDefault(p.getUUID(), 0) > tick
                || !Protection.canWalk(p, p.blockPosition())) return false;
        if (tick != round) {
            round = tick;
            scans = 0;
        }
        if (++scans > 2) return false;
        next.put(p.getUUID(), tick + 10);
        missed.values().removeIf(previous -> tick >= previous.next + 1200);
        stranded.values().removeIf(previous -> tick >= previous.next + 12000);
        reports.removeIf(r -> {
            if (!r.expired(p.level().getGameTime())) return false;
            owners.remove(r);
            return true;
        });
        dispatch.keySet().removeIf(r -> !reports.contains(r));
        return true;
    }

    Skill plan(EntityPlayerMPFake p, Claims claims, boolean mining) {
        int tick = p.level().getServer().getTickCount();
        if (!beginScan(p, tick)) return null;
        var visible = select(p, claims, mining, tick, null, null);
        if (visible != null) return visible;
        for (var receipt : reports) if (receipt.retry(p)) return receipt;
        if (!mining && p.getInventory().getFreeSlot() >= 0 && p.getHealth() >= 10) {
            for (var report : reports) {
                if (searching.containsKey(report) || tick < dispatch.getOrDefault(report, 0)) continue;
                var site = report.distress(p);
                if (site == null || !Protection.canWalk(p, site) || !safePath(p, Vec3.atBottomCenterOf(site))) continue;
                var scout = new Scout(p, report, site, claims);
                searching.put(report, scout);
                return scout;
            }
        }
        next.put(p.getUUID(), tick + 20);
        return null;
    }

    boolean hasReports() { return !reports.isEmpty(); }

    /** Look only alongside the current walk. Never start a distress search or a personal retry. */
    Skill timber(EntityPlayerMPFake p, Claims claims, String log) {
        int tick = p.level().getServer().getTickCount();
        if (reports.isEmpty() || !beginScan(p, tick)) return null;
        return select(p, claims, false, tick, null, log);
    }

    // A personal recovery can be on its way before collecting() becomes true.
    // Ask only whether the owner still has first refusal. Never steer towards the owner.
    private boolean freeForTimber(EntityPlayerMPFake p, Recovery report, int tick) {
        var id = owners.get(report);
        if (id == null || report.expired(p.level().getGameTime()) || tick < dispatch.getOrDefault(report, 0)) return false;
        var owner = p.level().getServer().getPlayerList().getPlayer(id);
        return mayAssist(p.getUUID(), id, owner instanceof EntityPlayerMPFake resident && report.available(resident),
                report.collecting(tick), searching.containsKey(report));
    }

    static boolean mayAssist(UUID scout, UUID owner, boolean ownerCanRecover, boolean collecting, boolean searching) {
        return !owner.equals(scout) && !ownerCanRecover && !collecting && !searching;
    }

    static boolean matchesTimber(String log, ItemStack stack, double distanceSquared) {
        return distanceSquared <= TIMBER_RADIUS * TIMBER_RADIUS && log.endsWith("_log") && HouseEnvelope.log(log)
                && stack.getComponentsPatch().isEmpty() && log.equals(FieldTools.id(stack));
    }

    static boolean timberReceipt(int contact, int gain, int picked) {
        return contact > 0 && gain == contact && picked == contact;
    }

    private Trip select(EntityPlayerMPFake p, Claims claims, boolean mining, int tick, Recovery only, String log) {
        var drops = new ArrayList<ItemEntity>();
        int radius = log == null ? 24 : TIMBER_RADIUS;
        p.level().getEntities(ITEMS, p.getBoundingBox().inflate(radius, 10, radius), Entity::isAlive, drops, 64);
        double best = Double.NEGATIVE_INFINITY;
        ItemEntity selected = null;
        Recovery timber = null;
        String kind = "";
        for (var drop : drops) {
            var attempt = missed.get(new Attempt(p.getUUID(), drop.getUUID()));
            double distance = p.distanceToSqr(drop);
            if (distance > radius * radius || attempt != null && attempt.next > tick || stranded(drop, tick)
                    || !Recovery.visible(p, drop)
                    || drop.hasPickUpDelay() || !drop.onGround()
                    || !unclaimed(drop) || protectedDrop(drop) || reserved(p, drop) || claims.harvesting(p, drop.blockPosition())
                    || log != null && (!matchesTimber(log, drop.getItem(), distance) || trips.containsKey(drop.getUUID()))
                    || !MenuActions.hasRoom(p, log == null ? drop.getItem().copyWithCount(1) : drop.getItem())) continue;
            Recovery report = null;
            for (var receipt : reports) if (receipt.recognizes(drop)) {
                report = receipt;
                break;
            }
            boolean personal = report != null && report.personal(p);
            if (log != null && (report == null || !freeForTimber(p, report, tick))) continue;
            // Leave a redundant crew tool for someone who can use it. Recover
            // personal drops as usual and put incidental spares into storage.
            if (only != null && report != only) continue;
            if (report == null && FieldTools.redundant(p, FieldTools.id(drop.getItem()))) continue;
            if (report != null && !personal && report.collecting(tick)) continue;
            // Preserve the mining trip between cuts. Other residents can collect loose
            // leaf litter while the miner still recovers gear, logs, food and death drops.
            if (mining && report == null && !DropPriority.interruptsMining(FieldTools.id(drop.getItem()),
                    Reflexes.edible(drop.getItem()))) continue;
            var score = score(p, drop);
            if (report == null && !ordinary(drop.getItem())) continue;
            score += personal ? 1280 : report != null ? 640 : 0;
            if (score <= best || !safe(p, drop)) continue;
            best = score;
            selected = drop;
            if (log != null) timber = report;
            kind = personal ? "personal" : report != null ? "crew" : "loose";
        }
        if (selected != null) {
            var trip = new Trip(selected, kind, claims, timber);
            trips.put(selected.getUUID(), trip);
            return trip;
        }
        return null;
    }

    /** A house or the lip of a hill can hide a whole pile. Approach the call
     * once, switching to the ordinary pickup checks at the first sighting. */
    private final class Scout implements Skill {
        final Recovery report;
        final Claims claims;
        final BlockPos site;
        final Walk walk;
        int age;
        Trip pickup;

        Scout(EntityPlayerMPFake p, Recovery report, BlockPos site, Claims claims) {
            this.report = report;
            this.claims = claims;
            this.site = site;
            walk = new Walk(site, 1.5).surfaceTrip(p.blockPosition());
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (pickup != null) return pickup.tick(p);
            int tick = p.level().getServer().getTickCount();
            if (++age > 600 || report.expired(p.level().getGameTime()) || report.collecting(tick)
                    || p.level() != p.level().getServer().overworld() || p.isOnFire() || p.getHealth() <= 6
                    || !Protection.canWalk(p, site)) return Outcome.FAILED;
            if (age % 6 == 1 && p.onGround()) {
                if (!safePath(p, Vec3.atBottomCenterOf(site))) return Outcome.FAILED;
                pickup = select(p, claims, false, tick, report, null);
                if (pickup != null) {
                    walk.stop(p);
                    return pickup.tick(p);
                }
            }
            var result = walk.tick(p);
            if (result == Outcome.SUCCESS) {
                pickup = select(p, claims, false, tick, report, null);
                if (pickup == null) return Outcome.FAILED;
                walk.stop(p);
                return pickup.tick(p);
            }
            return result;
        }

        @Override public String detail() {
            return pickup == null ? "searching for crew drops near " + site.toShortString() : pickup.detail();
        }

        @Override public void stop(EntityPlayerMPFake p) {
            if (pickup == null) walk.stop(p);
            else pickup.stop(p);
            searching.remove(report, this);
            dispatch.put(report, p.level().getServer().getTickCount() + (pickup == null ? 300 : 80));
        }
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
        final Navigator navigator = new Navigator().singleHop();
        final PickupRoute route;
        final Recovery timber;
        final Claims claims;
        TimberPickup contact;
        int picked;
        int age, before, possible, unseen;
        String reason = "";
        boolean gained, unreachable, canopy;

        Trip(ItemEntity drop, String source, Claims claims, Recovery timber) {
            this.timber = timber;
            this.claims = claims;
            // A passing timber party may walk to the pile, never cut its way in.
            route = timber == null ? new PickupRoute(claims) : new PickupRoute();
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
            if (possible > 0 && now > before && (timber == null
                    ? !drop.isAlive() || Recovery.visible(p, drop) && drop.getItem().getCount() < possible
                    : !drop.isAlive() && contact != null && p instanceof TimberPickup.Holder picker
                            && contact.confirmed(picker, possible, now - before,
                                    p.getStats().getValue(Stats.ITEM_PICKED_UP, stack.getItem()) - picked))) {
                gained = true;
                for (var report : reports) report.collected(drop.getUUID(), Math.min(possible, now - before));
                Olympus.LOG.info("event=salvage agent={} source={} item={} count={} confirmed=true",
                        p.getScoreboardName(), source, stack.getItem(), Math.min(possible, now - before));
                return Outcome.SUCCESS;
            }
            if (!drop.isAlive() || drop.level() != p.level()) return fail("stack gone");
            if (!unclaimed(drop) || protectedDrop(drop)) return fail("reserved item");
            if (!MenuActions.hasRoom(p, timber == null ? stack.copyWithCount(1) : stack)) return fail("pack full");
            if (!Recovery.visible(p, drop)) {
                if (timber != null) return fail("lost sight of timber");
                // Crossing a dip can put the far bank between the player and the
                // stack. Continue toward the last sighting only. A hidden item
                // cannot redirect the walk or establish a pickup receipt.
                possible = 0;
                if (++unseen > 60 || p.distanceToSqr(seen) > 26 * 26) return stranded("lost sight of stack");
                if (!Protection.canWalk(p, BlockPos.containing(seen)) || !safePath(p, seen))
                    return fail("unsafe approach");
                // A stack seen on a crown is hidden from below. Walk under its last sighting.
                var under = canopy ? new Vec3(seen.x, p.getY(), seen.z) : seen;
                return navigator.tick(p, under, 0.8) == Navigator.Result.WALKING
                        ? Outcome.RUNNING : stranded("stack out of sight at last location");
            }
            unseen = 0;
            if (timber != null && (!freeForTimber(p, timber, p.level().getServer().getTickCount())
                    || !timber.recognizes(drop) || !drop.onGround() || drop.hasPickUpDelay()
                    || p.distanceToSqr(drop) > TIMBER_RADIUS * TIMBER_RADIUS || claims.harvesting(p, drop.blockPosition())))
                return fail("timber unavailable");
            if (p.distanceToSqr(drop) > 26 * 26 || !safe(p, drop)) return fail("unsafe approach");
            if (!ItemStack.isSameItemSameComponents(drop.getItem(), stack) || drop.getItem().getCount() > stack.getCount())
                return fail("stack changed");
            seen = drop.position();
            canopy = timber == null && PickupRoute.inCanopy(p, drop);
            before = now;
            possible = p.getBoundingBox().inflate(1.35, .75, 1.35).intersects(drop.getBoundingBox())
                    ? drop.getItem().getCount() : 0;
            if (timber != null && possible > 0) {
                if (contact == null && p instanceof TimberPickup.Holder picker)
                    contact = TimberPickup.begin(picker, drop.getUUID());
                if (contact == null) return fail("cannot verify timber pickup");
                picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, stack.getItem());
            } else if (contact != null) releaseContact();
            // On a slope the item itself can be in an impassable cell. Give the
            // adjacent-stance search a chance before marking the pile unreachable.
            var move = route.approach(p, navigator, drop, age + 18);
            return move == Navigator.Result.WALKING || move == Navigator.Result.ARRIVED
                    ? Outcome.RUNNING : stranded("cannot reach stack · " + move);
        }

        private void releaseContact() {
            if (contact != null) contact.stop();
            contact = null;
        }

        @Override public String detail() { return "collecting " + source + " supplies · " + stack.getItem() + reason; }
        @Override public void stop(EntityPlayerMPFake p) {
            releaseContact();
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
