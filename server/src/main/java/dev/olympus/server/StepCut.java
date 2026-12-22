package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Cut a few steps up out of a place with no way out on foot, such as the bottom of a two-block drop. Only natural
 * ground that is in view is cut, never beside a fluid, and only as much as one body needs to climb.
 */
final class StepCut implements Skill {
    private static final int LIMIT = 1200, REACH = 12, LOOKS = 24;
    private final Claims claims;
    private final Vec3 toward;
    private final int steps;
    private final Navigator navigator = new Navigator().country();
    private final Set<Direction> closed = new HashSet<>();
    private BlockCut cut;
    private Place plug;
    private BlockPos opened;
    private Direction heading;
    private BlockPos from;
    private int ticks, climbed, cuts, walking;
    /** Out in the open with no wall at hand: walk to one first. */
    private boolean roams;
    private final Navigator walker = new Navigator().detour().lavaMargin();
    private final Set<BlockPos> tried = new HashSet<>();
    private BlockPos bank;
    private NavigationTerrain terrain;
    private int look, strolls;
    private String detail = "cutting steps out";

    StepCut(Claims claims, Vec3 toward, int steps) {
        this.claims = claims;
        this.toward = toward;
        this.steps = steps;
    }

    /** Look for a wall within a dozen blocks when none is at hand. */
    StepCut walking() {
        roams = true;
        return this;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid() || ++ticks > LIMIT) return fail("could not cut a way out");
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.FAILED || ++cuts > 40) close();
            else if (LavaWatch.visible(p, opened, 1, p.getBlockY()) != null) {
                // It has not run in yet. Stop the hole and go another way.
                String stone = NightHole.material(p);
                if (stone != null) plug = new Place(claims, stone, opened);
                close();
            }
            return Outcome.RUNNING;
        }
        if (plug != null) {
            detail = "stopping a hole to lava";
            if (plug.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            plug.stop(p);
            plug = null;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var feet = p.blockPosition();
        if (from != null && feet.equals(from.relative(heading).above())) {
            navigator.stop(p);
            from = null;
            walking = 0;
            closed.clear();
            if (++climbed >= steps) return Outcome.SUCCESS;
        }
        if (heading == null || closed.contains(heading)) {
            heading = choose(p, feet);
            if (heading == null) return climbed > 0 ? Outcome.SUCCESS : roams ? stroll(p) : fail("no bank here to cut a step into");
        }
        var next = feet.relative(heading);
        // Room to jump, then room to stand one block up in the next column. The top comes off first.
        for (var pos : new BlockPos[]{feet.above(2), next.above(2), next.above(1)}) {
            if (open(p, pos)) continue;
            if (!cuttable(p, pos)) {
                close();
                return Outcome.RUNNING;
            }
            opened = pos;
            cut = new BlockCut(pos, Vec3.atCenterOf(pos));
            return Outcome.RUNNING;
        }
        from = feet.immutable();
        var result = navigator.leg(p, Vec3.atBottomCenterOf(next.above()), false);
        if (result == Navigator.Result.WALKING && ++walking < 100) return Outcome.RUNNING;
        navigator.stop(p);
        if (result != Navigator.Result.ARRIVED) close();
        return Outcome.RUNNING;
    }

    /** Walk to the nearest seen floor cell with a natural wall beside it, clear of lava. A few looks per tick. */
    private Outcome stroll(EntityPlayerMPFake p) {
        if (bank != null) {
            if (p.blockPosition().equals(bank)) {
                walker.stop(p);
                closed.clear();
                tried.add(bank);
                bank = null;
                return Outcome.RUNNING;
            }
            detail = "walking to a wall to climb";
            var result = walker.tick(p, Vec3.atBottomCenterOf(bank), 0.25);
            if ((result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) && ++walking < 300) return Outcome.RUNNING;
            walker.stop(p);
            tried.add(bank);
            bank = null;
            walking = 0;
        }
        if (terrain == null) {
            if (++strolls > 6) return fail("no wall here to cut steps into");
            terrain = new NavigationTerrain(p, false).lavaMargin();
            tried.add(p.blockPosition().immutable());
            look = 0;
        }
        detail = "looking for a wall to climb";
        var cells = RINGS;
        for (int i = 0; i < LOOKS && look < cells.size(); i++) {
            var step = cells.get(look++);
            var floor = terrain.at(new NavigationRoute.Cell(p.getBlockX() + step[0], p.getBlockZ() + step[1]));
            if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 4) continue;
            var feet = BlockPos.containing(p.getBlockX() + step[0] + 0.5, floor.y() + 0.01, p.getBlockZ() + step[1] + 0.5);
            if (tried.contains(feet)) continue;
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = feet.relative(side);
                if (open(p, next) || !seen(p, next) || !p.level().getFluidState(next).isEmpty() || !cuttable(p, next)) continue;
                bank = feet;
                terrain = null;
                return Outcome.RUNNING;
            }
        }
        if (look < cells.size()) return Outcome.RUNNING;
        return fail("no wall here to cut steps into");
    }

    private static final List<int[]> RINGS = rings();
    private static List<int[]> rings() {
        var cells = new ArrayList<int[]>();
        for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++) if (x * x + z * z <= REACH * REACH) cells.add(new int[]{x, z});
        cells.sort(Comparator.comparingInt(c -> c[0] * c[0] + c[1] * c[1]));
        return List.copyOf(cells);
    }

    private void close() {
        closed.add(heading);
        heading = null;
        from = null;
        walking = 0;
    }

    private static boolean open(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockState(pos).getCollisionShape(p.level(), pos).isEmpty();
    }

    /** The side nearest the goal that has a solid block at foot height to stand on. */
    private Direction choose(EntityPlayerMPFake p, BlockPos feet) {
        var bearing = toward.subtract(p.position()).horizontal();
        List<Direction> sides = new ArrayList<>();
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = feet.relative(side);
            if (closed.contains(side) || open(p, next) || !seen(p, next) || !p.level().getFluidState(next).isEmpty()) continue;
            if (!open(p, next.above()) && !cuttable(p, next.above())) continue;
            sides.add(side);
        }
        return sides.stream().max(Comparator.comparingDouble(side -> bearing.dot(side.getUnitVec3()))).orElse(null);
    }

    private static boolean seen(EntityPlayerMPFake p, BlockPos pos) {
        return Sight.hits(Sight.ray(p, Vec3.atCenterOf(pos)), pos);
    }

    private boolean cuttable(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        if (!BlockCut.cuttable(p, pos, state) || state.is(net.minecraft.world.level.block.Blocks.OBSIDIAN) || !BlockCut.hasTool(p, state)
                || claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos)) return false;
        // Water or lava that can be seen beside it would come in.
        for (var side : Direction.values()) {
            var hit = Sight.ray(p, Vec3.atCenterOf(pos.relative(side)), Sight.RANGE, net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos.relative(side))
                    && !p.level().getFluidState(hit.getBlockPos()).isEmpty()) return false;
        }
        return true;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
        if (plug != null) plug.stop(p);
        plug = null;
        heading = null;
        from = null;
        bank = null;
        terrain = null;
        navigator.stop(p);
        walker.stop(p);
    }
}
