package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * In a passage one block wide, too weak to fight what comes along it: close the passage with two of the stones just mined.
 * Only with natural walls on both sides and a roof overhead, and never in or beside a building. A miner digs them out again.
 */
final class Barricade {
    private static final int PATIENCE = 30, AGAIN = 100;
    private static final double REACH = 2.2;
    private FacePlace stone;
    private int ticks, next;

    /** @return true while stones are going up. False when there is nothing to close, or nothing more to do. */
    boolean tick(EntityPlayerMPFake p, Vec3 source, Claims claims, int now, Runnable lower) {
        if (now < next || source == null) return false;
        var side = CoverGeometry.wall(source.x - p.getX(), source.z - p.getZ());
        if (side == null || side.x() != 0 && side.z() != 0 || Math.hypot(source.x - p.getX(), source.z - p.getZ()) < REACH
                || !p.onGround() || p.isInWater() || p.isInLava() || p.containerMenu != p.inventoryMenu) return drop();
        var feet = p.blockPosition();
        if (claims.building(feet) || claims.inYard(feet) || !passage(p, feet, side.x(), side.z())) return drop();
        if (stone == null) {
            stone = next(p, feet, side.x(), side.z());
            if (stone == null) return drop();
        }
        if (++ticks > PATIENCE) {
            next = now + AGAIN;
            return drop();
        }
        lower.run(); // the shield
        Survival.inputs(p).stopMovement();
        var result = stone.tick(p);
        if (result == Skill.Outcome.RUNNING) return true;
        if (result == Skill.Outcome.SUCCESS)
            Olympus.LOG.info("event=barricade agent={} at={} {} health={}", p.getScoreboardName(), feet.toShortString(), stone.detail(), p.getHealth());
        else next = now + AGAIN;
        stone = null;
        return result == Skill.Outcome.SUCCESS;
    }

    private boolean drop() {
        stone = null;
        ticks = 0;
        return false;
    }

    /** The nearest cell across the passage that the body is clear of. Head height first: that is where the arrows come. */
    private static FacePlace next(EntityPlayerMPFake p, BlockPos feet, int dx, int dz) {
        for (int step = 1; step <= 2; step++) {
            var low = feet.offset(dx * step, 0, dz * step);
            if (step == 2 && !passage(p, low, dx, dz)) return null;
            if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(low))) continue;
            for (var pos : new BlockPos[]{low.above(), low}) {
                if (solid(p, pos)) continue;
                var place = FacePlace.against(p, pos);
                if (place != null) return place;
            }
            return null; // closed already, or not to be closed from here
        }
        return null;
    }

    /** Walled on both sides at foot and head height, with a roof. */
    private static boolean passage(EntityPlayerMPFake p, BlockPos feet, int dx, int dz) {
        for (int y = 0; y <= 1; y++) for (int sign : new int[]{1, -1})
            if (!solid(p, feet.offset(dz * sign, y, dx * sign))) return false;
        return solid(p, feet.above(2));
    }

    private static boolean solid(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockState(pos).isCollisionShapeFullBlock(p.level(), pos);
    }
}
