package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** Walk up to a visible active Nether portal. Only vanilla portal contact may change the dimension. */
final class PortalTrip implements Skill {
    private final Claims claims;
    private final ResourceKey<Level> target;
    private final Navigator route = new Navigator();
    private ServerGamePacketListenerImpl connection;
    private UUID traveler;
    private BlockPos portal;
    private BlockPos landingGate;
    private BlockPos preferred;
    private BlockPos front;
    private BlockPos exit;
    private int ticks, rays, entering, crossed;
    private boolean contact;
    private String detail = "looking for a lit portal";

    PortalTrip(Tasks tasks, boolean nether) {
        claims = tasks.claims();
        target = nether ? Level.NETHER : Level.OVERWORLD;
    }

    private boolean escaping;

    /** Only an empty search allows a builder to start a new frame. */
    boolean missing() { return portal == null && rays >= 72; }
    BlockPos landingGate() { return landingGate; }

    /** A shallow angle can put both portal cells between the five-degree search rays. */
    PortalTrip prefer(BlockPos witnessed) {
        preferred = witnessed;
        if (target == Level.OVERWORLD) route.lavaMargin();
        return this;
    }

    /**
     * The blaze job's way home: a hurt or burning agent still walks into its own portal, because waiting
     * beside it under fire is worse. Liquids, menus and riding still stop the trip.
     */
    PortalTrip escape() {
        escaping = true;
        route.hardy();
        return this;
    }

    @Override public String skillName() { return target == Level.NETHER ? "nether" : "overworld"; }
    @Override public int step() { return crossed > 0 ? 2 : portal == null ? 0 : 1; }

    boolean arrived(ServerPlayer p) {
        return contact && p.level().dimension() == target && p.connection == connection
                && p.getUUID().equals(traveler) && p.isAlive() && !p.isRemoved();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        boolean ready = escaping ? MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu && !p.isPassenger()
                && !p.isInLiquid() : Farm.ready(p);
        if (++ticks > 1000 || !ready) return fail("portal trip unsafe or timed out");
        if (arrived(p)) return leave(p);
        if (p.level().dimension() != (target == Level.NETHER ? Level.OVERWORLD : Level.NETHER))
            return fail("wrong departure dimension");
        if (p.isOnPortalCooldown()) {
            detail = "waiting for portal cooldown";
            return Outcome.RUNNING;
        }
        if (portal == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            if (!find(p)) return rays >= 72 ? fail("need a lit portal in view on level ground") : Outcome.RUNNING;
            connection = p.connection;
            traveler = p.getUUID();
            detail = "walking to portal at " + portal.toShortString();
        }
        if (entering > 0) return enter(p);
        if (!active(p, portal) || !Protection.permits(p, front)) return fail("lost sight of the portal");
        var movement = route.tick(p, Vec3.atBottomCenterOf(front), 0.24);
        if (movement == Navigator.Result.WALKING) return Outcome.RUNNING;
        if (movement != Navigator.Result.ARRIVED) return fail("no safe path to the portal");
        route.stop(p);
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.03) return Outcome.RUNNING;
        if (!active(p, portal.above()) || Place.occupied(p, portal)) return fail("portal blocked");
        var toward = Vec3.atBottomCenterOf(front).subtract(Vec3.atBottomCenterOf(portal));
        var rim = Vec3.atBottomCenterOf(portal).add(toward.x * 0.34, -0.01, toward.z * 0.34);
        if (!Sight.hits(Sight.ray(p, rim), portal.below()) || !Protection.permits(p, portal.below())
                || !p.level().getBlockState(portal.below()).is(Blocks.OBSIDIAN)) return fail("cannot see obsidian sill");
        if (portal.getY() > front.getY()) {
            var view = new NavigationTerrain(p);
            if (!view.at(new NavigationRoute.Cell(front.getX(), front.getZ())).jumpClear()
                    || !active(p, portal.above(2))) return fail("need headroom over the portal step");
            Survival.inputs(p).start(ActionType.JUMP, Action.once());
        }
        entering = 1;
        return enter(p);
    }

    private boolean find(EntityPlayerMPFake p) {
        if (rays == 0 && preferred != null && preferred.distSqr(p.blockPosition()) <= 16 * 16
                && Sight.sees(p, preferred) && select(p, preferred)) return true;
        for (int i = 0; i < 6 && rays < 72; i++) {
            float angle = (rays++) * 5;
            Survival.inputs(p).look(angle, 0);
            p.setYHeadRot(angle);
            var hit = Sight.ray(p, p.getEyePosition().add(Vec3.directionFromRotation(0, angle).scale(16)));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            if (select(p, hit.getBlockPos())) return true;
        }
        return false;
    }

    private boolean select(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        if (!state.is(Blocks.NETHER_PORTAL) || !Protection.permits(p, pos)) return false;
        var normal = state.getValue(NetherPortalBlock.AXIS) == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
        if (p.position().subtract(Vec3.atCenterOf(pos)).dot(normal.getUnitVec3()) < 0) normal = normal.getOpposite();
        var foot = pos.atY(p.getBlockY());
        if (!active(p, foot)) foot = foot.above();
        if (!active(p, foot)) return false;
        var approach = foot.relative(normal).atY(p.getBlockY());
        if (!Protection.permits(p, approach) || !claims.acquire(p, foot, this)) return false;
        portal = foot.immutable();
        front = approach.immutable();
        return true;
    }

    private static boolean active(EntityPlayerMPFake p, BlockPos pos) {
        return Protection.permits(p, pos) && Sight.sees(p, pos) && p.level().getBlockState(pos).is(Blocks.NETHER_PORTAL);
    }

    private Outcome enter(EntityPlayerMPFake p) {
        if (++entering > 240 || !Protection.permits(p, portal)) return fail("portal transit timed out or revoked");
        if (p.blockPosition().equals(portal) && p.getInBlockState().is(Blocks.NETHER_PORTAL)) {
            contact = true;
            detail = "waiting inside the portal";
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        if (contact || entering > 32 || !active(p, portal) || !active(p, portal.above()))
            return fail("lost the portal entrance");
        Navigator.steer(p, Vec3.atBottomCenterOf(portal).subtract(p.position()), true);
        return Outcome.RUNNING;
    }

    private Outcome leave(EntityPlayerMPFake p) {
        if (++crossed == 1) {
            route.stop(p);
            claims.release(this);
            detail = "arrived in the " + skillName() + ", checking the exit";
        }
        if (crossed > 100) return fail("arrived but could not leave safely");
        if (exit == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            var state = p.getInBlockState();
            if (!state.is(Blocks.NETHER_PORTAL)) return success(p);
            landingGate = p.blockPosition().immutable();
            var normal = state.getValue(NetherPortalBlock.AXIS) == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
            var view = new NavigationTerrain(p);
            for (var dir : new Direction[]{normal, normal.getOpposite()}) {
                var next = p.blockPosition().relative(dir);
                var floor = view.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
                if (!floor.usable() || floor.y() > p.getY() || p.getY() - floor.y() > 1) continue;
                var landing = next.atY((int) floor.y());
                if (!Protection.permits(p, landing) || !claims.acquire(p, landing, this)) continue;
                exit = landing;
                break;
            }
            if (exit == null) return Outcome.RUNNING;
        }
        var delta = Vec3.atBottomCenterOf(exit).subtract(p.position());
        if (delta.horizontalDistance() < 0.25) {
            Survival.inputs(p).stopMovement();
            if (p.onGround() && p.blockPosition().equals(exit) && !p.getInBlockState().is(Blocks.NETHER_PORTAL))
                return success(p);
            return Outcome.RUNNING;
        }
        var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(exit.getX(), exit.getZ()));
        if (!floor.usable() || floor.y() != exit.getY() || !Protection.permits(p, exit))
            return fail("arrived but lost the landing");
        Navigator.steer(p, delta, true);
        return Outcome.RUNNING;
    }

    private Outcome success(EntityPlayerMPFake p) {
        detail = "walked through to the " + skillName() + " at " + p.blockPosition().toShortString();
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (!arrived(p)) return false;
        stop(p);
        exit = null;
        return true;
    }
    @Override public boolean canResumeAway() { return true; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) { route.stop(p); claims.release(this); }
}
