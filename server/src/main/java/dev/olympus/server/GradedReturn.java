package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.function.Predicate;

/** A last local meeting place inside the active yard where the patient already stands. */
record GradedReturn(SchematicBuild site, BlockPos from, BlockPos goal) {
    static boolean eligible(int searching, int food, float hp) {
        return food > 6 && hp > 0 && MealPolicy.critical(food, hp) && MealPolicy.endured(searching);
    }

    static GradedReturn find(EntityPlayerMPFake p, Claims claims, Predicate<BlockPos> ready) {
        var here = p.blockPosition();
        if (!p.onGround() || p.getY() != here.getY() || here.getY() < 48 || !claims.inYard(here)
                || p.getInventory().getFreeSlot() < 0 || !steady(p)) return null;
        for (var owner : claims.sites()) {
            if (!(owner instanceof SchematicBuild site) || !site.active() || !site.area().contains(p.position())) continue;
            var goal = site.arrival(here);
            if (site.atSiteFloor(here) || !site.atSiteFloor(goal) || !goal.equals(site.rally().above())
                    || !ready.test(goal)) return null;
            var terrain = new NavigationTerrain(p);
            // landing requires a first-hit dry full block, clearance and no visible occupant.
            // The floor option allows masonry. Every descent still needs three clear cells.
            if (!lane(here, goal, p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE),
                    (step, side, height) -> !claims.inYard(step, site) && Protection.canWalk(p, step)
                            && terrain.landing(step, side, height, true))) return null;
            return new GradedReturn(site, here.immutable(), goal);
        }
        return null;
    }

    private static boolean steady(EntityPlayerMPFake p) {
        return p.hurtTime == 0 && !p.isUsingItem() && !p.isSprinting() && !p.isPassenger()
                && p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty();
    }

    @FunctionalInterface interface Tread {
        boolean seen(BlockPos feet, Direction side, int height);
    }

    static boolean lane(BlockPos from, BlockPos goal, double safeFall, Tread tread) {
        int dx = goal.getX() - from.getX(), dz = goal.getZ() - from.getZ();
        int span = Math.abs(dx) + Math.abs(dz), down = from.getY() - goal.getY();
        if (dx != 0 && dz != 0 || span > 4 || down < 1 || down > 3 || down > span || down > safeFall) return false;
        var side = Direction.getApproximateNearest(dx, 0, dz);
        if (!tread.seen(from, side, 2)) return false;
        var at = from;
        for (int i = 0; i < span; i++) {
            at = at.relative(side);
            if (tread.seen(at, side, 2)) continue;
            if (at.getY() <= goal.getY() || !tread.seen(at.below(), side, 3)) return false;
            at = at.below();
        }
        return at.equals(goal);
    }

    // Walk rechecks footing as it goes. Do not follow a replan outside the witnessed lane.
    boolean valid(EntityPlayerMPFake p, Claims claims, int ticks) {
        return site.active() && claims.sites().contains(site) && goal.equals(site.rally().above())
                && inLane(from, goal, p.blockPosition(), ticks) && Protection.canWalk(p, p.blockPosition())
                && Protection.canWalk(p, goal) && steady(p);
    }

    static boolean inLane(BlockPos from, BlockPos goal, BlockPos feet, int ticks) {
        return ticks < 120 && from.distManhattan(feet) + feet.distManhattan(goal) == from.distManhattan(goal);
    }
}
