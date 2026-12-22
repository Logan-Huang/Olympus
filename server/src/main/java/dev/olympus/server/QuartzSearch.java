package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;

/** Search from the portal over visible, walkable floor. Never dig a tunnel into unknown Nether terrain. */
final class QuartzSearch implements Skill {
    private static final int[] PITCH = {0, 8, -8, 16, -16, 25, -25, 42, 65};
    private static final int RAYS = 120 * PITCH.length;
    private final Claims claims;
    private final NetherMaterial material;
    private final NetherWalk walk;
    private final HashSet<BlockPos> refused = new HashSet<>();
    private final java.util.Map<Integer, HashSet<Vec3>> missed = new java.util.HashMap<>();
    private BlockPos lastCut;
    private Excavate cut;
    private BlockPos ore;
    private Vec3 goal;
    private ItemEntity drop;
    private int ticks, rays, surveys, wait, started;
    private String detail;

    QuartzSearch(Claims claims, NetherWalk walk, NetherMaterial material) {
        this.material = material;
        detail = "looking for exposed " + material.id;
        this.claims = claims;
        this.walk = walk;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 4800 || p.getInventory().getFreeSlot() < 0) return fail("out of time or pack space for " + material.id);
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.FAILED) refused.add(ore);
            else {
                lastCut = ore;
                wait = 12;
            }
            ore = null;
            rays = 0;
            return Outcome.RUNNING;
        }
        if (wait > 0) { wait--; return Outcome.RUNNING; }
        if (goal != null) {
            boolean gone = drop != null && (!drop.isAlive() || !Salvage.unclaimed(drop)
                    || claims.salvage.protectedDrop(drop) || !claims.salvage.safe(p, drop));
            var result = gone ? NetherWalk.Result.ARRIVED : walk.toward(p, goal, 0.35);
            if (ticks - started < 200 && (result == NetherWalk.Result.WALKING
                    || result == NetherWalk.Result.ARRIVED && !gone && drop != null && ticks - started < 40))
                return Outcome.RUNNING;
            walk.stop(p);
            if (drop != null && !gone) missed.computeIfAbsent(drop.getId(), k -> new HashSet<>()).add(goal);
            drop = null;
            goal = null;
            if (ore != null && result != NetherWalk.Result.ARRIVED) {
                refused.add(ore);
                ore = null;
            }
            rays = ore == null ? 0 : RAYS;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (rays == 0 && pickup(p)) return Outcome.RUNNING;
        if (material.needsPick && Excavate.pick(p, material.block.defaultBlockState()) < 0) return fail("lost the pickaxe");
        // The last cut may reveal another face at the edge of the vein. A sparse fan misses
        // some of these at steep angles. Test its neighbours with the same first-hit ray.
        if (rays == 0 && lastCut != null) for (var direction : Direction.values()) {
            var next = lastCut.relative(direction);
            if (refused.contains(next) || next.equals(p.blockPosition().below()) || !visible(p, next)) continue;
            ore = next;
            rays = RAYS;
            break;
        }
        if (rays < RAYS) sweep(p);
        if (rays < RAYS) return Outcome.RUNNING;
        if (ore == null) {
            if (++surveys > 6 || !explore(p)) return fail("no more exposed " + material.id + " on a safe route");
            return Outcome.RUNNING;
        }
        var point = Vec3.atCenterOf(ore);
        if (visible(p, ore)) {
            if (p.isWithinBlockInteractionRange(ore, 0) && p.getEyePosition().distanceToSqr(point) <= 4.3 * 4.3) {
                cut = Excavate.netherHarvest(claims, ore, p.level().getBlockState(ore), material);
                return Outcome.RUNNING;
            }
            var delta = p.position().subtract(point).multiply(1, 0, 1).normalize();
            var terrain = new NavigationTerrain(p, true).lavaMargin();
            for (double gap : new double[]{1.5, 2.5, 3.0}) {
                var cell = BlockPos.containing(point.add(delta.scale(gap)));
                var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
                if (!floor.usable() || Math.abs(floor.y() - ore.getY()) > 2) continue;
                var spot = new Vec3(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5);
                if (spot.distanceToSqr(p.position()) > 0.5 && spot.distanceToSqr(point) < p.position().distanceToSqr(point)) {
                    approach(spot, "walking to exposed " + material.id);
                    return Outcome.RUNNING;
                }
            }
        }
        refused.add(ore);
        ore = null;
        rays = 0;
        return Outcome.RUNNING;
    }

    private void approach(Vec3 where, String what) {
        goal = where;
        detail = what;
        started = ticks;
    }

    private boolean pickup(EntityPlayerMPFake p) {
        var drops = new java.util.ArrayList<ItemEntity>();
        p.level().getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(ItemEntity.class),
                p.getBoundingBox().inflate(6), item -> item.isAlive() && item.getItem().is(material.drop)
                        && (!missed.containsKey(item.getId()) || missed.get(item.getId()).size() < 3), drops, 12);
        for (var item : drops) {
            if (item.isInvisibleTo(p) || !Salvage.unclaimed(item) || claims.salvage.protectedDrop(item)
                    || !claims.salvage.safe(p, item)) continue;
            var ray = Sight.ray(p, item.position().add(0, 0.12, 0), 12, ClipContext.Fluid.ANY);
            if (ray == null || ray.getType() != HitResult.Type.MISS) continue;
            var stance = NetherWalk.pickupStance(p, item.position(), missed.get(item.getId()));
            if (stance == null) continue;
            drop = item;
            approach(stance, "collecting " + material.id);
            return true;
        }
        return false;
    }

    private boolean visible(EntityPlayerMPFake p, BlockPos at) {
        return Protection.permits(p, at) && Sight.hits(Sight.ray(p, Vec3.atCenterOf(at), Sight.RANGE, ClipContext.Fluid.ANY), at)
                && p.level().getBlockState(at).is(material.block);
    }

    private void sweep(EntityPlayerMPFake p) {
        detail = "looking for exposed " + material.id;
        var eye = p.getEyePosition();
        int end = Math.min(RAYS, rays + 40);
        for (; rays < end; rays++) {
            var direction = Vec3.directionFromRotation(PITCH[rays / 120], (rays % 120) * 3);
            var hit = Sight.ray(p, eye.add(direction.scale(Sight.RANGE)), Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var at = hit.getBlockPos();
            if (refused.contains(at) || !Protection.permits(p, at) || Math.abs(at.getY() - p.getY()) > 4
                    || !p.level().getBlockState(at).is(material.block)
                    || at.equals(p.blockPosition().below())) continue;
            if (ore == null || at.distToCenterSqr(eye) < ore.distToCenterSqr(eye)) ore = at.immutable();
            if (ore.distToCenterSqr(eye) < 16) { rays = RAYS; return; }
        }
    }

    private boolean explore(EntityPlayerMPFake p) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        for (int i = 0; i < 12; i++) {
            int yaw = 30 * (i + surveys * 5);
            var point = p.position().add(Vec3.directionFromRotation(0, yaw).scale(7));
            var cell = BlockPos.containing(point);
            var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 2 || !Protection.permits(p, cell)
                    || walk.trail().stream().anyMatch(at -> at.distSqr(cell) < 16)) continue;
            approach(new Vec3(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5), "surveying the Nether for " + material.id);
            return true;
        }
        return false;
    }

    private Outcome fail(String why) { detail = why; return Outcome.FAILED; }
    @Override public String detail() { return cut == null ? detail : cut.detail(); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
        walk.stop(p);
    }
}
