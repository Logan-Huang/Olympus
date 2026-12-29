package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Short physical escapes, including buried heads and shallow mine floods. */
final class EmergencyExit {
    private Excavate trappedHead;
    private BlockPos gravelExit;
    private int crossing;
    private final MineFlood flood = new MineFlood();
    private final Breath breath = new Breath();
    private BlockPos current;
    private BlockPos previous;
    private int previousTick;
    private int dryTick;
    private Vec3 shore;
    private SwimBearing bearing = new SwimBearing();
    private int extended = -1;
    private Shoreward shoreward;
    private Footpaths.Stand ashore;
    private Alongshore along = new Alongshore();
    /** Ticks of swimming about without a bank to climb, and after how many of them somebody cuts a step into a high one. */
    private int swum;
    private static final int LONG = 200;
    private int landingTicks;
    private int lavaUntil;
    // A visible climbable bank within a dozen blocks, found a few cells per tick while swimming.
    private WaterCrossing.Exits exits;
    private BlockPos surveyFrom;
    private BlockPos bank;
    private int bankTicks, bankGain;
    private double bankBest;
    private final WaterRecovery recovery = new WaterRecovery();

    /** Per swimmer. A gap can be a stroke above the water or another reflex taking control. */
    static final class WaterRecovery {
        private static final int PERIOD = 600;
        private Window current;

        static final class Window {
            final int since;
            final BlockPos from;
            int last, wet, submerged, gaps, range, shores, shoreTicks, searches, exhausted, choices, stalls, fallback, steered;

            Window(int now, BlockPos feet) {
                since = last = now;
                from = feet.immutable();
            }
        }

        void landed() { current = null; }

        // Sample at entry, before a submerged swimmer returns early. Close the preceding
        // interval before counting this tick so each decision stays with its own sample.
        Window sample(int now, BlockPos feet, boolean submerged) {
            Window report = null;
            var w = current;
            if (w != null && (now - w.last > 40 || now < w.last || Math.abs(feet.getY() - w.from.getY()) > 2))
                w = null;
            if (w != null && now - w.since >= PERIOD) {
                if (w.wet >= PERIOD / 4) report = w;
                w = null;
            }
            if (w == null) current = w = new Window(now, feet);
            if (now - w.last > 1) w.gaps++;
            w.last = now;
            w.wet++;
            if (submerged) w.submerged++;
            w.range = Math.max(w.range, Math.max(Math.abs(feet.getX() - w.from.getX()), Math.abs(feet.getZ() - w.from.getZ())));
            return report;
        }
    }

    /** Each tick, so that a swimmer knows where the air was. */
    void breathe(EntityPlayerMPFake player) { breath.observe(player); }
    /** Whether a leak may be seen to before the next breath. */
    boolean spares(EntityPlayerMPFake player) { return breath.spares(player); }

    void remember(EntityPlayerMPFake player, int now) {
        // A swimmer briefly leaves the liquid at the crest of each stroke.
        if (!player.onGround()) return;
        recovery.landed();
        lavaUntil = 0;
        flood.reset(player);
        shore = null;
        bearing = new SwimBearing();
        extended = -1;
        shoreward = null;
        ashore = null;
        along = new Alongshore();
        swum = 0;
        landingTicks = 0;
        exits = null;
        bank = null;
        if (!player.blockPosition().equals(current)) {
            var here = new Cell(player.getBlockX(), player.getBlockZ());
            if (new NavigationTerrain(player).at(here).usable()) {
                previous = current;
                current = player.blockPosition();
                previousTick = now;
            }
        }
        if (player.blockPosition().equals(current)) dryTick = now;
    }

    /** The front of the bounding box can land while the player's center is still over water. */
    boolean landing(EntityPlayerMPFake p) {
        // Over the lip of a bank at the top of a swim stroke: keep pressing on with jump held until the feet land.
        if (bank != null && !p.onGround() && Vec3.atBottomCenterOf(bank).distanceToSqr(p.position()) <= 6.25 && ++landingTicks <= 15) {
            Survival.inputs(p).start(ActionType.JUMP, Action.continuous());
            Navigator.steer(p, Vec3.atBottomCenterOf(bank).subtract(p.position()), true);
            return true;
        }
        if (shore == null || shore.distanceToSqr(p.position()) > 4) return false;
        var cell = BlockPos.containing(shore);
        if (p.blockPosition().equals(cell) || ++landingTicks > 15) return false;
        var surface = new NavigationTerrain(p).at(new Cell(cell.getX(), cell.getZ()));
        if (!surface.usable() || Math.abs(surface.y() - p.getY()) > 1 || Math.abs(surface.y() - shore.y) > 0.01) return false;
        Survival.inputs(p).stopMovement().start(ActionType.JUMP, null);
        Navigator.steer(p, shore.subtract(p.position()), true);
        return true;
    }

    void release(EntityPlayerMPFake player) {
        flood.reset(player);
        breath.release(player);
        if (trappedHead != null) trappedHead.stop(player);
        trappedHead = null;
        if (gravelExit != null) Survival.inputs(player).stopMovement();
        gravelExit = null;
    }

    /** After clearing our eyes we have a few ticks to step out from
     * under falling gravel. The block at our feet can hide the center
     * of the next tread, so sight the far edge of its top face. */
    boolean leaveColumn(EntityPlayerMPFake p, Claims claims) {
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.isPassenger()) return false;
        var here = p.blockPosition();
        if (gravelExit == null) {
            var cap = here.above(2);
            var up = Sight.ray(p, Vec3.atCenterOf(cap), 3, ClipContext.Fluid.ANY);
            if (!Sight.hits(up, cap) || !Excavate.loose(p.level().getBlockState(cap))) return false;
            for (var side : Direction.Plane.HORIZONTAL) {
                var to = here.relative(side);
                if (!ledge(p, claims, to)) continue;
                gravelExit = to;
                crossing = 0;
                break;
            }
        }
        if (gravelExit == null || ++crossing > 9) return false;
        var delta = Vec3.atBottomCenterOf(gravelExit).subtract(p.position());
        if (delta.horizontalDistance() < 0.30 || here.getY() != gravelExit.getY()
                || !here.equals(gravelExit) && !ledge(p, claims, gravelExit)) return false;
        Survival.inputs(p).stopMovement().setSneaking(false);
        Navigator.steer(p, delta, true);
        return true;
    }

    private static boolean ledge(EntityPlayerMPFake p, Claims claims, BlockPos to) {
        var here = p.blockPosition();
        if (here.distManhattan(to) != 1 || claims.building(to) || !Protection.permits(p, to.below())) return false;
        var side = Vec3.atLowerCornerOf(to.subtract(here));
        var edge = Vec3.atBottomCenterOf(to).add(side.scale(0.46));
        var surface = Sight.ray(p, edge.add(0, -0.01, 0), 3, ClipContext.Fluid.ANY);
        if (!Sight.hits(surface, to.below()) || surface.getDirection() != Direction.UP) return false;
        var floor = p.level().getBlockState(to.below());
        if (!Excavate.stairRock(floor) || !floor.getFluidState().isEmpty()
                || !floor.isCollisionShapeFullBlock(p.level(), to.below())) return false;
        for (double y : new double[]{0.3, 1.1, 1.83}) {
            var hit = Sight.ray(p, edge.add(0, y, 0), 3, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.MISS) return false;
        }
        return !Place.occupied(p, to);
    }

    /** @return whether it is digging the head free, so nothing else should swing */
    boolean trapped(EntityPlayerMPFake player, int now, Claims claims) {
        var inputs = Survival.inputs(player).stopMovement();
        if (trappedHead == null) trappedHead = Excavate.freeHead(player, claims);
        if (trappedHead == null && player.isInPowderSnow) trappedHead = Excavate.freeFeet(player, claims);
        if (trappedHead != null) {
            if (trappedHead.tick(player) != Skill.Outcome.RUNNING) release(player);
            return true;
        }
        // Without a clear hit, only step back to a witnessed, adjacent safe tile.
        var refuge = player.blockPosition().equals(current) ? previous : current;
        if (refuge != null && now - previousTick <= 15 && refuge.getY() == player.getBlockY()
                && refuge.distManhattan(player.blockPosition()) == 1
                && !Protection.blocked(player.level(), refuge)) {
            var delta = Vec3.atBottomCenterOf(refuge).subtract(player.position());
            if (delta.horizontalDistance() > 0.2 && delta.horizontalDistance() <= 1.6) {
                Navigator.steer(player, delta, true);
                inputs.setSneaking(true);
                return false;
            }
        }
        // Gravel came down in the next cell while the head leaned into it. The middle of the own cell is free.
        var eyes = BlockPos.containing(player.getEyePosition());
        var middle = Vec3.atBottomCenterOf(player.blockPosition()).subtract(player.position()).horizontal();
        if (middle.length() > 0.08 && player.level().getBlockState(eyes).getCollisionShape(player.level(), eyes).isEmpty())
            Navigator.steer(player, middle.normalize(), true);
        inputs.setSneaking(true);
        return false;
    }

    /** @param mineClaims null for whoever does not cut in a flooded mine */
    void escape(EntityPlayerMPFake player, boolean liquid, Claims claims, Claims mineClaims) {
        boolean wet = player.isInWater() && !player.isInLava();
        if (wet) {
            int now = player.level().getServer().getTickCount();
            var report = recovery.sample(now, player.blockPosition(), player.isUnderWater());
            if (report != null) Olympus.LOG.info("event=water_recovery agent={} ticks={} from={} at={} maxAxis={} "
                            + "wet={} submerged={} gaps={} shoreCandidates={} shoreTicks={} searchTicks={} exhaustedTicks={} choices={} "
                            + "stalls={} fallbackTicks={} steeredTicks={}", player.getScoreboardName(), now - report.since,
                    report.from.toShortString(), player.blockPosition().toShortString(), report.range, report.wet,
                    report.submerged, report.gaps, report.shores, report.shoreTicks, report.searches, report.exhausted, report.choices,
                    report.stalls, report.fallback, report.steered);
        }
        var inputs = Survival.inputs(player).stopMovement();
        // Hold jump in liquid. A single press cannot swim upward on successive ticks.
        if (liquid) {
            landingTicks = 0;
            inputs.start(ActionType.JUMP, Action.continuous());
        }
        if (mineClaims == null || !player.isInWater() || player.isUnderWater() || player.isInLava() || player.isOnFire())
            flood.reset(player);
        else if (flood.escape(player, mineClaims)) return;
        if (player.isInLava()) lavaUntil = player.tickCount + 14;
        if ((liquid && !player.isInWater() || !liquid && lavaUntil > player.tickCount) && fleeLava(player)) return;
        if (player.isUnderWater()) {
            breath.seek(player, claims);
            return;
        }
        var terrain = new NavigationTerrain(player);
        if (shore != null) {
            if (shore.subtract(player.position()).horizontalDistance() < 0.3) {
                if (!liquid) return;
                shore = null;
            } else {
                var target = BlockPos.containing(shore);
                var surface = terrain.at(new Cell(target.getX(), target.getZ()));
                if (!surface.usable() || Math.abs(surface.y() - shore.y) > 0.01
                        || shore.distanceToSqr(player.position()) > 4) shore = null;
            }
        }
        if (shore == null) {
            int water = liquid ? WaterCrossing.waterTop(player) : Integer.MIN_VALUE;
            for (var direction : Direction.Plane.HORIZONTAL) {
                var pos = player.blockPosition().relative(direction);
                var surface = terrain.at(new Cell(pos.getX(), pos.getZ()));
                if (!surface.usable() || surface.y() - player.getY() > (liquid ? 1 : 0.5)
                        || player.getY() - surface.y() > 1 || !WaterCrossing.climbs(surface.y(), water)) continue;
                if (wet) recovery.current.shores++;
                var candidate = new Vec3(pos.getX() + 0.5, surface.y(), pos.getZ() + 0.5);
                if (shore == null || candidate.distanceToSqr(player.position()) < shore.distanceToSqr(player.position())) {
                    shore = candidate;
                }
            }
        }
        if (shore != null) {
            if (wet) recovery.current.shoreTicks++;
            Navigator.steer(player, shore.subtract(player.position()), true);
        } else if (wet && !player.isOnFire() && !toBank(player)) {
            recovery.current.fallback++;
            swim(player, terrain, claims);
        }
    }

    /** A shove can carry the player past a dry bank before the feet touch
     * lava. Use the brief window of air control to steer back to that bank. */
    boolean overLava(EntityPlayerMPFake p, int now) {
        if (p.onGround() && lavaUntil <= p.tickCount) return false;
        if (p.isPassenger() || p.level() != p.level().getServer().overworld()
                || current == null || now - dryTick > 40
                || Vec3.atBottomCenterOf(current).distanceToSqr(p.position()) > 9) return false;
        // Heels can touch down while the body and outward momentum are
        // still over the lava. Keep crouching until back on the bank.
        if (lavaUntil > p.tickCount) return !p.onGround()
                || Vec3.atBottomCenterOf(current).subtract(p.position()).horizontalDistance() > .28;
        var below = p.position().add(0, -1.5, 0);
        var ahead = below.add(p.getDeltaMovement().horizontal().scale(2));
        if (!lava(p, below) && !lava(p, ahead)) return false;
        lavaUntil = p.tickCount + 25;
        return true;
    }

    private static boolean lava(EntityPlayerMPFake p, Vec3 point) {
        var hit = Sight.ray(p, point, 5, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.BLOCK
                && p.level().getBlockState(hit.getBlockPos()).is(Blocks.LAVA);
    }

    /** When submerged, steer by the last dry footholds. Above the surface,
     * reject a foothold if we actually see lava flowing over it. */
    private boolean fleeLava(EntityPlayerMPFake p) {
        BlockPos refuge = null;
        for (var cell : new BlockPos[]{current, previous}) {
            if (cell == null || Protection.blocked(p.level(), cell)) continue;
            // A miner falls in where it has just cut away its own floor. That tile is no refuge any more.
            if (p.level().getBlockState(cell.below()).getCollisionShape(p.level(), cell.below()).isEmpty()
                    && p.level().getBlockState(cell).getCollisionShape(p.level(), cell).isEmpty()) continue;
            var delta = Vec3.atBottomCenterOf(cell).subtract(p.position());
            if (delta.horizontalDistance() > 3 || delta.y > 1.2 || delta.y < -1.5) continue;
            if (cell.equals(p.blockPosition()) && p.isInLava()) continue;
            var ray = Sight.ray(p, Vec3.atBottomCenterOf(cell).add(0, .05, 0), 5, ClipContext.Fluid.ANY);
            if (ray != null && ray.getType() == HitResult.Type.BLOCK
                    && (ray.getBlockPos().equals(cell) || ray.getBlockPos().equals(cell.above()))
                    && p.level().getBlockState(ray.getBlockPos()).is(Blocks.LAVA)) continue;
            refuge = cell;
            break;
        }
        if (refuge == null) return false;
        var inputs = Survival.inputs(p);
        if (p.isInLava()) inputs.start(ActionType.JUMP, Action.continuous());
        var delta = Vec3.atBottomCenterOf(refuge).subtract(p.position());
        // While our heels are still above the original lip, crouching can
        // catch its edge. Release crouch immediately if we need to swim.
        boolean brace = !p.isInLava() && !p.isOnFire() && delta.y <= 0
                && p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(refuge));
        inputs.setSneaking(brace);
        if (delta.horizontalDistance() <= .14 && !p.isInLava()) return true;
        Navigator.steer(p, delta, true);
        inputs.setSprinting(!brace && p.getFoodData().getFoodLevel() > 6);
        if (lavaLogged != p.tickCount / 20) {
            lavaLogged = p.tickCount / 20;
            Olympus.LOG.info("event=lava_escape agent={} from={} refuge={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), refuge.toShortString());
        }
        return true;
    }
    private int lavaLogged = -1;

    /** Head for the nearest seen bank that a swimmer can climb, crabbing against any current. Give up on one that gets no closer. */
    private boolean toBank(EntityPlayerMPFake p) {
        if (bank != null) {
            var delta = Vec3.atBottomCenterOf(bank).subtract(p.position()).horizontal();
            double distance = delta.length();
            if (distance < bankBest - 0.25) {
                bankBest = distance;
                bankGain = bankTicks;
            }
            if (++bankTicks - bankGain > 60) {
                recovery.current.stalls++;
                if (exits != null) exits.refuse(bank);
                bank = null;
            } else {
                var velocity = p.getDeltaMovement().horizontal();
                var heading = delta.normalize();
                var across = velocity.subtract(heading.scale(velocity.dot(heading)));
                var aim = heading.subtract(across.scale(4));
                Navigator.steer(p, aim.lengthSqr() < 1e-6 ? heading : aim, true);
                Survival.inputs(p).setSprinting(distance > 3 && p.getFoodData().getFoodLevel() > 6);
                return true;
            }
        }
        int water = WaterCrossing.waterTop(p);
        if (water == Integer.MIN_VALUE) return false;
        if (exits == null || exits.water() != water || drifted(surveyFrom, p.blockPosition(), exits.exhausted())) {
            surveyFrom = p.blockPosition().immutable();
            exits = new WaterCrossing.Exits(p, water, p.getDeltaMovement(), exits);
        }
        if (exits.exhausted()) recovery.current.exhausted++;
        else recovery.current.searches++;
        bank = exits.search(p);
        // The low ground behind a high bank is in view from the top of a stroke. Nobody gets there from here.
        if (bank != null && WaterCrossing.walled(p, bank)) bank = null;
        if (bank == null) return false;
        recovery.current.choices++;
        bankTicks = bankGain = 0;
        bankBest = Double.POSITIVE_INFINITY;
        Olympus.LOG.info("event=swim_exit agent={} exit={} from={} reflex=true", p.getScoreboardName(), bank.toShortString(),
                p.blockPosition().toShortString());
        return toBank(p);
    }

    /** A swimmer can leave the entire surveyed ring without changing water
     * level. Finish the current scan through small drift, ignoring bobbing. */
    static boolean drifted(BlockPos from, BlockPos here, boolean exhausted) {
        int limit = exhausted ? 4 : WaterCrossing.Exits.RADIUS;
        return from.atY(here.getY()).distSqr(here) >= limit * limit;
    }

    /** Hold a bearing over open water. Change direction sooner at a blocked or unseen edge. */
    private void swim(EntityPlayerMPFake p, NavigationTerrain terrain, Claims claims) {
        swum++;
        int choice = bearing.choice();
        var delta = Vec3.directionFromRotation(0, choice * 45f).horizontal();
        // The crew knows a shore. Without one the bearings have to find it.
        int water = WaterCrossing.waterTop(p);
        if (shoreward == null) shoreward = new Shoreward((x, z, not) -> TrailWalk.shore(p, x, z, water + 1, not));
        var known = water == Integer.MIN_VALUE ? null : shoreward.toward(p.getX(), p.getZ());
        if (known != null && !known.equals(ashore)) {
            if (ashore != null) along.other();
            ashore = known;
        }
        if (known != null) delta = new Vec3(known.x() + 0.5 - p.getX(), 0, known.z() + 0.5 - p.getZ()).normalize();
        else if (choice % 8 == 0 && current != null && current.distSqr(p.blockPosition()) <= 36)
            delta = Vec3.atBottomCenterOf(current).subtract(p.position()).horizontal().normalize();
        if (!ahead(p, terrain, delta)) {
            if (swum >= LONG && WaterCrossing.step(p, claims) != null) HoleWatch.banked(p);
            if (known == null) bearing.blocked();
            // The bank in between is too high. There may be a low place farther on.
            delta = known == null ? null : along.turn(delta, to -> ahead(p, terrain, to));
            if (delta == null) return;
        }
        if (known != null) Survival.inputs(p).setSprinting(p.getFoodData().getFoodLevel() > 6);
        else {
            bearing.clear(p.getX(), p.getZ());
            // A narrow flooded tunnel can carry a swimmer back and forth past its only exit.
            // Favor a visible dry bank along the current bearing before trying the next one.
            if (extended != choice && bearing.leg() >= 88 && bearing.leg() % 8 == 0) {
                for (int reach = 2; reach <= 6; reach++) {
                    var bank = BlockPos.containing(p.position().add(delta.scale(reach)));
                    var floor = terrain.at(new Cell(bank.getX(), bank.getZ()));
                    if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 1) continue;
                    extended = choice;
                    bearing.again();
                    break;
                }
            }
        }
        recovery.current.steered++;
        Navigator.steer(p, delta, true);
    }

    /** Water that a swimmer sees and can swim in, one step in this direction. */
    private static boolean ahead(EntityPlayerMPFake p, NavigationTerrain terrain, Vec3 delta) {
        if (delta.lengthSqr() < 0.9) return false;
        var near = p.position().add(delta.scale(1.1));
        var cell = BlockPos.containing(near);
        var level = p.level();
        if (!NavigationTerrain.loaded(level, p.blockPosition(), cell) || !level.getWorldBorder().isWithinBounds(cell)
                || Protection.blocked(level, cell) || !terrain.clear(near.x, near.y + 1.6, near.z)) return false;
        // Test the usual surface first, then shallow flows. A single high ray
        // misses running water at the edge of a flooded tunnel.
        for (int y = cell.getY(); y >= cell.getY() - 1; y--) for (double height : new double[]{0.84, 0.04}) {
            var hit = level.clip(new net.minecraft.world.level.ClipContext(p.getEyePosition(),
                    new Vec3(near.x, y + height, near.z), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.ANY, p));
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) continue;
            if (hit.isInside() || hit.getBlockPos().getX() != cell.getX() || hit.getBlockPos().getZ() != cell.getZ()
                    || Protection.blocked(level, hit.getBlockPos())
                    || !level.getBlockState(hit.getBlockPos()).is(net.minecraft.world.level.block.Blocks.WATER)
                    || level.getFluidState(hit.getBlockPos()).isFalling()
                    || !level.getBlockState(hit.getBlockPos()).getCollisionShape(level, hit.getBlockPos()).isEmpty()) return false;
            return true;
        }
        return false;
    }
}
