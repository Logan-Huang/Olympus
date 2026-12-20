package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** Find a reachable uphill tread around a corner before committing to another cut. */
final class NaturalExit implements Skill {
    private final BlockPos origin;
    private final Set<BlockPos> visited;
    private final Set<Cell> seen = new HashSet<>();
    private final ArrayDeque<Step> open = new ArrayDeque<>();
    private final NavigationRoute.Neighbors neighbors;
    private final BlockPos home;
    private final boolean checkBend;
    private BlockPos approach;
    private BlockPos corner;
    private BlockPos step;
    private int ticks;

    NaturalExit(BlockPos here, Set<BlockPos> visited, NavigationRoute.Surface floor) {
        this(here, visited, floor, null, false);
    }

    NaturalExit(BlockPos here, Set<BlockPos> visited, NavigationRoute.Surface floor, BlockPos home, boolean checkBend) {
        origin = here.immutable();
        this.home = home;
        this.checkBend = checkBend;
        this.visited = visited;
        var start = new Cell(origin.getX(), origin.getZ());
        neighbors = new NavigationRoute.Neighbors(start, floor, 7);
        open.add(new Step(start, floor.y()));
        seen.add(start);
    }

    BlockPos destination() { return step != null ? step : approach != null ? approach : corner; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.onGround() || !p.blockPosition().equals(origin)) return Outcome.FAILED;
        var view = new NavigationTerrain(p, false, true);
        neighbors.budget(2);
        for (int i = 0; i < 2 && !open.isEmpty(); i++) {
            var from = open.peek();
            if (!neighbors.prepare(from, view::at)) break;
            open.remove();
            for (int n = 0; n < neighbors.count(); ++n) {
                Cell cell = neighbors.cell(n);
                var ground = neighbors.floor(cell);
                if (seen.contains(cell) || !ground.usable() || ground.y() < origin.getY()
                        || ground.y() != Math.rint(ground.y())) continue;
                var to = new BlockPos(cell.x(), (int) ground.y(), cell.z());
                if (!Protection.permits(p, to) || !Protection.permits(p, to.below()) || visited.contains(to)) continue;
                if (!ground.reachableFrom(neighbors.floor(from.cell()), ground.y())) {
                    // Only the miner's own takeoff square can qualify under a low
                    // ceiling. Walk to the witnessed corner and recheck from there.
                    if (home != null && ground.y() == origin.getY() + 1 && approach == null && from.y() == origin.getY()) {
                        var takeoff = new BlockPos(from.cell().x(), origin.getY(), from.cell().z());
                        if (!takeoff.equals(origin)) approach = takeoff;
                    }
                    continue;
                }
                seen.add(cell);
                if (to.getY() > origin.getY()) {
                    step = to;
                    return Outcome.SUCCESS;
                }
                if (home != null) {
                    // A blind bend in a narrow mine may first lead away from home.
                    // Look from an adjacent, unvisited landing if there's no better
                    // approach. Never commit to a jump until we see the next tread.
                    // On a covered landing visit each junction, even when the
                    // next bend lies opposite the bearing to town.
                    boolean candidate = checkBend ? origin.distManhattan(to) == 1
                            : to.distSqr(home) < origin.distSqr(home);
                    if (candidate && (corner == null || to.distSqr(home) < corner.distSqr(home))) corner = to;
                    open.add(new Step(cell, ground.y()));
                    continue;
                }
                // A visible level path to open air can initially lead away from the preferred heading.
                var high = Sight.ray(p, net.minecraft.world.phys.Vec3.atCenterOf(to).add(0, 4, 0),
                        12, ClipContext.Fluid.ANY);
                if (high != null && high.getType() == HitResult.Type.MISS && origin.distSqr(to) >= 4) {
                    step = to;
                    return Outcome.SUCCESS;
                }
                open.add(new Step(cell, ground.y()));
            }
        }
        return open.isEmpty() || ++ticks >= 14 ? Outcome.SUCCESS : Outcome.RUNNING;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return false; }
    @Override public String detail() { return "checking nearby paths uphill"; }
    @Override public void stop(EntityPlayerMPFake p) {}
}
