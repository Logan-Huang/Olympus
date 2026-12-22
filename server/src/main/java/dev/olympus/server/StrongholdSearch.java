package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Find a stronghold the vanilla way: throw an eye of ender, watch where it flies, pick it up if it drops, walk
 * across its bearing and triangulate with a second throw. A sinking eye can mark a nearby site directly.
 * Dig a stair under the measured site, then explore by sight to the portal room. The trail of treads
 * and travel points is kept for the way back.
 */
final class StrongholdSearch implements Skill {
    private static final Map<UUID, List<BlockPos>> TRAILS = new HashMap<>();
    private static final double LEG = 48;

    private enum Stage { CHECK, THROW, WATCH, PICKUP, TRAVEL, SITE, DIG, EXPLORE }

    private final Claims claims;
    private StrongholdView view = new StrongholdView();
    private final List<BlockPos> trail = new ArrayList<>();
    private Stage stage = Stage.CHECK;
    private Skill child;
    private EyeOfEnder eye;
    private EyeBearing.Track track;
    private EyeBearing.Ray bearing, first, hint, course;
    private int treads;
    private boolean inside;
    private double[] site;
    private int surveySide = 1;
    private ItemEntity drop;
    private Vec3 legStart, sinceThrow;
    private Vec3 obscured;
    private final java.util.Set<BlockPos> outlooks = new java.util.HashSet<>();
    private BlockPos legTarget;
    private int ticks, stageTicks, thrown, broken, recovered, failures, detour, eyesBefore, stalls, stuckThrows, clearWalks, holdTries, climbs;
    private double bestAlong;
    private boolean late;
    private StrongholdDescent descent;
    private final java.util.Set<UUID> missed = new java.util.HashSet<>();
    private double travelled;
    private Vec3 last;
    private String detail = "checking supplies for a stronghold search";

    StrongholdSearch(Claims claims) { this.claims = claims; }

    /** The recorded way back up and home: travel points, then stair treads, in order. */
    static List<BlockPos> trail(UUID player) { return TRAILS.getOrDefault(player, List.of()); }

    int thrown() { return thrown; }
    int broken() { return broken; }
    int recovered() { return recovered; }
    double travelled() { return travelled; }
    StrongholdView view() { return view; }
    EyeBearing.Ray firstBearing() { return first; }
    double[] site() { return site; }
    int treads() { return descent != null ? Math.max(treads, descent.treads()) : treads; }
    boolean inside() { return inside; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        stageTicks++;
        if (ticks > 60000) return fail(p, "search took too long");
        if (p.level().dimension() != Level.OVERWORLD) return fail(p, "eyes of ender only find strongholds in the Overworld");
        if (last != null && p.onGround()) {
            double step = last.distanceTo(p.position());
            if (step < 2) travelled += step;
        }
        last = p.position();
        if (trail.isEmpty() || trail.getLast().distSqr(p.blockPosition()) >= 16 * 16 && stage != Stage.DIG && stage != Stage.EXPLORE)
            remember(p.blockPosition());
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return travelCheck(p);
            child.stop(p);
            var done = child;
            child = null;
            return finished(p, done, result);
        }
        return switch (stage) {
            case CHECK -> check(p);
            case THROW -> throwEye(p);
            case WATCH -> watch(p);
            case PICKUP -> pickup(p);
            case TRAVEL -> travel(p);
            case SITE -> site(p);
            case DIG -> {
                descent = new StrongholdDescent(claims, 1, 0, site[0], site[1]);
                child = descent;
                yield Outcome.RUNNING;
            }
            case EXPLORE -> {
                child = new StrongholdExplore(claims, view, 24000);
                yield Outcome.RUNNING;
            }
        };
    }

    private void remember(BlockPos pos) {
        trail.add(pos.immutable());
        while (trail.size() > 512) trail.removeFirst();
    }

    private void stage(Stage next, String why) {
        stage = next;
        stageTicks = 0;
        detail = why;
    }

    private Outcome check(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        var recent = StrongholdView.recall(p);
        if (recent.masonry > 0 && recent.floors.stream().anyMatch(cell -> cell.distSqr(p.blockPosition()) <= 36)) {
            view = recent;
            inside = true;
            stage(Stage.EXPLORE, "resuming the search inside the stronghold");
            return Outcome.RUNNING;
        }
        int eyes = Progression.count(p, Items.ENDER_EYE);
        if (eyes < 1) return fail(p, "need eyes of ender to find a stronghold");
        if (Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0) return fail(p, "need a pickaxe to dig down to it");
        if (Provisions.count(p) == 0) Olympus.LOG.info("event=stronghold stage=warning agent={} reason=no_food", p.getScoreboardName());
        stage(Stage.THROW, "throwing an eye of ender");
        return Outcome.RUNNING;
    }

    // A sideways baseline changes the expected heading. Check the opening ahead
    // and to both sides before spending the next Eye at the foot of a bank.
    private boolean obstructed(EntityPlayerMPFake p) {
        if (obscured != null && p.position().subtract(obscured).horizontalDistance() < 3) return true;
        if (first == null || site != null) return false;
        for (int offset : new int[]{0, -25, 25}) {
            var ahead = Vec3.directionFromRotation(0, first.yaw() + offset);
            for (var ray : new Vec3[]{ahead.scale(1.7).add(0, -0.35, 0), ahead.scale(4).add(0, 1.6, 0)}) {
                var hit = Sight.ray(p, p.getEyePosition().add(ray), 5);
                if (hit == null || hit.getType() != HitResult.Type.MISS) return true;
            }
        }
        return false;
    }

    private boolean changeOutlook(EntityPlayerMPFake p) {
        var terrain = NavigationTerrain.site(p);
        var here = p.blockPosition();
        outlooks.add(here);
        BlockPos best = null;
        double score = Double.NEGATIVE_INFINITY;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            if (dx * dx + dz * dz < 4 || dx * dx + dz * dz > 10) continue;
            var cell = new NavigationRoute.Cell(here.getX() + dx, here.getZ() + dz);
            var floor = terrain.at(cell);
            if (!floor.usable() || !floor.jumpClear() || floor.y() < here.getY() - 1 || floor.y() > here.getY() + 2) continue;
            var pos = BlockPos.containing(cell.x(), floor.y(), cell.z());
            if (outlooks.contains(pos) || !Protection.permits(p, pos) || claims.inYard(pos)) continue;
            if (first != null && Math.abs(first.baseline(pos.getX() + 0.5, pos.getZ() + 0.5)) < 14) continue;
            double value = (floor.y() - here.getY()) * 10 + Math.hypot(dx, dz);
            if (obscured != null && Vec3.atBottomCenterOf(pos).subtract(obscured).horizontalDistance() < 3) value -= 20;
            if (value > score) { best = pos; score = value; }
        }
        if (best == null) return false;
        outlooks.add(best);
        detail = "finding a clearer view for the next eye";
        child = new Walk(best, 0.42).timberTrip(here, claims);
        return true;
    }

    private Outcome throwEye(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        input.stopMovement();
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.01) return Outcome.RUNNING;
        if (p.getBlockY() < 8) return fail(p, "too deep to read an eye; throw from the surface");
        if (outlooks.size() < 5 && obstructed(p) && changeOutlook(p)) return Outcome.RUNNING;
        if (obscured != null && p.position().subtract(obscured).horizontalDistance() < 3)
            return fail(p, "no clear view for another eye");
        int slot = -1;
        for (int i = 0; i < 36; i++)
            if (p.getInventory().getItem(i).is(Items.ENDER_EYE) && p.getInventory().getItem(i).getComponentsPatch().isEmpty()) {
                slot = i;
                break;
            }
        if (slot < 0) return fail(p, "out of eyes of ender after " + thrown + " throws (" + broken + " broke)");
        if (!Craft.select(p, slot) || !p.getMainHandItem().is(Items.ENDER_EYE)) {
            // A use in progress or a held cursor item blocks the swap for a moment.
            if (++holdTries > 40) return fail(p, "cannot hold an eye of ender");
            return Outcome.RUNNING;
        }
        // Up and ahead, so the crosshair is not on a portal frame and the eye stays in view.
        float yaw = bearing != null ? bearing.yaw() : p.getYRot();
        input.look(yaw, -35);
        p.setYHeadRot(p.getYRot());
        var view = Sight.ray(p, p.getEyePosition().add(p.getViewVector(1).scale(5)), 5);
        if (view != null && view.getType() == HitResult.Type.BLOCK && p.level().getBlockState(view.getBlockPos()).is(Blocks.END_PORTAL_FRAME))
            return fail(p, "looking at a portal frame");
        if (EnderGaze.risky(p)) {
            EnderGaze.avert(p);
            detail = "waiting for an enderman to leave the throw";
            return Outcome.RUNNING;
        }
        eyesBefore = Progression.count(p, Items.ENDER_EYE);
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        // Vanilla starts a use with no end when an eye is thrown. Let go of the use key, as a client does.
        if (p.isUsingItem()) p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        var spawn = p.position().add(0, p.getBbHeight() * 0.5, 0);
        eye = null;
        for (var e : p.level().getEntitiesOfClass(EyeOfEnder.class, p.getBoundingBox().inflate(2), e -> e.isAlive() && e.tickCount <= 1))
            eye = e;
        if (eye == null || Progression.count(p, Items.ENDER_EYE) != eyesBefore - 1) {
            if (thrown == 0) return fail(p, "the eye would not fly from here; no stronghold within reach");
            return fail(p, "the eye stopped flying after " + thrown + " throws");
        }
        thrown++;
        holdTries = 0;
        track = new EyeBearing.Track(spawn.x, spawn.y, spawn.z);
        sinceThrow = p.position();
        obscured = null;
        outlooks.clear();
        bestAlong = 0;
        stalls = 0;
        Olympus.LOG.info("event=stronghold stage=throw agent={} at={} throw={} eyes={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), thrown, eyesBefore - 1);
        stage(Stage.WATCH, "watching the eye fly");
        return Outcome.RUNNING;
    }

    private Outcome watch(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        if (eye != null && eye.isAlive() && !eye.isRemoved()) {
            if (p.hasLineOfSight(eye)) {
                track.see(eye.getX(), eye.getY(), eye.getZ());
                Survival.inputs(p).lookAt(eye.position());
                p.setYHeadRot(p.getYRot());
            } else track.hidden();
            if (stageTicks < 100) return Outcome.RUNNING;
        }
        // The eye is gone: it dropped as an item where it ended, or it shattered.
        var at = new Vec3(track.lastX(), track.lastY(), track.lastZ());
        drop = null;
        for (var item : p.level().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(at, 6, 6, 6),
                i -> i.isAlive() && i.getItem().is(Items.ENDER_EYE) && i.tickCount < 40))
            if (p.hasLineOfSight(item)) drop = item;
        if (drop == null) broken++;
        var flight = track.flight();
        Olympus.LOG.info("event=stronghold stage=flight agent={} throw={} flight={} run={} samples={} dropped={} heading={}",
                p.getScoreboardName(), thrown, flight, Math.round(track.run() * 10) / 10.0, track.samples(), drop != null,
                track.ray() == null ? "none" : Math.round(track.ray().yaw()));
        eye = null;
        if (flight == EyeBearing.Flight.UNKNOWN && track.ray() != null) hint = track.ray();
        if (flight == EyeBearing.Flight.NEAR) {
            site = track.target();
        } else if (track.ray() != null && (flight == EyeBearing.Flight.FAR
                || track.samples() >= 5 && track.lastY() > sinceThrow.y + 1.15)) {
            // Even if leaves obscure the end of the rise, the visible segment gives the heading.
            bearing = track.ray();
            if (first == null) first = bearing;
            else {
                site = EyeBearing.fix(first, bearing);
                if (site == null) surveySide = -surveySide;
                else Olympus.LOG.info("event=stronghold stage=fix agent={} baseline={} angle={} x={} z={} throws={}",
                        p.getScoreboardName(), Math.round(first.baseline(bearing.x(), bearing.z())),
                        first.angle(bearing), site[0], site[1], thrown);
            }
        } else {
            if (++failures > 3) return fail(p, "could not see where the eyes flew");
            // Preserve the first bearing for triangulation, but never treat a
            // lost second flight as a reason to throw again at this same spot.
            obscured = sinceThrow;
            bearing = null;
        }
        if (drop != null) {
            stage(Stage.PICKUP, "picking up the eye");
            return Outcome.RUNNING;
        }
        return next(p);
    }

    private Outcome next(EntityPlayerMPFake p) {
        if (site != null && Math.hypot(site[0]-p.getX(), site[1]-p.getZ()) < 9) {
            stage(Stage.SITE, "walking to the measured stronghold site");
            Olympus.LOG.info("event=stronghold stage=near agent={} site={},{} throws={} broken={} travelled={}", p.getScoreboardName(),
                    Math.round(site[0]), Math.round(site[1]), thrown, broken, Math.round(travelled));
            return Outcome.RUNNING;
        }
        if (bearing == null) {
            // Nothing readable yet: the eye went out of sight. Walk a short way where it started to go, or turn
            // a quarter each time without a hint, and throw again from there.
            stage(Stage.THROW, "throwing again from clearer ground");
            if (clearWalks < 3 && p.onGround()) {
                var direction = hint != null ? hint : first;
                double heading = direction != null ? Math.atan2(direction.dz(), direction.dx()) : Math.toRadians(90 * clearWalks);
                clearWalks++;
                child = new Walk(BlockPos.containing(p.getX() + Math.cos(heading) * 10, p.getY(), p.getZ() + Math.sin(heading) * 10), 3)
                        .timberTrip(p.blockPosition(), claims);
            }
            return Outcome.RUNNING;
        }
        legStart = p.position();
        course = site == null ? first.survey(surveySide)
                : new EyeBearing.Ray(p.getX(), p.getZ(), site[0] - p.getX(), site[1] - p.getZ());
        bestAlong = 0;
        detour = 0;
        stage(Stage.TRAVEL, site == null ? "moving sideways for a second bearing" : "walking to the triangulated stronghold");
        return Outcome.RUNNING;
    }

    private Outcome pickup(EntityPlayerMPFake p) {
        if (drop == null || !drop.isAlive() || drop.isRemoved() || stageTicks > 400) {
            // One that could not be reached is not chased again.
            if (drop != null && drop.isAlive()) missed.add(drop.getUUID());
            if (drop != null && drop.isRemoved() && Progression.count(p, Items.ENDER_EYE) >= eyesBefore) {
                recovered++;
                if (late && broken > 0) broken--;
            }
            late = false;
            drop = null;
            return next(p);
        }
        if (p.getBoundingBox().inflate(1, 0.5, 1).intersects(drop.getBoundingBox())) {
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        if (!drop.onGround() && stageTicks < 60) return Outcome.RUNNING;
        child = new Walk(drop.blockPosition(), 0.8);
        return Outcome.RUNNING;
    }

    private Outcome travel(EntityPlayerMPFake p) {
        double separation = Math.abs(first.baseline(p.getX(), p.getZ()));
        double remaining = site == null ? LEG : Math.hypot(site[0] - p.getX(), site[1] - p.getZ());
        if (site != null && remaining < 9) return next(p);
        if (site == null && (separation >= 29 || separation >= 16 && stalls >= 2)) {
            if (thrown >= 6) return fail(p, "not enough independent eye sightings");
            stage(Stage.THROW, "measuring a second bearing");
            return Outcome.RUNNING;
        }
        // Each leg is a short walk along the bearing at the current height. A refused leg swings aside.
        double swing = detour == 0 ? 0 : (detour % 2 == 1 ? 1 : -1) * Math.toRadians(30 * ((detour + 1) / 2));
        double heading = (site == null ? Math.atan2(course.dz(), course.dx())
                : Math.atan2(site[1] - p.getZ(), site[0] - p.getX())) + swing;
        double run = Math.min(site == null ? 37 : LEG, remaining);
        legTarget = BlockPos.containing(p.getX() + Math.cos(heading) * run, p.getY(), p.getZ() + Math.sin(heading) * run);
        legStart = p.position();
        child = new Walk(legTarget, 3).timberTrip(p.blockPosition(), claims);
        detail = site == null ? "measuring a second bearing" : Math.round(remaining) + " blocks to the stronghold";
        return Outcome.RUNNING;
    }

    private Outcome travelCheck(EntityPlayerMPFake p) {
        // An eye that dropped out of sight lies ahead on the bearing: pick it up when it comes into view.
        if (stage == Stage.TRAVEL && child instanceof Walk && ticks % 20 == 0 && p.onGround()) {
            for (var item : p.level().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(8, 4, 8),
                    i -> i.isAlive() && i.getItem().is(Items.ENDER_EYE) && i.getItem().getComponentsPatch().isEmpty()
                            && !missed.contains(i.getUUID())))
                if (Salvage.unclaimed(item) && claims.salvage.safe(p, item) && p.hasLineOfSight(item)) {
                    child.stop(p);
                    child = null;
                    drop = item;
                    // Counted as broken when it fell out of sight; picking it up now corrects that.
                    eyesBefore = Progression.count(p, Items.ENDER_EYE) + 1;
                    late = true;
                    stage(Stage.PICKUP, "picking up an eye that fell ahead");
                    return Outcome.RUNNING;
                }
        }
        if (stage == Stage.TRAVEL && child instanceof Walk && legTarget != null && legStart != null && legStart.distanceTo(p.position()) >= 3
                && Math.hypot(p.getX() - legTarget.getX() - 0.5, p.getZ() - legTarget.getZ() - 0.5) <= 6) {
            child.stop(p);
            child = null;
            detour = 0;
            failures = 0;
        }
        return Outcome.RUNNING;
    }

    private Outcome site(EntityPlayerMPFake p) {
        double dist = Math.hypot(p.getX() - site[0], p.getZ() - site[1]);
        if (dist <= 2.5 && p.onGround()) {
            Olympus.LOG.info("event=stronghold stage=dig agent={} at={} travelled={} throws={} broken={} recovered={}",
                    p.getScoreboardName(), p.blockPosition().toShortString(), Math.round(travelled), thrown, broken, recovered);
            remember(p.blockPosition());
            stage(Stage.DIG, "digging down to the stronghold");
            return Outcome.RUNNING;
        }
        if (stageTicks > 1200) return fail(p, "cannot reach the point where the eye sank");
        child = new Walk(BlockPos.containing(site[0], p.getY(), site[1]), 1.5).timberTrip(p.blockPosition(), claims);
        return Outcome.RUNNING;
    }

    private Outcome finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        switch (stage) {
            case TRAVEL -> {
                // Progress is distance gained along the bearing, so wandering back and forth does not count.
                double along = site == null ? (p.getX() - sinceThrow.x) * course.dx() + (p.getZ() - sinceThrow.z) * course.dz()
                        : Math.hypot(site[0] - sinceThrow.x, site[1] - sinceThrow.z) - Math.hypot(site[0] - p.getX(), site[1] - p.getZ());
                if (done instanceof HillClimb climb) {
                    Olympus.LOG.info("event=stronghold stage=climb agent={} at={} rises={} outcome={} reason=\"{}\"", p.getScoreboardName(),
                            p.blockPosition().toShortString(), climb.rises(), result, done.detail());
                    if (result == Outcome.SUCCESS) {
                        bestAlong = Math.max(bestAlong, along);
                        detour = 0;
                        stalls = 0;
                        return Outcome.RUNNING;
                    }
                }
                if (along > bestAlong + 4) {
                    bestAlong = along;
                    detour = 0;
                    stalls = 0;
                    stuckThrows = 0;
                    return Outcome.RUNNING;
                }
                Olympus.LOG.info("event=stronghold stage=leg agent={} at={} along={} best={} detour={} outcome={} reason=\"{}\"",
                        p.getScoreboardName(), p.blockPosition().toShortString(), Math.round(along), Math.round(bestAlong), detour,
                        result, done.detail());
                detour = (detour + 1) % 7;
                stalls++;
                // A bank straight ahead that the walker refuses: cut steps up it, along the bearing.
                var heading = site == null ? DescentPlan.cardinal(course.dx(), course.dz())
                        : DescentPlan.cardinal(site[0] - p.getX(), site[1] - p.getZ());
                if (stalls >= 2 && stalls <= 7 && p.onGround() && !p.isInLiquid()) {
                    var next = p.blockPosition().offset(heading[0], 0, heading[1]);
                    var leaves = new CanopyStep(claims);
                    for (int up : new int[]{1, 0, 2}) {
                        if (leaves.uncover(p, next.above(up), null)) {
                            child = leaves;
                            detail = "opening a gap in natural leaves";
                            return Outcome.RUNNING;
                        }
                    }
                    if (!(done instanceof Nudge)) {
                        var surface = new NavigationTerrain(p, true).surfaceTrip();
                        var here = surface.at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
                        var ahead = surface.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
                        if (here.level(p.getY()) && ahead.reachableFrom(here, ahead.y())
                                && ahead.y() >= here.y() && ahead.y() <= here.y() + 1) {
                            child = new Nudge(next.atY((int) Math.floor(ahead.y())));
                            detail = "stepping out of a tight spot toward the site";
                            return Outcome.RUNNING;
                        }
                    }
                }
                if (stalls >= 2 && climbs < 6 && !(done instanceof HillClimb) && p.onGround() && !p.isInLiquid()
                        && HillClimb.bankAhead(p, heading[0], heading[1])) {
                    climbs++;
                    detail = "cutting steps up a bank toward the stronghold";
                    child = new HillClimb(claims, heading[0], heading[1], p.getBlockY());
                    return Outcome.RUNNING;
                }
                if (stalls > 8) {
                    // Every swing up to 90 degrees either side was tried: read a fresh bearing from here, at most twice.
                    if (site != null || ++stuckThrows > 2) return fail(p, "no way through toward the stronghold from "
                            + p.blockPosition().toShortString() + ": " + done.detail());
                    surveySide = -surveySide;
                    stalls = 0;
                    return next(p);
                }
                return Outcome.RUNNING;
            }
            case PICKUP -> {
                if (result == Outcome.FAILED) {
                    if (drop != null) missed.add(drop.getUUID());
                    drop = null;
                    return next(p);
                }
                return Outcome.RUNNING;
            }
            case SITE -> {
                if (result == Outcome.FAILED && ++failures > 8) return fail(p, "cannot reach the point where the eye sank");
                return Outcome.RUNNING;
            }
            case DIG -> {
                var descent = (StrongholdDescent) done;
                for (var tread : descent.trail()) remember(tread);
                treads = descent.treads();
                inside = descent.inside();
                if (result == Outcome.FAILED) return fail(p, "dig down failed: " + done.detail());
                stage(Stage.EXPLORE, "exploring the stronghold for the portal room");
                return Outcome.RUNNING;
            }
            case EXPLORE -> {
                if (result == Outcome.FAILED) return fail(p, done.detail());
                var center = view.frameCenter();
                detail = "found the End portal room at " + (center == null ? p.blockPosition() : center).toShortString()
                        + " · " + view.frames.size() + " frames seen, " + view.frames.values().stream().filter(b -> b).count()
                        + " with eyes · " + thrown + " eyes thrown, " + broken + " broke";
                return done(p, Outcome.SUCCESS);
            }
            default -> {
                return Outcome.RUNNING;
            }
        }
    }

    private Outcome fail(EntityPlayerMPFake p, String why) {
        detail = why;
        return done(p, Outcome.FAILED);
    }

    private Outcome done(EntityPlayerMPFake p, Outcome outcome) {
        TRAILS.put(p.getUUID(), List.copyOf(trail));
        if (!view.floors.isEmpty()) StrongholdView.remember(p, view);
        Olympus.LOG.info("event=stronghold stage=done agent={} outcome={} throws={} broken={} recovered={} travelled={} trail={} ticks={} reason=\"{}\"",
                p.getScoreboardName(), outcome, thrown, broken, recovered, Math.round(travelled), trail.size(), ticks, detail);
        return outcome;
    }

    @Override public String detail() {
        if (site == null || detail.startsWith("found the End portal room")) return detail;
        return "Stronghold near X " + Math.round(site[0]) + ", Z " + Math.round(site[1]) + " · " + detail;
    }

    @Override public int step() {
        return switch (stage) {
            case CHECK, THROW, WATCH, PICKUP -> 0;
            case TRAVEL, SITE -> 1;
            case DIG -> 2;
            case EXPLORE -> 3;
        };
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (stage == Stage.WATCH) return false;
        if (child != null && !child.yieldForRetreat(p)) return false;
        if (child != null && stage != Stage.DIG && stage != Stage.EXPLORE) {
            child.stop(p);
            child = null;
        }
        return true;
    }

    @Override public boolean canResumeAway() { return stage == Stage.TRAVEL || stage == Stage.EXPLORE; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        TRAILS.put(p.getUUID(), List.copyOf(trail));
    }
}
