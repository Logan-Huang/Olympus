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
    /** So high the ground beside a house may be. */
    private static final int BANK = 3;

    private final Tasks tasks;
    private final BlockPos from, to;
    private final int load;
    private final EarthSpots spots;
    private final List<BlockPos> soil = new ArrayList<>(), snow = new ArrayList<>();
    /** What the crew has seen before this trip. Gone through once, and {@code search} says that this is still going on. */
    private SeenEarth seen;
    private boolean search;
    /** Footings already walked to. */
    private final Set<BlockPos> tried = new HashSet<>();
    /** How far down the walks to the sides of the site may lead. One for all of them, or each would go another three blocks down. */
    private final Downhill slope = new Downhill();
    private Skill child;
    private BlockPos goal;
    /** Ticks of the walk that is on, and how many it may take. {@code corner} says that it only leads to a place to look round from. */
    private int out, budget;
    private boolean corner;
    /** {@code far} counts the rays of the last look that went further than two blocks. */
    private int start = -1, ray = -1, ticks, moves, sweeps, rock, fails, far;
    /** Rock came out from under the snow where this builder stood last. The snow beside it is no better. */
    private boolean rocky;
    private String trouble = "";
    /** Where the walks led and where there was nothing in reach, seen from the corner of the site, for the log. */
    private final StringBuilder went = new StringBuilder();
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
            if (result == Outcome.RUNNING && goal != null && ++out > budget && p.onGround() && child.yieldForRetreat(p)) {
                trouble = "too long a way to " + goal.toShortString();
                vain(now);
                child.stop(p);
                child = null;
                return result;
            }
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
        if (allowed(p, p.blockPosition().below())) {
            spots.bare(here, now);
            went.append(" none:").append(here.x() - from.getX()).append(',').append(here.z() - from.getZ());
        }
        rocky = rock > 0;
        sweeps = rock = 0;
        // Most of a load is enough. Another walk for the rest costs more than it brings.
        if (held - start >= (load - start) * 2 / 3 && held > start || moves >= MOVES) return end(p, held);
        var known = spots.nearest(here, at -> allowed(p, at(at).below()) && !tried.contains(at(at)));
        if (known != null && go(p, at(known), 1.2)) return Outcome.RUNNING;
        // The others have been over the ground round the site all day. What they have seen comes before a look from here.
        if (seen == null && spots.seen() != null) {
            seen = new SeenEarth(from, to, FARTHEST);
            search = true;
        }
        if (search) {
            search = !seen.look(at -> kind(p, at));
            return Outcome.RUNNING;
        }
        if (seen != null) {
            seen.found().removeIf(at -> !soil(p.level().getBlockState(at)));
            if (go(p, best(p, now, seen.found()), 1.2)) return Outcome.RUNNING;
        }
        soil.clear();
        snow.clear();
        ray = far = 0;
        detail = "looking for earth";
        return Outcome.RUNNING;
    }

    /** What the last step brought. */
    private void arrived(EntityPlayerMPFake p, Outcome result, int now, int before) {
        if (goal != null) {
            if (result == Outcome.FAILED) {
                trouble = child.detail();
                vain(now);
            }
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

    /** The next one of the crew would walk there in vain as well. At a lodge of the 26th three did, one after the other. */
    private void vain(int now) {
        if (corner) spots.bare(cell(goal), now);
        else spots.refused(cell(goal.below()), now);
        goal = null;
    }

    /**
     * Ticks for a walk to earth, or to a place to look for it. Those that got there took seven or eight for each block of the straight line. Two
     * that did not took 1,513 for 39 blocks and 764 for 12.
     */
    static int patience(double blocks) { return 100 + (int) Math.ceil(12 * blocks); }

    private Outcome end(EntityPlayerMPFake p, int held) {
        Olympus.LOG.info("event=earth_load agent={} got={} held={} wanted={} moves={} ticks={} at={} trouble=\"{}\" went=[{}]", p.getScoreboardName(),
                held - start, held, load, moves, ticks, p.blockPosition().toShortString(), trouble, went.toString().trim());
        detail = held > start ? "carrying earth" : "no earth beside the site";
        return held > start ? Outcome.SUCCESS : Outcome.FAILED;
    }

    /** Looks at the ground all round, between the blades of the grass as well. Whatever stops the ray is in sight, and nothing else is read. */
    private void look(EntityPlayerMPFake p) {
        var eye = p.getEyePosition();
        for (int n = 0; n < RAYS; n++, ray++) {
            if (ray == RINGS.length * BEARINGS) {
                ray = -1;
                return;
            }
            double turn = 2 * Math.PI * (ray % BEARINGS + ray / BEARINGS * 0.5) / BEARINGS;
            // Through that point of the ground on this level, and on to three blocks below it.
            double down = p.getY() - 3.1 - eye.y, reach = RINGS[ray / BEARINGS] * down / (p.getY() - eye.y);
            var hit = Sight.throughGrass(p, eye.add(Math.cos(turn) * reach, down, Math.sin(turn) * reach), Sight.VIEW, net.minecraft.world.level.ClipContext.Fluid.NONE);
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
            if (!allowed(p, at) || spots.isRefused(cell(at), now) || tried.contains(at.above()) || spots.isBare(cell(at.above()), now)
                    || Place.occupied(p, at.above())) continue;
            double away = Math.sqrt(at.above().distSqr(p.blockPosition()));
            if (away - 2 * 4 >= least) continue;
            long round = patch.stream().filter(other -> other.distManhattan(at) <= 4).count();
            double cost = away - 2 * Math.min(4, round);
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
        corner = radius > 2;
        went.append(corner ? " look:" : " dig:").append(footing.getX() - from.getX()).append(',').append(footing.getZ() - from.getZ());
        out = 0;
        budget = patience(Math.sqrt(footing.distSqr(p.blockPosition())));
        var walk = new Walk(footing, radius).surfaceTrip(p.blockPosition());
        // Nobody has seen how high the ground lies on another side. Any height in that column will do. At a lodge of the 25th the corners lay
        // inside the hill at the height of the yard, and somebody five blocks over them walked round for 500 ticks, three times in a row.
        // Down from a roof or a column the way ends in the yard.
        child = radius > 2 && footing.getY() >= p.getBlockY() ? walk.overland(slope) : walk;
        detail = radius > 2 ? "looking for earth on another side" : "walking to a patch of earth";
        return true;
    }

    /** Nothing in sight from here. The nearest corner or side of the site that nobody has looked from yet. */
    private BlockPos side(EntityPlayerMPFake p, int now) {
        BlockPos best = null;
        // With walls all round, down in a gully or a hole, the way goes up to the site. On a slope it goes on at this height.
        int height = lookout(p.getBlockY(), from.getY(), far, tasks.claims().inYard(p.blockPosition()));
        int[] xs = {from.getX() - ROUND, (from.getX() + to.getX()) / 2, to.getX() + ROUND};
        int[] zs = {from.getZ() - ROUND, (from.getZ() + to.getZ()) / 2, to.getZ() + ROUND};
        for (int i = 0; i < 9; i++) {
            var at = new BlockPos(xs[i / 3], height, zs[i % 3]);
            if (i == 4 || tried.stream().anyMatch(been -> been.getX() == at.getX() && been.getZ() == at.getZ()) || spots.isBareAt(at.getX(), at.getZ(), now)
                    || !allowed(p, at.below())
                    || best != null && at.distSqr(p.blockPosition()) >= best.distSqr(p.blockPosition())) continue;
            best = at;
        }
        return best;
    }

    /**
     * The height of the next look round, for somebody at {@code here} beside a floor at {@code floor}.
     * @param yard whether they stand in a yard. High up in there it is a roof or a column and no hill, and at that height there is only air.
     */
    static int lookout(int here, int floor, int far, boolean yard) {
        if (yard && here > floor + BANK) return floor;
        return here < floor && far * 4 < RINGS.length * BEARINGS ? floor : here;
    }

    /** A cell as the crew knows it. */
    private SeenEarth.Kind kind(EntityPlayerMPFake p, BlockPos at) {
        if (!spots.seen().test(at) || !p.level().isLoaded(at)) return SeenEarth.Kind.UNSEEN;
        var state = p.level().getBlockState(at);
        if (soil(state)) return SeenEarth.Kind.SOIL;
        if (state.is(net.minecraft.tags.BlockTags.LEAVES)) return SeenEarth.Kind.LEAVES;
        return state.getFluidState().isEmpty() && state.getCollisionShape(p.level(), at).isEmpty() ? SeenEarth.Kind.FREE : SeenEarth.Kind.OTHER;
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
