package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Restore missing ground directly outside a recorded door, one witnessed layer per click. */
final class Doorstep {
    private Doorstep() {}

    static Skill support(EntityPlayerMPFake p, Tasks tasks, Interior room) {
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.isShiftKeyDown() || !MenuActions.canUseMenu(p)
                || Farm.slot(p, Items.DIRT) < 0 || !Protection.permits(p, room.door())
                || tasks.claims().inYard(room.door())) return null;
        var face = Vec3.atCenterOf(room.door()).add(room.inward().getUnitVec3().scale(0.46));
        if (!Sight.hits(Sight.ray(p, face), room.door())) return null;
        var door = p.level().getBlockState(room.door());
        if (!door.is(net.minecraft.tags.BlockTags.WOODEN_DOORS)
                || !net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(door.getBlock()).getPath()
                        .equals(room.entrance())) return null;
        for (int distance = 1; distance <= 3; distance++) {
            var top = room.door().relative(room.inward().getOpposite(), distance);
            // The lip of a pit hides the centre of the bottom block. Try
            // the same off-centre top-face hits that the real click supports.
            for (int depth = 1; depth <= 3; depth++) {
                var pos = top.below(depth);
                var base = pos.below();
                if (tasks.claims().building(pos) || tasks.claims().inYard(pos) || !Protection.permits(p, pos)
                        || !Protection.permits(p, base) || Place.occupied(p, pos)) continue;
                var hit = Place.support(p, pos, true);
                if (hit == null || !hit.getBlockPos().equals(base) || hit.getDirection() != net.minecraft.core.Direction.UP
                        || !CaveAscent.passageWall(p.level().getBlockState(base)) || !p.level().getBlockState(pos).isAir())
                    continue;
                var fill = tasks.place("dirt", pos);
                if (p.blockPosition().equals(pos)) {
                    if (p.position().distanceToSqr(Vec3.atBottomCenterOf(pos)) > 0.15 * 0.15)
                        return Walk.climbToSafety(pos, 0.11);
                    return fill.escapeStep();
                }
                if (!p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos))) return fill;
            }
        }
        return null;
    }
}
