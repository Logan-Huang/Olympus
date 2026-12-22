package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Short physical escapes when ordinary travel is unsafe. Never mine or place blocks. */
final class EmergencyExit {
    private BlockPos current;
    private BlockPos previous;
    private int previousTick;
    private Vec3 shore;
    private int swimming;
    private int extended = -1;
    private int landingTicks;
    // A visible climbable bank within a dozen blocks, found a few cells per tick while swimming.
    private WaterCrossing.Exits exits;
    private BlockPos bank;
    private int bankTicks, bankGain;
    private double bankBest;

    void remember(EntityPlayerMPFake player, int now) {
        // A swimmer briefly leaves the liquid at the crest of each stroke.
        if (!player.onGround()) return;
        shore = null;
        swimming = 0;
        extended = -1;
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

    void trapped(EntityPlayerMPFake player, int now) {
        // With the eyes inside a block there is no reliable ray. Crouch, and only step back
        // if the player just walked off a witnessed, adjacent safe tile.
        var inputs = Survival.inputs(player).stopMovement();
        var refuge = player.blockPosition().equals(current) ? previous : current;
        if (refuge != null && now - previousTick <= 15 && refuge.getY() == player.getBlockY()
                && refuge.distManhattan(player.blockPosition()) == 1
                && !Protection.blocked(player.level(), refuge)) {
            var delta = Vec3.atBottomCenterOf(refuge).subtract(player.position());
            if (delta.horizontalDistance() > 0.2 && delta.horizontalDistance() <= 1.6) {
                Navigator.steer(player, delta, true);
                inputs.setSneaking(true);
                return;
            }
        }
        // Gravel came down in the next cell while the head leaned into it. The middle of the own cell is free.
        var eyes = BlockPos.containing(player.getEyePosition());
        var middle = Vec3.atBottomCenterOf(player.blockPosition()).subtract(player.position()).horizontal();
        if (middle.length() > 0.08 && player.level().getBlockState(eyes).getCollisionShape(player.level(), eyes).isEmpty())
            Navigator.steer(player, middle.normalize(), true);
        inputs.setSneaking(true);
    }

    void escape(EntityPlayerMPFake player, boolean liquid) {
        var inputs = Survival.inputs(player).stopMovement();
        // Hold jump in liquid. A single press cannot swim upward on successive ticks.
        if (liquid) {
            landingTicks = 0;
            inputs.start(ActionType.JUMP, Action.continuous());
        }
        if (liquid && !player.isInWater() && fleeLava(player)) return;
        if (player.isUnderWater()) return;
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
            for (var direction : Direction.Plane.HORIZONTAL) {
                var pos = player.blockPosition().relative(direction);
                var surface = terrain.at(new Cell(pos.getX(), pos.getZ()));
                if (!surface.usable() || surface.y() - player.getY() > (liquid ? 1 : 0.5)
                        || player.getY() - surface.y() > 1) continue;
                var candidate = new Vec3(pos.getX() + 0.5, surface.y(), pos.getZ() + 0.5);
                if (shore == null || candidate.distanceToSqr(player.position()) < shore.distanceToSqr(player.position())) {
                    shore = candidate;
                }
            }
        }
        if (shore != null) Navigator.steer(player, shore.subtract(player.position()), true);
        else if (player.isInWater() && !player.isInLava() && !player.isOnFire() && !toBank(player)) swim(player, terrain);
    }

    /**
     * Eye rays start inside the lava and see nothing, so the shore search finds no exit and the player
     * would only bob in place. Head straight back to the dry tile last stood on, or the one before it if
     * lava has flowed over that, holding jump to climb the lip. The glow of an adjacent lava cell is in
     * plain view, so its fluid is read directly. Lava kills in about 2.5 seconds; never wait for a ray.
     */
    private boolean fleeLava(EntityPlayerMPFake p) {
        BlockPos refuge = null;
        for (var cell : new BlockPos[]{current, previous}) {
            if (cell == null || cell.equals(p.blockPosition()) || Protection.blocked(p.level(), cell)) continue;
            // A miner falls in where it has just cut away its own floor. That tile is no refuge any more.
            if (p.level().getBlockState(cell.below()).getCollisionShape(p.level(), cell.below()).isEmpty()
                    && p.level().getBlockState(cell).getCollisionShape(p.level(), cell).isEmpty()) continue;
            var delta = Vec3.atBottomCenterOf(cell).subtract(p.position());
            if (delta.horizontalDistance() > 3 || delta.y > 1.2 || delta.y < -1.5
                    || p.level().getBlockState(cell).is(net.minecraft.world.level.block.Blocks.LAVA)
                    || p.level().getBlockState(cell.above()).is(net.minecraft.world.level.block.Blocks.LAVA)) continue;
            refuge = cell;
            break;
        }
        if (refuge == null) return false;
        var inputs = Survival.inputs(p);
        inputs.start(ActionType.JUMP, Action.continuous());
        Navigator.steer(p, Vec3.atBottomCenterOf(refuge).subtract(p.position()), true);
        inputs.setSprinting(p.getFoodData().getFoodLevel() > 6);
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
        if (exits == null || exits.water() != water) exits = new WaterCrossing.Exits(p, water, p.getDeltaMovement());
        bank = exits.search(p);
        if (bank == null) return false;
        bankTicks = bankGain = 0;
        bankBest = Double.POSITIVE_INFINITY;
        Olympus.LOG.info("event=swim_exit agent={} exit={} from={} reflex=true", p.getScoreboardName(), bank.toShortString(),
                p.blockPosition().toShortString());
        return toBank(p);
    }

    /** Hold a bearing over open water. Change direction sooner at a blocked or unseen edge. */
    private void swim(EntityPlayerMPFake p, NavigationTerrain terrain) {
        int choice = swimming / 120;
        var delta = Vec3.directionFromRotation(0, choice * 45f).horizontal();
        if (choice % 8 == 0 && current != null && current.distSqr(p.blockPosition()) <= 36)
            delta = Vec3.atBottomCenterOf(current).subtract(p.position()).horizontal().normalize();
        // A narrow flooded tunnel can carry a swimmer back and forth past its only exit.
        // Favor a visible dry bank along the current bearing before trying the next one.
        swimming += 8;
        if (delta.lengthSqr() < 0.9) return;
        var near = p.position().add(delta.scale(1.1));
        var cell = BlockPos.containing(near);
        var level = p.level();
        if (!NavigationTerrain.loaded(level, p.blockPosition(), cell) || !level.getWorldBorder().isWithinBounds(cell)
                || Protection.blocked(level, cell) || !terrain.clear(near.x, near.y + 1.6, near.z)) return;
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
                    || !level.getBlockState(hit.getBlockPos()).getCollisionShape(level, hit.getBlockPos()).isEmpty()) return;
            swimming -= 7;
            if (extended != choice && swimming % 120 >= 88 && swimming % 8 == 0) {
                for (int reach = 2; reach <= 6; reach++) {
                    var bank = BlockPos.containing(p.position().add(delta.scale(reach)));
                    var floor = terrain.at(new Cell(bank.getX(), bank.getZ()));
                    if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 1) continue;
                    extended = choice;
                    swimming = choice * 120 + 1;
                    break;
                }
            }
            Navigator.steer(p, delta, true);
            return;
        }
    }
}
