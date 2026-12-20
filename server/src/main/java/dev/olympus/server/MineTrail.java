package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Remember only ground the miner stood on. Walk still has to see and validate every return step. */
final class MineTrail {
    private static final List<Direction> CARDINAL = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
    private final List<BlockPos> path = new ArrayList<>();
    private boolean returning;
    private BlockPos tunnelSide;
    private boolean restock;
    private int gemsAtDeparture = -1;
    private record Exit(BlockPos origin, Direction facing) {}
    private final LinkedHashSet<Exit> deadEnds = new LinkedHashSet<>();

    /** Remember failed approaches rather than spending the next shift walking back into the same gap. */
    void blocked(BlockPos origin, Direction facing) {
        deadEnds.add(new Exit(origin.immutable(), facing));
        while (deadEnds.size() > 128) deadEnds.removeFirst();
    }

    Direction branch(BlockPos origin, Direction preferred) {
        for (var dir : new Direction[]{preferred, preferred.getClockWise(), preferred.getCounterClockWise(),
                preferred.getOpposite()}) {
            if (deadEnds.contains(new Exit(origin, dir))) continue;
            var next = origin.relative(dir);
            if (!path.contains(next) && !path.contains(next.above()) && !path.contains(next.below())) return dir;
        }
        return null;
    }

    void departure(int gems) {
        if (gemsAtDeparture < 0) gemsAtDeparture = gems;
        restock = false;
    }
    boolean newGems(int gems) { return gemsAtDeparture >= 0 && gems > gemsAtDeparture; }

    boolean avoidReturn(BlockPos feet, Direction facing) {
        return deadEnds.contains(new Exit(feet, facing));
    }

    void retry(BlockPos feet, Direction facing) {
        deadEnds.remove(new Exit(feet, facing));
    }

    void rejectBranch(int limit) {
        if (path.size() < 2) return;
        int first = Math.max(0, path.size() - limit);
        for (int i = first; i < path.size() - 1; i++) {
            var from = path.get(i);
            var to = path.get(i + 1);
            for (var direction : Direction.Plane.HORIZONTAL)
                if (from.relative(direction).atY(to.getY()).equals(to)) blocked(from, direction);
        }
    }
    private int spans;
    private BlockPos lastSpan;

    private static FieldNotes.Point point(BlockPos pos) {
        return new FieldNotes.Point(pos.getX(), pos.getY(), pos.getZ());
    }

    private static BlockPos position(FieldNotes.Point point) { return new BlockPos(point.x(), point.y(), point.z()); }

    FieldNotes snapshot(int turns, List<BlockPos> plots) {
        return new FieldNotes(1, path.stream().map(MineTrail::point).toList(),
                deadEnds.stream().map(e -> new FieldNotes.Exit(point(e.origin()), CARDINAL.indexOf(e.facing()))).toList(),
                gemsAtDeparture, returning, spans, lastSpan == null ? null : point(lastSpan), Math.floorMod(turns, 4),
                plots.stream().map(MineTrail::point).toList());
    }

    void restore(FieldNotes notes, BlockPos here) {
        var resume = notes.pathFrom(point(here));
        if (resume.isEmpty()) return;
        for (var p : resume) path.add(position(p));
        for (var e : notes.deadEnds()) blocked(position(e.from()), CARDINAL.get(e.facing()));
        gemsAtDeparture = notes.initialGems();
        returning = notes.returning();
        spans = notes.spans();
        lastSpan = notes.bridge() == null ? null : position(notes.bridge());
    }

    boolean canSpan() { return spans < 8; }
    void crossed(BlockPos landing) {
        spans++;
        lastSpan = landing.immutable();
    }

    boolean nearBridge(BlockPos feet) {
        return lastSpan != null && feet.getY() == lastSpan.getY() && feet.distManhattan(lastSpan) < 3;
    }

    // A supply run or emergency retreat can end several blocks back along the same
    // tunnel. A distant landing reconnects only if it exactly matches a witnessed step.
    private void reconnect(BlockPos here) {
        if (path.isEmpty() || path.getLast().distSqr(here) <= 9) return;
        int previous = path.lastIndexOf(here);
        if (previous < 0) reset();
        else path.subList(previous + 1, path.size()).clear();
    }

    void record(BlockPos pos) {
        reconnect(pos);
        if (lastSpan != null && pos.distManhattan(lastSpan) > 3) { lastSpan = null; spans = 0; }
        int previous = path.lastIndexOf(pos);
        if (previous >= 0) path.subList(previous + 1, path.size()).clear();
        else {
            if (path.size() >= 512) path.removeFirst();
            path.add(pos.immutable());
        }
    }

    boolean active() { return !path.isEmpty(); }
    int length() { return path.size(); }
    boolean returning() { return returning; }
    boolean restock() { return restock; }
    BlockPos tunnelSide() { return restock ? tunnelSide : null; }

    int returnCuts(int currentY) {
        return MiningReserve.returnCuts(path.isEmpty() ? currentY : path.getFirst().getY(), length(), spans);
    }

    // Packing a table can leave the miner one step back along the tunnel. Resume from
    // the last witnessed face before choosing a branch or the way ahead looks visited.
    Skill resume(BlockPos here) {
        if (returning || path.size() < 2 || !here.equals(path.get(path.size() - 2))
                || here.distSqr(path.getLast()) > 2) return null;
        return new Walk(path.getLast(), 0.41, true);
    }

    // The solid block below each remembered position is part of the route home.
    boolean tread(BlockPos block) { return path.contains(block.above()); }

    /** The witnessed step before the miner's current one, for a short retreat from revealed lava. */
    /**
     * Where to back off to from seen lava: the first earlier tread, walking back at most 12, that is at
     * least {@code clearance} blocks from it. Lava keeps spreading after it is seen, so one tread is not
     * enough. Without such a tread, the farthest earlier tread that is further from the lava than here.
     */
    BlockPos retreat(BlockPos here, BlockPos lava, int clearance) {
        int at = path.lastIndexOf(here);
        var away = new double[path.size()];
        for (int i = 0; i < away.length; i++) away[i] = path.get(i).distSqr(lava);
        int pick = LavaClearance.retreat(away, at < 0 ? path.size() : at, here.distSqr(lava), clearance);
        return pick < 0 ? null : path.get(pick);
    }

    Skill backtrack(Tasks tasks, EntityPlayerMPFake p) {
        if (returning || path.size() < 2 || path.getLast().distSqr(p.blockPosition()) > 9) return null;
        // Mark the spent segment so the next branch starts away from the failed face.
        int limit = Math.min(6, path.size());
        rejectBranch(limit);
        return new Ascent(tasks, limit);
    }

    void reset() {
        path.clear();
        restock = false;
        tunnelSide = null;
        gemsAtDeparture = -1;
        deadEnds.clear();
        spans = 0;
        lastSpan = null;
        returning = false;
    }

    private void arrived() {
        restock = returning;
        returning = false;
        gemsAtDeparture = -1;
        spans = 0;
        lastSpan = null;
    }

    Civilization.Decision retrace(Tasks tasks, EntityPlayerMPFake p, boolean diamond, boolean resupply) {
        reconnect(p.blockPosition());
        if (path.isEmpty()) return null;
        if (!returning && !diamond && !resupply) return null;
        if (!returning && diamond && path.size() >= 2) {
            var mouth = path.getFirst();
            var first = path.get(1).atY(mouth.getY());
            for (var direction : Direction.Plane.HORIZONTAL)
                if (mouth.relative(direction).equals(first)) blocked(mouth, direction);
        }
        if (path.size() > 1) tunnelSide = path.get(1);
        returning = true;
        if (path.size() == 1 && p.blockPosition().equals(path.getFirst())) {
            path.clear();
            arrived();
            return null;
        }
        var goal = new Civilization.Goal(diamond ? "Bring the diamond back to the mine entrance" : "Return for supplies",
                List.of("Retrace the tunnel", "Reach the mine entrance"), path.size() > 2 ? 0 : 1,
                "Y " + p.getBlockY() + " · " + path.size() + " waypoints left", "");
        return new Civilization.Decision(goal, new Ascent(tasks, 12));
    }

    private final class Ascent extends JobSteps {
        private final Tasks tasks;
        private final int limit;
        private int steps;
        private int stride = 1;
        private boolean singleStep;
        private boolean bypass;
        private BlockPos repaired;
        private BlockPos intermediate;
        private BlockPos walking;
        private boolean centering;
        private boolean recenter;
        private String obstruction;
        Ascent(Tasks tasks, int limit) { this.tasks = tasks; this.limit = limit; }
        @Override String name() { return "returning from the mine · " + steps + " steps"; }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            // Commit each crossed tread as it is reached. If a knockback or a
            // cave-in interrupts a sprint, the next stair is still accurate.
            if (walking != null && stride > 1 && p.onGround() && path.getLast().equals(p.blockPosition())) {
                path.removeLast();
                stride--;
                steps++;
            }
            if (walking != null && p.onGround() && walking.getY() > p.getBlockY() + 1) {
                // A fall during a walk invalidates its target. Stop before walking into
                // the gap. The next decision replans from our actual footing.
                fail("displaced from the stair");
                return Outcome.FAILED;
            }
            return super.tick(p);
        }
        @Override Skill next(EntityPlayerMPFake p) {
            if (obstruction != null) return fail(obstruction);
            if (recenter) {
                recenter = false;
                centering = true;
                return new Walk(p.blockPosition(), 0.15, true);
            }
            if (path.isEmpty() || steps >= limit) return null;
            var last = path.get(path.size() - (bypass ? 2 : 1));
            if (last.distSqr(p.blockPosition()) > 9) return fail("lost the trail");
            // The capped jump check applies only to a one-block rise. A setback can
            // leave two stairs to the next saved point. Do not pop it on the first jump.
            var middle = point(p.blockPosition()).middleStair(point(last));
            intermediate = middle == null ? null : position(middle);
            // A missing tread at a turn leaves the next recorded landing two
            // above and one diagonal away. Use a witnessed side step only.
            // Do not fill an inferred corner or pop either waypoint yet.
            if (bypass && intermediate == null) intermediate = corner(p, last);
            if (intermediate != null) last = intermediate;
            if (!bypass && !last.equals(repaired)) {
                var fix = repair(p, last);
                if (fix != null) {
                    // The centre can be on dry ground while the player's toes still
                    // project into the gap and would invalidate a vanilla placement.
                    if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(last.below()))) {
                        if (centering) return fail("no room to repair the stair");
                        centering = true;
                        return new Walk(p.blockPosition(), 0.15, true);
                    }
                    repaired = last;
                    return fix;
                }
            }
            // One-block waypoints used to stop and face away from the route
            // every tread. On a straight, witnessed level tunnel keep moving.
            stride = !bypass && intermediate == null && !singleStep ? corridor(p, last) : 1;
            walking = stride > 1 ? path.get(path.size() - stride) : last;
            return stride > 1 ? new Walk(walking, 0.5) : new Walk(last, 0.41, true);
        }

        private int corridor(EntityPlayerMPFake p, BlockPos first) {
            var here = p.blockPosition();
            int count = Math.min(9, Math.min(limit - steps, path.size()));
            if (count < 3 || here.getY() != first.getY() || here.distManhattan(first) != 1) return 1;
            var along = first.subtract(here);
            var terrain = new NavigationTerrain(p, false);
            int run = 0;
            for (int i = 1; i <= count; i++) {
                var pos = path.get(path.size() - i);
                if (!pos.equals(here.offset(along.getX() * i, 0, along.getZ() * i))
                        || !Protection.permits(p, pos) || !Protection.permits(p, pos.below())
                        || !terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ())).level(p.getY())) break;
                run++;
            }
            return run >= 3 ? run : 1;
        }

        private BlockPos corner(EntityPlayerMPFake p, BlockPos goal) {
            var here = p.blockPosition();
            if (goal.getY() != here.getY() + 2 || Math.abs(goal.getX() - here.getX()) != 1
                    || Math.abs(goal.getZ() - here.getZ()) != 1) return null;
            var view = new NavigationTerrain(p, false, true);
            var ground = view.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
            for (var pos : List.of(new BlockPos(here.getX(), here.getY() + 1, goal.getZ()),
                    new BlockPos(goal.getX(), here.getY() + 1, here.getZ()))) {
                if (pos.equals(path.getLast()) || !Protection.permits(p, pos) || !Protection.permits(p, pos.below())) continue;
                var step = view.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
                if (step.level(pos.getY()) && step.reachableFrom(ground, pos.getY())) return pos;
            }
            return null;
        }

        // Only a recorded tread or the single step between us and the recorded landing.
        // Check the exposed gap, then pay for a normal supported click. Walk rechecks the landing.
        private Skill repair(EntityPlayerMPFake p, BlockPos feet) {
            var here = p.blockPosition();
            if (feet.atY(here.getY()).distManhattan(here) != 1 || Math.abs(feet.getY() - here.getY()) > 1)
                return null;
            var target = feet.below();
            if (tasks.claims().building(target) || tasks.claims().inYard(target) || !Protection.permits(p, target))
                return null;
            var terrain = new NavigationTerrain(p);
            if (feet.equals(intermediate)) {
                for (int i = 0; i < 2; i++) {
                    var room = feet.above(i);
                    if (!Protection.permits(p, room) || tasks.claims().building(room) || tasks.claims().inYard(room)
                            || !terrain.clear(room.getX() + 0.5, room.getY() + 0.5, room.getZ() + 0.5)) return null;
                }
            }
            if (!terrain.clear(feet.getX() + 0.5, feet.getY() - 0.15, feet.getZ() + 0.5)
                    || !p.level().getBlockState(target).isAir()
                    || terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ())) == NavigationRoute.Surface.DANGER
                    || Place.support(p, target, false) == null) return null;
            if (p.getInventory().countItem(Items.COBBLESTONE) > 0) return tasks.place("cobblestone", target);
            if (p.getInventory().countItem(Items.COBBLED_DEEPSLATE) > 0) return tasks.place("cobbled_deepslate", target);
            return null;
        }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
            var target = walking;
            walking = null;
            if (stride > 1) {
                // A changed corridor is no longer a run. Resume at a recorded
                // footfall and inspect each tread individually from there.
                int i = path.lastIndexOf(p.blockPosition());
                if (i >= path.size() - stride) path.subList(i + 1, path.size()).clear();
                stride = 1;
                singleStep = true;
                return p.onGround() && failed.obstructed();
            }
            // A station or fallen gravel might block a corner. Try a real route to the next
            // witnessed tread once. Do not consume either waypoint until arrival succeeds.
            if (target == null || bypass || !failed.obstructed() || path.size() < 2
                    || p.blockPosition().distSqr(path.get(path.size() - 2)) > 9) return false;
            var here = p.blockPosition();
            // On a straight staircase a two-rise bypass would pick the exact
            // same failed tread. Change viewpoint once, then report what we see.
            if (point(target).equals(point(here).middleStair(point(path.get(path.size() - 2))))) {
                var view = new NavigationTerrain(p, false, true);
                var start = new NavigationRoute.Cell(here.getX(), here.getZ());
                var floor = view.at(start);
                double offset = start.distance(p.getX(), p.getZ());
                if (!centering && p.onGround() && floor.level(p.getY()) && offset > 0.15 && offset < 0.20) {
                    recenter = true;
                    return true;
                }
                var landing = view.at(new NavigationRoute.Cell(target.getX(), target.getZ()));
                String reason = !floor.level(here.getY()) ? "unstable footing"
                        : !floor.jumpClear() ? "takeoff blocked " + visible(p, here.above(2)) + "/" + visible(p, here.above(3))
                        : landing == NavigationRoute.Surface.DANGER ? "unsafe landing"
                        : !landing.usable() ? "landing obscured or occupied " + visible(p, target) + "/" + visible(p, target.above())
                        : !landing.level(target.getY()) ? "landing height " + landing.y() : "no verified route";
                obstruction = "stair to " + target.toShortString() + " " + reason;
                return true;
            }
            bypass = true;
            return true;
        }

        private static String visible(EntityPlayerMPFake p, BlockPos pos) {
            var hit = Sight.ray(p, net.minecraft.world.phys.Vec3.atCenterOf(pos), 4,
                    net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (hit == null || !Protection.permits(p, pos)) return "unknown";
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
                // An empty center line can miss a thin wall or ceiling attachment.
                for (var side : Direction.values()) {
                    var face = net.minecraft.world.phys.Vec3.atCenterOf(pos).add(side.getUnitVec3().scale(0.49));
                    var edge = Sight.ray(p, face, 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
                    if (Sight.hits(edge, pos)) { hit = edge; break; }
                }
                if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return "clear";
            }
            if (!Sight.hits(hit, pos)) return "occluded";
            return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(pos).getBlock()).getPath();
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child instanceof Place) return;
            if (centering && walking == null) {
                intermediate = null;
                return;
            }
            centering = false;
            walking = null;
            if (intermediate != null) {
                if (!p.onGround() || !intermediate.equals(p.blockPosition())) fail("missed intermediate stair");
                intermediate = null;
                return;
            }
            if (path.size() < stride || !p.blockPosition().equals(path.get(path.size() - (bypass ? 2 : stride)))) {
                fail("missed the tread");
                return;
            }
            if (bypass) path.removeLast();
            bypass = false;
            path.subList(path.size() - stride, path.size()).clear();
            if (path.isEmpty()) arrived();
            steps += stride;
            stride = 1;
        }
    }
}
