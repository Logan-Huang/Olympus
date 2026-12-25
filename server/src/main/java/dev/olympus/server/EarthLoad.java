package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One trip for the earth of several climbs. The builder looks round for soil outside all yards, walks there and digs until
 * the load is full. It never goes farther from the site than the crew's own work reaches, so its job waits for it.
 */
final class EarthLoad implements Skill {
    /** At most twelve rays a tick, 144 for one look round. */
    private static final int RAYS = 12, BEARINGS = 24;
    private static final int[] RINGS = {3, 5, 7, 9, 11, 14};
    /** Blocks from the site. Past sixteen a builder counts as away and gives up its job. */
    static final int FARTHEST = 12;
    /** Ticks of a trip for which the builder keeps the block that it needs the earth for. At the lodge of the 25th one trip took 1,700. */
    static final int KEEPS = 200;
    private static final int MOVES = 8, SWEEPS = 30, ROCK = 4, FAILS = 8, LONGEST = 1600;
    /** Blocks from the walls for a look at another side of the site. */
    private static final int ROUND = 7;

    private final Tasks tasks;
    private final BlockPos from, to;
    private final int load;
    private final EarthSpots spots;
    private final List<BlockPos> soil = new ArrayList<>(), snow = new ArrayList<>();
    /** Footings already walked to. */
    private final Set<BlockPos> tried = new HashSet<>();
    private Skill child;
    private BlockPos goal;
    /** {@code far} counts the rays of the last look that went further than two blocks. */
    private int start = -1, ray = -1, ticks, moves, sweeps, rock, fails, far;
    /** Rock came out from under the snow where this builder stood last. The snow beside it is no better. */
    private boolean rocky;
    private String trouble = "";
    private String detail = "looking for earth";

    /** Too long for the others to wait for the block. */
    boolean lends() { return ticks > KEEPS; }

    /** @param load how much earth the builder wants to have in the pack at the end */
    EarthLoad(Tasks tasks, BlockPos from, BlockPos to, int load, EarthSpots spots) {
        this.tasks = tasks;
        this.from = from;
        this.to = to;
        this.load = load;
        this.spots = spots;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        int now = p.level().getServer().getTickCount(), held = p.getInventory().countItem(Items.DIRT);
        if (start < 0) start = held;
        ticks++;
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            arrived(p, result, now, held);
            child.stop(p);
            child = null;
            return Outcome.RUNNING;
        }
        if (held >= load || ticks > LONGEST || fails > FAILS) return end(p, held);
        if (!p.onGround()) return Outcome.RUNNING;
        if (ray >= 0) {
            look(p);
            if (ray >= 0) return Outcome.RUNNING;
            var near = rocky ? null : best(p, now, snow);
            return go(p, best(p, now, soil), 1.2) || go(p, near, 1.2) || go(p, side(p, now), 3)
                    || go(p, best(p, now, snow), 1.2) ? Outcome.RUNNING : end(p, held);
        }
        var here = cell(p.blockPosition());
        var next = sweeps > SWEEPS || rock >= ROCK ? null : SchematicSupply.dig(tasks, p, from, to, at -> spots.isRefused(cell(at), now));
        if (next != null) {
            child = next;
            detail = next instanceof SchematicBreak ? "sweeping snow off the ground" : "digging earth";
            return Outcome.RUNNING;
        }
        if (allowed(p, p.blockPosition().below())) spots.bare(here, now);
        rocky = rock > 0;
        sweeps = rock = 0;
        // Most of a load is enough. Another walk for the rest costs more than it brings.
        if (held - start >= (load - start) * 2 / 3 && held > start || moves >= MOVES) return end(p, held);
        var known = spots.nearest(here, at -> allowed(p, at(at).below()) && !tried.contains(at(at)));
        if (known != null && go(p, at(known), 1.2)) return Outcome.RUNNING;
        soil.clear();
        snow.clear();
        ray = far = 0;
        detail = "looking for earth";
        return Outcome.RUNNING;
    }

    /** What the last step brought. */
    private void arrived(EntityPlayerMPFake p, Outcome result, int now, int before) {
        if (goal != null) {
            if (result == Outcome.FAILED) trouble = child.detail();
            goal = null;
            return;
        }
        var ground = child instanceof SchematicBreak sweep ? sweep.position().below() : ((CaveLid) child).gap();
        if (result == Outcome.FAILED) {
            // Another block may do. The whole crew leaves this one alone for a while.
            spots.refused(cell(ground), now);
            trouble = child.detail();
            fails++;
            Olympus.LOG.info("event=earth_refused agent={} at={} reason=\"{}\"", p.getScoreboardName(), ground.toShortString(), trouble);
        }
        if (child instanceof SchematicBreak) {
            sweeps++;
            if (SchematicSupply.seesTop(p, ground) && !soil(p.level().getBlockState(ground))) rock++;
        } else if (p.getInventory().countItem(Items.DIRT) > before) {
            sweeps = rock = fails = 0;
            spots.dug(cell(p.blockPosition()), now);
        }
    }

    private Outcome end(EntityPlayerMPFake p, int held) {
        Olympus.LOG.info("event=earth_load agent={} got={} held={} wanted={} moves={} ticks={} at={} trouble=\"{}\"", p.getScoreboardName(),
                held - start, held, load, moves, ticks, p.blockPosition().toShortString(), trouble);
        detail = held > start ? "carrying earth" : "no earth beside the site";
        return held > start ? Outcome.SUCCESS : Outcome.FAILED;
    }

    /** Looks at the ground all round. Whatever stops the ray is in sight, and nothing else is read. */
    private void look(EntityPlayerMPFake p) {
        var eye = p.getEyePosition();
        for (int n = 0; n < RAYS; n++, ray++) {
            if (ray == RINGS.length * BEARINGS) {
                ray = -1;
                return;
            }
            double turn = 2 * Math.PI * (ray % BEARINGS + ray / BEARINGS * 0.5) / BEARINGS;
            // Through that point of the ground on this level, and on to three blocks below it.
            double down = p.getY() - 3.1 - eye.y, far = RINGS[ray / BEARINGS] * down / (p.getY() - eye.y);
            var hit = Sight.ray(p, eye.add(Math.cos(turn) * far, down, Math.sin(turn) * far));
            if (hit != null && hit.getLocation().subtract(eye).horizontalDistanceSqr() > 4) far++;
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) continue;
            var at = hit.getBlockPos().immutable();
            var state = p.level().getBlockState(at);
            if (CaveLid.taken(p, state.is(Blocks.SNOW) ? at.below() : at)) continue;
            if (soil(state) && !soil.contains(at)) soil.add(at);
            else if (state.is(Blocks.SNOW) && !snow.contains(at.below())) snow.add(at.below());
        }
    }

    /** The footing on the best patch of this ground in sight, or null. */
    private BlockPos best(EntityPlayerMPFake p, int now, List<BlockPos> patch) {
        BlockPos best = null;
        double least = Double.MAX_VALUE;
        for (var at : patch) {
            if (!allowed(p, at) || spots.isKept(cell(at)) || tried.contains(at.above()) || spots.isBare(cell(at.above()), now)
                    || Place.occupied(p, at.above())) continue;
            long round = patch.stream().filter(other -> other.distManhattan(at) <= 4).count();
            double cost = Math.sqrt(at.above().distSqr(p.blockPosition())) - 2 * Math.min(4, round);
            if (cost >= least) continue;
            best = at.above();
            least = cost;
        }
        return best;
    }

    /** Ground outside every yard, near enough to the site to keep the job. */
    private boolean allowed(EntityPlayerMPFake p, BlockPos ground) {
        return SchematicSupply.near(ground, from, to, FARTHEST) && !SchematicSupply.near(ground, from, to, 3)
                && !tasks.claims().inYard(ground) && !tasks.claims().building(ground) && Protection.permits(p, ground);
    }

    private boolean go(EntityPlayerMPFake p, BlockPos footing, double radius) {
        if (footing == null || moves >= MOVES) return false;
        moves++;
        tried.add(footing);
        goal = footing;
        child = new Walk(footing, radius).surfaceTrip(p.blockPosition());
        detail = radius > 2 ? "looking for earth on another side" : "walking to a patch of earth";
        return true;
    }

    /** Nothing in sight from here. The nearest corner or side of the site that nobody has looked from yet. */
    private BlockPos side(EntityPlayerMPFake p, int now) {
        BlockPos best = null;
        // With walls all round, down in a gully or a hole, the way goes up to the site. On a slope it goes on at this height.
        int height = lookout(p.getBlockY(), from.getY(), far);
        int[] xs = {from.getX() - ROUND, (from.getX() + to.getX()) / 2, to.getX() + ROUND};
        int[] zs = {from.getZ() - ROUND, (from.getZ() + to.getZ()) / 2, to.getZ() + ROUND};
        for (int i = 0; i < 9; i++) {
            var at = new BlockPos(xs[i / 3], height, zs[i % 3]);
            if (i == 4 || tried.contains(at) || spots.isBare(cell(at), now) || !allowed(p, at.below())
                    || best != null && at.distSqr(p.blockPosition()) >= best.distSqr(p.blockPosition())) continue;
            best = at;
        }
        return best;
    }

    /** The height of the next look round, for somebody at {@code here} beside a floor at {@code floor}. */
    static int lookout(int here, int floor, int far) {
        return here < floor && far * 4 < RINGS.length * BEARINGS ? floor : here;
    }

    static boolean soil(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT);
    }

    private static Cell cell(BlockPos at) { return new Cell(at.getX(), at.getY(), at.getZ()); }
    private static BlockPos at(Cell cell) { return new BlockPos(cell.x(), cell.y(), cell.z()); }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "earth"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }
}
