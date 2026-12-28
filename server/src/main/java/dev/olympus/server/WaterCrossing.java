package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Visible water between a walker and its destination, and the banks a swimmer can climb out on. Every fact comes
 * from a ray from the eyes: the water surface it meets, the top face of a bank, clear air above it. Lava, bubble
 * columns, magma and protected ground end the search.
 */
final class WaterCrossing {
    static final int REACH = 56;
    /** So far below the feet the surface may lie. */
    private static final double DEEP = 2.2;
    /**
     * A crossing found from the near bank: walk into the water at {@code entry}, climb out at {@code exit}.
     * @param high whether natural ground still fills the exit, which the swimmer digs away
     */
    record Crossing(Vec3 entry, BlockPos exit, double length, double detour, boolean high) {
        Crossing(Vec3 entry, BlockPos exit, double length, double detour) { this(entry, exit, length, detour, false); }
    }
    /** @param afloat whether the goal turned out to lie in the water itself, @param notch over a bank that is one too high, where the look met no other */
    private record Look(Crossing crossing, boolean afloat, Crossing notch) {}
    private static final Look NOTHING = new Look(null, false, null);

    private WaterCrossing() {}

    /** A swim straight toward the goal when water blocks the way and a bank is visible on the far side. When the goal itself lies in the water it is
     * a bank behind it or beside it that is nearer to it than this one.
     * @param ground for somebody who may dig a step into a high bank when no way leads on and there is no other bank, or null */
    static Crossing find(EntityPlayerMPFake player, Vec3 goal, boolean blocked, Claims ground) { return look(player, goal, blocked, blocked, blocked ? ground : null); }

    /** The crossing straight ahead, whether or not it is worth it. The same look as {@link #find}, once. */
    static Crossing ahead(EntityPlayerMPFake player, Vec3 goal) { return look(player, goal, true, false, null); }

    /** Three lines at most. @param sides whether to look to both sides as well when nothing is found straight ahead */
    private static Crossing look(EntityPlayerMPFake player, Vec3 goal, boolean blocked, boolean sides, Claims ground) {
        if (!player.onGround() || player.isInLiquid() || player.isOnFire()) return null;
        var feet = player.position();
        var bearing = goal.subtract(feet).horizontal();
        var direct = along(player,feet,bearing,0,blocked,false,ground);
        var notch = direct.notch;
        if (direct.crossing != null && !direct.afloat || !sides && !direct.afloat || bearing.length() < 8) return direct.crossing != null ? direct.crossing : notch;
        var best = direct.crossing;
        double least = best == null ? bearing.length() - 1 : off(best, goal);
        // A floe or a headland can hide the bank straight ahead. Try two
        // oblique rays at a time. Each still needs a visible, safe exit.
        // Hardly any bank on the wider ones lies nearer to a goal in the water.
        float angle = (float) Math.toRadians(direct.afloat || ((player.level().getServer().getTickCount()/20 + player.getId()) & 1)==0 ? 38 : 72);
        for (float turn : new float[]{angle,-angle}) {
            var seen = along(player,feet,bearing.yRot(turn),turn,blocked,direct.afloat,ground);
            if (notch == null) notch = seen.notch;
            var side = seen.crossing;
            if (side == null || off(side, goal) >= least) continue;
            best = side;
            least = off(side, goal);
            if (!direct.afloat) break;
        }
        return best != null ? best : notch;
    }

    private static double off(Crossing crossing, Vec3 goal) { return Vec3.atBottomCenterOf(crossing.exit()).subtract(goal).horizontalDistance(); }

    /**
     * One look along a line, {@link #REACH} blocks at most.
     * @param turn how far the line goes past the goal to one side, zero for the straight one
     * @param afloat whether the straight look has shown that the goal lies in the water
     */
    private static Look along(EntityPlayerMPFake player, Vec3 feet, Vec3 way, float turn, boolean blocked, boolean afloat, Claims ground) {
        double total = way.length();
        if (total < 4) return NOTHING;
        var bearing = way.scale(1 / total);
        var eye = player.getEyePosition();
        int start = -1;
        double level = Double.NaN;
        for (int k = 1; k <= 4 && start < 0; k++) {
            var cell = BlockPos.containing(feet.x + bearing.x * k, feet.y, feet.z + bearing.z * k);
            var hit = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, feet.y - 1.6, cell.getZ() + 0.5));
            // From a ledge two blocks above the water that look ends in the air.
            if (hit != null && hit.getType() == HitResult.Type.MISS)
                hit = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, feet.y - DEEP - 0.1, cell.getZ() + 0.5));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) return NOTHING;
            var state = player.level().getBlockState(hit.getBlockPos());
            if (state.is(Blocks.LAVA)) return NOTHING;
            if (!state.is(Blocks.WATER)) continue;
            // A low look meets the surface a little short of the cell it aimed at. The surface starts there.
            start = Math.max(1, (int) Math.ceil(hit.getLocation().subtract(feet).horizontalDistance()));
            level = hit.getLocation().y;
        }
        if (start < 0 || level < feet.y - DEEP || level > feet.y) return NOTHING;
        Olympus.LOG.info("event=swim_search agent={} from={} water={} entry={}", player.getScoreboardName(),
                player.blockPosition().toShortString(), String.format(java.util.Locale.ROOT, "%.2f", level), start);
        int water = (int) Math.floor(level - 0.001);
        double top = level;
        var exit = new BlockPos[1];
        var high = new BlockPos[1];
        int near = WaterLine.near(total), last = turn == 0 || afloat ? WaterLine.beyond(total, turn) : near;
        var end = WaterLine.follow(start, near, Math.min(REACH, last), k -> {
            var cell = BlockPos.containing(feet.x + bearing.x * k, water, feet.z + bearing.z * k);
            if (!NavigationTerrain.loaded(player.level(), player.blockPosition(), cell)) return WaterLine.Seen.UNLOADED;
            var surface = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, top - 0.03, cell.getZ() + 0.5));
            // Running water slopes down with the current: look into the top water block itself.
            if (surface != null && surface.getType() == HitResult.Type.MISS)
                surface = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, water + 0.05, cell.getZ() + 0.5));
            if (surface == null || surface.getType() != HitResult.Type.BLOCK) return WaterLine.Seen.HIDDEN;
            var seen = surface.getBlockPos();
            var state = player.level().getBlockState(seen);
            if (safeWater(player, seen, state)) return WaterLine.Seen.WATER;
            if (!state.getFluidState().isEmpty()) return WaterLine.Seen.CLOSED;
            // Land: the far bank, or something in the way. The first land column seen comes first.
            int sx = (int) Math.round(-bearing.z), sz = (int) Math.round(bearing.x);
            for (var column : new BlockPos[]{seen, cell, seen.offset(sx, 0, sz), seen.offset(-sx, 0, -sz)}) {
                exit[0] = bank(player, column.getX(), column.getZ(), water);
                if (exit[0] != null) return WaterLine.Seen.BANK;
                // One layer higher, with nothing on top. From the water nobody sees that any more.
                var step = new BlockPos(column.getX(), water + 1, column.getZ());
                if (ground != null && high[0] == null && bank(player, step.above()) != null && soft(player, ground, step)) high[0] = step;
            }
            return WaterLine.Seen.WALL;
        });
        if (end.seen() == WaterLine.Seen.BANK)
            return new Look(crossing(player, feet, bearing, start, end.at(), water, level, exit[0], blocked), end.afloat(), null);
        if (high[0] != null) return new Look(null, end.afloat(), new Crossing(feet.add(bearing.scale(start)), high[0], end.at() - start + 1, 0, true));
        Olympus.LOG.info("event=swim_refused agent={} from={} toward={} blocks={} at={} afloat={} why=\"{}\"", player.getScoreboardName(),
                player.blockPosition().toShortString(), BlockPos.containing(feet.add(way)).toShortString(), (int) total, end.at(), end.afloat(), end.seen().why);
        return new Look(null, end.afloat(), null);
    }

    /**
     * Whether the block that fills this cell on the bank can go, so that a swimmer climbs out there: natural ground which anybody passing may dig, and not in
     * any yard.
     */
    static boolean soft(EntityPlayerMPFake player, Claims ground, BlockPos cell) {
        var state = player.level().getBlockState(cell);
        return !ground.inYard(cell) && Excavate.allowed(player, cell, state) && HoleExit.ordinary(ground).mayCut(player, cell, state);
    }

    /** The step that a swimmer cuts into the high bank right beside, or null when nobody may dig there or it is no open bank of one block. Four sides. */
    static Swim step(EntityPlayerMPFake player, Claims ground) {
        int water = waterTop(player);
        if (water == Integer.MIN_VALUE || player.isUnderWater()) return null;
        var here = player.blockPosition().atY(water + 1);
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = here.relative(side);
            var state = player.level().getBlockState(cell);
            if (!state.isCollisionShapeFullBlock(player.level(), cell) || !player.level().getBlockState(cell.above()).getCollisionShape(player.level(), cell.above()).isEmpty()
                    || !player.level().canSeeSky(cell.above()) || !soft(player, ground, cell)) continue;
            return Swim.cross(new Crossing(player.position(), cell, 1, 0, true), ground);
        }
        return null;
    }

    private static Crossing crossing(EntityPlayerMPFake player, Vec3 feet, Vec3 bearing, int start, int end,
                                     int water, double level, BlockPos exit, boolean blocked) {
        double length = end - start + 1;
        // Measure how far the water runs to either side along the near shore, up to the swim length.
        var eye = player.getEyePosition();
        var entry = feet.add(bearing.scale(start));
        double[] extent = new double[2];
        for (int s = 0; s < 2; s++) {
            int sign = s == 0 ? 1 : -1;
            extent[s] = 32;
            for (int reach : new int[]{3, 6, 10, 16, 24, 32}) {
                var probe = entry.add(-bearing.z * sign * reach, 0, bearing.x * sign * reach);
                var cell = BlockPos.containing(probe.x, water, probe.z);
                var hit = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, level - 0.03, cell.getZ() + 0.5));
                if (hit == null) break;
                if (hit.getType() != HitResult.Type.BLOCK || !player.level().getBlockState(hit.getBlockPos()).is(Blocks.WATER)) {
                    extent[s] = reach;
                    break;
                }
            }
        }
        double detour = SwimPlan.detour(length, extent[0], extent[1]);
        if (!blocked && !SwimPlan.preferSwim(length, detour)) {
            Olympus.LOG.info("event=swim_declined agent={} length={} detour={}", player.getScoreboardName(), (int) length, (int) detour);
            return null;
        }
        return new Crossing(entry, exit, length, detour);
    }

    /** Water a swimmer may enter: not lava, not a bubble column, not over magma or soul sand, not protected. */
    static boolean safeWater(EntityPlayerMPFake player, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.WATER) || Protection.blocked(player.level(), pos)) return false;
        var level = player.level();
        for (int depth = 1; depth <= 3; depth++) {
            var below = level.getBlockState(pos.below(depth));
            if (below.is(Blocks.BUBBLE_COLUMN) || below.is(Blocks.MAGMA_BLOCK) || below.is(Blocks.SOUL_SAND)
                    || !below.getFluidState().isEmpty() && !below.is(Blocks.WATER)) return false;
            if (!below.is(Blocks.WATER)) break;
        }
        return true;
    }

    /**
     * Feet position of a climbable bank in this column beside water whose block top is at {@code water}: the top face
     * seen at the water's top plus one, firm, dry and with standing room. Null otherwise.
     */
    static BlockPos bank(EntityPlayerMPFake player, int x, int z, int water) {
        // Only a flush bank. Jump held against a wall lifts a swimmer at most about 1.04 above the surface
        // (0.34 on the last stroke, then 0.3 coasting up in air), short of the top of a block one layer higher.
        return bank(player, new BlockPos(x, water + 1, z));
    }

    /**
     * Whether a swimmer gets up there from the water. At the top of a stroke the feet are almost a block over it for a moment, and from there the edge of a
     * bank two blocks high looked like a step: somebody pressed on against it for 400 to 1,100 ticks, with a low place two blocks further on.
     * @param top of the ground, @param water the highest block of water, or {@link Integer#MIN_VALUE} in none
     */
    static boolean climbs(double top, int water) { return water == Integer.MIN_VALUE || top - water <= SURFACE + LIFT; }

    /** So high the water stands in its block, and so far over it a swimmer comes at the most, see {@link #bank}. */
    private static final double SURFACE = 0.89, LIFT = 1.04;

    private static BlockPos bank(EntityPlayerMPFake player, BlockPos feet) {
        var level = player.level();
        int x = feet.getX(), z = feet.getZ();
        var support = feet.below();
        if (!NavigationTerrain.loaded(level, player.blockPosition(), feet) || Protection.blocked(level, support)
                || Protection.blocked(level, feet)) return null;
        var eye = player.getEyePosition();
        var top = SkyView.clip(player, eye, new Vec3(x + 0.5, feet.getY() - 0.02, z + 0.5));
        // From far across the water the top face is seen at a grazing angle: its near edge counts.
        if (!Sight.hits(top, support) || top.getDirection() != Direction.UP
                && !(top.getDirection().getAxis().isHorizontal() && top.getLocation().y > support.getY() + 0.85)) return null;
        var state = level.getBlockState(support);
        if (!state.isCollisionShapeFullBlock(level, support) || !state.getFluidState().isEmpty() || state.is(BlockTags.LEAVES)
                || state.getBlock().getFriction() > 0.65F && !NavigationTerrain.solidIce(state)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(BlockTags.CAMPFIRES)
                || PathType.DAMAGING.isForState(state) || PathType.FIRE.isForState(state)) return null;
        for (double height : new double[]{0.3, 1.3}) {
            var point = new Vec3(x + 0.5, feet.getY() + height, z + 0.5);
            var ray = SkyView.clip(player, eye, point);
            if (ray == null || ray.getType() != HitResult.Type.MISS) return null;
            var air = level.getBlockState(BlockPos.containing(point));
            if (!(air.isAir() || NavigationTerrain.cover(air))) return null;
        }
        return feet;
    }

    /**
     * Whether higher ground stands between a swimmer and a bank that shows over it. Both shoulders have to be held up: past an edge that is in the way of only
     * one of them the body slides. Two rays, and only for a bank that has just been found.
     */
    static boolean walled(EntityPlayerMPFake player, BlockPos exit) {
        var to = new Vec3(exit.getX() + 0.5, exit.getY() + 0.3, exit.getZ() + 0.5);
        var from = new Vec3(player.getX(), to.y, player.getZ());
        var aside = to.subtract(from).normalize().yRot((float) Math.PI / 2).scale(player.getBbWidth() / 2);
        return low(player, from.add(aside), to.add(aside)) && low(player, from.subtract(aside), to.subtract(aside));
    }

    private static boolean low(EntityPlayerMPFake player, Vec3 from, Vec3 to) {
        var hit = SkyView.clip(player, from, to);
        return hit != null && hit.getType() == HitResult.Type.BLOCK;
    }

    /** Height of the water surface in the swimmer's own column, or NaN when not in water. */
    static int waterTop(EntityPlayerMPFake player) {
        var pos = player.blockPosition();
        var level = player.level();
        if (!level.getBlockState(pos).is(Blocks.WATER) && !level.getBlockState(pos.below()).is(Blocks.WATER))
            return Integer.MIN_VALUE;
        var top = level.getBlockState(pos).is(Blocks.WATER) ? pos : pos.below();
        for (int i = 0; i < 24 && level.getBlockState(top.above()).is(Blocks.WATER); i++) top = top.above();
        return top.getY();
    }

    /** Ring search for a climbable bank around a swimmer, a few cells per tick, nearest and most on-course first. */
    static final class Exits {
        static final int RADIUS = 12;
        static final int PER_TICK = 6;
        private final List<BlockPos> cells = new ArrayList<>();
        private final Set<BlockPos> refused = new HashSet<>();
        private final int water;
        private final BlockPos middle;
        private int next;

        Exits(EntityPlayerMPFake player, int water, Vec3 toward) { this(player, water, toward, null); }

        /** @param before the last search. What it refused stays refused, up to a full ring of them */
        Exits(EntityPlayerMPFake player, int water, Vec3 toward, Exits before) {
            this.water = water;
            if (before != null && before.refused.size() < 256) refused.addAll(before.refused);
            var here = player.blockPosition();
            middle = here;
            var bias = toward == null ? Vec3.ZERO : toward.horizontal().normalize();
            for (int dx = -RADIUS; dx <= RADIUS; dx++) for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                if (dx * dx + dz * dz > RADIUS * RADIUS || dx == 0 && dz == 0) continue;
                cells.add(new BlockPos(here.getX() + dx, water + 1, here.getZ() + dz));
            }
            cells.sort(Comparator.comparingDouble(cell -> {
                double dx = cell.getX() + 0.5 - player.getX(), dz = cell.getZ() + 0.5 - player.getZ();
                double distance = Math.hypot(dx, dz);
                return distance - (distance > 0 ? 0.6 * (dx * bias.x + dz * bias.z) : 0);
            }));
        }

        int water() { return water; }
        boolean exhausted() { return next >= cells.size(); }

        /** Everything round that place has been looked at, and the swimmer has left it. One search used to be all for a whole lake. */
        boolean passed(EntityPlayerMPFake player) { return exhausted() && passed(player.getX() - middle.getX() - 0.5, player.getZ() - middle.getZ() - 0.5); }
        static boolean passed(double dx, double dz) { return Math.hypot(dx, dz) >= RADIUS / 2.0; }
        void refuse(BlockPos exit) { refused.add(exit); }

        /** The next qualifying bank, or null when this tick's share found none. */
        BlockPos search(EntityPlayerMPFake player) {
            for (int budget = 0; budget < PER_TICK && next < cells.size(); budget++) {
                var cell = cells.get(next++);
                if (refused.contains(cell)) continue;
                var exit = bank(player, cell.getX(), cell.getZ(), water);
                if (exit != null) return exit;
            }
            return null;
        }
    }

    static BlockHitResult look(EntityPlayerMPFake player, Vec3 point) {
        return SkyView.clip(player, player.getEyePosition(), point);
    }
}
