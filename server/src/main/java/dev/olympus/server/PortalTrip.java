package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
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
    private final PortalBook book;
    private final ResourceKey<Level> target;
    private final Navigator route = new Navigator();
    private ServerGamePacketListenerImpl connection;
    private UUID traveler;
    private BlockPos portal;
    private BlockPos landingGate;
    private BlockPos preferred;
    private BlockPos front;
    private BlockPos exit;
    private BlockPos landed;
    private boolean unseen;
    /** The portal cell to get to first, when no way leads out of this one. */
    private BlockPos shift;
    private int ticks, rays, entering, crossed, leaving, openings, leaning, shifts, shifting;
    private boolean turned;
    private Skill opening;
    /** What stands around a Nether portal on the side it leads out to. From inside the portal nothing is to be seen. */
    private Handiwork others;
    private Direction facing;
    private boolean contact, inside;
    private String detail = "looking for a lit portal";

    PortalTrip(Tasks tasks, boolean nether) {
        claims = tasks.claims();
        book = tasks.portals;
        target = nether ? Level.NETHER : Level.OVERWORLD;
    }

    private boolean escaping;
    private int pauses;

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

    /** One step of a longer trip: something coming along at the portal is a delay, not the end of days of work. */
    PortalTrip patient() {
        pauses = 8;
        return this;
    }

    @Override public String skillName() { return target == Level.NETHER ? "nether" : "overworld"; }
    @Override public int step() { return crossed > 0 ? 2 : portal == null ? 0 : 1; }

    /** True when the trip ended only because no lit portal was in view: nothing was tried and nothing was lost. */
    boolean unseen() { return unseen; }

    @Override public boolean crossed(EntityPlayerMPFake p) {
        return contact && p.level().dimension() == target && p.connection == connection
                && p.getUUID().equals(traveler) && p.isAlive() && !p.isRemoved();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        // The shield may still be up from the walk here. Lower it, do not call the last step off.
        if (escaping && p.isUsingItem()) p.stopUsingItem();
        boolean ready = escaping ? MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu && !p.isPassenger()
                && !p.isInLiquid() : Farm.ready(p);
        if (++ticks > 1000 || !ready) return fail("portal trip unsafe or timed out");
        if (crossed(p)) return leave(p);
        if (p.level().dimension() != (target == Level.NETHER ? Level.OVERWORLD : Level.NETHER))
            return fail("wrong departure dimension");
        if (p.isOnPortalCooldown()) {
            detail = "waiting for portal cooldown";
            // It never runs out inside a portal. Step out first.
            if ((exit != null || shift != null || opening != null || !clear(p)) && aside(p) == Outcome.FAILED)
                return Outcome.FAILED;
            return Outcome.RUNNING;
        }
        if (exit != null || leaving > 0) {
            stop(p);
            exit = shift = null;
            leaving = shifts = 0;
        }
        if (portal == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            if (!find(p)) {
                unseen = rays >= 72;
                return unseen ? fail("need a lit portal in view on level ground") : Outcome.RUNNING;
            }
            Portals.saw(book, p, PortalBook.Kind.PORTAL, portal, front);
            connection = p.connection;
            traveler = p.getUUID();
            detail = "walking to portal at " + portal.toShortString();
        }
        if (entering > 0) return enter(p);
        if (!active(p, portal) || !Protection.permits(p, front)) return fail("lost sight of the portal");
        // Soul sand in front of it is a little lower than a full block.
        boolean level = p.getBlockY() == front.getY();
        var movement = route.tick(p, new Vec3(front.getX() + 0.5, level ? p.getY() : front.getY(), front.getZ() + 0.5), 0.24);
        if (movement == Navigator.Result.WALKING) return Outcome.RUNNING;
        if (movement != Navigator.Result.ARRIVED) return fail("no safe path to the portal");
        route.stop(p);
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.03) return Outcome.RUNNING;
        if (!active(p, portal.above()) || Place.occupied(p, portal)) return fail("portal blocked");
        var toward = Vec3.atBottomCenterOf(front).subtract(Vec3.atBottomCenterOf(portal));
        var rim = Vec3.atBottomCenterOf(portal).add(toward.x * 0.34, -0.01, toward.z * 0.34);
        if (!Sight.hits(Sight.ray(p, rim), portal.below()) || !Protection.permits(p, portal.below())
                || !p.level().getBlockState(portal.below()).is(Blocks.OBSIDIAN)) return fail("cannot see obsidian sill");
        if (portal.getY() - p.getY() > p.maxUpStep()) {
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
            contact = inside = true;
            detail = "waiting inside the portal";
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        if (inside || entering > 32 || !active(p, portal) || !active(p, portal.above()))
            return fail("lost the portal entrance");
        Navigator.steer(p, Vec3.atBottomCenterOf(portal).subtract(p.position()), true);
        return Outcome.RUNNING;
    }

    private Outcome leave(EntityPlayerMPFake p) {
        if (++crossed == 1) {
            route.stop(p);
            claims.release(this);
            detail = "arrived in the " + skillName() + ", checking the exit";
            if (p.getInBlockState().is(Blocks.NETHER_PORTAL)) landed = p.blockPosition().immutable();
        }
        var out = aside(p);
        return out == Outcome.SUCCESS ? success(p) : out;
    }

    /** Step out of the portal onto the ground beside it. In a tight spot, open that side the way any player would. */
    private Outcome aside(EntityPlayerMPFake p) {
        if (++leaving > (openings == 0 && others == null ? 100 : 700)) return fail("arrived but could not leave safely");
        if (opening != null) {
            detail = "making room beside the portal";
            var result = opening.tick(p);
            if (result == Outcome.RUNNING) return result;
            opening.stop(p);
            opening = null;
            if (result == Outcome.FAILED) turned = !turned;
            return Outcome.RUNNING;
        }
        if (shift != null) {
            var over = Vec3.atBottomCenterOf(shift).subtract(p.position());
            if (over.horizontalDistance() > 0.15 && ++shifting < 40) {
                Navigator.steer(p, over, true);
                return Outcome.RUNNING;
            }
            Survival.inputs(p).stopMovement();
            shift = null;
            shifting = 0;
            return Outcome.RUNNING;
        }
        if (exit == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            var state = p.getInBlockState();
            if (!state.is(Blocks.NETHER_PORTAL)) {
                if (clear(p) || !Protection.permits(p, p.blockPosition())) return Outcome.SUCCESS;
                // A shoulder still inside. Hanging over the edge there is no ground to go on to, so back in and out elsewhere.
                var own = new NavigationTerrain(p).at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
                if (own.usable() && Math.floor(own.y()) == p.getBlockY()) exit = p.blockPosition().immutable();
                else shift = touching(p);
                return Outcome.RUNNING;
            }
            landingGate = p.blockPosition().immutable();
            var normal = state.getValue(NetherPortalBlock.AXIS) == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
            var view = new NavigationTerrain(p);
            for (var dir : new Direction[]{normal, normal.getOpposite()}) {
                var landing = landing(p, view, p.blockPosition().relative(dir));
                if (landing == null || !claims.acquire(p, landing, this)) continue;
                exit = landing;
                break;
            }
            // Rock or a drop on both sides of this column. The one beside it may lead out.
            if (exit == null && shifts < 4) for (var way : new Direction[]{normal.getClockWise(), normal.getCounterClockWise()}) {
                var beside = p.blockPosition().relative(way);
                if (!p.level().getBlockState(beside).is(Blocks.NETHER_PORTAL) || landing(p, view, beside.relative(normal)) == null
                        && landing(p, view, beside.relative(normal.getOpposite())) == null) continue;
                shifts++;
                shift = beside.immutable();
                return Outcome.RUNNING;
            }
            if (exit == null) {
                if (leaving > 20 && openings < 8) open(p, turned ? normal.getOpposite() : normal);
                return Outcome.RUNNING;
            }
        }
        var delta = Vec3.atBottomCenterOf(exit).subtract(p.position());
        if (delta.horizontalDistance() < 0.1 || delta.horizontalDistance() < 0.25 && clear(p)) {
            Survival.inputs(p).stopMovement();
            if (p.onGround() && p.blockPosition().equals(exit) && !p.getInBlockState().is(Blocks.NETHER_PORTAL))
                return Outcome.SUCCESS;
            return Outcome.RUNNING;
        }
        var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(exit.getX(), exit.getZ()));
        if (!floor.usable() || Math.floor(floor.y()) != exit.getY() || !Protection.permits(p, exit)) {
            // Something moved in or fell away. Choose again, as long as there is time.
            Survival.inputs(p).stopMovement();
            exit = null;
            return Outcome.RUNNING;
        }
        Navigator.steer(p, delta, true);
        return Outcome.RUNNING;
    }

    /** Safe ground to step down to in that column, or null. */
    private static BlockPos landing(EntityPlayerMPFake p, NavigationTerrain view, BlockPos next) {
        var floor = view.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
        if (!floor.usable() || floor.y() > p.getY() || p.getY() - floor.y() > 1) return null;
        var landing = next.atY((int) Math.floor(floor.y()));
        return Protection.permits(p, landing) ? landing : null;
    }

    private static BlockPos touching(EntityPlayerMPFake p) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var pos = p.blockPosition().relative(side);
            if (p.level().getBlockState(pos).is(Blocks.NETHER_PORTAL) && p.getBoundingBox().inflate(0.03, 0, 0.03).intersects(new net.minecraft.world.phys.AABB(pos))) return pos.immutable();
        }
        return null;
    }

    /** Whether no part of the body is in a portal block any more. A shoulder left inside keeps the cooldown running. */
    private static boolean clear(EntityPlayerMPFake p) {
        return p.level().getBlockStates(p.getBoundingBox().inflate(0.02, 0, 0.02)).noneMatch(state -> state.is(Blocks.NETHER_PORTAL));
    }

    /** Cut away the rock on this side, or lay one stone where there is no ground to step on. */
    private void open(EntityPlayerMPFake p, Direction dir) {
        // Nothing can be aimed at through the portal itself. Lean to its edge first, crouched.
        var inputs = Survival.inputs(p);
        var feet = p.blockPosition();
        double lean = p.position().subtract(Vec3.atBottomCenterOf(feet)).dot(dir.getUnitVec3());
        if (lean < 0.17 && ++leaning < 40) {
            inputs.setSneaking(true);
            Navigator.steer(p, dir.getUnitVec3(), true);
            return;
        }
        inputs.stopMovement();
        if (p.getDeltaMovement().horizontalDistance() > 0.02) return;
        if (dir != facing) {
            facing = dir;
            others = new Handiwork(3);
        }
        boolean nether = p.level().dimension() == Level.NETHER;
        if (nether && !others.ready(p)) {
            others.look(p);
            return;
        }
        inputs.setSneaking(false);
        leaning = 0;
        openings++;
        var next = feet.relative(dir);
        for (var pos : new BlockPos[]{next.above(), next}) {
            var state = p.level().getBlockState(pos);
            var face = Vec3.atCenterOf(pos).subtract(dir.getUnitVec3().scale(0.499));
            if (!Sight.hits(Sight.ray(p, face), pos) || state.is(Blocks.OBSIDIAN) || !BlockCut.cuttable(p, pos, state)
                    || !BlockCut.hasTool(p, state) || claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)
                    || (nether ? others.keeps(p, pos, state) : BlastDamage.owned(p.level(), pos))) continue;
            opening = new BlockCut(pos, face);
            return;
        }
        String stone = NetherStep.filler(p);
        var view = new NavigationTerrain(p);
        if (stone != null && view.clear(next.getX() + 0.5, next.getY() + 0.5, next.getZ() + 0.5)
                && view.clear(next.getX() + 0.5, next.getY() + 1.5, next.getZ() + 0.5)
                && p.level().getBlockState(next.below()).isAir() && Protection.permits(p, next.below()))
            opening = new BridgeReach(claims, next.below(), dir, stone);
        else turned = !turned;
    }

    private Outcome success(EntityPlayerMPFake p) {
        // The way back: this portal, seen from the step the traveler just took out of it.
        if (landed != null) Portals.saw(book, p, PortalBook.Kind.PORTAL, landed, p.blockPosition());
        detail = "walked through to the " + skillName() + " at " + p.blockPosition().toShortString();
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (!crossed(p)) {
            if (pauses <= 0) return false;
            // Look for the portal again once the danger is over. The step aside may also end on the other side of it,
            // so the contact stays on record.
            pauses--;
            portal = front = null;
            ticks = rays = entering = 0;
            inside = false;
        }
        stop(p);
        exit = shift = null;
        return true;
    }
    @Override public boolean canResumeAway() { return true; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (opening != null) opening.stop(p);
        opening = null;
        route.stop(p);
        claims.release(this);
    }
}
