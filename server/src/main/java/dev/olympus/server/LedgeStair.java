package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Down from a ledge or a table of rock with a sheer drop on every side. Two columns beside each other at the edge are cut
 * in turn, each a block lower than the other, so every step goes one block down onto a floor that is already in view. Only
 * natural ground is cut, never beside a fluid that can be seen, and it ends as soon as the ground outside is in reach.
 */
final class LedgeStair implements Skill {
    private static final int LIMIT = 6000, DEEPEST = 48, REACH = 8, CELLS = 120;
    private final Claims claims;
    private final BlockPos lip;
    private final Direction out;
    private final Navigator walker = new Navigator().detour().lavaMargin();
    private final Navigator navigator = new Navigator().country();
    private final Set<Direction> closed = EnumSet.noneOf(Direction.class);
    private Direction back, side;
    private BlockCut cut;
    private BlockPos from;
    private Vec3 step;
    private int ticks, walking, down;
    private String detail = "cutting a stair down off a ledge";

    private LedgeStair(Claims claims, BlockPos lip, Direction out) {
        this.claims = claims;
        this.lip = lip;
        this.out = out;
    }

    /** The nearest edge of this floor over a drop of three blocks or more, or null where there is none in view. */
    static LedgeStair find(EntityPlayerMPFake p, Claims claims, Vec3 toward) {
        if (!p.onGround() || p.isInLiquid()) return null;
        var terrain = view(p);
        var start = new Cell(p.getBlockX(), p.getBlockZ());
        Map<Cell, Surface> floors = new HashMap<>();
        floors.put(start, terrain.at(start));
        if (!floors.get(start).usable()) return null;
        var sides = new ArrayList<Direction>();
        Direction.Plane.HORIZONTAL.forEach(sides::add);
        var bearing = toward.subtract(p.position()).horizontal();
        sides.sort(java.util.Comparator.comparingDouble(dir -> -bearing.dot(dir.getUnitVec3())));
        var queue = new ArrayDeque<Cell>();
        queue.add(start);
        while (!queue.isEmpty() && floors.size() < CELLS) {
            var cell = queue.remove();
            var floor = floors.get(cell);
            var feet = new BlockPos(cell.x(), (int) Math.floor(floor.y() + 1e-4), cell.z());
            for (var dir : sides) {
                var next = new Cell(cell.x() + dir.getStepX(), cell.z() + dir.getStepZ());
                if (floors.containsKey(next) || Math.max(Math.abs(next.x() - start.x()), Math.abs(next.z() - start.z())) > REACH) continue;
                var surface = terrain.at(next);
                floors.put(next, surface);
                if (surface.reachableFrom(floor, surface.y())) queue.add(next);
                else if (sheer(p, feet.relative(dir)) && StepCut.cuttable(p, feet.below(), claims)) return new LedgeStair(claims, feet, dir);
            }
        }
        return null;
    }

    private static NavigationTerrain view(EntityPlayerMPFake p) { return new NavigationTerrain(p, false).country(); }

    /** Air at body height and for two blocks under it, all of it in view. */
    private static boolean sheer(EntityPlayerMPFake p, BlockPos pos) {
        for (int y = 1; y >= -2; y--) {
            var hit = Sight.ray(p, Vec3.atCenterOf(pos.above(y)), Sight.RANGE, net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.MISS) {
                // From the middle of a floor its own edge hides what lies under it. The lip shows it.
                return y < 0 && hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(pos.above(y));
            }
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid() || ++ticks > LIMIT) return fail(p, "could not cut a stair down from here");
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.FAILED) close();
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var feet = p.blockPosition();
        if (down == 0 && from == null && !feet.equals(lip)) {
            detail = "walking to the edge";
            var walked = walker.tick(p, Vec3.atBottomCenterOf(lip), 0.25);
            if (walked == Navigator.Result.WALKING && ++walking < 200) return Outcome.RUNNING;
            walker.stop(p);
            walking = 0;
            return p.blockPosition().equals(lip) ? Outcome.RUNNING : fail(p, "could not reach the edge");
        }
        walker.stop(p);
        if (from != null) {
            // Over the lip of the next column the heels still rest on this one. Keep walking until the body is down.
            if (feet.getY() >= from.getY()) {
                var walked = navigator.leg(p, step, false);
                if ((walked == Navigator.Result.WALKING || walked == Navigator.Result.ARRIVED) && ++walking < 100) return Outcome.RUNNING;
                navigator.stop(p);
                if (!feet.equals(from)) return fail(p, "slipped off the stair");
                close();
                return Outcome.RUNNING;
            }
            navigator.stop(p);
            back = side.getOpposite();
            side = null;
            from = null;
            walking = 0;
            down++;
            closed.clear();
        }
        detail = "cutting a stair down off a ledge, " + down + " deep";
        var terrain = view(p);
        var floor = terrain.at(new Cell(feet.getX(), feet.getZ()));
        if (side == null) {
            if (down > 0) for (var dir : Direction.Plane.HORIZONTAL) {
                if (dir == back) continue;
                var ground = terrain.at(new Cell(feet.getX() + dir.getStepX(), feet.getZ() + dir.getStepZ()));
                // Back up onto the ledge is no way on.
                if (ground.usable() && ground.y() <= p.getY() && ground.reachableFrom(floor, ground.y())) return done(p);
            }
            if (down >= DEEPEST) return done(p);
            if (down == 0 && !sheer(p, feet.relative(out))) return fail(p, "the ground beyond this edge is not far down");
        }
        if (side == null) {
            side = choose();
            if (side == null) return down > 2 ? done(p) : fail(p, "nothing here to cut a stair into");
        }
        var next = feet.relative(side);
        // Room for the body on its way down. The top comes off first.
        for (var pos : new BlockPos[]{next.above(), next, next.below()}) {
            if (StepCut.open(p, pos)) continue;
            if (!StepCut.cuttable(p, pos, claims) || !Sight.hits(Sight.ray(p, Vec3.atCenterOf(pos)), pos)) {
                close();
                return Outcome.RUNNING;
            }
            cut = new BlockCut(pos, Vec3.atCenterOf(pos));
            return Outcome.RUNNING;
        }
        var ground = terrain.at(new Cell(next.getX(), next.getZ()));
        if (!ground.usable() || ground.y() >= p.getY() || !ground.reachableFrom(floor, ground.y())
                || LavaWatch.visible(p, next.below(), 1, feet.getY()) != null) {
            close();
            return Outcome.RUNNING;
        }
        from = feet.immutable();
        step = new Vec3(next.getX() + 0.5, ground.y(), next.getZ() + 0.5);
        return Outcome.RUNNING;
    }

    /** Back under the last step first, then along the edge, then into the rock. Never outward. */
    private Direction choose() {
        var order = new ArrayList<Direction>();
        if (back != null) order.add(back);
        order.addAll(List.of(out.getClockWise(), out.getCounterClockWise(), out.getOpposite()));
        return order.stream().filter(dir -> !closed.contains(dir)).findFirst().orElse(null);
    }

    private void close() {
        closed.add(side);
        side = null;
        from = null;
        walking = 0;
    }

    private Outcome done(EntityPlayerMPFake p) {
        Olympus.LOG.info("event=ledge_stair agent={} at={} down={} ticks={}", p.getScoreboardName(), p.blockPosition().toShortString(), down, ticks);
        return Outcome.SUCCESS;
    }

    private Outcome fail(EntityPlayerMPFake p, String reason) {
        Olympus.LOG.info("event=ledge_stair agent={} at={} down={} failed={}", p.getScoreboardName(), p.blockPosition().toShortString(), down, reason);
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
        from = null;
        walker.stop(p);
        navigator.stop(p);
    }
}
