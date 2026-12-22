package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Restore missing ground directly outside a recorded door, one witnessed layer per click. */
final class Doorstep {
    private Doorstep() {}

    /** A full pack can leave a sorter idle on the threshold. Take one
     * visible, level step to the side so the next visitor can use the door. */
    static Skill clearPath(EntityPlayerMPFake p, Tasks tasks, Interior room) {
        var view = new NavigationTerrain(p);
        var side = room.inward().getClockWise();
        for (int sign : new int[]{1, -1}) {
            var tile = room.outside().relative(side, sign);
            if (!Protection.canWalk(p, tile) || tasks.claims().inYard(tile) || tasks.claims().building(tile)) continue;
            var floor = view.at(new NavigationRoute.Cell(tile.getX(), tile.getZ()));
            if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 0.07) continue;
            var point = new Vec3(tile.getX() + .5, floor.y(), tile.getZ() + .5);
            return new Skill() {
                private final Navigator step = new Navigator();
                private int ticks;

                @Override public Outcome tick(EntityPlayerMPFake actor) {
                    // A moving neighbor may close this gap. A confirmed visit
                    // stays complete even if we have to stop where we are.
                    if (++ticks > 30 || !Farm.ready(actor) || !actor.onGround()) return Outcome.SUCCESS;
                    return step.tick(actor, point, .16) == Navigator.Result.WALKING ? Outcome.RUNNING : Outcome.SUCCESS;
                }
                @Override public void stop(EntityPlayerMPFake actor) { step.stop(actor); }
                @Override public String detail() { return "stepping clear of the front door"; }
                @Override public boolean yieldForRetreat(EntityPlayerMPFake actor) { return true; }
            };
        }
        return null;
    }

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
