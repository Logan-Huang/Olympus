package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Up from deep underground without the stairs that led down: cut new ones, sixteen steps at a time, until the height of
 * the place the miner came from or open sky. A blocked flight is given up and the next one starts another way.
 */
final class ClimbOut extends JobSteps {
    private static final int FLIGHTS = 48;
    private final Tasks tasks;
    private final BlockPos home;
    private int flights, troubles, from, turn, sides;
    private boolean grass;

    ClimbOut(Tasks tasks, BlockPos home) {
        this.tasks = tasks;
        this.home = home.immutable();
    }

    /** All the way to the grass. Someone who comes to build needs open ground, not a cave just under it. */
    ClimbOut toGrass() {
        grass = true;
        return this;
    }

    /** Rock overhead and on every side of that. Under a mere overhang one of these looks goes out into the open. */
    static boolean buried(EntityPlayerMPFake p, BlockPos home) {
        if (p.getBlockY() > home.getY() + 24 || sky(p)) return false;
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var hit = Sight.ray(p, p.getEyePosition().add(side.getStepX() * 20, 20, side.getStepZ() * 20), 30);
            if (hit == null || hit.getType() == HitResult.Type.MISS) return false;
            var state = p.level().getBlockState(hit.getBlockPos());
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) return false;
        }
        return true;
    }

    /** Well below the place to go back to, with rock overhead. */
    static boolean needed(EntityPlayerMPFake p, BlockPos home) {
        return p.getBlockY() < home.getY() - 12 && !sky(p);
    }

    private static boolean sky(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, p.getEyePosition().add(0, 120, 0), 120);
        if (hit == null) return false;
        if (hit.getType() == HitResult.Type.MISS) return true;
        // A crown overhead is no cave roof.
        var state = p.level().getBlockState(hit.getBlockPos());
        return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
    }

    @Override String name() { return "climbing out"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!(grass ? buried(p, home) : needed(p, home))) return null;
        if (++flights > FLIGHTS || troubles >= 12) return fail("found no way up from " + p.blockPosition().toShortString());
        from = p.getBlockY();
        // No way up on any side, for instance under a stone that holds back water. Start again a few blocks away.
        if (troubles == 4 * (sides + 1) - 2 && sides < 3) {
            sides++;
            return new SideCut(tasks.claims());
        }
        // Toward home first, then a quarter turn for every flight that led nowhere.
        var way = Vec3.atBottomCenterOf(home).subtract(p.position()).horizontal();
        if (way.lengthSqr() < 1) way = new Vec3(1, 0, 0);
        way = way.normalize().yRot((float) (turn * Math.PI / 2)).scale(64);
        return new StepCut(tasks.claims(), p.position().add(way), 16).walking();
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) { judge(p); }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        judge(p);
        return true;
    }

    private void judge(EntityPlayerMPFake p) {
        if (p.getBlockY() >= from + 3) troubles = 0;
        else {
            troubles++;
            turn++;
        }
    }

    @Override public boolean canResumeAway() { return true; }
}
