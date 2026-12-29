package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Up a straight part of a known stair without coming to rest on every tread. A jump up under a roof three blocks high takes seven ticks and a step to the
 * next one, and standing still, centering and looking anew before each one took five more, on 81 treads for each miner who was called home.
 *
 * <p>Every tread is seen before the jump to it, and so is the step behind it that stops the body there. It ends two treads before a bend, a gap, a low roof,
 * lava, water or somebody in the way. From there each tread is a walk of its own as before. In a tick on the ground it looks at two treads, and at three for
 * lava.
 */
final class StairRun implements Skill {
    /** After so many treads somebody hungry or hurt stops for a meal. */
    private static final int MEAL = 12;
    /** Ticks on one tread. */
    private static final int STALL = 30;
    /** So many flat ones in a row are run and not climbed, see {@code MineTrail.Ascent#corridor}. */
    private static final int FLAT = 6;

    private final List<BlockPos> path;
    private final int dx, dz, most;
    private int taken, since;
    private String detail = "up the stair";

    /** @param path the known way, its last tread is the next one. Each tread comes off it as it is reached */
    StairRun(List<BlockPos> path, BlockPos here, int most) {
        this.path = path;
        this.most = most;
        dx = path.getLast().getX() - here.getX();
        dz = path.getLast().getZ() - here.getZ();
    }

    int taken() { return taken; }

    /** How many treads come off with this step. A jump may land on the second one. A tread farther down is not behind us, for a way out also leads down at times. */
    static int reached(List<BlockPos> path, BlockPos here) {
        for (int n = 1; n <= Math.min(2, path.size()); n++) if (path.get(path.size() - n).equals(here)) return n;
        return 0;
    }

    /** Whether the next two treads lie straight ahead, level or a block higher each, and not both level. */
    static boolean straight(List<BlockPos> path, BlockPos here) {
        if (path.size() < 2) return false;
        var next = path.getLast();
        var after = path.get(path.size() - 2);
        return step(here, next) && step(next, after) && after.getX() - next.getX() == next.getX() - here.getX() && after.getZ() - next.getZ() == next.getZ() - here.getZ()
                && !flat(path, here);
    }

    private static boolean step(BlockPos from, BlockPos to) {
        int rise = to.getY() - from.getY();
        return (rise == 0 || rise == 1) && to.atY(from.getY()).distManhattan(from) == 1;
    }

    private static boolean flat(List<BlockPos> path, BlockPos here) {
        for (int i = 1; i <= FLAT; i++) if (path.size() < i || path.get(path.size() - i).getY() != here.getY()) return false;
        return true;
    }

    /** The next tread can be stood on, the one behind it is there, and no lava can be seen on the next three. */
    static boolean clear(EntityPlayerMPFake p, List<BlockPos> path, BlockPos here) {
        if (!straight(path, here)) return false;
        var next = path.getLast();
        var after = path.get(path.size() - 2);
        var terrain = new NavigationTerrain(p, false, true);
        if (!terrain.at(cell(next)).level(next.getY())) return false;
        if (next.getY() > here.getY() && !terrain.at(cell(here)).jumpClear()) return false;
        if (after.getY() == next.getY() ? !terrain.at(cell(after)).level(after.getY()) : !riser(p, after.below())) return false;
        for (int n = 1; n <= Math.min(3, path.size()); n++) if (LavaWatch.visible(p, path.get(path.size() - n), 0) != null) return false;
        return true;
    }

    private static NavigationRoute.Cell cell(BlockPos at) { return new NavigationRoute.Cell(at.getX(), at.getZ()); }

    /** The tread itself is above the eyes. Its front is in view. */
    private static boolean riser(EntityPlayerMPFake p, BlockPos at) {
        var hit = Sight.ray(p, Vec3.atCenterOf(at), 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.BLOCK && Sight.hits(hit, at) && Protection.permits(p, at)
                && p.level().getBlockState(at).isCollisionShapeFullBlock(p.level(), at);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire() || p.isPassenger()) return end("lost stair footing");
        if (++since > STALL) return end("got no farther on the stair");
        // The notes of the way are shared, and somebody has begun new ones in the middle of the jump.
        if (path.isEmpty()) return end("the way is not known any more");
        if (p.onGround()) {
            var here = p.blockPosition();
            for (int n = reached(path, here); n > 0; n--) {
                path.removeLast();
                taken++;
                since = 0;
            }
            if (taken >= most || path.isEmpty() || taken >= MEAL && !MineTrail.goesOn(p.getFoodData().getFoodLevel(), p.getHealth())) return Outcome.SUCCESS;
            var next = path.getLast();
            // Off the stair, or at a tread that is not the next step up, every step is looked at by itself again.
            if (!step(here, next) || next.getX() - here.getX() != dx || next.getZ() - here.getZ() != dz || !clear(p, path, here)) return Outcome.SUCCESS;
            // Under the roof of the tread behind there is room for a hop of a fifth of a block, which costs three ticks and leads nowhere.
            if (next.getY() > here.getY() && headroom(p)) Survival.inputs(p).start(ActionType.JUMP, Action.once());
        }
        // Straight ahead, and back to the middle of the tread sideways.
        var next = Vec3.atBottomCenterOf(path.getLast());
        Navigator.steer(p, new Vec3(dx != 0 ? dx : next.x - p.getX(), 0, dz != 0 ? dz : next.z - p.getZ()), true);
        return Outcome.RUNNING;
    }

    /** Free over the back of the body, which leaves the last tread behind only at the end of a step. */
    private boolean headroom(EntityPlayerMPFake p) {
        return new NavigationTerrain(p, false, true).clear(p.getX() - dx * 0.299, p.getY() + 2.1, p.getZ() - dz * 0.299);
    }

    private Outcome end(String why) {
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement().start(ActionType.JUMP, null); }
}
