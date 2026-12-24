package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Take one level layer of topsoil outside town. Never in the settlement, a yard, a project, a remembered
 * crater or the ground around home that the crater job looks after. No step it leaves is higher than one block. */
final class BorrowSoil implements Skill {
    private enum Stage { OUT, DIG }
    private static final int SEARCH = 96, LOAD = 128, WAYS = 16;

    private final Claims claims;
    private final ServerLevel level;
    private final BlockPos crater;
    private final BlockPos home;
    private final int need, trip;
    private final Set<BlockPos> dug = new HashSet<>();
    private final Set<BlockPos> rejected = new HashSet<>();
    private final Set<UUID> chased = new HashSet<>();
    private Stage stage = Stage.OUT;
    private Skill child;
    private BlockPos site;
    private int start = -1, ticks, digs, wait, pitY = Integer.MIN_VALUE, idle;
    private String detail = "looking for open ground to dig dirt";

    /** @param trip 1 for the nearest open ground, 2 for the next best, when the first turned out to be water or rock */
    BorrowSoil(Claims claims, ServerLevel level, BlockPos crater, BlockPos home, int need, int trip) {
        this.claims = claims;
        this.level = level;
        this.crater = crater.immutable();
        this.home = home.immutable();
        this.need = Math.clamp(need, 1, LOAD);
        this.trip = trip;
    }

    @Override public String skillName() { return "borrow soil"; }

    private int dirt(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.DIRT); }

    /** Coordinates only: the zone and claims know where home is, never what lies underground. */
    private boolean allowed(BlockPos pos) {
        return !Craters.inZone(level, pos) && !claims.nearSettlement(pos) && !claims.building(pos)
                && !claims.inYard(pos) && !Craters.recorded(level, pos);
    }

    /** Out of town by the shortest way, in any direction. On a tie away from home past the crater. */
    private BlockPos destination(EntityPlayerMPFake p) {
        double out = Math.atan2(crater.getZ() - home.getZ(), crater.getX() - home.getX());
        var found = new ArrayList<BlockPos>();
        for (int way = 0; way < WAYS; way++) {
            double angle = out + 2 * Math.PI * way / WAYS, dx = Math.cos(angle), dz = Math.sin(angle);
            for (int d = 8; d <= SEARCH; d += 4) {
                var probe = BlockPos.containing(crater.getX() + .5 + dx * d, p.getY(), crater.getZ() + .5 + dz * d);
                if (!allowed(probe)) continue;
                var beyond = BlockPos.containing(probe.getX() + .5 + dx * 6, p.getY(), probe.getZ() + .5 + dz * 6);
                found.add(allowed(beyond) ? beyond : probe);
                break;
            }
        }
        if (found.isEmpty()) return null;
        found.sort(Comparator.comparingDouble(at -> at.distSqr(p.blockPosition())));
        var nearest = found.getFirst();
        // The next trip goes to another side, not to the spot next to the one that did not do.
        for (int n = 1; n < trip; n++) {
            var last = nearest;
            found.removeIf(at -> at.distSqr(last) < 24 * 24);
            if (found.isEmpty()) return last;
            nearest = found.getFirst();
        }
        return nearest;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) {
            start = dirt(p);
            worker = p.getScoreboardName();
        }
        if (p.level() != level || ++ticks > 2400 + 160 * need) return fail("no time left to dig dirt");
        if (!Farm.ready(p) || p.getHealth() <= 8 || p.isInLiquid()) return fail("unsafe to dig");
        if (dirt(p) - start >= need || digs >= need + 8) return dirt(p) > start ? done(p) : fail("dug no dirt");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            var finished = child;
            child = null;
            finished.stop(p);
            if (finished instanceof CaveLid) {
                if (result == Outcome.SUCCESS) {
                    dug.add(last);
                    digs++;
                    wait = 12;
                } else if (last != null) rejected.add(last);
            } else if (stage == Stage.OUT) {
                stage = Stage.DIG;
                if (!allowed(p.blockPosition())) return fail("could not reach open ground outside town");
            }
            return Outcome.RUNNING;
        }
        if (stage == Stage.OUT) {
            site = destination(p);
            if (site == null) return fail("no open ground outside town");
            if (allowed(p.blockPosition()) && p.blockPosition().distSqr(site) < 36) {
                stage = Stage.DIG;
                return Outcome.RUNNING;
            }
            detail = "walking out of town to dig dirt";
            child = new Walk(site, 4);
            return Outcome.RUNNING;
        }
        if (wait > 0) {
            wait--;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var drop = drop(p);
        if (drop != null) {
            chased.add(drop.getUUID());
            child = new Walk(drop.blockPosition(), 0.6);
            return Outcome.RUNNING;
        }
        snow = null;
        var next = next(p);
        if (next == null && snow != null) {
            detail = "clearing snow to dig dirt";
            swept.add(snow);
            child = new SchematicBreak(claims, snow).snowOnly();
            return Outcome.RUNNING;
        }
        if (next == null) {
            if (++idle > 3) return dirt(p) > start ? done(p) : fail("no diggable soil in sight");
            // Step along the trench line to see fresh ground.
            var ahead = p.blockPosition().relative(p.getDirection(), 3);
            if (allowed(ahead)) child = new Walk(ahead, 1);
            return Outcome.RUNNING;
        }
        idle = 0;
        if (pitY == Integer.MIN_VALUE) pitY = next.getY();
        last = next;
        detail = "digging dirt outside town";
        child = new CaveLid(claims, new Excavate(claims, next, level.getBlockState(next), Vec3.atBottomCenterOf(next).add(0, 0.99, 0)), next);
        return Outcome.RUNNING;
    }

    private BlockPos last;
    /** Snow over the next block of soil, and snow somebody has tried to clear. */
    private BlockPos snow;
    private final Set<BlockPos> swept = new HashSet<>();
    private String worker = "-";

    /** One of our own dirt drops, still loose next to the trench. */
    private ItemEntity drop(EntityPlayerMPFake p) {
        for (var item : level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(3, 2, 3), ItemEntity::isAlive)) {
            if (chased.contains(item.getUUID()) || !item.getItem().is(Items.DIRT) || !Salvage.unclaimed(item)
                    || !Recovery.visible(p, item) || !MenuActions.hasRoom(p, item.getItem().copyWithCount(1))) continue;
            boolean ours = false;
            for (var cell : dug) if (cell.distToCenterSqr(item.position()) <= 4) {
                ours = true;
                break;
            }
            if (ours) return item;
        }
        return null;
    }

    /** The visible top of exposed topsoil, one layer deep, next to the trench when possible. */
    private BlockPos next(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        int y = pitY == Integer.MIN_VALUE ? feet.getY() - 1 : pitY;
        BlockPos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        int rays = 0;
        var eye = p.getEyePosition();
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            var pos = new BlockPos(feet.getX() + dx, y, feet.getZ() + dz);
            if (dug.contains(pos) || rejected.contains(pos) || pos.equals(feet.below()) || pos.equals(feet)) continue;
            if (!allowed(pos) || !Protection.permits(p, pos) || !Protection.permits(p, pos.above())) continue;
            var state = level.getBlockState(pos);
            if (!state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.DIRT)) continue;
            var above = level.getBlockState(pos.above());
            if (!above.canBeReplaced() || !above.getFluidState().isEmpty()) continue;
            boolean wet = false;
            for (var side : Direction.values()) if (side != Direction.DOWN && !level.getFluidState(pos.relative(side)).isEmpty()) wet = true;
            if (wet || step(pos)) continue;
            if (!level.getEntitiesOfClass(net.minecraft.world.entity.player.Player.class, new AABB(pos.above())).isEmpty()) continue;
            var top = Vec3.atBottomCenterOf(pos).add(0, 0.99, 0);
            if (top.distanceTo(eye) > 4.2) continue;
            boolean adjacent = false;
            for (var cell : dug) if (cell.distManhattan(pos) == 1) adjacent = true;
            double score = top.distanceToSqr(eye) + (adjacent || dug.isEmpty() ? 0 : 100);
            if (score >= bestScore) continue;
            if (++rays > 12) break;
            var hit = Sight.ray(p, top);
            if (above.is(Blocks.SNOW) && Sight.hits(hit, pos.above()) && snow == null && !swept.contains(pos.above())) snow = pos.above();
            if (!Sight.hits(hit, pos) || hit.getDirection() != Direction.UP) continue;
            best = pos;
            bestScore = score;
        }
        return best;
    }

    /** Ground beside it that is higher: taking this block would leave a step of two. */
    private boolean step(BlockPos pos) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var beside = pos.relative(side).above();
            if (level.getBlockState(beside).isCollisionShapeFullBlock(level, beside)) return true;
        }
        return false;
    }

    private Outcome done(EntityPlayerMPFake p) {
        detail = "dug " + (dirt(p) - start) + " dirt outside town";
        Olympus.LOG.info("event=crater_borrow agent={} dirt={} dug={} site={}", p.getScoreboardName(),
                dirt(p) - start, digs, p.blockPosition().toShortString());
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        Olympus.LOG.info("event=crater_borrow_failed agent={} reason={} dug={}", worker, reason, digs);
        return Outcome.FAILED;
    }

    @Override public String detail() { return child == null ? detail : detail + ", " + child.detail(); }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null && !child.yieldForRetreat(p)) return false;
        if (child != null) child.stop(p);
        child = null;
        stage = Stage.OUT;
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        claims.release(this);
    }
}
