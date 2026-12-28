package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiPredicate;

/** Follow ground the crew walked before, in short ordinary walks. Used when the direct way home stops getting closer. */
final class TrailWalk implements Skill {
    private static final Map<MinecraftServer, Footpaths> KNOWN = new WeakHashMap<>();
    /** Places of the last known path that the next one may lead over. More of them is the way back. */
    private static final int SEARCH_PER_TICK = 600, LEG = 10, BACK = 8;

    private final Footpaths paths;
    private final Footpaths.Search search;
    private final Vec3 goal;
    private List<Footpaths.Stand> route;
    private TrailWalk last;
    private Walk leg;
    private int at, target, stride = LEG, ticks, limit;
    private String detail = "following a known path";

    TrailWalk(Footpaths paths, Vec3 goal, Footpaths.Search search) {
        this.paths = paths;
        this.goal = goal;
        this.search = search;
    }

    private static Footpaths paths(EntityPlayerMPFake p) {
        return KNOWN.computeIfAbsent(p.level().getServer(), ignored -> new Footpaths());
    }

    /** Called once a tick for every crew member. */
    static void observe(EntityPlayerMPFake p) {
        var paths = paths(p);
        if (!p.isAlive() || p.level() != p.level().getServer().overworld() || p.isInLiquid() || p.isPassenger()
                || p.isFallFlying() || p.isSleeping()) {
            paths.lift(p.getUUID());
            var at = p.blockPosition();
            if (p.isAlive() && p.isInLiquid() && p.level() == p.level().getServer().overworld() && !p.level().getFluidState(at).isEmpty())
                paths.lost(at.getX(), at.getY(), at.getZ());
            return;
        }
        if (!p.onGround()) return;
        // A tread below the feet cell, such as a slab or a path, is still this cell. Leaves are no road.
        var feet = BlockPos.containing(p.getX(), p.getY() + 0.01, p.getZ());
        if (TreeDescent.stranded(p)) paths.lift(p.getUUID());
        else paths.step(p.getUUID(), feet.getX(), feet.getY(), feet.getZ(), () -> Walk.roofed(p));
    }

    /**
     * The crew has dug this block away or laid it, so it knows that nobody stands there again. At two lodges of the 25th remembered ways out
     * of the plot were found and failed 900 ticks later, while whoever followed them went to and fro in the cut.
     */
    static void changed(ServerLevel level, BlockPos pos) {
        var paths = KNOWN.get(level.getServer());
        if (paths == null || level != level.getServer().overworld()) return;
        var state = level.getBlockState(pos);
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) paths.dug(pos.getX(), pos.getY(), pos.getZ());
        else if (closes(state)) paths.laid(pos.getX(), pos.getY(), pos.getZ(), stops(state, shape));
    }

    /**
     * Somebody of the crew has walked out of these cells, and nothing on that way has been dug or laid since, as far as the crew knows or as
     * can be seen from here. Such a place is no hole, however little of it is in view.
     */
    static boolean leadsOut(EntityPlayerMPFake p, Set<HolePlan.At> cells) {
        if (p.level() != p.level().getServer().overworld()) return false;
        var hollow = new HashSet<Footpaths.Stand>();
        for (var cell : cells) hollow.add(new Footpaths.Stand(cell.x(), cell.y(), cell.z()));
        var sight = new HoleSight(p);
        return paths(p).leadsOut(hollow, (from, to) -> !stands(sight, to));
    }

    /** So far off a miner looks whether the first steps are still there and dry. */
    private static final int VIEW = 12;

    /** The way out of a mine that somebody has walked, as far as the crew knows or as can be seen from here. See {@link Footpaths#out}. */
    static Footpaths.Way out(EntityPlayerMPFake p, int level) { return out(p, level, null); }

    /** @param not a tread that this one does not get to now */
    static Footpaths.Way out(EntityPlayerMPFake p, int level, BlockPos not) {
        var sight = new HoleSight(p);
        var here = p.blockPosition();
        var shut = not == null ? null : new Footpaths.Stand(not.getX(), not.getY(), not.getZ());
        return paths(p).out(p.getX(), p.getY(), p.getZ(), level, (from, to) -> to.equals(shut)
                || here.distSqr(new BlockPos(to.x(), to.y(), to.z())) <= VIEW * VIEW && !stands(sight, to));
    }

    /** The nearest place at this height where one of the crew has stood in the open, for somebody who swims. */
    static Footpaths.Stand shore(EntityPlayerMPFake p, double x, double z, int y, java.util.function.Predicate<Footpaths.Stand> not) {
        return p.level() == p.level().getServer().overworld() ? paths(p).nearest(x, z, y, Shoreward.FAR, not) : null;
    }

    /**
     * One line when a block comes to stand in a stair or a cave where somebody of the crew has walked, on the tread, over it or over the head of whoever jumps
     * from it. Every tenth way home from a mine that broke ended at such a block, and nothing said who had laid it.
     */
    static void shuts(EntityPlayerMPFake p, BlockPos pos, String how) {
        if (p.level() == p.level().getServer().overworld() && closes(p.level().getBlockState(pos)) && paths(p).under(pos.getX(), pos.getY(), pos.getZ()))
            Olympus.LOG.info("event=tread_shut agent={} at={} tread={} by={} block={}", p.getScoreboardName(), p.blockPosition().toShortString(), pos.toShortString(), how,
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(pos).getBlock()).getPath());
    }

    /** Somebody has laid a stone here to step on. */
    static void stone(EntityPlayerMPFake p, BlockPos pos) { paths(p).stone(pos.getX(), pos.getY(), pos.getZ(), block(p.level().getBlockState(pos))); }

    /** One of the crew has stood here under a roof. */
    static boolean roofed(EntityPlayerMPFake p, BlockPos feet) { return paths(p).under(feet.getX(), feet.getY(), feet.getZ()); }

    /** No dam and no wall: this stone was only laid to get up on it. */
    static boolean isStep(EntityPlayerMPFake p, BlockPos pos, BlockState state) { return paths(p).isStep(pos.getX(), pos.getY(), pos.getZ(), block(state)); }

    private static String block(BlockState state) { return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(); }

    /** The stones to step on that lie in this stair, for the notes that outlive the server. Three looks into the memory for each tread. */
    static List<LaidStone> stones(MinecraftServer server, List<BlockPos> treads) {
        var paths = KNOWN.get(server);
        return paths == null || treads.isEmpty() ? List.of() : paths.stones(treads.stream().map(at -> new Footpaths.Stand(at.getX(), at.getY(), at.getZ())).toList(), LaidStone.MOST);
    }

    /** After a restart. */
    static void restore(MinecraftServer server, List<LaidStone> stones) {
        if (!stones.isEmpty()) stones.forEach(KNOWN.computeIfAbsent(server, ignored -> new Footpaths())::restore);
    }

    /** Somebody has tried this tread again and again and cannot take it. It counts once more as soon as somebody stands there. */
    static void broken(EntityPlayerMPFake p, BlockPos tread) { paths(p).lost(tread.getX(), tread.getY(), tread.getZ()); }

    /** Places that the crew remembers. The oldest are forgotten, and with them the way into an old mine. */
    static int known(EntityPlayerMPFake p) { return paths(p).size(); }

    /** What is in view of this place has room for a body and a floor. What is not in view may still be as it was. */
    private static boolean stands(HoleSight sight, Footpaths.Stand at) {
        var feet = new BlockPos(at.x(), at.y(), at.z());
        return room(sight.kind(feet)) && room(sight.kind(feet.above())) && switch (sight.kind(feet.below())) {
            case OPEN, WET, BAD -> sight.kind(feet) == HolePlan.Kind.LOW;
            default -> true;
        };
    }

    private static boolean room(HolePlan.Kind kind) {
        return kind == HolePlan.Kind.OPEN || kind == HolePlan.Kind.LOW || kind == HolePlan.Kind.UNKNOWN || kind == HolePlan.Kind.DOOR;
    }

    /** What the crew opens or climbs is a way. */
    static boolean closes(BlockState state) {
        var block = state.getBlock();
        return !(block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock || block instanceof LadderBlock || block instanceof ScaffoldingBlock);
    }

    /** Nobody walks up onto it from the place in front. A pane stops the feet, a stair or a lower slab does not. */
    static boolean stops(BlockState state, VoxelShape shape) { return !(state.getBlock() instanceof StairBlock) && shape.max(Direction.Axis.Y) > 0.6; }

    /** A way along remembered ground, or null when the goal is too near or in another world. */
    static TrailWalk toward(EntityPlayerMPFake p, Vec3 goal, double radius) {
        if (p.level() != p.level().getServer().overworld() || goal.distanceTo(p.position()) < 12) return null;
        return new TrailWalk(paths(p), goal, paths(p).search(p.getX(), p.getY(), p.getZ(), goal.x, goal.y, goal.z, Math.max(3, radius)));
    }

    /** The same to a column whose ground nobody has seen, or as near to it as somebody has walked. See {@link Walk#overland}.
     * @param nearest as near as the walk has been. It does not go back to such a place. */
    static TrailWalk overland(EntityPlayerMPFake p, Vec3 goal, double radius, double nearest) {
        if (p.level() != p.level().getServer().overworld() || goal.subtract(p.position()).horizontalDistance() < 6) return null;
        return new TrailWalk(paths(p), goal, paths(p).overland(p.getX(), p.getY(), p.getZ(), goal.x, goal.z, Math.max(3, radius), nearest));
    }

    /** Out of the site by a way that somebody has walked, on the side that suits the goal. */
    static TrailWalk leaving(EntityPlayerMPFake p, Vec3 goal, SiteRing ring) {
        if (p.level() != p.level().getServer().overworld()) return null;
        return new TrailWalk(paths(p), goal, paths(p).leaving(ring, p.getX(), p.getY(), p.getZ(), goal.x, goal.z));
    }

    /** From here somebody wants to get to that place and comes no nearer. No known path ends here for whoever goes the same way. */
    static void stuck(EntityPlayerMPFake p, Vec3 from, Vec3 goal) {
        if (p.level() == p.level().getServer().overworld()) paths(p).stuck(from.x, from.y, from.z, goal.x, goal.z);
    }

    /** @param last the known path that this walk has come by, or null */
    TrailWalk after(TrailWalk last) {
        this.last = last;
        return this;
    }

    /** @param shut what the walk that asks has seen itself, see {@link Footpaths.Search#unless} */
    TrailWalk unless(UUID who, BiPredicate<Footpaths.Stand, Footpaths.Stand> shut) {
        search.unless(who, shut);
        return this;
    }

    /** It goes back over the last one and does not even lead to the goal. Looks at 27 places for each of its own. */
    private boolean returns() {
        if (last == null || last.route == null || search.arrives()) return false;
        var been = new HashSet<>(last.route);
        int back = 0;
        for (var stand : route) if (beside(been, stand) && ++back > BACK) return true;
        return false;
    }

    private static boolean beside(Set<Footpaths.Stand> been, Footpaths.Stand at) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++)
            if (been.contains(new Footpaths.Stand(at.x() + dx, at.y() + dy, at.z() + dz))) return true;
        return false;
    }

    /** Looks for the way while the body goes on with something else.
     * @param steps remembered places to look at in this tick. True once the answer is known */
    boolean look(int steps) {
        if (route == null && search.advance(steps)) {
            route = search.route();
            if (returns()) route = List.of();
        }
        return route != null;
    }

    /** There is a way, and it never goes lower than this. */
    boolean leads(int lowest) { return route != null && route.size() > 1 && route.stream().allMatch(stand -> stand.y() >= lowest); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (limit == 0) {
            Survival.inputs(p).stopMovement();
            if (!look(SEARCH_PER_TICK)) return Outcome.RUNNING;
            if (route.size() < 2) return fail("no known path leads there");
            limit = 600 + route.size() * 30;
            Olympus.LOG.info("event=trail_found agent={} from={} goal={} stands={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), BlockPos.containing(goal).toShortString(), route.size());
        }
        if (++ticks > limit) {
            // Or the next search leads to the same place.
            if (at < route.size() - 1) paths.forget(route.get(at), route.get(at + 1));
            return fail("the known path took too long");
        }
        if (leg == null) {
            if (at >= route.size() - 1) return Outcome.SUCCESS;
            target = Math.min(route.size() - 1, at + stride);
            // A leg never spans a drop: walk to its edge first, then step down.
            for (int i = at; i < target; i++) if (Math.abs(route.get(i + 1).y() - route.get(i).y()) > 1) {
                target = i == at ? at + 1 : i;
                break;
            }
            // The crew may have built on it since the search.
            for (int i = at + 1; i <= target; i++) if (!paths.knows(route.get(i))) return fail("the crew has closed the known path");
            var stand = route.get(target);
            leg = new Walk(new BlockPos(stand.x(), stand.y(), stand.z()), 1.2).withoutTrail();
            // Run on through the end of a leg, but not over a drop.
            if (target < route.size() - 1 && Math.abs(route.get(target + 1).y() - stand.y()) <= 1) leg.through();
        }
        var outcome = leg.tick(p);
        if (outcome == Outcome.RUNNING) return outcome;
        if (outcome == Outcome.SUCCESS) {
            boolean on = target < route.size() - 1;
            if (!on) leg.stop(p);
            leg = null;
            at = target;
            stride = Math.min(LEG, stride + 2);
            return on && !chained ? chain(p) : Outcome.RUNNING;
        }
        leg.stop(p);
        leg = null;
        if (stride > 1) {
            stride = stride > 3 ? 3 : 1;
            return Outcome.RUNNING;
        }
        paths.forget(route.get(at), route.get(target));
        Olympus.LOG.info("event=trail_broken agent={} at={} next={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                route.get(target));
        return fail("the known path is blocked");
    }

    private boolean chained;

    /** The next leg takes over in this same tick, so that the keys are never up between two of them. */
    private Outcome chain(EntityPlayerMPFake p) {
        chained = true;
        try {
            return tick(p);
        } finally {
            chained = false;
        }
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (leg != null && !leg.yieldForRetreat(p)) return false;
        stop(p);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (leg != null) leg.stop(p);
        leg = null;
    }
}
