package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Down in a mine, water has come in through a wall that was just cut. Put a stone where it comes from. Only running water
 * under natural rock, only while there is air left, and never beside a building. Never against the agent's own bucket of
 * water either: a stone there would wall a miner off from the obsidian it has just made.
 */
final class Dam {
    private static final int DEEPEST_LAKE = 56, STONES = 8, TICKS = 300, OWN = 900;
    private FacePlace stone;
    private int laid, ticks, water, own;

    boolean wanted(EntityPlayerMPFake p, Claims claims) {
        if (p.getBlockY() < DEEPEST_LAKE) {
            int carried = p.getInventory().countItem(net.minecraft.world.item.Items.WATER_BUCKET);
            if (carried < water) own = OWN;
            else if (carried > water) own = Math.min(own, 200); // scooped up again, and running dry
            else if (own > 0) own--;
            water = carried;
            if (own > 0) return false;
        }
        if (!p.isInWater()) {
            if (stone != null) stone.stop(p);
            stone = null;
            laid = ticks = 0;
            return false;
        }
        return laid < STONES && ticks < TICKS && p.getBlockY() < DEEPEST_LAKE && p.getAirSupply() > 80 && !p.isInLava()
                && p.containerMenu == p.inventoryMenu && FacePlace.slot(p, FacePlace.FILLER) >= 0
                && !p.level().getFluidState(p.blockPosition()).isSource() && roofed(p) && !claims.building(p.blockPosition());
    }

    /** @return false when no stone would help from here */
    boolean tick(EntityPlayerMPFake p, Claims claims) {
        ticks++;
        Survival.inputs(p).stopMovement();
        // Somebody who floats with the head under water needs air first.
        if (!p.onGround()) return !p.isUnderWater();
        if (stone != null) {
            boolean only = Dams.water(p, stone.target());
            var result = stone.tick(p);
            if (result == Skill.Outcome.RUNNING) return true;
            if (result == Skill.Outcome.SUCCESS) {
                laid++;
                if (p.level() == p.level().getServer().overworld()) claims.dams.laid(stone.target(), only, p.level().getServer().getTickCount());
                Olympus.LOG.info("event=dam agent={} at={} {}", p.getScoreboardName(), p.blockPosition().toShortString(), stone.detail());
            }
            stone = null;
            return true;
        }
        stone = leak(p, claims);
        return stone != null;
    }

    /** The cell the water comes from: the highest within reach, and of those the fullest. */
    private static FacePlace leak(EntityPlayerMPFake p, Claims claims) {
        var level = p.level();
        FacePlace best = null;
        int most = 0;
        for (int y = 2; y >= 0; y--) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            var pos = p.blockPosition().offset(dx, y, dz);
            var fluid = level.getFluidState(pos);
            if (fluid.isEmpty() || dx == 0 && dz == 0 && y < 2 || claims.building(pos) || claims.inYard(pos)) continue;
            int amount = y * 10 + fluid.getAmount();
            if (amount <= most) continue;
            var filler = FacePlace.into(p, pos);
            if (filler == null) continue;
            best = filler;
            most = amount;
        }
        return best;
    }

    private static boolean roofed(EntityPlayerMPFake p) {
        for (var side : new Direction[]{null, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            var from = side == null ? Vec3.ZERO : side.getUnitVec3().scale(0.2);
            var hit = Sight.ray(p, p.getEyePosition().add(from).add(0, 14, 0), 14);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) return false;
            if (!CaveAscent.passageWall(p.level().getBlockState(hit.getBlockPos()))) return false;
        }
        return true;
    }
}
