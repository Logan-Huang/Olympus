package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** A short approach to a lone bow user across an open cut. Only begin
 * one span just after blocking a shot down the length of the approach. */
final class ArcherCrossing {
    private final BlockPos landing;
    private final BlockPos step;
    private final Direction along;
    private final Navigator walk = new Navigator(true);
    private BridgeReach bridge;
    private boolean descending;
    private float health;
    private int ticks;

    private ArcherCrossing(Claims claims, Direction along, BlockPos step, BlockPos landing, String rock) {
        this.along = along;
        this.step = step;
        this.landing = landing;
        bridge = new BridgeReach(claims, step.below(), along, rock);
    }

    static ArcherCrossing find(EntityPlayerMPFake p, Mob target, Claims claims) {
        var rock = LedgeExit.material(p);
        var here = p.blockPosition();
        if (rock == null || !p.onGround() || p.isInLiquid()
                || p.level() != p.level().getServer().overworld()
                || p.getDeltaMovement().horizontalDistance() > .04 || !p.hasLineOfSight(target)
                || !open(p, claims, here) || !open(p, claims, here.below())
                || !Sight.sees(p, here.below()) || !CaveAscent.passageWall(p.level().getBlockState(here.below()))) return null;
        var delta = target.position().subtract(Vec3.atBottomCenterOf(here));
        if (delta.y > -1 || delta.y < -3 || delta.horizontalDistance() < 4 || delta.horizontalDistance() > 8) return null;
        var along = Direction.getApproximateNearest(delta.x, 0, delta.z);
        if (Math.abs(delta.dot(along.getClockWise().getUnitVec3())) > .4) return null;
        var view = new NavigationTerrain(p, true);
        if (!view.at(new Cell(here.getX(), here.getZ())).level(p.getY())) return null;
        BlockPos bank = null;
        for (int i = 1; i <= 3; i++) {
            var cell = here.relative(along, i);
            var floor = view.at(new Cell(cell.getX(), cell.getZ()));
            if (floor == NavigationRoute.Surface.DANGER || !open(p, claims, cell) || !open(p, claims, cell.below()))
                return null;
            if (floor.usable()) {
                if (i == 1 || !floor.dropClear() || floor.y() != Math.rint(floor.y())) return null;
                bank = cell.atY((int) floor.y());
                break;
            }
            double x = cell.getX() + .5, z = cell.getZ() + .5;
            if (!view.clear(x, p.getY() - .1, z) || !view.clear(x, p.getY() + .1, z)
                    || !view.clear(x, p.getY() + 1.9, z) || !p.level().getBlockState(cell.below()).isAir()
                    || LavaWatch.visible(p, cell.below(), 1) != null
                    || LavaWatch.visible(p, cell.below(3), 1) != null) return null;
        }
        if (bank == null || !open(p, claims, bank) || !open(p, claims, bank.below())
                || !CaveAscent.passageWall(p.level().getBlockState(bank.below()))
                || LavaWatch.visible(p, bank, 1) != null) return null;
        return new ArcherCrossing(claims, along, here.relative(along), bank, rock);
    }

    private static boolean open(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        return Protection.permits(p, pos) && !claims.inYard(pos) && !claims.building(pos);
    }

    boolean tick(EntityPlayerMPFake p, Mob target) {
        // A fully blocked arrow also sets hurtTime. Cancel on real damage.
        if (++ticks > 45 || p.getHealth() < health || !p.hasLineOfSight(target)) return false;
        health = p.getHealth();
        var delta = target.position().subtract(Vec3.atBottomCenterOf(step));
        if (delta.dot(along.getUnitVec3()) < 2 || Math.abs(delta.dot(along.getClockWise().getUnitVec3())) > .6)
            return false;
        if (bridge != null) {
            var result = bridge.tick(p);
            if (result == Skill.Outcome.RUNNING) return true;
            if (result == Skill.Outcome.FAILED) {
                Olympus.LOG.info("event=archer_span_abort agent={} at={} reason={}", p.getScoreboardName(), step, bridge.detail());
                return false;
            }
            bridge.stop(p);
            bridge = null;
            Olympus.LOG.info("event=archer_span agent={} at={} bank={}", p.getScoreboardName(), step, landing);
        }
        if (!descending) {
            var result = walk.recover(p, Vec3.atBottomCenterOf(step), .15);
            if (result != Navigator.Result.ARRIVED) return result == Navigator.Result.WALKING;
            if (!step.relative(along).atY(landing.getY()).equals(landing)) return false;
            descending = true;
        }
        return walk.tick(p, Vec3.atBottomCenterOf(landing), .3) == Navigator.Result.WALKING;
    }

    void stop(EntityPlayerMPFake p) {
        if (bridge != null) bridge.stop(p);
        walk.stop(p);
    }
}
